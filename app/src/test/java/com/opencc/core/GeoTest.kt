package com.opencc.core

import org.junit.Assert.assertEquals
import org.junit.Test

class GeoTest {
    @Test
    fun distanceOneDegreeLatitude() {
        assertEquals(111_195.0, Geo.distance(42.0, -8.0, 43.0, -8.0), 5.0)
    }

    @Test
    fun distanceZero() {
        assertEquals(0.0, Geo.distance(42.88, -8.54, 42.88, -8.54), 1e-9)
    }

    @Test
    fun projectionOnMiddleOfSegment() {
        // Segmento E-O sobre el ecuador; punto ~111 m al norte del centro.
        val p = Geo.projectOnSegment(0.001, 0.0005, 0.0, 0.0, 0.0, 0.001)
        assertEquals(0.5, p.fraction, 1e-6)
        assertEquals(111.2, p.distance, 0.5)
    }

    @Test
    fun projectionClampsToEndpoints() {
        val p = Geo.projectOnSegment(0.0, -0.001, 0.0, 0.0, 0.0, 0.001)
        assertEquals(0.0, p.fraction, 1e-9)
        assertEquals(111.2, p.distance, 0.5)
    }
}
