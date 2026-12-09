package com.opencc.ui.components

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.opencc.ui.theme.Bad

private const val FINE = Manifest.permission.ACCESS_FINE_LOCATION

private fun hasFineLocation(context: Context) =
    context.checkSelfPermission(FINE) == PackageManager.PERMISSION_GRANTED

/**
 * Aviso persistente cuando falta la ubicación precisa. Vuelve a pedir el permiso y, si el
 * usuario lo denegó de forma permanente, abre los ajustes de la app. Se actualiza al volver
 * a la app (p. ej. desde los ajustes del sistema).
 */
@Composable
fun LocationPermissionBanner(onGranted: () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasFineLocation(context)) }
    var askedOnce by rememberSaveable { mutableStateOf(false) }

    fun refresh() {
        val now = hasFineLocation(context)
        if (now && !granted) onGranted()
        granted = now
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        askedOnce = true
        refresh()
    }

    if (granted) return

    Row(
        Modifier.fillMaxWidth().background(Bad).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Sin ubicación precisa: el GPS no puede grabar",
            color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
        Button(
            onClick = {
                val activity = context as? Activity
                // Tras una denegación, si el sistema ya no muestra el diálogo, solo queda ir a ajustes.
                val blocked = askedOnce && activity?.shouldShowRequestPermissionRationale(FINE) == false
                if (blocked) {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    )
                } else {
                    launcher.launch(arrayOf(FINE, Manifest.permission.ACCESS_COARSE_LOCATION))
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
        ) { Text("Permitir") }
    }
}
