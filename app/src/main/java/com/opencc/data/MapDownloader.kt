package com.opencc.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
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

data class MapDownload(
    val id: Long,
    val map: CatalogMap,
    val downloaded: Long = 0,
    val total: Long = map.size,
    val waitingForWifi: Boolean = false,
    val failed: Boolean = false,
) {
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

    init {
        if (prefs.all.isNotEmpty()) startPolling()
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
     * La primera vez que se abre la app pone en cola los mapas iniciales ([INITIAL_MAPS]).
     * El resto de regiones se descargan bajo demanda (rutas o pantalla de mapas).
     */
    fun queueInitialMaps(wifiOnly: Boolean) {
        val flags = context.getSharedPreferences("map_flags", Context.MODE_PRIVATE)
        if (flags.getBoolean("initialQueued", false)) return
        catalog.filter { it.path in INITIAL_MAPS }.forEach { start(it, wifiOnly) }
        flags.edit().putBoolean("initialQueued", true).apply()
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
                        offlineMaps.install(part, map.fileName)
                    }
                    DownloadManager.STATUS_FAILED -> {
                        prefs.edit().remove(key).apply()
                        dm.remove(id)
                        result += MapDownload(id, map, done, total, failed = true)
                    }
                    else -> result += MapDownload(
                        id, map, done, total,
                        waitingForWifi = status == DownloadManager.STATUS_PAUSED &&
                            reason == DownloadManager.PAUSED_QUEUED_FOR_WIFI,
                    )
                }
            }
        }
        _downloads.value = result
        return result.any { !it.failed }
    }
}
