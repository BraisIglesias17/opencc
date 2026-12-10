package com.opencc.core.route

import com.opencc.core.ElevationAccumulator
import com.opencc.core.Geo
import kotlin.math.abs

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
    /** Si el ciclista ya ha estado sobre la ruta desde el último [reset]. */
    private var joined = false

    /** Ruta simplificada para dibujar en el mapa (tolerancia 5 m). */
    val displayPoints: List<RoutePoint> by lazy { com.opencc.core.Simplify.douglasPeucker(route.points, 5.0) }

    fun update(lat: Double, lon: Double): RouteProgress {
        val pts = route.points
        var best = -1
        var bestDist = Double.MAX_VALUE
        var bestT = 0.0

        fun alongAt(i: Int, t: Double) =
            route.cumulativeDistance[i] + t * (route.cumulativeDistance[i + 1] - route.cumulativeDistance[i])

        /**
         * Búsqueda local alrededor de la última posición. Se penaliza retroceder (en tramos que
         * se solapan, como una ida y vuelta, gana el que continúa) y también saltar hacia delante
         * más de lo que da tiempo a recorrer (en una ruta circular el final pasa por el inicio).
         */
        fun scanLocal(from: Int, to: Int) {
            var bestScore = Double.MAX_VALUE
            for (i in from until to) {
                val a = pts[i]
                val b = pts[i + 1]
                val p = Geo.projectOnSegment(lat, lon, a.lat, a.lon, b.lat, b.lon)
                val along = alongAt(i, p.fraction)
                val score = p.distance +
                    (lastAlong - along - BACKWARD_SLACK).coerceAtLeast(0.0) +
                    (along - lastAlong - FORWARD_SLACK).coerceAtLeast(0.0)
                if (score < bestScore) {
                    bestScore = score
                    bestDist = p.distance
                    best = i
                    bestT = p.fraction
                }
            }
        }

        /**
         * Búsqueda en toda la ruta. Entre los tramos casi igual de cercanos (por donde la ruta
         * pasa varias veces: inicio y final de un circuito, ida y vuelta) se elige el más próximo
         * a la última posición conocida; al empezar, el más cercano al inicio.
         */
        fun scanGlobal() {
            val dist = DoubleArray(pts.size - 1)
            val frac = DoubleArray(pts.size - 1)
            var min = Double.MAX_VALUE
            for (i in 0 until pts.size - 1) {
                val a = pts[i]
                val b = pts[i + 1]
                val p = Geo.projectOnSegment(lat, lon, a.lat, a.lon, b.lat, b.lon)
                dist[i] = p.distance
                frac[i] = p.fraction
                if (p.distance < min) min = p.distance
            }
            var bestGap = Double.MAX_VALUE
            for (i in dist.indices) {
                if (dist[i] > min + TIE_TOLERANCE) continue
                val gap = abs(alongAt(i, frac[i]) - lastAlong)
                if (gap < bestGap) {
                    bestGap = gap
                    bestDist = dist[i]
                    best = i
                    bestT = frac[i]
                }
            }
        }

        if (lastIndex >= 0) {
            scanLocal((lastIndex - 5).coerceAtLeast(0), (lastIndex + 300).coerceAtMost(pts.size - 1))
        }
        callsSinceGlobal++
        if ((best < 0 || bestDist > offRouteThreshold) && (lastIndex < 0 || callsSinceGlobal >= globalSearchEvery)) {
            callsSinceGlobal = 0
            val localBest = best
            val localDist = bestDist
            val localT = bestT
            bestDist = Double.MAX_VALUE
            scanGlobal()
            // Conserva el candidato local si el global no mejora claramente.
            if (localBest >= 0 && localDist <= bestDist + 1.0) {
                best = localBest; bestDist = localDist; bestT = localT
            }
        }
        if (best < 0) return lastProgress!!
        if (!joined && bestDist > offRouteThreshold) {
            // Aún no se ha entrado en la ruta: pasar cerca de un tramo intermedio (el final de un
            // circuito, por ejemplo) no cuenta como haberlo recorrido; queda la ruta entera.
            return RouteProgress(
                distanceAlong = 0.0,
                distanceFromRoute = bestDist,
                remainingDistance = route.totalDistance,
                remainingAscent = route.totalAscent,
                offRoute = true,
                segmentIndex = 0,
            ).also { lastProgress = it }
        }
        joined = true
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

    private companion object {
        /** Retroceso tolerado sin penalizar (ruido GPS). */
        const val BACKWARD_SLACK = 10.0
        /** Avance máximo plausible entre dos posiciones (1 s a 1 Hz, con margen para huecos). */
        const val FORWARD_SLACK = 300.0
        /** Margen para considerar dos tramos "igual de cercanos" (precisión GPS). */
        const val TIE_TOLERANCE = 30.0
    }

    fun reset() {
        lastIndex = -1
        lastAlong = 0.0
        callsSinceGlobal = Int.MAX_VALUE / 2
        lastProgress = null
        joined = false
    }
}
