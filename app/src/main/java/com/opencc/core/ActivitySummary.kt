package com.opencc.core

import kotlin.math.roundToInt

/** Resumen persistente de una actividad terminada. */
data class ActivitySummary(
    val id: String,
    val name: String,
    val startTime: Long,
    val endTime: Long,
    val distance: Double,
    val movingMs: Long,
    val elapsedMs: Long,
    val ascent: Double,
    val descent: Double,
    val maxSpeed: Double,
    val avgHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
    val avgCadence: Int? = null,
    val maxCadence: Int? = null,
    val avgPower: Int? = null,
    val maxPower: Int? = null,
    val normalizedPower: Int? = null,
    val laps: List<LapStats> = emptyList(),
) {
    val avgSpeed: Double? get() = if (movingMs > 0) distance / (movingMs / 1000.0) else null

    companion object {
        fun fromSnapshot(id: String, name: String, s: RideSnapshot, endTime: Long) = ActivitySummary(
            id = id,
            name = name,
            startTime = s.startTime ?: endTime,
            endTime = endTime,
            distance = s.distance,
            movingMs = s.movingMs,
            elapsedMs = s.elapsedMs,
            ascent = s.ascent,
            descent = s.descent,
            maxSpeed = s.maxSpeed,
            avgHeartRate = s.avgHeartRate,
            maxHeartRate = s.maxHeartRate,
            avgCadence = s.avgCadence,
            maxCadence = s.maxCadence,
            avgPower = s.avgPower,
            maxPower = s.maxPower,
            normalizedPower = s.normalizedPower,
            laps = s.laps,
        )

        /**
         * Reconstruye un resumen a partir de los puntos (p. ej. al recuperar una actividad
         * interrumpida por un cierre inesperado).
         */
        fun fromPoints(id: String, name: String, points: List<TrackPoint>, autoPauseSpeed: Double = 1.0): ActivitySummary {
            require(points.isNotEmpty())
            var moving = 0L
            var maxSpeed = 0.0
            val elevation = ElevationAccumulator(3.0)
            var hrSum = 0.0; var hrN = 0; var hrMax = 0
            var pSum = 0.0; var pN = 0; var pMax = 0
            var cSum = 0.0; var cN = 0; var cMax = 0
            points.forEachIndexed { i, p ->
                val v = p.speed ?: 0.0
                p.altitude?.let { if (v >= autoPauseSpeed) elevation.add(it) else elevation.rebase(it) }
                if (v > maxSpeed) maxSpeed = v
                if (i > 0) {
                    val dt = p.time - points[i - 1].time
                    if (v >= autoPauseSpeed && dt in 1..30_000) moving += dt
                }
                p.heartRate?.let { hrSum += it; hrN++; if (it > hrMax) hrMax = it }
                p.power?.let { pSum += it; pN++; if (it > pMax) pMax = it }
                p.cadence?.takeIf { it > 0 }?.let { cSum += it; cN++; if (it > cMax) cMax = it }
            }
            val laps = points.groupBy { it.lap }.toSortedMap().map { (index, lp) ->
                LapStats(
                    index = index,
                    startTime = lp.first().time,
                    endTime = lp.last().time,
                    movingMs = lp.last().time - lp.first().time,
                    distance = lp.last().distance - lp.first().distance,
                )
            }
            return ActivitySummary(
                id = id,
                name = name,
                startTime = points.first().time,
                endTime = points.last().time,
                distance = points.last().distance,
                movingMs = moving,
                elapsedMs = points.last().time - points.first().time,
                ascent = elevation.ascent,
                descent = elevation.descent,
                maxSpeed = maxSpeed,
                avgHeartRate = if (hrN > 0) (hrSum / hrN).roundToInt() else null,
                maxHeartRate = hrMax.takeIf { it > 0 },
                avgCadence = if (cN > 0) (cSum / cN).roundToInt() else null,
                maxCadence = cMax.takeIf { it > 0 },
                avgPower = if (pN > 0) (pSum / pN).roundToInt() else null,
                maxPower = pMax.takeIf { it > 0 },
                laps = laps,
            )
        }
    }
}
