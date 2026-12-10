package com.opencc.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFFFFC107)
val Good = Color(0xFF4CAF50)
val Warn = Color(0xFFFF9800)
val Bad = Color(0xFFF44336)
val RouteColor = Color(0xFF2196F3)
val TrackColor = Color(0xFFE91E63)
/** Tramo hasta el inicio de la ruta. */
val ApproachColor = Color(0xFFFF9800)

/** Tema de alto contraste: oscuro (noche/OLED) o claro (mejor legibilidad al sol en LCD). */
@Composable
fun OpenCCTheme(dark: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) {
        darkColorScheme(
            primary = Accent, onPrimary = Color.Black,
            secondary = RouteColor,
            background = Color.Black, onBackground = Color.White,
            surface = Color.Black, onSurface = Color.White,
            surfaceVariant = Color(0xFF1E1E1E), onSurfaceVariant = Color(0xFFBDBDBD),
            outline = Color(0xFF424242),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF000000), onPrimary = Color.White,
            secondary = RouteColor,
            background = Color.White, onBackground = Color.Black,
            surface = Color.White, onSurface = Color.Black,
            surfaceVariant = Color(0xFFEEEEEE), onSurfaceVariant = Color(0xFF424242),
            outline = Color(0xFFBDBDBD),
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}
