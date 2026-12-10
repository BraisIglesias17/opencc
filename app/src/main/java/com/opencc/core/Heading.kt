package com.opencc.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** Rumbo (grados desde el norte, sentido horario) de la bici para orientar el marcador del mapa. */
object Heading {
    /** Por encima de esta velocidad (m/s, ~7 km/h) el rumbo del GPS es fiable y se usa en lugar de la brújula. */
    const val GPS_MIN_SPEED = 2.0

    /**
     * Hacia dónde apunta la bici a partir de la matriz de rotación del móvil (dispositivo → mundo,
     * ejes Este-Norte-Arriba), con el móvil en vertical sobre el manillar en cualquier inclinación:
     * tumbado, "hacia delante" es la parte de arriba del móvil (eje Y); de pie mirando al ciclista,
     * es la parte de atrás (−Z). Se proyecta Y − Z sobre el plano horizontal.
     * Null si la proyección es demasiado pequeña para ser fiable.
     */
    fun fromRotationMatrix(r: FloatArray): Double? {
        val east = (r[1] - r[2]).toDouble()
        val north = (r[4] - r[5]).toDouble()
        if (hypot(east, north) < 0.2) return null
        return normalize(Math.toDegrees(atan2(east, north)))
    }

    fun normalize(deg: Double): Double = ((deg % 360) + 360) % 360

    /** Diferencia angular con signo en (−180, 180]. */
    fun delta(from: Double, to: Double): Double {
        val d = normalize(to - from)
        return if (d > 180) d - 360 else d
    }

    /** Suavizado circular (pasar de 359° a 1° no da la vuelta entera). */
    fun smooth(previous: Double?, current: Double, alpha: Double): Double =
        if (previous == null) normalize(current) else normalize(previous + alpha * delta(previous, current))

    /** En marcha manda el GPS (no le afectan imanes ni el hierro de la bici); parado, la brújula. */
    fun choose(gpsBearing: Double?, speed: Double?, compass: Double?): Double? =
        if (gpsBearing != null && speed != null && speed >= GPS_MIN_SPEED) normalize(gpsBearing) else compass

    /** True si el cambio merece redibujar el marcador. */
    fun changed(old: Double?, new: Double?, threshold: Double = 3.0): Boolean = when {
        old == null || new == null -> old != new
        else -> abs(delta(old, new)) >= threshold
    }
}
