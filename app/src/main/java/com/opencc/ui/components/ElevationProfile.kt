package com.opencc.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Perfil de elevación. [profile] son pares (distancia m, altitud m); [position] es la
 * distancia actual a marcar.
 */
@Composable
fun ElevationProfile(
    profile: List<Pair<Double, Double>>,
    modifier: Modifier = Modifier,
    position: Double? = null,
    color: Color = MaterialTheme.colorScheme.secondary,
) {
    if (profile.size < 2) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("Sin datos de altitud", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val minEle = profile.minOf { it.second }
    val maxEle = profile.maxOf { it.second }
    val maxDist = profile.last().first.coerceAtLeast(1.0)
    // Escala de al menos 20 m para que un perfil llano no se vea como una montaña.
    val range = (maxEle - minEle).coerceAtLeast(20.0)
    val markerColor = MaterialTheme.colorScheme.primary
    val axisColor = MaterialTheme.colorScheme.onSurfaceVariant
    Box(modifier) {
        Canvas(Modifier.matchParentSize().padding(top = 16.dp, bottom = 4.dp)) {
            fun x(d: Double) = (d / maxDist * size.width).toFloat()
            fun y(e: Double) = (size.height - (e - minEle) / range * size.height).toFloat()
            val fill = Path().apply {
                moveTo(0f, size.height)
                profile.forEach { lineTo(x(it.first), y(it.second)) }
                lineTo(size.width, size.height)
                close()
            }
            drawPath(fill, color.copy(alpha = 0.35f))
            val line = Path().apply {
                profile.forEachIndexed { i, p -> if (i == 0) moveTo(x(p.first), y(p.second)) else lineTo(x(p.first), y(p.second)) }
            }
            drawPath(line, color, style = Stroke(width = 2.dp.toPx()))
            position?.let { pos ->
                val px = x(pos.coerceIn(0.0, maxDist))
                drawLine(markerColor, Offset(px, 0f), Offset(px, size.height), strokeWidth = 3.dp.toPx())
            }
        }
        Text(
            "${(minEle + range).toInt()} m",
            Modifier.align(Alignment.TopStart),
            fontSize = 11.sp,
            color = axisColor,
        )
        Text(
            "${minEle.toInt()} m",
            Modifier.align(Alignment.BottomStart),
            fontSize = 11.sp,
            color = axisColor,
        )
    }
}

/** Reduce un perfil a como mucho [max] puntos para dibujarlo rápido. */
fun downsample(profile: List<Pair<Double, Double>>, max: Int = 400): List<Pair<Double, Double>> {
    if (profile.size <= max) return profile
    val step = profile.size.toDouble() / max
    return (0 until max).map { profile[(it * step).toInt()] } + profile.last()
}
