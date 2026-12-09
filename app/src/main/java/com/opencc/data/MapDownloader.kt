package com.opencc.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.util.Log
import com.opencc.core.maps.CatalogMap
import com.opencc.core.maps.CoverageResult
import com.opencc.core.maps.MapCoverage
import com.opencc.core.route.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Mapas que se precargan al instalar la app: Galicia (incluye Ourense) y Madrid. */
val INITIAL_MAPS = setOf("europe/spain/galicia.map", "europe/spain/madrid.map")

enum class DownloadState(val label: String) {
    QUEUED("En cola"),
    RUNNING("Descargando"),
    WAITING_WIFI("Esperando WiFi"),
    WAITING_NETWORK("Esperando conexión"),
    RETRYING("Error de red, reintentando…"),
    FAILED("La descarga ha fallado"),
}

data class MapDownload(
    val id: Long,
    val map: CatalogMap,
    val downloaded: Long = 0,
    val total: Long = map.size,
    val state: DownloadState = DownloadState.QUEUED,
    val reason: Int = 0,
) {
    val failed: Boolean get() = state == DownloadState.FAILED
    val progress: Float get() = if (total > 0) downloaded.toFloat() / total else 0f
}

/**
 * Descarga mapas Mapsforge con el DownloadManager del sistema: reanuda solo, sigue con
 * la app cerrada y puede limitarse a WiFi, sin coste de memoria para la app.
 */
class MapDownloader(private val context: Context, private val offlineMaps: OfflineMaps) {
    private val dm = context.getSystemService(DownloadManager::class.java)
    private val prefs = context.getSharedPreferences("map_downloads", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var poller: Job? = null

    private val catalogData: Pair<String, List<CatalogMap>> by lazy {
        MapCoverage.parseCatalog(context.assets.open("map_catalog.json").bufferedReader().use { it.readText() })
    }
    val catalog: List<CatalogMap> get() = catalogData.second

    private val _downloads = MutableStateFlow<List<MapDownload>>(emptyList())
    val downloads: StateFlow<List<MapDownload>> = _downloads.asStateFlow()

    /** Recupera el estado de las descargas pendientes (llamar en segundo plano al arrancar). */
    fun restore() {
        if (prefs.all.isNotEmpty() && poll()) startPolling()
    }

    /** Mapas que faltan para tener la ruta entera offline (descontando instalados y en descarga). */
    suspend fun coverage(route: Route): CoverageResult = withContext(Dispatchers.Default) {
        val installed = offlineMaps.maps.value.map { it.box }
        val pending = _downloads.value.filterNot { it.failed }.map { it.map.box }
        MapCoverage.missingFor(route.points, catalog, installed + pending)
    }

    /** Pone en cola los mapas que le falten a la ruta. Devuelve lo que se ha encolado. */
    suspend fun downloadFor(route: Route, wifiOnly: Boolean): CoverageResult {
        val c = coverage(route)
        c.missing.forEach { start(it, wifiOnly) }
        return c
    }

    /**
     * Pone en cola los mapas iniciales ([INITIAL_MAPS]) que aún no se hayan instalado nunca.
     * El resto de regiones se descargan bajo demanda (rutas o pantalla de mapas).
     */
    fun queueInitialMaps(wifiOnly: Boolean) {
        val flags = context.getSharedPreferences("map_flags", Context.MODE_PRIVATE)
        val installed = offlineMaps.maps.value.map { it.file.name }.toSet()
        for (m in catalog.filter { it.path in INITIAL_MAPS }) {
            val key = "initial:" + m.path
            if (m.fileName in installed) {
                flags.edit().putBoolean(key, true).apply()
            } else if (!flags.getBoolean(key, false)) {
                // Se reintenta en cada arranque hasta que el mapa quede instalado una vez.
                val existing = _downloads.value.firstOrNull { it.map.path == m.path }
                when {
                    existing == null -> start(m, wifiOnly)
                    existing.failed -> retry(existing, wifiOnly)
                }
            }
        }
    }

    /** Cancela y vuelve a lanzar una descarga (p. ej. tras un fallo de red o de certificado). */
    fun retry(download: MapDownload, wifiOnly: Boolean) {
        cancel(download)
        start(download.map, wifiOnly)
    }

    fun isQueued(map: CatalogMap) = _downloads.value.any { it.map.path == map.path && !it.failed }

    fun start(map: CatalogMap, wifiOnly: Boolean) {
        if (isQueued(map) || offlineMaps.maps.value.any { it.file.name == map.fileName }) return
        val request = DownloadManager.Request(Uri.parse(catalogData.first + map.path))
            .setTitle("Mapa offline: ${map.displayName}")
            .setDescription("OpenCC")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, OfflineMaps.DOWNLOAD_DIR, map.fileName + ".part")
            .setAllowedOverMetered(!wifiOnly)
            .setAllowedOverRoaming(false)
        val id = dm.enqueue(request)
        prefs.edit().putString(id.toString(), map.path).apply()
        _downloads.value = _downloads.value + MapDownload(id, map)
        startPolling()
    }

    companion object {
        private const val TAG = "OpenCC-maps"
    }

    fun cancel(download: MapDownload) {
        dm.remove(download.id)
        prefs.edit().remove(download.id.toString()).apply()
        _downloads.value = _downloads.value.filterNot { it.id == download.id }
    }

    private fun startPolling() {
        if (poller?.isActive == true) return
        poller = scope.launch {
            while (isActive) {
                val active = withContext(Dispatchers.IO) { poll() }
                if (!active) break
                delay(1500)
            }
        }
    }

    /** Consulta el estado de las descargas. Devuelve true si queda alguna en curso. */
    private fun poll(): Boolean {
        val byPath = catalog.associateBy { it.path }
        val result = mutableListOf<MapDownload>()
        for ((key, value) in prefs.all) {
            val id = key.toLongOrNull() ?: continue
            val map = byPath[value as? String] ?: continue
            val cursor = dm.query(DownloadManager.Query().setFilterById(id))
            if (cursor == null || !cursor.moveToFirst()) {
                cursor?.close()
                prefs.edit().remove(key).apply()
                continue
            }
            cursor.use { c ->
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)).takeIf { it > 0 } ?: map.size
                val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        prefs.edit().remove(key).apply()
                        val part = File(context.getExternalFilesDir(OfflineMaps.DOWNLOAD_DIR), map.fileName + ".part")
                        if (offlineMaps.install(part, map.fileName)) {
                            context.getSharedPreferences("map_flags", Context.MODE_PRIVATE)
                                .edit().putBoolean("initial:" + map.path, true).apply()
                        }
                    }
                    else -> {
                        val state = when (status) {
                            DownloadManager.STATUS_FAILED -> DownloadState.FAILED
                            DownloadManager.STATUS_RUNNING -> DownloadState.RUNNING
                            DownloadManager.STATUS_PAUSED -> when (reason) {
                                DownloadManager.PAUSED_QUEUED_FOR_WIFI -> DownloadState.WAITING_WIFI
                                DownloadManager.PAUSED_WAITING_FOR_NETWORK -> DownloadState.WAITING_NETWORK
                                else -> DownloadState.RETRYING
                            }
                            else -> DownloadState.QUEUED
                        }
                        // Los fallos se quedan en la lista (persistidos) hasta reintentar o quitar.
                        Log.i(TAG, "${map.path}: estado=$state status=$status reason=$reason $done/$total")
                        result += MapDownload(id, map, done, total, state, reason)
                    }
                }
            }
        }
        _downloads.value = result
        return result.any { !it.failed }
    }
}
