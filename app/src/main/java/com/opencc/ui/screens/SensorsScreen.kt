package com.opencc.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opencc.OpenCCApp
import com.opencc.data.Ride
import com.opencc.sensors.BleSensorManager
import com.opencc.sensors.SensorDevice
import com.opencc.ui.DataField
import com.opencc.ui.components.ScreenHeader
import com.opencc.ui.theme.Bad
import com.opencc.ui.theme.Good

@Composable
fun SensorsScreen(onBack: () -> Unit) {
    val app = OpenCCApp.instance
    val ble = app.ble
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val devices by ble.devices.collectAsStateWithLifecycle()
    val results by ble.scanResults.collectAsStateWithLifecycle()
    val scanning by ble.scanning.collectAsStateWithLifecycle()
    val ride by Ride.snapshot.collectAsStateWithLifecycle()
    var granted by remember { mutableStateOf(ble.hasPermissions()) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = ble.hasPermissions()
        if (granted) ble.connectAll(app.settings.current.sensors)
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Sensores", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                !ble.isAvailable -> Text("Este dispositivo no tiene Bluetooth LE.")
                !granted -> Button(onClick = { permLauncher.launch(BleSensorManager.requiredPermissions().toTypedArray()) }, Modifier.fillMaxWidth()) {
                    Text("Permitir Bluetooth")
                }
                !ble.isEnabled -> Text("Activa el Bluetooth para usar sensores.", color = Bad)
            }
            Text("Datos en vivo", fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "PULSO" to "${DataField.int(ride.heartRate)} ppm",
                    "CADENCIA" to "${DataField.int(ride.cadence)} rpm",
                    "POTENCIA" to "${DataField.int(ride.power)} W",
                ).forEach { (label, value) ->
                    Column(
                        Modifier.weight(1f).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(8.dp),
                    ) {
                        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }

            Text("Mis sensores", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            if (settings.sensors.isEmpty()) Text("Ninguno emparejado", color = MaterialTheme.colorScheme.onSurfaceVariant)
            settings.sensors.forEach { address ->
                val d = devices[address] ?: SensorDevice(address, address)
                DeviceRow(d, status = if (d.connected) "Conectado" else "Buscando…", statusOk = d.connected, action = "Olvidar") {
                    ble.disconnect(address)
                    app.settings.update { it.copy(sensors = it.sensors - address) }
                }
            }

            Button(
                onClick = { if (scanning) ble.stopScan() else ble.startScan() },
                enabled = granted && ble.isEnabled,
                modifier = Modifier.fillMaxWidth().height(52.dp).padding(top = 8.dp),
            ) { Text(if (scanning) "Buscando… (pulsa para parar)" else "Buscar sensores") }

            results.filter { it.address !in settings.sensors }.forEach { d ->
                DeviceRow(d, status = d.types.joinToString { it.label }, statusOk = true, action = "Añadir") {
                    ble.stopScan()
                    app.settings.update { it.copy(sensors = it.sensors + d.address) }
                    ble.connect(d.address, d.name)
                }
            }
        }
    }
}

@Composable
private fun DeviceRow(d: SensorDevice, status: String, statusOk: Boolean, action: String, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(d.name, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(status, fontSize = 12.sp, color = if (statusOk) Good else MaterialTheme.colorScheme.onSurfaceVariant)
            if (d.types.isNotEmpty() && action == "Olvidar") Text(d.types.joinToString { it.label }, fontSize = 12.sp)
        }
        TextButton(onClick = onAction) { Text(action) }
    }
}
