package com.opencc.data

import com.opencc.core.ActivitySummary
import com.opencc.core.LapStats
import com.opencc.core.TrackPoint
import com.opencc.core.io.GpxParser
import com.opencc.core.io.GpxWriter
import com.opencc.core.route.Route
import com.opencc.core.route.RoutePoint
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Almacenamiento en ficheros:
 *  - activities/<id>.csv  puntos de la actividad
 *  - activities/<id>.json resumen
 *  - current.csv / current.json actividad en curso (permite recuperar tras un cierre)
 *  - routes/<nombre>.gpx  rutas importadas
 */
class ActivityStore(root: File) {
    private val activitiesDir = File(root, "activities").apply { mkdirs() }
    private val routesDir = File(root, "routes").apply { mkdirs() }
    private val currentCsv = File(root, "current.csv")
    private val currentMeta = File(root, "current.json")
    private var writer: BufferedWriter? = null

    // ---------- Actividad en curso ----------

    @Synchronized
    fun beginCurrent(startTime: Long) {
        closeWriter()
        currentMeta.writeText(JSONObject().put("startTime", startTime).toString())
        writer = currentCsv.bufferedWriter().apply { write(CSV_HEADER); newLine(); flush() }
    }

    @Synchronized
    fun append(p: TrackPoint) {
        // Tras reiniciar el servicio se reabre el fichero en modo añadir.
        val w = writer ?: FileWriter(currentCsv, true).buffered().also { writer = it }
        w.write(toCsv(p))
        w.newLine()
        w.flush()
    }

    fun hasUnfinished(): Boolean = currentCsv.exists() && currentMeta.exists()

    @Synchronized
    fun finishCurrent(summary: ActivitySummary) {
        closeWriter()
        currentCsv.renameTo(File(activitiesDir, "${summary.id}.csv"))
        File(activitiesDir, "${summary.id}.json").writeText(summaryToJson(summary).toString())
        currentMeta.delete()
    }

    /** Guarda como actividad lo que hubiera en curso (tras un cierre inesperado). */
    @Synchronized
    fun recoverUnfinished(): ActivitySummary? {
        if (!hasUnfinished()) return null
        closeWriter()
        val points = readCsv(currentCsv)
        if (points.size < 2 || points.last().distance < 10.0) {
            discardCurrent()
            return null
        }
        val id = newId(points.first().time)
        val summary = ActivitySummary.fromPoints(id, defaultName(points.first().time) + " (recuperada)", points)
        finishCurrent(summary)
        return summary
    }

    @Synchronized
    fun discardCurrent() {
        closeWriter()
        currentCsv.delete()
        currentMeta.delete()
    }

    private fun closeWriter() {
        runCatching { writer?.close() }
        writer = null
    }

    // ---------- Historial ----------

    fun list(): List<ActivitySummary> = activitiesDir.listFiles { f -> f.extension == "json" }
        .orEmpty()
        .mapNotNull { runCatching { summaryFromJson(JSONObject(it.readText())) }.getOrNull() }
        .sortedByDescending { it.startTime }

    fun get(id: String): ActivitySummary? = File(activitiesDir, "$id.json").takeIf { it.exists() }
        ?.let { summaryFromJson(JSONObject(it.readText())) }

    fun points(id: String): List<TrackPoint> = readCsv(File(activitiesDir, "$id.csv"))

    fun delete(id: String) {
        File(activitiesDir, "$id.csv").delete()
        File(activitiesDir, "$id.json").delete()
    }

    fun rename(id: String, name: String) {
        val s = get(id) ?: return
        File(activitiesDir, "$id.json").writeText(summaryToJson(s.copy(name = name)).toString())
    }

    // ---------- Rutas ----------

    /** Valida y guarda un GPX como ruta. Devuelve el nombre de fichero. */
    fun importRoute(bytes: ByteArray, fallbackName: String): String {
        val parsed = GpxParser.parse(bytes.inputStream())
        val base = (parsed.name ?: fallbackName.removeSuffix(".gpx")).replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(60).ifBlank { "ruta" }
        var file = File(routesDir, "$base.gpx")
        var n = 2
        while (file.exists()) file = File(routesDir, "$base ($n).gpx").also { n++ }
        file.writeBytes(bytes)
        return file.name
    }

    fun listRoutes(): List<String> = routesDir.listFiles { f -> f.extension.equals("gpx", true) }
        .orEmpty().map { it.name }.sorted()

    fun loadRoute(fileName: String): Route? {
        val f = File(routesDir, fileName)
        if (!f.exists()) return null
        return runCatching {
            val parsed = f.inputStream().use(GpxParser::parse)
            Route(parsed.name ?: fileName.removeSuffix(".gpx"), parsed.points)
        }.getOrNull()
    }

    /** Sustituye el trazado de una ruta guardada (p. ej. ajustado a carreteras) conservando su nombre. */
    fun replaceRoute(fileName: String, name: String, points: List<RoutePoint>) {
        val tmp = File(routesDir, "$fileName.tmp")
        tmp.bufferedWriter().use { GpxWriter.writeRoute(it, name, points) }
        if (!tmp.renameTo(File(routesDir, fileName))) {
            tmp.delete()
            error("No se pudo guardar la ruta")
        }
    }

    fun deleteRoute(fileName: String) {
        File(routesDir, fileName).delete()
    }

    companion object {
        private const val CSV_HEADER = "time,lat,lon,alt,speed,distance,hr,cad,power,lap"

        fun newId(time: Long): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(time))

        fun defaultName(time: Long): String {
            val hour = SimpleDateFormat("H", Locale.US).format(Date(time)).toInt()
            val moment = when (hour) {
                in 5..11 -> "mañana"
                in 12..14 -> "mediodía"
                in 15..20 -> "tarde"
                else -> "noche"
            }
            return "Salida de " + moment + " " + SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(time))
        }

        private fun Any?.csv() = this?.toString() ?: ""

        fun toCsv(p: TrackPoint) = listOf(
            p.time, "%.7f".format(Locale.US, p.lat), "%.7f".format(Locale.US, p.lon),
            p.altitude?.let { "%.1f".format(Locale.US, it) }, p.speed?.let { "%.2f".format(Locale.US, it) },
            "%.1f".format(Locale.US, p.distance), p.heartRate, p.cadence, p.power, p.lap,
        ).joinToString(",") { it.csv() }

        fun fromCsv(line: String): TrackPoint? {
            val c = line.split(',')
            if (c.size < 10) return null
            return runCatching {
                TrackPoint(
                    time = c[0].toLong(), lat = c[1].toDouble(), lon = c[2].toDouble(),
                    altitude = c[3].toDoubleOrNull(), speed = c[4].toDoubleOrNull(),
                    distance = c[5].toDouble(), heartRate = c[6].toIntOrNull(),
                    cadence = c[7].toIntOrNull(), power = c[8].toIntOrNull(), lap = c[9].toInt(),
                )
            }.getOrNull()
        }

        private fun readCsv(f: File): List<TrackPoint> {
            if (!f.exists()) return emptyList()
            return f.useLines { lines -> lines.drop(1).mapNotNull(::fromCsv).toList() }
        }

        private fun JSONObject.putOpt(key: String, v: Int?) = if (v != null) put(key, v) else this
        private fun JSONObject.optIntOrNull(key: String): Int? = if (has(key)) getInt(key) else null

        fun summaryToJson(s: ActivitySummary): JSONObject = JSONObject()
            .put("id", s.id).put("name", s.name)
            .put("startTime", s.startTime).put("endTime", s.endTime)
            .put("distance", s.distance).put("movingMs", s.movingMs).put("elapsedMs", s.elapsedMs)
            .put("ascent", s.ascent).put("descent", s.descent).put("maxSpeed", s.maxSpeed)
            .putOpt("avgHeartRate", s.avgHeartRate).putOpt("maxHeartRate", s.maxHeartRate)
            .putOpt("avgCadence", s.avgCadence).putOpt("maxCadence", s.maxCadence).putOpt("avgPower", s.avgPower)
            .putOpt("maxPower", s.maxPower).putOpt("normalizedPower", s.normalizedPower)
            .put("laps", JSONArray().apply {
                s.laps.forEach { l ->
                    put(
                        JSONObject().put("index", l.index).put("startTime", l.startTime).put("endTime", l.endTime)
                            .put("movingMs", l.movingMs).put("distance", l.distance).put("ascent", l.ascent)
                            .put("maxSpeed", l.maxSpeed).putOpt("avgHeartRate", l.avgHeartRate)
                            .putOpt("avgCadence", l.avgCadence).putOpt("avgPower", l.avgPower)
                    )
                }
            })

        fun summaryFromJson(o: JSONObject): ActivitySummary {
            val laps = o.optJSONArray("laps")?.let { arr ->
                (0 until arr.length()).map { i ->
                    val l = arr.getJSONObject(i)
                    LapStats(
                        index = l.getInt("index"), startTime = l.getLong("startTime"), endTime = l.getLong("endTime"),
                        movingMs = l.getLong("movingMs"), distance = l.getDouble("distance"),
                        ascent = l.optDouble("ascent", 0.0), maxSpeed = l.optDouble("maxSpeed", 0.0),
                        avgHeartRate = l.optIntOrNull("avgHeartRate"), avgCadence = l.optIntOrNull("avgCadence"),
                        avgPower = l.optIntOrNull("avgPower"),
                    )
                }
            }.orEmpty()
            return ActivitySummary(
                id = o.getString("id"), name = o.getString("name"),
                startTime = o.getLong("startTime"), endTime = o.getLong("endTime"),
                distance = o.getDouble("distance"), movingMs = o.getLong("movingMs"), elapsedMs = o.getLong("elapsedMs"),
                ascent = o.getDouble("ascent"), descent = o.getDouble("descent"), maxSpeed = o.getDouble("maxSpeed"),
                avgHeartRate = o.optIntOrNull("avgHeartRate"), maxHeartRate = o.optIntOrNull("maxHeartRate"),
                avgCadence = o.optIntOrNull("avgCadence"), maxCadence = o.optIntOrNull("maxCadence"), avgPower = o.optIntOrNull("avgPower"),
                maxPower = o.optIntOrNull("maxPower"), normalizedPower = o.optIntOrNull("normalizedPower"),
                laps = laps,
            )
        }
    }
}
