package com.opencc.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.opencc.core.maps.CatalogMap
import com.opencc.data.DownloadState
import com.opencc.data.OfflineMap
import com.opencc.ui.components.ScreenHeader
import com.opencc.ui.theme.Bad
import kotlinx.coroutines.launch

@Composable
fun MapsScreen(onBack: () -> Unit) {
    val app = OpenCCApp.instance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val maps by app.offlineMaps.maps.collectAsStateWithLifecycle()
    val downloads by app.mapDownloader.downloads.collectAsStateWithLifecycle()
    var importProgress by remember { mutableFloatStateOf(-2f) }
    var showCatalog by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<OfflineMap?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            importProgress = 0f
            val r = app.offlineMaps.import(uri) { importProgress = it }
            importProgress = -2f
            Toast.makeText(context, r.fold({ "Mapa importado: ${it.name}" }, { "Error: ${it.message}" }), Toast.LENGTH_LONG).show()
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Mapas offline", onBack)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                SettingSwitch("Usar mapas offline", "Sin conexión y sin gastar datos", settings.offlineMaps) { v ->
                    app.settings.update { it.copy(offlineMaps = v) }
                }
                SettingSwitch("Descargar mapa al importar una ruta", "Elige la región más pequeña que cubre la ruta", settings.mapAutoDownload) { v ->
                    app.settings.update { it.copy(mapAutoDownload = v) }
                }
                SettingSwitch("Descargar solo con WiFi", null, settings.mapWifiOnly) { v ->
                    app.settings.update { it.copy(mapWifiOnly = v) }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showCatalog = true }, modifier = Modifier.weight(1f)) { Text("Descargar región") }
                    OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) { Text("Importar .map") }
                }
                if (importProgress > -2f) {
                    Text("Importando…", fontSize = 12.sp)
                    if (importProgress >= 0f) LinearProgressIndicator(progress = { importProgress }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            if (downloads.isNotEmpty()) item { Text("Descargas", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
            items(downloads, key = { "d" + it.id }) { d ->
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(d.map.displayName, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (d.state != DownloadState.RUNNING) {
                            TextButton(onClick = { app.mapDownloader.retry(d, settings.mapWifiOnly) }) { Text("Reintentar") }
                        }
                        TextButton(onClick = { app.mapDownloader.cancel(d) }) { Text(if (d.failed) "Quitar" else "Cancelar") }
                    }
                    LinearProgressIndicator(progress = { d.progress }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "${d.state.label} · ${formatBytes(d.downloaded)} / ${formatBytes(d.total)}",
                        fontSize = 12.sp,
                        color = if (d.failed || d.state == DownloadState.RETRYING) Bad else MaterialTheme.colorScheme.onSurface,
                    )
                    if (d.failed || d.state == DownloadState.RETRYING) {
                        Text("Comprueba la conexión y que la fecha y hora del móvil sean correctas.", fontSize = 11.sp)
                    }
                }
            }
            item {
                Text(
                    "Instalados · ${formatBytes(maps.sumOf { it.sizeBytes })}",
                    fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp),
                )
                if (maps.isEmpty()) Text("Ninguno. Sin mapas offline se usa OpenStreetMap online.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(maps, key = { it.file.name }) { m ->
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(start = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(m.name, fontWeight = FontWeight.Bold)
                        Text(formatBytes(m.sizeBytes), fontSize = 12.sp)
                    }
                    IconButton(onClick = { toDelete = m }) { Icon(Icons.Filled.Delete, "Borrar mapa") }
                }
            }
            item {
                Text(
                    "Mapas vectoriales Mapsforge (download.mapsforge.org) © colaboradores de OpenStreetMap.",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }
    }

    if (showCatalog) {
        CatalogDialog(
            catalog = app.mapDownloader.catalog,
            onDismiss = { showCatalog = false },
            onPick = { m ->
                showCatalog = false
                app.mapDownloader.start(m, settings.mapWifiOnly)
            },
        )
    }

    toDelete?.let { m ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("¿Borrar ${m.name}?") },
            text = { Text("Libera ${formatBytes(m.sizeBytes)}. Podrás volver a descargarlo.") },
            confirmButton = { TextButton(onClick = { app.offlineMaps.delete(m); toDelete = null }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun CatalogDialog(catalog: List<CatalogMap>, onDismiss: () -> Unit, onPick: (CatalogMap) -> Unit) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) {
        val q = query.trim().lowercase()
        if (q.length < 2) emptyList() else catalog.filter { it.path.lowercase().contains(q) }.take(50)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Descargar región") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("p. ej. galicia, portugal") }, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    items(filtered, key = { it.path }) { m ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(m) }.padding(vertical = 8.dp)) {
                            Text(m.displayName, fontWeight = FontWeight.Bold)
                            Text("${m.path.substringBeforeLast('/').replace("/", " › ")} · ${formatBytes(m.size)}", fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun SettingSwitch(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            subtitle?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
