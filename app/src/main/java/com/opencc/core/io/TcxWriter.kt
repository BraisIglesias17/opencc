package com.opencc.core.io

import com.opencc.core.ActivitySummary
import com.opencc.core.TrackPoint
import java.io.Writer

/** Exporta a Garmin TCX con vueltas, pulso, cadencia, velocidad y potencia. */
object TcxWriter {
    fun write(out: Writer, summary: ActivitySummary, points: List<TrackPoint>) {
        out.write("""<?xml version="1.0" encoding="UTF-8"?>""" + "\n")
        out.write(
            """<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2" """ +
                """xmlns:ns3="http://www.garmin.com/xmlschemas/ActivityExtension/v2">""" + "\n"
        )
        out.write("  <Activities>\n    <Activity Sport=\"Biking\">\n")
        out.write("      <Id>${isoTime(summary.startTime)}</Id>\n")
        val byLap = points.groupBy { it.lap }.toSortedMap()
        if (byLap.isEmpty()) {
            writeLap(out, summary.startTime, summary.movingMs, summary.distance, summary.maxSpeed, emptyList())
        }
        for ((index, lapPoints) in byLap) {
            val stats = summary.laps.firstOrNull { it.index == index }
            val start = stats?.startTime ?: lapPoints.first().time
            val movingMs = stats?.movingMs ?: (lapPoints.last().time - lapPoints.first().time)
            val distance = stats?.distance ?: (lapPoints.last().distance - lapPoints.first().distance)
            val maxSpeed = stats?.maxSpeed ?: (lapPoints.maxOfOrNull { it.speed ?: 0.0 } ?: 0.0)
            writeLap(out, start, movingMs, distance, maxSpeed, lapPoints)
        }
        out.write("      <Creator xsi:type=\"Device_t\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"><Name>OpenCC</Name></Creator>\n")
        out.write("    </Activity>\n  </Activities>\n</TrainingCenterDatabase>\n")
        out.flush()
    }

    private fun writeLap(out: Writer, start: Long, movingMs: Long, distance: Double, maxSpeed: Double, pts: List<TrackPoint>) {
        out.write("      <Lap StartTime=\"${isoTime(start)}\">\n")
        out.write("        <TotalTimeSeconds>${fmt(movingMs / 1000.0, 1)}</TotalTimeSeconds>\n")
        out.write("        <DistanceMeters>${fmt(distance, 1)}</DistanceMeters>\n")
        out.write("        <MaximumSpeed>${fmt(maxSpeed, 2)}</MaximumSpeed>\n")
        out.write("        <Calories>0</Calories>\n")
        out.write("        <Intensity>Active</Intensity>\n")
        out.write("        <TriggerMethod>Manual</TriggerMethod>\n")
        out.write("        <Track>\n")
        for (p in pts) {
            out.write("          <Trackpoint><Time>${isoTime(p.time)}</Time>")
            out.write("<Position><LatitudeDegrees>${fmt(p.lat, 7)}</LatitudeDegrees><LongitudeDegrees>${fmt(p.lon, 7)}</LongitudeDegrees></Position>")
            p.altitude?.let { out.write("<AltitudeMeters>${fmt(it, 1)}</AltitudeMeters>") }
            out.write("<DistanceMeters>${fmt(p.distance, 1)}</DistanceMeters>")
            p.heartRate?.let { out.write("<HeartRateBpm><Value>$it</Value></HeartRateBpm>") }
            p.cadence?.let { out.write("<Cadence>$it</Cadence>") }
            if (p.speed != null || p.power != null) {
                out.write("<Extensions><ns3:TPX>")
                p.speed?.let { out.write("<ns3:Speed>${fmt(it, 2)}</ns3:Speed>") }
                p.power?.let { out.write("<ns3:Watts>$it</ns3:Watts>") }
                out.write("</ns3:TPX></Extensions>")
            }
            out.write("</Trackpoint>\n")
        }
        out.write("        </Track>\n      </Lap>\n")
    }
}
