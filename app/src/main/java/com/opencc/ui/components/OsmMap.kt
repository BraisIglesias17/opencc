package com.opencc.ui.components

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opencc.OpenCCApp
import com.opencc.data.LatLon
import org.mapsforge.map.android.rendertheme.AssetsRenderTheme
import org.osmdroid.mapsforge.MapsForgeTileProvider
import org.osmdroid.mapsforge.MapsForgeTileSource
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import com.opencc.ui.theme.ApproachColor
import com.opencc.ui.theme.RouteColor
import com.opencc.ui.theme.TrackColor
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.ScaleBarOverlay
import org.osmdroid.views.overlay.Overlay

/**
 * Mapa OpenStreetMap con la ruta (azul), el track grabado (rosa) y la posición actual.
 * Con [follow] el mapa se centra en la posición; si no, se ajusta a la ruta/track.
 */
@Composable
fun OsmMap(
    modifier: Modifier = Modifier,
    route: List<LatLon>? = null,
    track: List<LatLon> = emptyList(),
    position: LatLon? = null,
    follow: Boolean = true,
    zoom: Double = 16.0,
    approach: List<LatLon>? = null,
    /** Hacia dónde va la bici (grados desde el norte); null dibuja solo un punto. */
    heading: Double? = null,
) {
    val context = LocalContext.current
    val app = OpenCCApp.instance
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val offlineMaps by app.offlineMaps.maps.collectAsStateWithLifecycle()
    val useOffline = settings.offlineMaps && offlineMaps.isNotEmpty()
    val map = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
            controller.setZoom(zoom)
            isTilesScaledToDpi = true
            maxZoomLevel = 18.0
            overlays.add(ScaleBarOverlay(this).apply { setScaleBarOffset(16, 16) })
        }
    }
    val holder = remember { OverlayHolder() }

    // Fuente de teselas: mapas Mapsforge locales u OpenStreetMap online.
    LaunchedEffect(useOffline, offlineMaps) {
        val old = holder.offlineSource
        if (useOffline) {
            val files = offlineMaps.map { it.file }
            // El nombre identifica la caché en disco de teselas ya renderizadas: cambia con el
            // tema y con los mapas instalados para no mostrar teselas obsoletas.
            val cacheName = "opencc-$THEME_VERSION-" + files.joinToString { it.name + it.length() }.hashCode().toUInt()
            val source = MapsForgeTileSource.createFromFiles(
                files.toTypedArray(),
                AssetsRenderTheme(context.assets, "mapthemes/", "opencc-light.xml"),
                cacheName,
            )
            map.setTileProvider(MapsForgeTileProvider(SimpleRegisterReceiver(context), source, null))
            holder.offlineSource = source
        } else {
            map.setTileProvider(MapTileProviderBasic(context, TileSourceFactory.MAPNIK))
            holder.offlineSource = null
        }
        old?.dispose()
        map.invalidate()
    }

    DisposableEffect(Unit) {
        map.onResume()
        onDispose {
            map.onPause()
            map.onDetach()
            holder.offlineSource?.dispose()
        }
    }

    // clipToBounds: sin él, el MapView pinta fuera de su hueco y tapa la barra superior.
    AndroidView(factory = { map }, modifier = modifier.clipToBounds()) { m ->
        holder.update(m, route, track, position, follow, approach, heading)
    }
}

/** Subir al cambiar el tema de render para invalidar la caché de teselas. */
private const val THEME_VERSION = 2

private class OverlayHolder {
    var offlineSource: MapsForgeTileSource? = null
    private var routeLine: Polyline? = null
    private var routeRef: List<LatLon>? = null
    private var approachLine: Polyline? = null
    private var approachRef: List<LatLon>? = null
    private var trackLine: Polyline? = null
    private var trackSize = -1
    private val marker = PositionOverlay()
    private var fitted = false

    fun update(map: MapView, route: List<LatLon>?, track: List<LatLon>, position: LatLon?, follow: Boolean, approach: List<LatLon>?, heading: Double?) {
        if (approach !== approachRef) {
            approachLine?.let { map.overlays.remove(it) }
            // Tramo hasta el inicio: discontinuo y de otro color para no confundirlo con la ruta.
            approachLine = approach?.let { pts ->
                Polyline(map).apply {
                    setPoints(pts.map { GeoPoint(it.lat, it.lon) })
                    outlinePaint.color = ApproachColor.toArgb()
                    outlinePaint.strokeWidth = 10f
                    outlinePaint.strokeCap = Paint.Cap.ROUND
                    outlinePaint.pathEffect = DashPathEffect(floatArrayOf(24f, 18f), 0f)
                }
            }?.also { map.overlays.add(it) }
            approachRef = approach
        }
        if (route !== routeRef) {
            routeLine?.let { map.overlays.remove(it) }
            routeLine = route?.let { pts ->
                Polyline(map).apply {
                    setPoints(pts.map { GeoPoint(it.lat, it.lon) })
                    outlinePaint.color = RouteColor.toArgb()
                    outlinePaint.strokeWidth = 12f
                    outlinePaint.strokeCap = Paint.Cap.ROUND
                }
            }?.also { map.overlays.add(1.coerceAtMost(map.overlays.size), it) }
            routeRef = route
            fitted = false
        }
        if (track.size != trackSize) {
            val line = trackLine ?: Polyline(map).apply {
                outlinePaint.color = TrackColor.toArgb()
                outlinePaint.strokeWidth = 8f
                outlinePaint.strokeCap = Paint.Cap.ROUND
            }.also { trackLine = it; map.overlays.add(it) }
            line.setPoints(track.map { GeoPoint(it.lat, it.lon) })
            trackSize = track.size
        }
        map.overlays.remove(marker)
        map.overlays.add(marker) // siempre encima
        marker.point = position?.let { GeoPoint(it.lat, it.lon) }
        marker.heading = heading
        if (follow && position != null) {
            map.controller.setCenter(GeoPoint(position.lat, position.lon))
        } else if (!fitted) {
            val pts = route ?: track
            if (pts.size >= 2) {
                val box = BoundingBox.fromGeoPoints(pts.map { GeoPoint(it.lat, it.lon) })
                map.post { map.zoomToBoundingBox(box, false, 48) }
                fitted = true
            } else if (position != null) {
                map.controller.setCenter(GeoPoint(position.lat, position.lon))
            }
        }
        map.invalidate()
    }
}

/** Posición actual: flecha orientada hacia donde va la bici, o un punto si no se sabe el rumbo. */
private class PositionOverlay : Overlay() {
    var point: GeoPoint? = null
    var heading: Double? = null
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(255, 193, 7) }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeJoin = Paint.Join.ROUND
    }
    /** Flecha de navegación apuntando hacia arriba (norte), centrada en el origen. */
    private val arrow = Path().apply {
        moveTo(0f, -30f)
        lineTo(22f, 22f)
        lineTo(0f, 10f)
        lineTo(-22f, 22f)
        close()
    }

    override fun draw(c: Canvas, osmv: MapView, shadow: Boolean) {
        if (shadow) return
        val p = point ?: return
        val px = osmv.projection.toPixels(p, null)
        val h = heading
        if (h == null) {
            c.drawCircle(px.x.toFloat(), px.y.toFloat(), 18f, fill)
            c.drawCircle(px.x.toFloat(), px.y.toFloat(), 18f, stroke)
            return
        }
        c.save()
        c.translate(px.x.toFloat(), px.y.toFloat())
        // osmdroid ya entrega el lienzo con el norte hacia arriba (aunque el mapa esté girado).
        c.rotate(h.toFloat())
        c.drawPath(arrow, fill)
        c.drawPath(arrow, stroke)
        c.restore()
    }
}
