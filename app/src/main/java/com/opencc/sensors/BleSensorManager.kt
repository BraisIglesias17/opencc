package com.opencc.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import com.opencc.core.SensorValues
import com.opencc.core.sensors.BleParsers
import com.opencc.core.sensors.BleUuids
import com.opencc.core.sensors.CadenceCalculator
import com.opencc.core.sensors.WheelSpeedCalculator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class SensorType(val label: String) { HEART_RATE("Pulso"), SPEED_CADENCE("Velocidad/Cadencia"), POWER("Potencia") }

data class SensorDevice(
    val address: String,
    val name: String,
    val types: Set<SensorType> = emptySet(),
    val connected: Boolean = false,
)

/**
 * Gestiona sensores Bluetooth LE estándar (pulso 0x180D, velocidad/cadencia 0x1816,
 * potencia 0x1818). Usa autoConnect para reconectar solo cuando el sensor vuelve a estar
 * al alcance.
 */
@SuppressLint("MissingPermission")
class BleSensorManager(private val context: Context) {
    private val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private val handler = Handler(Looper.getMainLooper())
    private val gatts = mutableMapOf<String, BluetoothGatt>()
    private val writeQueues = mutableMapOf<String, ArrayDeque<BluetoothGattDescriptor>>()

    private val _scanResults = MutableStateFlow<List<SensorDevice>>(emptyList())
    val scanResults: StateFlow<List<SensorDevice>> = _scanResults.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _devices = MutableStateFlow<Map<String, SensorDevice>>(emptyMap())
    val devices: StateFlow<Map<String, SensorDevice>> = _devices.asStateFlow()

    var wheelCircumferenceM: Double
        get() = wheel.circumferenceM
        set(v) { wheel.circumferenceM = v }

    private val crankCsc = CadenceCalculator()
    private val crankPower = CadenceCalculator()
    private val wheel = WheelSpeedCalculator()

    private var heartRate: Pair<Int, Long>? = null
    private var cadence: Pair<Int, Long>? = null
    private var power: Pair<Int, Long>? = null
    private var speed: Pair<Double, Long>? = null

    /** Se llama con cada dato nuevo de un sensor. */
    var onUpdate: (() -> Unit)? = null

    val isAvailable: Boolean get() = adapter != null
    val isEnabled: Boolean get() = adapter?.isEnabled == true

    fun hasPermissions(): Boolean = requiredPermissions().all {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    /** Valores actuales descartando los que llevan más de [maxAgeMs] sin actualizarse. */
    @Synchronized
    fun values(now: Long = System.currentTimeMillis(), maxAgeMs: Long = 5000): SensorValues {
        fun <T> Pair<T, Long>?.fresh(): T? = this?.takeIf { now - it.second <= maxAgeMs }?.first
        return SensorValues(heartRate.fresh(), cadence.fresh(), power.fresh(), speed.fresh())
    }

    // ---------- Búsqueda ----------

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val uuids = result.scanRecord?.serviceUuids.orEmpty().map { it.uuid }
            val device = SensorDevice(
                address = result.device.address,
                name = result.scanRecord?.deviceName ?: result.device.name ?: result.device.address,
                types = typesFor(uuids),
            )
            _scanResults.value = (_scanResults.value.filter { it.address != device.address } + device)
                .sortedBy { it.name }
        }

        override fun onScanFailed(errorCode: Int) {
            _scanning.value = false
        }
    }

    fun startScan(durationMs: Long = 15_000) {
        val scanner = adapter?.bluetoothLeScanner ?: return
        if (!hasPermissions() || _scanning.value) return
        _scanResults.value = emptyList()
        val filters = listOf(BleUuids.HEART_RATE_SERVICE, BleUuids.CSC_SERVICE, BleUuids.POWER_SERVICE)
            .map { ScanFilter.Builder().setServiceUuid(ParcelUuid(it)).build() }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(filters, settings, scanCallback)
        _scanning.value = true
        handler.postDelayed({ stopScan() }, durationMs)
    }

    fun stopScan() {
        if (!_scanning.value) return
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        _scanning.value = false
    }

    // ---------- Conexión ----------

    fun connect(address: String, name: String? = null) {
        if (!hasPermissions() || gatts.containsKey(address)) return
        val device: BluetoothDevice = adapter?.getRemoteDevice(address) ?: return
        updateDevice(address) { (it ?: SensorDevice(address, name ?: device.name ?: address)) }
        val gatt = device.connectGatt(context, true, gattCallback, BluetoothDevice.TRANSPORT_LE)
        gatts[address] = gatt
    }

    fun connectAll(addresses: Collection<String>) = addresses.forEach { connect(it) }

    fun disconnect(address: String) {
        gatts.remove(address)?.let {
            runCatching { it.disconnect(); it.close() }
        }
        _devices.value = _devices.value - address
    }

    fun disconnectAll() {
        gatts.keys.toList().forEach(::disconnect)
    }

    private fun updateDevice(address: String, transform: (SensorDevice?) -> SensorDevice) {
        _devices.value = _devices.value + (address to transform(_devices.value[address]))
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val address = gatt.device.address
            val connected = newState == BluetoothProfile.STATE_CONNECTED
            updateDevice(address) { (it ?: SensorDevice(address, gatt.device.name ?: address)).copy(connected = connected) }
            if (connected) handler.post { gatt.discoverServices() }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val chars = listOf(
                BleUuids.HEART_RATE_SERVICE to BleUuids.HEART_RATE_MEASUREMENT,
                BleUuids.CSC_SERVICE to BleUuids.CSC_MEASUREMENT,
                BleUuids.POWER_SERVICE to BleUuids.POWER_MEASUREMENT,
            ).mapNotNull { (svc, chr) -> gatt.getService(svc)?.getCharacteristic(chr) }
            val address = gatt.device.address
            updateDevice(address) {
                (it ?: SensorDevice(address, gatt.device.name ?: address))
                    .copy(types = typesFor(gatt.services.map { s -> s.uuid }))
            }
            val queue = ArrayDeque<BluetoothGattDescriptor>()
            for (c in chars) {
                gatt.setCharacteristicNotification(c, true)
                c.getDescriptor(BleUuids.CLIENT_CONFIG)?.let(queue::addLast)
            }
            writeQueues[address] = queue
            writeNext(gatt)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            writeNext(gatt)
        }

        @Deprecated("API < 33")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            handleData(characteristic.uuid, characteristic.value ?: return)
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            handleData(characteristic.uuid, value)
        }
    }

    private fun writeNext(gatt: BluetoothGatt) {
        val d = writeQueues[gatt.device.address]?.removeFirstOrNull() ?: return
        val enable = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeDescriptor(d, enable)
        } else {
            @Suppress("DEPRECATION")
            d.value = enable
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(d)
        }
    }

    @Synchronized
    private fun handleData(uuid: UUID, data: ByteArray) {
        val now = System.currentTimeMillis()
        when (uuid) {
            BleUuids.HEART_RATE_MEASUREMENT -> BleParsers.heartRate(data)?.let { heartRate = it to now }
            BleUuids.CSC_MEASUREMENT -> BleParsers.csc(data)?.let { m ->
                if (m.crankRevolutions != null && m.crankEventTime != null) {
                    crankCsc.update(m.crankRevolutions, m.crankEventTime, now)?.let { cadence = it to now }
                }
                if (m.wheelRevolutions != null && m.wheelEventTime != null) {
                    wheel.update(m.wheelRevolutions, m.wheelEventTime, now)?.let { speed = it to now }
                }
            }
            BleUuids.POWER_MEASUREMENT -> BleParsers.power(data)?.let { m ->
                power = m.power to now
                if (m.crankRevolutions != null && m.crankEventTime != null) {
                    crankPower.update(m.crankRevolutions, m.crankEventTime, now)?.let { cadence = it to now }
                }
            }
        }
        handler.post { onUpdate?.invoke() }
    }

    companion object {
        fun requiredPermissions(): List<String> = if (Build.VERSION.SDK_INT >= 31) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        fun typesFor(uuids: List<UUID>): Set<SensorType> = buildSet {
            if (BleUuids.HEART_RATE_SERVICE in uuids) add(SensorType.HEART_RATE)
            if (BleUuids.CSC_SERVICE in uuids) add(SensorType.SPEED_CADENCE)
            if (BleUuids.POWER_SERVICE in uuids) add(SensorType.POWER)
        }
    }
}
