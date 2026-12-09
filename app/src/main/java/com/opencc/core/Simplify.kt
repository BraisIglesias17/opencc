package com.opencc.core

import com.opencc.core.route.RoutePoint

/**
 * Simplificación Douglas-Peucker (iterativa, sin recursión) para dibujar rutas largas con
 * pocos puntos: menos memoria y menos trabajo de render en el mapa.
 */
object Simplify {
    fun douglasPeucker(points: List<RoutePoint>, toleranceMeters: Double): List<RoutePoint> {
        if (points.size < 3) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.size - 1] = true
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to points.size - 1)
        while (stack.isNotEmpty()) {
            val (start, end) = stack.removeLast()
            var maxDist = 0.0
            var index = -1
            val a = points[start]
            val b = points[end]
            for (i in start + 1 until end) {
                val p = points[i]
                val d = Geo.projectOnSegment(p.lat, p.lon, a.lat, a.lon, b.lat, b.lon).distance
                if (d > maxDist) { maxDist = d; index = i }
            }
            if (index >= 0 && maxDist > toleranceMeters) {
                keep[index] = true
                stack.addLast(start to index)
                stack.addLast(index to end)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }
}
