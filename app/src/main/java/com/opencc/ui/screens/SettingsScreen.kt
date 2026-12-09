package com.opencc.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opencc.BuildConfig
import com.opencc.OpenCCApp
import com.opencc.data.Ride
import com.opencc.ui.DEFAULT_PAGES
import com.opencc.ui.components.ScreenHeader
import java.util.Locale

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val repo = OpenCCApp.instance.settings
    val s by repo.settings.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Ajustes", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            Section("Pantalla")
            SwitchRow("Tema oscuro", "Desactívalo para más contraste al sol", s.darkTheme) { v -> repo.update { it.copy(darkTheme = v) } }
            SwitchRow("Pantalla siempre encendida", null, s.keepScreenOn) { v -> repo.update { it.copy(keepScreenOn = v) } }
            OutlinedButton(onClick = { repo.update { it.copy(pages = DEFAULT_PAGES) } }, modifier = Modifier.fillMaxWidth()) {
                Text("Restaurar páginas de datos")
            }
            Text("Mantén pulsado un dato en la pantalla principal para cambiarlo.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Section("Grabación")
            SwitchRow("Autopausa", "Pausa el tiempo cuando estás parado", s.autoPause) { v -> repo.update { it.copy(autoPause = v) } }
            Stepper("Umbral autopausa", String.format(Locale.US, "%.1f km/h", s.autoPauseKmh)) { d ->
                repo.update { it.copy(autoPauseKmh = (it.autoPauseKmh + d * 0.5f).coerceIn(1f, 10f)) }
            }
            Stepper("Vuelta automática", if (s.autoLapKm <= 0f) "No" else String.format(Locale.US, "%.0f km", s.autoLapKm)) { d ->
                repo.update { it.copy(autoLapKm = (it.autoLapKm + d).coerceIn(0f, 100f)) }
            }

            Section("Sensores")
            Stepper("Circunferencia de rueda", "${s.wheelCircumferenceMm} mm") { d ->
                repo.update { it.copy(wheelCircumferenceMm = (it.wheelCircumferenceMm + d * 5).coerceIn(1000, 3000)) }
            }
            Text("700x25c ≈ 2105 mm · 700x28c ≈ 2136 mm · 29x2.2 ≈ 2326 mm", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Barómetro: " + if (Ride.hasBarometer) "detectado (desnivel preciso)" else "no detectado (desnivel por GPS)", fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))

            Section("Navegación")
            SwitchRow("Aviso fuera de ruta", "Vibración y pitido", s.offRouteAlert) { v -> repo.update { it.copy(offRouteAlert = v) } }
            Stepper("Distancia de aviso", "${s.offRouteMeters} m") { d ->
                repo.update { it.copy(offRouteMeters = (it.offRouteMeters + d * 10).coerceIn(20, 300)) }
            }

            Text("OpenCC ${BuildConfig.VERSION_NAME} · Mapas © colaboradores de OpenStreetMap", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
    HorizontalDivider()
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            subtitle?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Stepper(title: String, value: String, onStep: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, Modifier.weight(1f))
        OutlinedButton(onClick = { onStep(-1) }) { Text("−") }
        Text(value, Modifier.width(84.dp), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
        OutlinedButton(onClick = { onStep(1) }) { Text("+") }
    }
}
