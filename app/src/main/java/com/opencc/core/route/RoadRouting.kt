package com.opencc.core.route

import com.opencc.core.Simplify
import com.opencc.core.io.GpxParser
import java.util.Locale
import kotlin.math.floor

/** Utilidades (sin Android) para calcular rutas por carretera con BRouter. */
object RoadRouting {
    /** Separación media (m) a partir de la cual una ruta "salta" de punto en punto en lugar de seguir calles. */
    const val SPARSE_SPACING = 150.0

    /** Máximo de puntos de paso enviados a BRouter: más ralentiza mucho el cálculo. */
    const val MAX_VIA_POINTS = 60

    sealed interface Result {
        data class Ok(val points: List<RoutePoint>) : Result
        data class Error(val message: String) : Result
    }

    /** True si la ruta tiene puntos muy separados (p. ej. un planificador que solo guarda los giros). */
    fun isSparse(route: Route): Boolean =
        route.points.size >= 2 && route.totalDistance / (route.points.size - 1) > SPARSE_SPACING

    /** Reduce los puntos a como mucho [max] conservando la forma, para usarlos como puntos de paso. */
    fun viaPoints(points: List<RoutePoint>, max: Int = MAX_VIA_POINTS): List<RoutePoint> {
        var result = points
        var tolerance = 10.0
        while (result.size > max) {
            result = Simplify.douglasPeucker(points, tolerance)
            tolerance *= 2
        }
        return result
    }

    /** Formato "lon,lat|lon,lat" que espera BRouter. */
    fun lonLats(points: List<RoutePoint>): String =
        points.joinToString("|") { String.format(Locale.US, "%.6f,%.6f", it.lon, it.lat) }

    /** Fichero de datos de BRouter (teselas de 5°×5°) que cubre un punto, p. ej. "W5_N40" para Madrid. */
    fun segmentName(lat: Double, lon: Double): String {
        val lonBase = (floor(lon / 5) * 5).toInt()
        val latBase = (floor(lat / 5) * 5).toInt()
        val lonPart = if (lonBase < 0) "W${-lonBase}" else "E$lonBase"
        val latPart = if (latBase < 0) "S${-latBase}" else "N$latBase"
        return "${lonPart}_$latPart"
    }

    fun segmentsFor(points: List<RoutePoint>): Set<String> = points.mapTo(sortedSetOf()) { segmentName(it.lat, it.lon) }

    /** Interpreta la respuesta del servicio: un GPX si ha ido bien, o un mensaje de error. */
    fun parseResponse(response: String?, points: List<RoutePoint>): Result {
        val text = response?.trim()
        if (text.isNullOrEmpty()) return Result.Error("BRouter no ha devuelto ninguna ruta")
        if (!text.startsWith("<")) return Result.Error(friendlyError(text, points))
        val parsed = runCatching { GpxParser.parse(text.byteInputStream()) }.getOrNull()
            ?: return Result.Error("La respuesta de BRouter no es un GPX válido")
        if (parsed.points.size < 2) return Result.Error("BRouter ha devuelto una ruta vacía")
        return Result.Ok(parsed.points)
    }

    private fun friendlyError(message: String, points: List<RoutePoint>): String {
        val m = message.lowercase(Locale.ROOT)
        return when {
            "datafile" in m || "rd5" in m || "not found" in m && "segment" in m ->
                "Faltan datos de BRouter para esta zona: descarga ${segmentsFor(points).joinToString()} en la app BRouter"
            "operation killed" in m || "timeout" in m -> "BRouter ha tardado demasiado en calcular la ruta"
            "not mapped" in m || "position not" in m ->
                "Algún punto está lejos de cualquier carretera o fuera de los datos de BRouter"
            else -> "BRouter: $message"
        }
    }
}
