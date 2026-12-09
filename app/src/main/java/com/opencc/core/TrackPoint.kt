package com.opencc.core

/** Punto grabado de una actividad. */
data class TrackPoint(
    /** Epoch en milisegundos. */
    val time: Long,
    val lat: Double,
    val lon: Double,
    /** Altitud sobre el nivel del mar (m). */
    val altitude: Double? = null,
    /** Velocidad (m/s). */
    val speed: Double? = null,
    /** Distancia acumulada desde el inicio de la actividad (m). */
    val distance: Double = 0.0,
    val heartRate: Int? = null,
    val cadence: Int? = null,
    val power: Int? = null,
    /** Índice de vuelta (0 = primera). */
    val lap: Int = 0,
)
