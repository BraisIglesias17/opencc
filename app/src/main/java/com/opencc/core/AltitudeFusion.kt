package com.opencc.core

/**
 * Combina barómetro y GPS: el barómetro da cambios relativos muy precisos y el GPS
 * ancla el valor absoluto. El desfase GPS-barómetro se estima con una media que pasa
 * de media aritmética (al principio) a media móvil exponencial lenta.
 */
class AltitudeFusion(
    private val alpha: Double = 0.01,
    private val maxVerticalAccuracy: Double = 25.0,
) {
    private var offset: Double? = null
    private var samples = 0

    /** Altitud barométrica (atmósfera estándar) ya suavizada. */
    var barometricAltitude: Double? = null
        private set

    val hasBarometer: Boolean get() = barometricAltitude != null

    fun onBarometer(altitude: Double) {
        barometricAltitude = altitude
    }

    fun onGps(gpsAltitude: Double, verticalAccuracy: Double?) {
        val baro = barometricAltitude ?: return
        if (verticalAccuracy != null && verticalAccuracy > maxVerticalAccuracy) return
        val target = gpsAltitude - baro
        samples++
        val k = maxOf(alpha, 1.0 / samples)
        offset = offset?.let { it + k * (target - it) } ?: target
    }

    /** Mejor altitud absoluta disponible. */
    fun altitude(gpsAltitude: Double?): Double? {
        val baro = barometricAltitude
        val off = offset
        return when {
            baro != null && off != null -> baro + off
            gpsAltitude != null -> gpsAltitude
            else -> baro
        }
    }
}
