package com.opencc.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opencc.ui.components.ScreenHeader

@Composable
fun MenuScreen(onBack: () -> Unit, onHistory: () -> Unit, onRoutes: () -> Unit, onMaps: () -> Unit, onSensors: () -> Unit, onSettings: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("OpenCC", onBack)
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MenuButton("Actividades", onHistory)
            MenuButton("Rutas", onRoutes)
            MenuButton("Mapas offline", onMaps)
            MenuButton("Sensores", onSensors)
            MenuButton("Ajustes", onSettings)
        }
    }
}

@Composable
private fun MenuButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(64.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) { Text(text, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
}
