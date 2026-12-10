package com.opencc.ui.ride

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opencc.OpenCCApp
import com.opencc.core.ActivitySummary
import com.opencc.core.Heading
import com.opencc.core.RideSnapshot
import com.opencc.core.RideStatus
import com.opencc.data.Approach
import com.opencc.data.LatLon
import com.opencc.data.Ride
import com.opencc.sensors.SensorType
import com.opencc.ui.DataField
import com.opencc.ui.DataPage
import com.opencc.ui.FieldContext
import com.opencc.ui.components.AutoSizeValue
import com.opencc.ui.components.ElevationProfile
import com.opencc.ui.components.OsmMap
import com.opencc.ui.components.rememberCompassHeading
import com.opencc.ui.components.downsample
import com.opencc.ui.theme.ApproachColor
import com.opencc.ui.theme.Bad
import com.opencc.ui.theme.Good
import com.opencc.ui.theme.Warn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RideScreen(onMenu: () -> Unit, onSaved: (ActivitySummary) -> Unit) {
    val app = OpenCCApp.instance
    val ride by Ride.snapshot.collectAsStateWithLifecycle()
    val progress by Ride.progress.collectAsStateWithLifecycle()
    val route by Ride.route.collectAsStateWithLifecycle()
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val approach by Ride.approach.collectAsStateWithLifecycle()
    val approachComputing by Ride.approachComputing.collectAsStateWithLifecycle()
    val ctx = FieldContext(ride, progress, System.currentTimeMillis())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val goToStart: () -> Unit = {
        scope.launch {
            Ride.routeToStart(app.brouter)?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        }
    }

    var editing by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var confirmStop by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    val pages = settings.pages
    val pageCount = pages.size + 2 // + perfil + mapa
    val pager = rememberPagerState { pageCount }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        StatusBar(ride, onMenu)
        val a = approach
        when {
            a != null -> Banner(ApproachColor, "HACIA EL INICIO · ${DataField.km(a.remaining)} km")
            approachComputing -> Banner(ApproachColor, "Calculando ruta hasta el inicio…")
            progress?.offRoute == true -> {
                val d = progress?.distanceFromRoute ?: 0.0
                if (ride.status == RideStatus.IDLE) {
                    // Sin grabar no es una alerta: solo indica dónde queda la ruta.
                    val dist = if (d < 1000) "${DataField.int(d)} m" else "${DataField.km(d)} km"
                    Banner(MaterialTheme.colorScheme.surfaceVariant, "Ruta a $dist", MaterialTheme.colorScheme.onSurface)
                } else {
                    Banner(Bad, "FUERA DE RUTA · ${DataField.int(d)} m", Color.White)
                }
            }
        }
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), beyondViewportPageCount = 0) { index ->
            when {
                index < pages.size -> DataPageView(pages[index], ctx) { field -> editing = index to field }
                index == pages.size -> ProfilePage(ctx)
                else -> MapPage(ride, route != null, approach, onGoToStart = goToStart.takeIf {
                    !approachComputing && approach == null && app.brouter.isInstalled() && Ride.needsApproach()
                })
            }
        }
        val activeRoute = route
        if (ride.status == RideStatus.IDLE && activeRoute != null) {
            // Antes de empezar se puede quitar la ruta para hacer una salida libre.
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Ruta: ${activeRoute.name}", fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
                TextButton(onClick = { Ride.setRoute(null) }) { Text("Salida libre") }
            }
        }
        PageDots(pageCount, pager.currentPage, if (pager.currentPage < pages.size) pages[pager.currentPage].title else if (pager.currentPage == pages.size) "Perfil" else "Mapa")
        ControlBar(
            status = ride.status,
            onStart = {
                Ride.start()
                // Lejos de la salida de la ruta: se calcula el camino hasta ella por carretera.
                if (Ride.needsApproach() && app.brouter.isInstalled()) goToStart()
            },
            onPause = Ride::pause,
            onResume = Ride::resume,
            onLap = Ride::lap,
            onStop = { confirmStop = true },
        )
    }

    editing?.let { (page, field) ->
        FieldPicker(
            current = pages[page].fields[field],
            onDismiss = { editing = null },
            onPick = { picked ->
                app.settings.update { s ->
                    s.copy(pages = s.pages.mapIndexed { i, p ->
                        if (i != page) p else p.copy(fields = p.fields.mapIndexed { j, f -> if (j == field) picked else f })
                    })
                }
                editing = null
            },
        )
    }

    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Terminar actividad") },
            text = { Text("${DataField.km(ride.distance)} km · ${DataField.duration(ride.movingMs)}") },
            confirmButton = {
                Button(onClick = {
                    confirmStop = false
                    Ride.stop(save = true)?.let(onSaved)
                }) { Text("Guardar") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmStop = false; confirmDiscard = true }) { Text("Descartar", color = Bad) }
                    TextButton(onClick = { confirmStop = false }) { Text("Cancelar") }
                }
            },
        )
    }
    if (confirmDiscard) {
        // Descartar borra la salida entera: se pide confirmación aparte.
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("¿Descartar la actividad?") },
            text = { Text("Se perderán ${DataField.km(ride.distance)} km y ${DataField.duration(ride.elapsedMs)} de salida. No se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; Ride.stop(save = false) }) { Text("Descartar", color = Bad) }
            },
            dismissButton = {
                Button(onClick = { confirmDiscard = false }) { Text("Volver") }
            },
        )
    }
}

@Composable
private fun StatusBar(ride: RideSnapshot, onMenu: () -> Unit) {
    val app = OpenCCApp.instance
    val devices by app.ble.devices.collectAsStateWithLifecycle()
    val battery = rememberBatteryLevel()
    val now = System.currentTimeMillis()
    val fresh = ride.lastFixTime?.let { now - it < 5000 } == true
    val sats = Ride.satellites.collectAsStateWithLifecycle().value
    val acc = ride.accuracy
    val gpsColor = when {
        !fresh || acc == null -> Bad
        acc <= 10 -> Good
        acc <= 25 -> Warn
        else -> Bad
    }
    val state = when {
        ride.status == RideStatus.PAUSED -> "PAUSA" to Warn
        ride.status == RideStatus.RECORDING && !fresh -> "REC · SIN GPS" to Warn
        ride.autoPaused -> "AUTOPAUSA" to Warn
        ride.status == RideStatus.RECORDING -> "● REC" to Bad
        !fresh -> (if (sats != null) "BUSCANDO GPS · ${sats.visible} sat" else "BUSCANDO GPS") to MaterialTheme.colorScheme.onSurfaceVariant
        else -> "LISTO" to Good
    }
    val connected = devices.values.filter { it.connected }.flatMap { it.types }.toSet()
    Row(
        Modifier.fillMaxWidth().height(36.dp).background(MaterialTheme.colorScheme.surfaceVariant),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onMenu, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.Menu, "Menú") }
        Box(Modifier.size(10.dp).background(gpsColor, CircleShape))
        Text(" GPS", fontSize = 12.sp)
        if (Ride.hasBarometer) Text(" · BARO", fontSize = 12.sp)
        if (SensorType.HEART_RATE in connected) Text(" ♥", fontSize = 14.sp, color = Bad)
        if (SensorType.SPEED_CADENCE in connected) Text(" ⟳", fontSize = 14.sp)
        if (SensorType.POWER in connected) Text(" ⚡", fontSize = 14.sp, color = Warn)
        Spacer(Modifier.weight(1f))
        Text(state.first, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = state.second)
        Spacer(Modifier.width(8.dp))
        Text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)), fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("  ${battery ?: "--"}%", fontSize = 12.sp, modifier = Modifier.padding(end = 8.dp))
    }
}

@Composable
private fun rememberBatteryLevel(): Int? {
    val context = LocalContext.current
    val level by produceState<Int?>(null) {
        while (true) {
            val i: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            value = i?.let {
                val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (l >= 0) l * 100 / s else null
            }
            delay(60_000)
        }
    }
    return level
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DataPageView(page: DataPage, ctx: FieldContext, onEdit: (Int) -> Unit) {
    val fields = page.fields
    val outline = MaterialTheme.colorScheme.outline
    Column(Modifier.fillMaxSize()) {
        // Primer campo a ancho completo y más alto; el resto en dos columnas.
        FieldCell(fields[0], ctx, Modifier.fillMaxWidth().weight(1.5f).border(0.5.dp, outline), big = true) { onEdit(0) }
        fields.drop(1).chunked(2).forEachIndexed { row, pair ->
            Row(Modifier.fillMaxWidth().weight(1f)) {
                pair.forEachIndexed { col, f ->
                    FieldCell(f, ctx, Modifier.weight(1f).fillMaxHeight().border(0.5.dp, outline)) { onEdit(1 + row * 2 + col) }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FieldCell(field: DataField, ctx: FieldContext, modifier: Modifier, big: Boolean = false, onLongPress: () -> Unit) {
    Column(modifier.combinedClickable(onClick = {}, onLongClick = onLongPress).padding(horizontal = 4.dp, vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(field.label.uppercase(), fontSize = if (big) 13.sp else 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            // Separación fija: en celdas estrechas la etiqueta se recorta con "…" sin pegarse a la unidad.
            if (field.unit.isNotEmpty()) Text(field.unit, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
        }
        val value = field.value(ctx)
        val color = when {
            field == DataField.GRADE -> ctx.ride.grade?.let { g -> if (g >= 8) Bad else if (g >= 4) Warn else MaterialTheme.colorScheme.onBackground } ?: MaterialTheme.colorScheme.onBackground
            else -> MaterialTheme.colorScheme.onBackground
        }
        if (value == DataField.NO_DATA) {
            // Sin dato: guion discreto en lugar de unos "--" gigantes.
            AutoSizeValue(value, Modifier.fillMaxWidth().weight(1f), color = MaterialTheme.colorScheme.outline, heightFraction = 0.35f)
        } else {
            AutoSizeValue(value, Modifier.fillMaxWidth().weight(1f), color = color)
        }
    }
}

@Composable
private fun ProfilePage(ctx: FieldContext) {
    val route by Ride.route.collectAsStateWithLifecycle()
    val r = route
    Column(Modifier.fillMaxSize().padding(4.dp)) {
        if (r == null || !r.hasElevation) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(if (r == null) "Carga una ruta GPX para ver el perfil" else "La ruta no tiene altitud", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            val profile = remember(r) {
                downsample(r.points.indices.mapNotNull { i -> r.points[i].ele?.let { r.cumulativeDistance[i] to it } })
            }
            Text(r.name, fontWeight = FontWeight.Bold, maxLines = 1)
            Text("${DataField.km(r.totalDistance)} km · ${DataField.int(r.totalAscent)} m+", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ElevationProfile(profile, Modifier.fillMaxWidth().weight(1f), position = ctx.route?.distanceAlong)
        }
        Row(Modifier.fillMaxWidth().height(110.dp)) {
            listOf(DataField.ROUTE_REMAINING, DataField.ROUTE_ASCENT_REMAINING, DataField.GRADE).forEach { f ->
                FieldCell(f, ctx, Modifier.weight(1f).fillMaxHeight().border(0.5.dp, MaterialTheme.colorScheme.outline)) {}
            }
        }
    }
}

@Composable
private fun Banner(color: Color, text: String, textColor: Color = Color.Black) {
    Box(Modifier.fillMaxWidth().background(color).padding(4.dp), contentAlignment = Alignment.Center) {
        Text(text, color = textColor, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun MapPage(ride: RideSnapshot, hasRoute: Boolean, approach: Approach?, onGoToStart: (() -> Unit)?) {
    val route by Ride.route.collectAsStateWithLifecycle()
    val version by Ride.trackVersion.collectAsStateWithLifecycle()
    val routePts = remember(route) { Ride.routeDisplay }
    val track = remember(version) { Ride.trackCopy() }
    var follow by remember { mutableStateOf(true) }
    Box(Modifier.fillMaxSize()) {
        val pos = if (ride.lat != null && ride.lon != null) LatLon(ride.lat, ride.lon) else null
        val compass by rememberCompassHeading(pos)
        val heading = Heading.choose(ride.bearing, ride.speed, compass)
        OsmMap(Modifier.fillMaxSize(), route = routePts, track = track, position = pos, follow = follow, approach = approach?.display, heading = heading)
        if (onGoToStart != null) {
            Button(
                onClick = onGoToStart,
                modifier = Modifier.align(Alignment.TopStart).padding(top = 40.dp, start = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ApproachColor, contentColor = Color.Black),
            ) { Text("Ir al inicio", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
        Button(
            onClick = { follow = !follow },
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
        ) { Text(if (follow) "Seguir: sí" else "Seguir: no", fontSize = 12.sp) }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(MaterialTheme.colorScheme.background.copy(alpha = 0.8f)).padding(4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            Text("${DataField.kmh(ride.speed)} km/h", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("${DataField.km(ride.distance)} km", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            when {
                approach != null -> Text("${DataField.km(approach.remaining)} km al inicio", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = ApproachColor)
                hasRoute -> Text("${Ride.progress.value?.let { DataField.km(it.remainingDistance) } ?: "--"} km ⟶", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
        }
    }
}

@Composable
private fun PageDots(count: Int, current: Int, title: String) {
    Row(Modifier.fillMaxWidth().height(20.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            Box(
                Modifier.padding(horizontal = 3.dp).size(if (i == current) 8.dp else 6.dp)
                    .background(if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
            )
        }
        Text("  $title", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ControlBar(
    status: RideStatus,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onLap: () -> Unit,
    onStop: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(64.dp).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val mod = Modifier.weight(1f).fillMaxHeight()
        val shape = RoundedCornerShape(8.dp)
        when (status) {
            RideStatus.IDLE -> BigButton("▶  INICIAR", Good, mod, shape, onStart)
            RideStatus.RECORDING -> {
                BigButton("❚❚  PAUSA", Warn, mod, shape, onPause)
                BigButton("VUELTA", MaterialTheme.colorScheme.surfaceVariant, mod, shape, onLap)
            }
            RideStatus.PAUSED -> {
                BigButton("▶  SEGUIR", Good, mod, shape, onResume)
                BigButton("■  TERMINAR", Bad, mod, shape, onStop)
            }
        }
    }
}

@Composable
private fun BigButton(text: String, color: Color, modifier: Modifier, shape: RoundedCornerShape, onClick: () -> Unit) {
    val content = if (color == MaterialTheme.colorScheme.surfaceVariant) MaterialTheme.colorScheme.onSurface else Color.Black
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = shape,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = content),
    ) { Text(text, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun FieldPicker(current: DataField, onDismiss: () -> Unit, onPick: (DataField) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Elegir dato") },
        text = {
            LazyColumn(Modifier.height(360.dp)) {
                items(DataField.entries) { f ->
                    Text(
                        f.label + if (f.unit.isNotEmpty()) " (${f.unit})" else "",
                        Modifier.fillMaxWidth().clickable { onPick(f) }.padding(vertical = 10.dp),
                        fontWeight = if (f == current) FontWeight.Bold else FontWeight.Normal,
                        color = if (f == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}
