package com.opencc.core.io

import com.opencc.core.TrackPoint
import com.opencc.core.route.RoutePoint
import java.io.Writer

/**
 * Exporta a GPX 1.1 con extensiones Garmin TrackPointExtension (pulso, cadencia)
 * y potencia (&lt;power&gt;, formato que leen Strava y otras plataformas).
 */
object GpxWriter {
    fun write(out: Writer, name: String, startTime: Long, points: List<TrackPoint>) {
        out.write("""<?xml version="1.0" encoding="UTF-8"?>""")
        out.write("\n")
        out.write(
            """<gpx version="1.1" creator="OpenCC" xmlns="http://www.topografix.com/GPX/1/1" """ +
                """xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1" """ +
                """xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" """ +
                """xsi:schemaLocation="http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd">""" + "\n"
        )
        out.write("  <metadata><name>${escapeXml(name)}</name><time>${isoTime(startTime)}</time></metadata>\n")
        out.write("  <trk>\n    <name>${escapeXml(name)}</name>\n    <type>cycling</type>\n    <trkseg>\n")
        for (p in points) {
            out.write("""      <trkpt lat="${fmt(p.lat, 7)}" lon="${fmt(p.lon, 7)}">""")
            p.altitude?.let { out.write("<ele>${fmt(it, 1)}</ele>") }
            out.write("<time>${isoTime(p.time)}</time>")
            if (p.heartRate != null || p.cadence != null || p.power != null) {
                out.write("<extensions>")
                p.power?.let { out.write("<power>$it</power>") }
                if (p.heartRate != null || p.cadence != null) {
                    out.write("<gpxtpx:TrackPointExtension>")
                    p.heartRate?.let { out.write("<gpxtpx:hr>$it</gpxtpx:hr>") }
                    p.cadence?.let { out.write("<gpxtpx:cad>$it</gpxtpx:cad>") }
                    out.write("</gpxtpx:TrackPointExtension>")
                }
                out.write("</extensions>")
            }
            out.write("</trkpt>\n")
        }
        out.write("    </trkseg>\n  </trk>\n</gpx>\n")
        out.flush()
    }

    /** Ruta (sin tiempos) como track GPX, p. ej. tras ajustarla a carreteras. */
    fun writeRoute(out: Writer, name: String, points: List<RoutePoint>) {
        out.write("""<?xml version="1.0" encoding="UTF-8"?>""" + "\n")
        out.write("""<gpx version="1.1" creator="OpenCC" xmlns="http://www.topografix.com/GPX/1/1">""" + "\n")
        out.write("  <metadata><name>${escapeXml(name)}</name></metadata>\n")
        out.write("  <trk>\n    <name>${escapeXml(name)}</name>\n    <trkseg>\n")
        for (p in points) {
            out.write("""      <trkpt lat="${fmt(p.lat, 7)}" lon="${fmt(p.lon, 7)}">""")
            p.ele?.let { out.write("<ele>${fmt(it, 1)}</ele>") }
            out.write("</trkpt>\n")
        }
        out.write("    </trkseg>\n  </trk>\n</gpx>\n")
    }
}
