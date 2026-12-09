package com.opencc.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opencc.OpenCCApp
import com.opencc.core.maps.CoverageResult
import com.opencc.data.MapDownload
import com.opencc.data.Ride
import com.opencc.ui.DataField
import com.opencc.ui.components.ScreenHeader
import com.opencc.ui.theme.Good
import com.opencc.ui.theme.Warn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class RouteInfo(val file: String, val name: String, val distance: Double, val ascent: Double, val coverage: CoverageResult)

/** Importa un GPX desde un Uri (selector de ficheros o "abrir con"). Devuelve un mensaje para el usuario. */
suspend fun importRouteFromUri(context: android.content.Context, uri: Uri, activate: Boolean): String = withContext(Dispatchers.IO) {
    val app = OpenCCApp.instance
    runCatching {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "ruta.gpx"
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("No se pudo leer el fichero")
        val file = app.store.importRoute(bytes, name)
        if (activate) withContext(Dispatchers.Main) { Ride.setRoute(file) }
        var msg = "Ruta importada: ${file.removeSuffix(".gpx")}"
        val settings = app.settings.current
        if (settings.mapAutoDownload) {
            app.store.loadRoute(file)?.let { route ->
                val c = withContext(Dispatchers.Main) { app.mapDownloader.downloadFor(route, settings.mapWifiOnly) }
                if (c.missing.isNotEmpty()) {
                    msg += "\nDescargando mapa offline: " + c.missing.joinToString { it.displayName } +
                        " (" + formatBytes(c.downloadBytes) + if (settings.mapWifiOnly) ", con WiFi)" else ")"
                }
            }
        }
        msg
    }.getOrElse { "Error al importar: ${it.message}" }

}

@Composable
fun RoutesScreen(onBack: () -> Unit) {
    val app = OpenCCApp.instance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    var routes by remember { mutableStateOf<List<RouteInfo>>(emptyList()) }

    val installedMaps by app.offlineMaps.maps.collectAsStateWithLifecycle()
    val downloads by app.mapDownloader.downloads.collectAsStateWithLifecycle()
    val downloadKey = downloads.filterNot { it.failed }.map { it.map.path }.toSet()

    LaunchedEffect(refresh, installedMaps, downloadKey) {
        routes = withContext(Dispatchers.IO) {
            app.store.listRoutes().mapNotNull { f ->
                app.store.loadRoute(f)?.let {
                    RouteInfo(f, it.name, it.totalDistance, it.totalAscent, app.mapDownloader.coverage(it))
                }
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val msg = importRouteFromUri(context, uri, activate = false)
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            refresh++
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Rutas", onBack)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Importar GPX") }
            if (settings.activeRoute != null) {
                OutlinedButton(onClick = { Ride.setRoute(null) }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Quitar ruta") }
            }
        }
        LazyColumn(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(routes, key = { it.file }) { r ->
                val active = settings.activeRoute == r.file
                Row(
                    Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .clickable { Ride.setRoute(r.file) }
                        .padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text("${DataField.km(r.distance)} km · ${DataField.int(r.ascent)} m+", fontSize = 13.sp)
                        if (active) Text("ACTIVA", color = Good, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        MapStatus(r.coverage, downloads.filter { d -> !d.failed }) {
                            r.coverage.missing.forEach { m -> app.mapDownloader.start(m, settings.mapWifiOnly) }
                        }
                    }
                    IconButton(onClick = {
                        if (active) Ride.setRoute(null)
                        app.store.deleteRoute(r.file)
                        refresh++
                    }) { Icon(Icons.Filled.Delete, "Borrar ruta") }
                }
            }
        }
    }
}

@Composable
private fun MapStatus(c: CoverageResult, downloads: List<MapDownload>, onDownload: () -> Unit) {
    when {
        c.covered && downloads.isEmpty() -> Text("Mapa offline ✓", color = Good, fontSize = 12.sp)
        c.missing.isNotEmpty() -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Sin mapa offline: ${c.missing.joinToString { it.displayName }} (${formatBytes(c.downloadBytes)})",
                fontSize = 12.sp, color = Warn, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDownload) { Text("Descargar") }
        }
        c.uncovered > 0 -> Text("Parte de la ruta no tiene mapa offline disponible", fontSize = 12.sp, color = Warn)
        else -> Text("Mapa offline en descarga…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Tamaño legible (MB/GB). */
fun formatBytes(b: Long): String = when {
    b >= 1_000_000_000 -> String.format(java.util.Locale.US, "%.1f GB", b / 1e9)
    b >= 1_000_000 -> "${b / 1_000_000} MB"
    else -> "${b / 1000} KB"
}
