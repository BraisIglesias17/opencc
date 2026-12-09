package com.opencc.core

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Proyección de un punto sobre un segmento: distancia en metros y fracción [0,1] a lo largo del segmento. */
data class SegmentProjection(val distance: Double, val fraction: Double)

object Geo {
    const val EARTH_RADIUS_M = 6_371_008.8

    /** Distancia de círculo máximo (haversine) en metros. */
    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(a)))
    }

    /**
     * Distancia de P al segmento AB usando una proyección equirectangular local centrada en P.
     * Es precisa para segmentos cortos (los de un track o ruta GPX).
     */
    fun projectOnSegment(
        pLat: Double, pLon: Double,
        aLat: Double, aLon: Double,
        bLat: Double, bLon: Double,
    ): SegmentProjection {
        val ky = EARTH_RADIUS_M * PI / 180.0
        val kx = cos(Math.toRadians(pLat)) * ky
        val ax = (aLon - pLon) * kx
        val ay = (aLat - pLat) * ky
        val dx = (bLon - aLon) * kx
        val dy = (bLat - aLat) * ky
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
        val cx = ax + t * dx
        val cy = ay + t * dy
        return SegmentProjection(sqrt(cx * cx + cy * cy), t)
    }
}
