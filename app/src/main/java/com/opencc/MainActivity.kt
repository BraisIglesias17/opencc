package com.opencc

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.opencc.recording.RecordingService
import com.opencc.ui.components.LocationPermissionBanner
import com.opencc.ui.ride.RideScreen
import com.opencc.ui.screens.ActivityDetailScreen
import com.opencc.ui.screens.HistoryScreen
import com.opencc.ui.screens.MapsScreen
import com.opencc.ui.screens.MenuScreen
import com.opencc.ui.screens.RoutesScreen
import com.opencc.ui.screens.SensorsScreen
import com.opencc.ui.screens.SettingsScreen
import com.opencc.ui.screens.importRouteFromUri
import com.opencc.ui.theme.OpenCCTheme
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Ride : Screen
    data object Menu : Screen
    data object History : Screen
    /** Ficha de una actividad; [justFinished] si se acaba de terminar (resumen de la salida). */
    data class Detail(val id: String, val justFinished: Boolean = false) : Screen
    data object Routes : Screen
    data object Maps : Screen
    data object Sensors : Screen
    data object Settings : Screen
}

class MainActivity : ComponentActivity() {
    private val app get() = application as OpenCCApp

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasLocation()) RecordingService.start(this)
        else Toast.makeText(this, "OpenCC necesita la ubicación para funcionar", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissionsIfNeeded()
        handleIncomingGpx(intent)
        setContent {
            val settings by app.settings.settings.collectAsStateWithLifecycle()
            LaunchedEffect(settings.keepScreenOn) {
                if (settings.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            OpenCCTheme(dark = settings.darkTheme) {
                // Surface fija el color de contenido: sin ella los textos sin color explícito salen negros.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                        LocationPermissionBanner(onGranted = { RecordingService.start(this@MainActivity) })
                        Box(Modifier.weight(1f)) { AppNavigation() }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingGpx(intent)
    }

    override fun onStart() {
        super.onStart()
        if (hasLocation()) RecordingService.start(this)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) RecordingService.stopIfIdle(this)
    }

    private fun hasLocation() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestPermissionsIfNeeded() {
        val needed = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())
    }

    /** Permite abrir un .gpx desde otra app (navegador, gestor de archivos, Telegram…). */
    private fun handleIncomingGpx(intent: Intent?) {
        val uri: Uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        } ?: return
        lifecycleScope.launch {
            val msg = importRouteFromUri(this@MainActivity, uri, activate = true)
            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun AppNavigation() {
    val stack = remember { mutableStateListOf<Screen>(Screen.Ride) }
    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    BackHandler(enabled = stack.size > 1) { pop() }

    when (val screen = stack.last()) {
        Screen.Ride -> RideScreen(
            onMenu = { push(Screen.Menu) },
            onSaved = { push(Screen.Detail(it.id, justFinished = true)) },
        )
        Screen.Menu -> MenuScreen(
            onBack = ::pop,
            onHistory = { push(Screen.History) },
            onRoutes = { push(Screen.Routes) },
            onMaps = { push(Screen.Maps) },
            onSensors = { push(Screen.Sensors) },
            onSettings = { push(Screen.Settings) },
        )
        Screen.History -> HistoryScreen(onBack = ::pop, onOpen = { push(Screen.Detail(it)) })
        is Screen.Detail -> ActivityDetailScreen(screen.id, screen.justFinished, onBack = ::pop)
        Screen.Routes -> RoutesScreen(onBack = ::pop)
        Screen.Maps -> MapsScreen(onBack = ::pop)
        Screen.Sensors -> SensorsScreen(onBack = ::pop)
        Screen.Settings -> SettingsScreen(onBack = ::pop)
    }
}
