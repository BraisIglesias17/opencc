package com.opencc.core.io

import com.opencc.core.ActivitySummary
import com.opencc.core.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory

class WritersTest {
    private val points = listOf(
        TrackPoint(1_700_000_000_000, 42.1, -8.1, 100.0, 5.0, 0.0, 120, 85, 200, 0),
        TrackPoint(1_700_000_001_000, 42.1001, -8.1, 101.0, 5.0, 11.1, 121, 86, 210, 0),
        TrackPoint(1_700_000_002_000, 42.1002, -8.1, null, null, 22.2, null, null, null, 1),
    )

    private fun parse(xml: String) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())

    @Test
    fun gpxIsValidXmlWithExtensions() {
        val w = StringWriter()
        GpxWriter.write(w, "Salida <Montaña> & café", points.first().time, points)
        val doc = parse(w.toString())
        assertEquals(3, doc.getElementsByTagName("trkpt").length)
        assertEquals(2, doc.getElementsByTagName("gpxtpx:hr").length)
        assertEquals(2, doc.getElementsByTagName("power").length)
        assertTrue(w.toString().contains("2023-11-14T22:13:20Z"))
    }

    @Test
    fun tcxHasOneLapPerIndex() {
        val summary = ActivitySummary.fromPoints("x", "t", points)
        val w = StringWriter()
        TcxWriter.write(w, summary, points)
        val doc = parse(w.toString())
        assertEquals(2, doc.getElementsByTagName("Lap").length)
        assertEquals(3, doc.getElementsByTagName("Trackpoint").length)
        assertEquals(2, doc.getElementsByTagName("ns3:Watts").length)
    }

    @Test
    fun summaryFromPoints() {
        val s = ActivitySummary.fromPoints("x", "t", points)
        assertEquals(22.2, s.distance, 1e-9)
        assertEquals(2000L, s.elapsedMs)
        assertEquals(121, s.maxHeartRate)
        assertEquals(205, s.avgPower)
    }
}
