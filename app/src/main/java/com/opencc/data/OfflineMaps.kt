package com.opencc.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import com.opencc.core.maps.CatalogMap
import com.opencc.core.maps.GeoBox
import org.mapsforge.map.reader.MapFile
import java.io.File

data class OfflineMap(val file: File, val sizeBytes: Long, val box: GeoBox) {
    /** "europe_spain_galicia.map" -> "Galicia". */
    val name: String get() = CatalogMap.prettyName(file.name.substringAfterLast('_'))
}

/**
 * Mapas vectoriales offline en formato Mapsforge (.map), guardados en files/maps.
 * Se renderizan en el propio dispositivo, sin conexión.
 */
class OfflineMaps(private val context: Context) {
    private val dir = File(context.filesDir, "maps").apply { mkdirs() }

    /** Vacío hasta el primer [refresh] (se hace en segundo plano al arrancar). */
    private val _maps = MutableStateFlow<List<OfflineMap>>(emptyList())
    val maps: StateFlow<List<OfflineMap>> = _maps.asStateFlow()

    fun refresh() {
        _maps.value = scan()
    }

    private fun scan(): List<OfflineMap> = dir.listFiles { f -> f.extension.equals("map", true) }
        .orEmpty()
        .mapNotNull(::read)
        .sortedBy { it.name }

    private fun read(f: File): OfflineMap? = runCatching {
        val mf = MapFile(f)
        try {
            val b = mf.boundingBox()
            OfflineMap(f, f.length(), GeoBox(b.minLatitude, b.minLongitude, b.maxLatitude, b.maxLongitude))
        } finally {
            mf.close()
        }
    }.getOrNull()

    /**
     * Copia un .map elegido por el usuario al almacenamiento de la app y lo valida.
     * [onProgress] recibe la fracción copiada (0..1, o -1 si no se conoce el tamaño).
     */
    suspend fun import(uri: Uri, onProgress: (Float) -> Unit): Result<OfflineMap> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            var name = "mapa.map"
            var size = -1L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
            require(name.endsWith(".map", ignoreCase = true)) { "El fichero debe ser un mapa Mapsforge (.map)" }
            val safe = name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_")
            val tmp = File(dir, "$safe.part")
            resolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    var copied = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        copied += n
                        if (copied - lastReport > 1_000_000) {
                            lastReport = copied
                            withContext(Dispatchers.Main) { onProgress(if (size > 0) copied.toFloat() / size else -1f) }
                        }
                    }
                }
            } ?: error("No se pudo leer el fichero")
            val target = File(dir, safe)
            val parsed = read(tmp) ?: run {
                tmp.delete()
                error("El fichero no es un mapa Mapsforge válido")
            }
            target.delete()
            check(tmp.renameTo(target)) { "No se pudo guardar el mapa" }
            _maps.value = scan()
            parsed.copy(file = target)
        }
    }

    /** Instala un mapa descargado (lo valida y lo mueve a la carpeta de mapas). */
    fun install(downloaded: File, fileName: String): Boolean {
        val ok = read(downloaded) != null
        if (ok) {
            val target = File(dir, fileName)
            target.delete()
            if (!downloaded.renameTo(target)) {
                downloaded.copyTo(target, overwrite = true)
                downloaded.delete()
            }
        } else {
            downloaded.delete()
        }
        _maps.value = scan()
        return ok
    }

    fun delete(map: OfflineMap) {
        map.file.delete()
        _maps.value = scan()
    }

    val totalBytes: Long get() = _maps.value.sumOf { it.sizeBytes }

    companion object {
        /** Subcarpeta (almacenamiento externo de la app) donde el DownloadManager deja los mapas. */
        const val DOWNLOAD_DIR = "map-downloads"
    }
}
