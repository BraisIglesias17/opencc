package com.opencc.ui.screens

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import com.opencc.ui.theme.Good
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opencc.OpenCCApp
import com.opencc.core.ActivitySummary
import com.opencc.core.Simplify
import com.opencc.core.TrackPoint
import com.opencc.core.route.RoutePoint
import com.opencc.data.ExportFormat
import com.opencc.data.Exporter
import com.opencc.data.LatLon
import com.opencc.ui.DataField
import com.opencc.ui.components.ElevationProfile
import com.opencc.ui.components.OsmMap
import com.opencc.ui.components.ScreenHeader
import com.opencc.ui.components.downsample
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun dateText(t: Long) = SimpleDateFormat("EEE dd/MM/yyyy HH:mm", Locale("es", "ES")).format(Date(t))

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val store = OpenCCApp.instance.store
    val list by produceState<List<ActivitySummary>?>(null) { value = withContext(Dispatchers.IO) { store.list() } }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Actividades", onBack)
        val items = list
        when {
            items == null -> Unit
            items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Todavía no hay actividades", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(items, key = { it.id }) { a ->
                    Column(
                        Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                            .clickable { onOpen(a.id) }
                            .padding(10.dp)
                    ) {
                        Text(a.name, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(dateText(a.startTime), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${DataField.km(a.distance)} km", fontWeight = FontWeight.Bold)
                            Text(DataField.duration(a.movingMs), fontWeight = FontWeight.Bold)
                            Text("${DataField.int(a.ascent)} m+", fontWeight = FontWeight.Bold)
                            Text("${DataField.kmh(a.avgSpeed)} km/h", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ActivityDetailScreen(id: String, justFinished: Boolean = false, onBack: () -> Unit) {
    val store = OpenCCApp.instance.store
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var data by remember(id) { mutableStateOf<Pair<ActivitySummary, List<TrackPoint>>?>(null) }
    LaunchedEffect(id) {
        data = withContext(Dispatchers.IO) { store.get(id)?.let { it to store.points(id) } }
    }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(data?.first?.name ?: "Actividad", onBack) {
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Borrar") }
        }
        val (a, points) = data ?: return@Column
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            if (justFinished) {
                Text(
                    "✓ Actividad guardada · ${points.size} puntos",
                    Modifier.fillMaxWidth().background(Good).padding(8.dp),
                    color = Color.Black,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(dateText(a.startTime), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (points.size >= 2) {
                val track = remember(points) {
                    Simplify.douglasPeucker(points.map { RoutePoint(it.lat, it.lon) }, 5.0).map { LatLon(it.lat, it.lon) }
                }
                OsmMap(Modifier.fillMaxWidth().height(220.dp).padding(vertical = 6.dp), track = track, follow = false)
                val profile = remember(points) { downsample(points.mapNotNull { p -> p.altitude?.let { p.distance to it } }) }
                // Sin recorrido apenas no hay perfil que dibujar (sería una raya vertical).
                if (a.distance >= 100) ElevationProfile(profile, Modifier.fillMaxWidth().height(110.dp))
            }
            val altitudes = remember(points) { points.mapNotNull { it.altitude } }
            val stats = listOfNotNull(
                "Distancia" to "${DataField.km(a.distance)} km",
                "Tiempo en mov." to DataField.duration(a.movingMs),
                "Tiempo total" to DataField.duration(a.elapsedMs),
                "Vel. media" to "${DataField.kmh(a.avgSpeed)} km/h",
                "Vel. máx." to "${DataField.kmh(a.maxSpeed)} km/h",
                "Desnivel +" to "${DataField.int(a.ascent)} m",
                "Desnivel −" to "${DataField.int(a.descent)} m",
                a.avgHeartRate?.let { "Pulso medio" to "$it ppm" },
                a.maxHeartRate?.let { "Pulso máx." to "$it ppm" },
                altitudes.maxOrNull()?.let { "Altitud máx." to "${DataField.int(it)} m" },
                altitudes.minOrNull()?.let { "Altitud mín." to "${DataField.int(it)} m" },
                a.avgCadence?.let { "Cadencia media" to "$it rpm" },
                a.maxCadence?.let { "Cadencia máx." to "$it rpm" },
                a.avgPower?.let { "Potencia media" to "$it W" },
                a.normalizedPower?.let { "Pot. normalizada" to "$it W" },
                a.maxPower?.let { "Potencia máx." to "$it W" },
            )
            stats.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { (label, value) ->
                        Column(Modifier.weight(1f).border(0.5.dp, MaterialTheme.colorScheme.outline).padding(6.dp)) {
                            Text(label.uppercase(), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (row.size == 1) Box(Modifier.weight(1f))
                }
            }
            if (a.laps.size > 1) {
                Text("Vueltas", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                Column(Modifier.horizontalScroll(rememberScrollState())) {
                    LapRow(listOf("#", "Tiempo", "km", "km/h", "m+", "W", "ppm"), header = true)
                    a.laps.forEach { l ->
                        LapRow(listOf("${l.index + 1}", DataField.duration(l.movingMs), DataField.km(l.distance), DataField.kmh(l.avgSpeed), DataField.int(l.ascent), DataField.int(l.avgPower), DataField.int(l.avgHeartRate)))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { scope.launch { Exporter.share(context, store, a, ExportFormat.GPX) } }, modifier = Modifier.weight(1f)) { Text("Exportar GPX") }
                OutlinedButton(onClick = { scope.launch { Exporter.share(context, store, a, ExportFormat.TCX) } }, modifier = Modifier.weight(1f)) { Text("Exportar TCX") }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Borrar actividad?") },
            text = { Text("Se borrará del dispositivo y no se puede deshacer.") },
            confirmButton = { TextButton(onClick = { store.delete(id); confirmDelete = false; onBack() }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun LapRow(cells: List<String>, header: Boolean = false) {
    Row {
        cells.forEachIndexed { i, c ->
            Text(
                c,
                Modifier.width(if (i == 0) 32.dp else 70.dp).padding(vertical = 3.dp),
                fontWeight = if (header) FontWeight.Bold else FontWeight.Normal,
                fontSize = 14.sp,
            )
        }
    }
}
