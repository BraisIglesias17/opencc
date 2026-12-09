package com.opencc.core.maps

import com.opencc.core.route.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapCoverageTest {
    private val spain = CatalogMap("europe/spain.map", 1_200_000_000, GeoBox(27.0, -18.5, 44.0, 4.6))
    private val galicia = CatalogMap("europe/spain/galicia.map", 87_000_000, GeoBox(41.7, -9.9, 44.2, -6.6))
    private val asturias = CatalogMap("europe/spain/asturias.map", 40_000_000, GeoBox(42.8, -7.2, 43.7, -4.5))
    private val catalog = listOf(spain, galicia, asturias)

    private fun line(lat1: Double, lon1: Double, lat2: Double, lon2: Double, n: Int = 200) =
        (0..n).map { RoutePoint(lat1 + (lat2 - lat1) * it / n, lon1 + (lon2 - lon1) * it / n) }

    @Test
    fun picksSmallestRegion() {
        val r = MapCoverage.missingFor(line(42.88, -8.54, 42.95, -8.40), catalog, emptyList())
        assertEquals(listOf(galicia), r.missing)
        assertEquals(87_000_000L, r.downloadBytes)
    }

    @Test
    fun routeAcrossRegionsNeedsBoth() {
        // Santiago -> Oviedo
        val r = MapCoverage.missingFor(line(42.88, -8.54, 43.36, -5.85), catalog, emptyList())
        assertEquals(setOf(galicia, asturias), r.missing.toSet())
    }

    @Test
    fun installedMapCoversRoute() {
        val r = MapCoverage.missingFor(line(42.88, -8.54, 42.95, -8.40), catalog, listOf(galicia.box))
        assertTrue(r.covered)
    }

    @Test
    fun pointsOutsideCatalogAreReported() {
        val r = MapCoverage.missingFor(line(10.0, 10.0, 10.1, 10.1), catalog, emptyList())
        assertTrue(r.missing.isEmpty())
        assertTrue(r.uncovered > 0)
    }

    @Test
    fun displayName() {
        assertEquals("Castilla Y Leon", CatalogMap("europe/spain/castilla-y-leon.map", 1, galicia.box).displayName)
        assertEquals("europe_spain_galicia.map", galicia.fileName)
    }
}
