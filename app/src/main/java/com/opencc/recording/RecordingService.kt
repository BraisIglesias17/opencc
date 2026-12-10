package com.opencc.recording

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.OnNmeaMessageListener
import android.os.Handler
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.opencc.MainActivity
import com.opencc.OpenCCApp
import com.opencc.R
import com.opencc.core.RideStatus
import com.opencc.data.Ride
import com.opencc.ui.DataField
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Servicio en primer plano que mantiene GPS, barómetro y sensores BLE activos mientras
 * la app está abierta o hay una salida grabándose (también con la pantalla apagada).
 */
class RecordingService : LifecycleService(), SensorEventListener {
    private val app get() = application as OpenCCApp
    private lateinit var locationManager: LocationManager
    private lateinit var sensorManager: SensorManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var tone: ToneGenerator? = null

    // Implementación completa: en Android < 11 estos métodos son abstractos y una lambda
    // provoca un AbstractMethodError (cierre de la app) al desactivar la ubicación.
    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) = Ride.onLocation(location)
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
        @Deprecated("API < 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }
    private val nmeaListener = OnNmeaMessageListener { message, _ -> Ride.onNmea(message) }

    override fun onCreate() {
        super.onCreate()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification(),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
        )
        locationManager = getSystemService(LocationManager::class.java)
        sensorManager = getSystemService(SensorManager::class.java)
        startLocation()
        val barometer = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)
        Ride.setBarometerAvailable(barometer != null)
        barometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }

        val ble = app.ble
        ble.onUpdate = { Ride.onSensors(ble.values()) }
        ble.connectAll(app.settings.current.sensors)

        lifecycleScope.launch {
            var n = 0
            while (true) {
                Ride.onSensors(ble.values())
                Ride.tick()
                if (n++ % 5 == 0) updateNotification()
                delay(1000)
            }
        }
        lifecycleScope.launch {
            Ride.snapshot.map { it.status }.distinctUntilChanged().collect { status ->
                if (status == RideStatus.IDLE) releaseWakeLock() else acquireWakeLock()
                updateNotification()
            }
        }
        lifecycleScope.launch {
            Ride.progress.map { it?.offRoute == true }.distinctUntilChanged().collect { off ->
                // Yendo hacia el inicio se está fuera de la ruta a propósito: no se avisa.
                if (off && Ride.approach.value == null && app.settings.current.offRouteAlert) alert()
            }
        }
        lifecycleScope.launch {
            app.settings.settings.collect {
                Ride.applySettings(it)
                ble.wheelCircumferenceM = it.wheelCircumferenceMm / 1000.0
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP_IF_IDLE && Ride.snapshot.value.status == RideStatus.IDLE) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locationListener, Looper.getMainLooper())
        }
        // Sentencias NMEA: de la GGA se saca la separación del geoide para la altitud real.
        locationManager.addNmeaListener(nmeaListener, Handler(Looper.getMainLooper()))
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_PRESSURE) Ride.onPressure(event.values[0])
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun alert() {
        val vibrator = getSystemService(Vibrator::class.java)
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400), -1))
        if (tone == null) tone = runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100) }.getOrNull()
        tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OpenCC:recording")
            .apply { acquire(12 * 60 * 60 * 1000L) }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    private fun buildNotification(): Notification {
        val s = Ride.snapshot.value
        val text = when (s.status) {
            RideStatus.IDLE -> "GPS activo · listo para grabar"
            RideStatus.RECORDING -> "${DataField.km(s.distance)} km · ${DataField.duration(s.movingMs)} · ${DataField.int(s.ascent)} m+"
            RideStatus.PAUSED -> "En pausa · ${DataField.km(s.distance)} km"
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, OpenCCApp.CHANNEL_RIDE)
            .setSmallIcon(R.drawable.ic_bike)
            .setContentTitle(if (s.status == RideStatus.IDLE) "OpenCC" else "OpenCC · grabando")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun updateNotification() {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    override fun onDestroy() {
        locationManager.removeUpdates(locationListener)
        locationManager.removeNmeaListener(nmeaListener)
        sensorManager.unregisterListener(this)
        app.ble.onUpdate = null
        app.ble.disconnectAll()
        releaseWakeLock()
        tone?.release()
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP_IF_IDLE = "com.opencc.STOP_IF_IDLE"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, RecordingService::class.java))
        }

        fun stopIfIdle(context: Context) {
            if (Ride.snapshot.value.status != RideStatus.IDLE) return
            context.stopService(Intent(context, RecordingService::class.java))
        }
    }
}
