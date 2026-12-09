package com.opencc.core.io

import com.opencc.core.route.RoutePoint
import org.w3c.dom.Element
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

data class ParsedGpx(val name: String?, val points: List<RoutePoint>)

class GpxParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Lee tracks (trkpt) o, si no hay, rutas (rtept) de un fichero GPX 1.0/1.1. */
object GpxParser {
    fun parse(input: InputStream): ParsedGpx {
        val doc = try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                isExpandEntityReferences = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            }
            factory.newDocumentBuilder().parse(input)
        } catch (e: Exception) {
            throw GpxParseException("El fichero no es un GPX válido", e)
        }
        val root = doc.documentElement
        if (root.localOrTagName() != "gpx") throw GpxParseException("El fichero no es un GPX")

        var points = collect(root, "trkpt")
        if (points.isEmpty()) points = collect(root, "rtept")
        if (points.isEmpty()) throw GpxParseException("El GPX no contiene puntos de track ni de ruta")

        val name = firstText(root, "trk", "name")
            ?: firstText(root, "rte", "name")
            ?: firstText(root, "metadata", "name")
        return ParsedGpx(name?.trim()?.takeIf { it.isNotEmpty() }, points)
    }

    private fun Element.localOrTagName(): String = (localName ?: tagName).substringAfter(':')

    private fun collect(root: Element, tag: String): List<RoutePoint> {
        val nodes = root.getElementsByTagName(tag)
        val out = ArrayList<RoutePoint>(nodes.length)
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as Element
            val lat = e.getAttribute("lat").toDoubleOrNull() ?: continue
            val lon = e.getAttribute("lon").toDoubleOrNull() ?: continue
            val eles = e.getElementsByTagName("ele")
            val ele = if (eles.length > 0) eles.item(0).textContent.trim().toDoubleOrNull() else null
            out += RoutePoint(lat, lon, ele)
        }
        return out
    }

    private fun firstText(root: Element, parent: String, child: String): String? {
        val parents = root.getElementsByTagName(parent)
        if (parents.length == 0) return null
        val p = parents.item(0) as Element
        val children = p.childNodes
        for (i in 0 until children.length) {
            val c = children.item(i)
            if (c is Element && c.localOrTagName() == child) return c.textContent
        }
        return null
    }
}
