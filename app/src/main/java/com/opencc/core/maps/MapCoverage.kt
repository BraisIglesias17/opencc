package com.opencc.core.maps

import com.opencc.core.Geo
import com.opencc.core.route.RoutePoint
import org.json.JSONObject

/** Rectángulo geográfico. */
data class GeoBox(val minLat: Double, val minLon: Double, val maxLat: Double, val maxLon: Double) {
    fun contains(lat: Double, lon: Double) = lat in minLat..maxLat && lon in minLon..maxLon
    val area: Double get() = (maxLat - minLat) * (maxLon - minLon)
}

/** Mapa descargable del servidor de Mapsforge. */
data class CatalogMap(val path: String, val size: Long, val box: GeoBox) {
    /** Nombre de fichero local único (la ruta del servidor con '/' → '_'). */
    val fileName: String get() = path.replace('/', '_')
    val displayName: String get() = prettyName(path.substringAfterLast('/'))

    companion object {
        fun prettyName(file: String) = file.removeSuffix(".map").replace('-', ' ')
            .split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }
}

data class CoverageResult(
    /** Mapas a descargar para cubrir la ruta (sin los ya instalados). */
    val missing: List<CatalogMap>,
    /** Puntos de la ruta que no cubre ningún mapa del catálogo. */
    val uncovered: Int,
) {
    val covered: Boolean get() = missing.isEmpty() && uncovered == 0
    val downloadBytes: Long get() = missing.sumOf { it.size }
}

object MapCoverage {
    fun parseCatalog(json: String): Pair<String, List<CatalogMap>> {
        val root = JSONObject(json)
        val arr = root.getJSONArray("maps")
        val maps = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            CatalogMap(
                o.getString("path"), o.getLong("size"),
                GeoBox(o.getDouble("minLat"), o.getDouble("minLon"), o.getDouble("maxLat"), o.getDouble("maxLon")),
            )
        }.filterNot { it.path.startsWith("world/") } // mapa mundial de poco detalle
        return root.getString("base") to maps
    }

    /**
     * Elige, para cada tramo de la ruta no cubierto por un mapa instalado, el mapa más
     * pequeño del catálogo que lo contiene (p. ej. Galicia antes que España).
     */
    fun missingFor(
        route: List<RoutePoint>,
        catalog: List<CatalogMap>,
        installed: List<GeoBox>,
        sampleEveryMeters: Double = 200.0,
    ): CoverageResult {
        val chosen = LinkedHashMap<String, CatalogMap>()
        var uncovered = 0
        for (p in sample(route, sampleEveryMeters)) {
            if (installed.any { it.contains(p.lat, p.lon) }) continue
            if (chosen.values.any { it.box.contains(p.lat, p.lon) }) continue
            val best = catalog.filter { it.box.contains(p.lat, p.lon) }.minByOrNull { it.box.area }
            if (best == null) uncovered++ else chosen[best.path] = best
        }
        return CoverageResult(chosen.values.toList(), uncovered)
    }

    private fun sample(route: List<RoutePoint>, every: Double): List<RoutePoint> {
        if (route.size <= 2) return route
        val out = mutableListOf(route.first())
        var acc = 0.0
        for (i in 1 until route.size) {
            val a = route[i - 1]
            val b = route[i]
            acc += Geo.distance(a.lat, a.lon, b.lat, b.lon)
            if (acc >= every) { out += b; acc = 0.0 }
        }
        out += route.last()
        return out
    }
}
