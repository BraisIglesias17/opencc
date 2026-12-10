package com.opencc.ui.components

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.opencc.core.Heading
import com.opencc.data.LatLon

/**
 * Rumbo de la brújula del móvil (grados respecto al norte geográfico), o null si no hay sensores.
 * Solo escucha los sensores mientras el composable está en pantalla (la página del mapa), para no
 * gastar batería el resto del tiempo. Usa el vector de rotación si existe; si no (móviles sin
 * giroscopio, como el Mi A2 Lite), acelerómetro + magnetómetro.
 */
@Composable
fun rememberCompassHeading(position: LatLon?): State<Double?> {
    val context = LocalContext.current
    val state = remember { mutableStateOf<Double?>(null) }
    // Declinación magnética del lugar (en Madrid ~1°, en Ourense ~-1°): norte magnético → geográfico.
    val declination = remember(position?.lat?.toInt(), position?.lon?.toInt()) {
        position?.let {
            GeomagneticField(it.lat.toFloat(), it.lon.toFloat(), 0f, System.currentTimeMillis()).declination.toDouble()
        } ?: 0.0
    }
    DisposableEffect(declination) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val rotation = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val magnet = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        val r = FloatArray(9)
        val gravity = FloatArray(3)
        val geomagnetic = FloatArray(3)
        var hasGravity = false
        var hasMagnet = false
        var smoothed: Double? = null

        fun publish() {
            val raw = Heading.fromRotationMatrix(r) ?: return
            val h = Heading.smooth(smoothed, raw + declination, 0.2)
            smoothed = h
            if (Heading.changed(state.value, h)) state.value = h
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                when (e.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(r, e.values)
                        publish()
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        for (i in 0..2) gravity[i] = if (hasGravity) gravity[i] + 0.2f * (e.values[i] - gravity[i]) else e.values[i]
                        hasGravity = true
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        for (i in 0..2) geomagnetic[i] = if (hasMagnet) geomagnetic[i] + 0.2f * (e.values[i] - geomagnetic[i]) else e.values[i]
                        hasMagnet = true
                        if (hasGravity && SensorManager.getRotationMatrix(r, null, gravity, geomagnetic)) publish()
                    }
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (rotation != null) {
            sm.registerListener(listener, rotation, SensorManager.SENSOR_DELAY_UI)
        } else if (accel != null && magnet != null) {
            sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
            sm.registerListener(listener, magnet, SensorManager.SENSOR_DELAY_UI)
        }
        onDispose { sm.unregisterListener(listener) }
    }
    return state
}
