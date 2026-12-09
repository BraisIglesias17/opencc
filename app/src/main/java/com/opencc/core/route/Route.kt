package com.opencc.core.route

import com.opencc.core.ElevationAccumulator
import com.opencc.core.Geo

data class RoutePoint(val lat: Double, val lon: Double, val ele: Double? = null)

/** Ruta cargada desde GPX con distancia y desnivel acumulados precalculados. */
class Route(val name: String, val points: List<RoutePoint>) {
    /** Distancia acumulada (m) hasta cada punto. */
    val cumulativeDistance: DoubleArray
    /** Desnivel positivo acumulado (m) hasta cada punto. */
    val cumulativeAscent: DoubleArray
    val totalDistance: Double
    val totalAscent: Double
    val totalDescent: Double
    val hasElevation: Boolean = points.count { it.ele != null } >= points.size / 2 && points.isNotEmpty()

    init {
        require(points.size >= 2) { "Una ruta necesita al menos dos puntos" }
        cumulativeDistance = DoubleArray(points.size)
        cumulativeAscent = DoubleArray(points.size)
        val acc = ElevationAccumulator(2.0)
        for (i in points.indices) {
            if (i > 0) {
                val a = points[i - 1]
                val b = points[i]
                cumulativeDistance[i] = cumulativeDistance[i - 1] + Geo.distance(a.lat, a.lon, b.lat, b.lon)
            }
            points[i].ele?.let(acc::add)
            cumulativeAscent[i] = acc.ascent
        }
        totalDistance = cumulativeDistance.last()
        totalAscent = acc.ascent
        totalDescent = acc.descent
    }

    /** Altitud interpolada a una distancia dada a lo largo de la ruta. */
    fun elevationAt(distance: Double): Double? = interpolate(distance) { points[it].ele }

    fun ascentAt(distance: Double): Double = interpolate(distance) { cumulativeAscent[it] } ?: 0.0

    private fun interpolate(distance: Double, value: (Int) -> Double?): Double? {
        val d = distance.coerceIn(0.0, totalDistance)
        var i = cumulativeDistance.binarySearch(d)
        if (i >= 0) return value(i)
        i = -i - 1 // primer índice con distancia > d
        val a = value(i - 1) ?: return value(i)
        val b = value(i) ?: return a
        val seg = cumulativeDistance[i] - cumulativeDistance[i - 1]
        val t = if (seg > 0) (d - cumulativeDistance[i - 1]) / seg else 0.0
        return a + (b - a) * t
    }
}

data class RouteProgress(
    /** Distancia recorrida a lo largo de la ruta (m). */
    val distanceAlong: Double,
    /** Distancia desde la posición a la ruta (m). */
    val distanceFromRoute: Double,
    val remainingDistance: Double,
    val remainingAscent: Double,
    val offRoute: Boolean,
    val segmentIndex: Int,
)

/**
 * Sigue la posición sobre la ruta. Busca primero cerca del último segmento conocido
 * (para manejar rutas que se cruzan o van y vuelven por el mismo camino) y solo hace
 * una búsqueda global si se ha perdido.
 */
class RouteTracker(
    val route: Route,
    var offRouteThreshold: Double = 50.0,
    /** Cada cuántas llamadas se repite la búsqueda global estando fuera de ruta (ahorra CPU). */
    private val globalSearchEvery: Int = 10,
) {
    private var lastIndex = -1
    private var lastAlong = 0.0
    private var callsSinceGlobal = Int.MAX_VALUE / 2
    private var lastProgress: RouteProgress? = null

    /** Ruta simplificada para dibujar en el mapa (tolerancia 5 m). */
    val displayPoints: List<RoutePoint> by lazy { com.opencc.core.Simplify.douglasPeucker(route.points, 5.0) }

    fun update(lat: Double, lon: Double): RouteProgress {
        val pts = route.points
        var best = -1
        var bestDist = Double.MAX_VALUE
        var bestT = 0.0

        /**
         * Con [penalizeBackwards] se penaliza retroceder a lo largo de la ruta: en tramos
         * que se solapan (ida y vuelta) gana el segmento que continúa hacia delante.
         */
        fun scan(from: Int, to: Int, penalizeBackwards: Boolean) {
            var bestScore = Double.MAX_VALUE
            for (i in from until to) {
                val a = pts[i]
                val b = pts[i + 1]
                val p = Geo.projectOnSegment(lat, lon, a.lat, a.lon, b.lat, b.lon)
                var score = p.distance
                if (penalizeBackwards) {
                    val along = route.cumulativeDistance[i] +
                        p.fraction * (route.cumulativeDistance[i + 1] - route.cumulativeDistance[i])
                    score += (lastAlong - along - 10.0).coerceAtLeast(0.0)
                }
                if (score < bestScore) {
                    bestScore = score
                    bestDist = p.distance
                    best = i
                    bestT = p.fraction
                }
            }
        }

        if (lastIndex >= 0) {
            scan((lastIndex - 5).coerceAtLeast(0), (lastIndex + 300).coerceAtMost(pts.size - 1), true)
        }
        callsSinceGlobal++
        if ((best < 0 || bestDist > offRouteThreshold) && (lastIndex < 0 || callsSinceGlobal >= globalSearchEvery)) {
            callsSinceGlobal = 0
            val localBest = best
            val localDist = bestDist
            val localT = bestT
            bestDist = Double.MAX_VALUE
            scan(0, pts.size - 1, false)
            // Conserva el candidato local si el global no mejora claramente.
            if (localBest >= 0 && localDist <= bestDist + 1.0) {
                best = localBest; bestDist = localDist; bestT = localT
            }
        }
        if (best < 0) return lastProgress!!
        lastIndex = best
        val segLen = route.cumulativeDistance[best + 1] - route.cumulativeDistance[best]
        val along = route.cumulativeDistance[best] + bestT * segLen
        lastAlong = along
        return RouteProgress(
            distanceAlong = along,
            distanceFromRoute = bestDist,
            remainingDistance = route.totalDistance - along,
            remainingAscent = route.totalAscent - route.ascentAt(along),
            offRoute = bestDist > offRouteThreshold,
            segmentIndex = best,
        ).also { lastProgress = it }
    }

    fun reset() {
        lastIndex = -1
        lastAlong = 0.0
        callsSinceGlobal = Int.MAX_VALUE / 2
        lastProgress = null
    }
}
