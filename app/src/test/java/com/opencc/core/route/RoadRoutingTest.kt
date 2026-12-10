package com.opencc.core.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadRoutingTest {
    private fun line(n: Int, step: Double) = (0 until n).map { RoutePoint(40.0 + it * step, -3.7) }

    @Test
    fun sparseRoutesAreDetected() {
        assertTrue(RoadRouting.isSparse(Route("giros", line(9, 0.01)))) // ~1.1 km entre puntos
        assertFalse(RoadRouting.isSparse(Route("track", line(500, 0.0001)))) // ~11 m entre puntos
    }

    @Test
    fun viaPointsAreCappedKeepingEnds() {
        val zigzag = (0 until 1000).map { RoutePoint(40.0 + it * 0.0005, -3.7 + if (it % 2 == 0) 0.0 else 0.001) }
        val via = RoadRouting.viaPoints(zigzag, max = 60)
        assertTrue(via.size in 2..60)
        assertEquals(zigzag.first(), via.first())
        assertEquals(zigzag.last(), via.last())
        val few = line(5, 0.01)
        assertEquals(few, RoadRouting.viaPoints(few))
    }

    @Test
    fun lonLatsUseDotDecimalsAndLonFirst() {
        assertEquals("-3.760200,40.393500|-7.864000,42.336000",
            RoadRouting.lonLats(listOf(RoutePoint(40.3935, -3.7602), RoutePoint(42.336, -7.864))))
    }

    @Test
    fun segmentNames() {
        assertEquals("W5_N40", RoadRouting.segmentName(40.39, -3.76)) // Madrid
        assertEquals("W10_N40", RoadRouting.segmentName(42.34, -7.86)) // Ourense
        assertEquals("E10_N45", RoadRouting.segmentName(47.0, 11.0))
        assertEquals("W75_S35", RoadRouting.segmentName(-33.4, -70.6))
    }

    @Test
    fun parsesGpxResponse() {
        val gpx = """<?xml version="1.0"?><gpx version="1.1" creator="BRouter"><trk><name>brouter</name><trkseg>
            <trkpt lon="-3.760200" lat="40.393500"><ele>671.0</ele></trkpt>
            <trkpt lon="-3.759000" lat="40.394000"><ele>673.5</ele></trkpt>
            <trkpt lon="-3.758000" lat="40.395000"><ele>675.0</ele></trkpt>
            </trkseg></trk></gpx>"""
        val r = RoadRouting.parseResponse(gpx, emptyList())
        assertTrue(r is RoadRouting.Result.Ok)
        r as RoadRouting.Result.Ok
        assertEquals(3, r.points.size)
        assertEquals(673.5, r.points[1].ele!!, 1e-9)
    }

    @Test
    fun errorsAreExplained() {
        val pts = listOf(RoutePoint(40.39, -3.76), RoutePoint(42.34, -7.86))
        val missing = RoadRouting.parseResponse("datafile W5_N40.rd5 not found", pts)
        assertTrue(missing is RoadRouting.Result.Error)
        val msg = (missing as RoadRouting.Result.Error).message
        assertTrue(msg, "W10_N40" in msg && "W5_N40" in msg)
        assertTrue(RoadRouting.parseResponse(null, pts) is RoadRouting.Result.Error)
        assertTrue(RoadRouting.parseResponse("<gpx><trk></trk></gpx>", pts) is RoadRouting.Result.Error)
    }
}
