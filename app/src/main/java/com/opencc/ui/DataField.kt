package com.opencc.ui

import com.opencc.core.RideSnapshot
import com.opencc.core.route.RouteProgress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Datos disponibles para la vista del ciclocomputador. */
data class FieldContext(val ride: RideSnapshot, val route: RouteProgress?, val now: Long)

enum class DataField(val label: String, val unit: String) {
    SPEED("Velocidad", "km/h"),
    AVG_SPEED("Vel. media", "km/h"),
    MAX_SPEED("Vel. máx.", "km/h"),
    DISTANCE("Distancia", "km"),
    MOVING_TIME("T. movim.", ""),
    ELAPSED_TIME("Tiempo total", ""),
    CLOCK("Hora", ""),
    ALTITUDE("Altitud", "m"),
    ASCENT("Desnivel +", "m"),
    DESCENT("Desnivel −", "m"),
    GRADE("Pendiente", "%"),
    HEART_RATE("Pulso", "ppm"),
    AVG_HEART_RATE("Pulso medio", "ppm"),
    MAX_HEART_RATE("Pulso máx.", "ppm"),
    CADENCE("Cadencia", "rpm"),
    AVG_CADENCE("Cad. media", "rpm"),
    POWER("Potencia", "W"),
    POWER_3S("Potencia 3s", "W"),
    AVG_POWER("Pot. media", "W"),
    MAX_POWER("Pot. máx.", "W"),
    NORMALIZED_POWER("Pot. normal.", "W"),
    LAP_NUMBER("Vuelta", ""),
    LAP_TIME("T. vuelta", ""),
    LAP_DISTANCE("Dist. vuelta", "km"),
    LAP_AVG_SPEED("Vel. vuelta", "km/h"),
    LAP_ASCENT("Desn. vuelta", "m"),
    LAP_AVG_POWER("Pot. vuelta", "W"),
    LAST_LAP_TIME("T. últ. vuelta", ""),
    ROUTE_REMAINING("Dist. restante", "km"),
    ROUTE_ASCENT_REMAINING("Desn. restante", "m"),
    ROUTE_ETA("T. restante", ""),
    ROUTE_OFF_DISTANCE("Fuera ruta", "m"),
    GPS_ACCURACY("Precisión GPS", "m");

    fun value(c: FieldContext): String {
        val r = c.ride
        return when (this) {
            SPEED -> kmh(r.speed)
            AVG_SPEED -> kmh(r.avgSpeed)
            MAX_SPEED -> kmh(r.maxSpeed.takeIf { it > 0 })
            DISTANCE -> km(r.distance)
            MOVING_TIME -> duration(r.movingMs)
            ELAPSED_TIME -> duration(r.elapsedMs)
            CLOCK -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(c.now))
            ALTITUDE -> int(r.altitude)
            ASCENT -> int(r.ascent)
            DESCENT -> int(r.descent)
            GRADE -> r.grade?.let { String.format(Locale.US, "%.1f", it) } ?: NO_DATA
            HEART_RATE -> int(r.heartRate)
            AVG_HEART_RATE -> int(r.avgHeartRate)
            MAX_HEART_RATE -> int(r.maxHeartRate)
            CADENCE -> int(r.cadence)
            AVG_CADENCE -> int(r.avgCadence)
            POWER -> int(r.power)
            POWER_3S -> int(r.power3s)
            AVG_POWER -> int(r.avgPower)
            MAX_POWER -> int(r.maxPower)
            NORMALIZED_POWER -> int(r.normalizedPower)
            LAP_NUMBER -> (r.lap.index + 1).toString()
            LAP_TIME -> duration(r.lap.movingMs)
            LAP_DISTANCE -> km(r.lap.distance)
            LAP_AVG_SPEED -> kmh(r.lap.avgSpeed)
            LAP_ASCENT -> int(r.lap.ascent)
            LAP_AVG_POWER -> int(r.lap.avgPower)
            LAST_LAP_TIME -> r.laps.lastOrNull()?.let { duration(it.movingMs) } ?: NO_DATA
            ROUTE_REMAINING -> c.route?.let { km(it.remainingDistance) } ?: NO_DATA
            ROUTE_ASCENT_REMAINING -> c.route?.let { int(it.remainingAscent) } ?: NO_DATA
            ROUTE_ETA -> {
                val v = r.avgSpeed?.takeIf { it > 1.0 }
                if (c.route != null && v != null) duration((c.route.remainingDistance / v * 1000).toLong()) else NO_DATA
            }
            ROUTE_OFF_DISTANCE -> c.route?.let { int(it.distanceFromRoute) } ?: NO_DATA
            GPS_ACCURACY -> int(r.accuracy)
        }
    }

    companion object {
        const val NO_DATA = "--"

        fun kmh(ms: Double?) = ms?.let { String.format(Locale.US, "%.1f", it * 3.6) } ?: NO_DATA
        fun km(m: Double) = String.format(Locale.US, if (m < 100_000) "%.2f" else "%.1f", m / 1000.0)
        fun int(v: Number?) = v?.toDouble()?.roundToInt()?.toString() ?: NO_DATA

        fun duration(ms: Long): String {
            val total = ms / 1000
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
        }
    }
}

/** Página de datos configurable. */
data class DataPage(val title: String, val fields: List<DataField>)

val DEFAULT_PAGES = listOf(
    DataPage("Principal", listOf(DataField.SPEED, DataField.DISTANCE, DataField.MOVING_TIME, DataField.AVG_SPEED, DataField.ASCENT, DataField.GRADE)),
    DataPage("Sensores", listOf(DataField.POWER_3S, DataField.HEART_RATE, DataField.CADENCE, DataField.AVG_POWER, DataField.NORMALIZED_POWER, DataField.AVG_HEART_RATE)),
    DataPage("Vuelta", listOf(DataField.LAP_TIME, DataField.LAP_DISTANCE, DataField.LAP_AVG_SPEED, DataField.LAP_ASCENT, DataField.LAP_NUMBER, DataField.LAST_LAP_TIME)),
    DataPage("Ruta", listOf(DataField.ROUTE_REMAINING, DataField.ROUTE_ASCENT_REMAINING, DataField.ROUTE_ETA, DataField.ALTITUDE, DataField.GRADE, DataField.CLOCK)),
)
