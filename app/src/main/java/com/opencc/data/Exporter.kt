package com.opencc.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.opencc.core.ActivitySummary
import com.opencc.core.io.GpxWriter
import com.opencc.core.io.TcxWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class ExportFormat(val extension: String, val mime: String) {
    GPX("gpx", "application/gpx+xml"),
    TCX("tcx", "application/vnd.garmin.tcx+xml"),
}

object Exporter {
    /** Genera el fichero y abre el menú de compartir de Android (Strava, Drive, email…). */
    suspend fun share(context: Context, store: ActivityStore, summary: ActivitySummary, format: ExportFormat) {
        val file = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            val safe = summary.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(60)
            val f = File(dir, "$safe.${format.extension}")
            val points = store.points(summary.id)
            f.bufferedWriter().use { w ->
                when (format) {
                    ExportFormat.GPX -> GpxWriter.write(w, summary.name, summary.startTime, points)
                    ExportFormat.TCX -> TcxWriter.write(w, summary, points)
                }
            }
            f
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(format.mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, summary.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Con ClipData el permiso de lectura llega también al menú de compartir (vista previa).
        send.clipData = ClipData.newRawUri(file.name, uri)
        val chooser = Intent.createChooser(send, "Exportar ${format.name}")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        chooser.clipData = send.clipData
        context.startActivity(chooser)
    }
}
