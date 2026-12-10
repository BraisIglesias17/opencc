package com.opencc.core.route

import com.opencc.core.io.GpxParseException
import com.opencc.core.io.GpxParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTest {
    private val gpx = """
        <?xml version="1.0"?>
        <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
          <trk><name>Subida al Monte</name><trkseg>
            <trkpt lat="42.0000" lon="-8.0"><ele>100</ele></trkpt>
            <trkpt lat="42.0010" lon="-8.0"><ele>110</ele></trkpt>
            <trkpt lat="42.0020" lon="-8.0"><ele>120</ele></trkpt>
            <trkpt lat="42.0030" lon="-8.0"><ele>115</ele></trkpt>
          </trkseg></trk>
        </gpx>
    """.trimIndent()

    private fun route(): Route {
        val parsed = GpxParser.parse(gpx.byteInputStream())
        return Route(parsed.name ?: "x", parsed.points)
    }

    @Test
    fun parsesTrack() {
        val parsed = GpxParser.parse(gpx.byteInputStream())
        assertEquals("Subida al Monte", parsed.name)
        assertEquals(4, parsed.points.size)
        assertEquals(110.0, parsed.points[1].ele!!, 1e-9)
    }

    @Test
    fun parsesRoutePointsWhenNoTrack() {
        val rte = """<gpx><rte><name>R</name><rtept lat="1" lon="2"/><rtept lat="1.1" lon="2"/></rte></gpx>"""
        val parsed = GpxParser.parse(rte.byteInputStream())
        assertEquals("R", parsed.name)
        assertEquals(2, parsed.points.size)
    }

    @Test(expected = GpxParseException::class)
    fun rejectsGarbage() {
        GpxParser.parse("no soy xml".byteInputStream())
    }

    @Test
    fun routeTotals() {
        val r = route()
        assertEquals(333.6, r.totalDistance, 1.0)
        assertEquals(20.0, r.totalAscent, 1e-9)
        assertEquals(5.0, r.totalDescent, 1e-9)
        assertEquals(105.0, r.elevationAt(55.6)!!, 0.2)
    }

    @Test
    fun progressAlongRoute() {
        val t = RouteTracker(route())
        // A mitad del segundo tramo, desplazado ~8 m al este
        val p = t.update(42.0015, -7.9999)
        assertEquals(166.8, p.distanceAlong, 1.0)
        assertEquals(166.8, p.remainingDistance, 1.0)
        assertEquals(8.3, p.distanceFromRoute, 0.5)
        assertEquals(5.0, p.remainingAscent, 0.5)
        assertFalse(p.offRoute)
    }

    @Test
    fun detectsOffRoute() {
        val t = RouteTracker(route(), offRouteThreshold = 50.0)
        val p = t.update(42.0015, -7.998) // ~165 m al este
        assertTrue(p.offRoute)
    }

    @Test
    fun outAndBackPrefersForwardSegment() {
        val pts = listOf(
            RoutePoint(42.0, -8.0), RoutePoint(42.001, -8.0), RoutePoint(42.002, -8.0),
            RoutePoint(42.001, -8.0), RoutePoint(42.0, -8.0),
        )
        val t = RouteTracker(Route("ida y vuelta", pts))
        t.update(42.0, -8.0)
        t.update(42.001, -8.0)
        t.update(42.002, -8.0)
        val back = t.update(42.0015, -8.0)
        assertTrue("debería estar en la vuelta: ${back.distanceAlong}", back.distanceAlong > 222.0)
    }

    /** Circuito cuadrado de ~4.4 km que empieza y acaba en el mismo punto. */
    private fun loop(): Route {
        val corners = listOf(0.0 to 0.0, 0.01 to 0.0, 0.01 to 0.01, 0.0 to 0.01, 0.0 to 0.0)
        val pts = corners.zipWithNext().flatMap { (a, b) ->
            (0 until 50).map { k -> RoutePoint(42.0 + a.first + (b.first - a.first) * k / 50, -8.0 + a.second + (b.second - a.second) * k / 50) }
        } + RoutePoint(42.0, -8.0)
        return Route("circuito", pts)
    }

    @Test
    fun loopRouteStartsAtTheBeginningNotAtTheEnd() {
        val r = loop()
        val t = RouteTracker(r)
        // Parado en la salida con ruido GPS, a veces más cerca del tramo final que del inicial.
        for ((dLat, dLon) in listOf(-0.00005 to 0.00003, 0.00001 to -0.00008, -0.0001 to 0.0, 0.00002 to 0.00002)) {
            val p = t.update(42.0 + dLat, -8.0 + dLon)
            assertTrue("restante=${p.remainingDistance}", p.remainingDistance > r.totalDistance - 30)
        }
    }

    @Test
    fun loopRouteFinishesAtTheEnd() {
        val r = loop()
        val t = RouteTracker(r)
        var last: RouteProgress? = null
        for (p in r.points.filterIndexed { i, _ -> i % 2 == 0 } + r.points.last()) last = t.update(p.lat, p.lon)
        assertEquals(0.0, last!!.remainingDistance, 30.0)
        assertFalse(last.offRoute)
    }

    @Test
    fun nearbyLaterSegmentDoesNotCountBeforeJoiningTheRoute() {
        val r = loop()
        val t = RouteTracker(r, offRouteThreshold = 50.0)
        // A 200 m del último lado del circuito, lejos de la salida: aún no se ha recorrido nada.
        val before = t.update(42.005, -8.0 - 0.0024)
        assertTrue(before.offRoute)
        assertEquals(r.totalDistance, before.remainingDistance, 0.1)
        assertEquals(0.0, before.distanceAlong, 0.1)
        // Al entrar en la ruta por la salida se empieza a contar desde ahí.
        val atStart = t.update(42.0, -8.0)
        assertFalse(atStart.offRoute)
        assertTrue("restante=${atStart.remainingDistance}", atStart.remainingDistance > r.totalDistance - 30)
    }

    @Test
    fun joiningMidRouteStartsCountingFromThere() {
        val r = loop()
        val t = RouteTracker(r)
        val p = t.update(42.01, -8.0 + 0.005) // a mitad del segundo lado
        assertFalse(p.offRoute)
        // Primer lado (norte, ~1112 m) más medio lado este-oeste (~413 m a 42° de latitud).
        assertEquals(1525.0, p.distanceAlong, 40.0)
    }
}
