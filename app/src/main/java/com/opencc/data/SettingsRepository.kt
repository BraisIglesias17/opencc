package com.opencc.data

import android.content.Context
import com.opencc.core.RecorderConfig
import com.opencc.ui.DEFAULT_PAGES
import com.opencc.ui.DataField
import com.opencc.ui.DataPage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val autoPause: Boolean = true,
    val autoPauseKmh: Float = 3.0f,
    val autoLapKm: Float = 0f,
    val wheelCircumferenceMm: Int = 2105,
    val darkTheme: Boolean = true,
    val keepScreenOn: Boolean = true,
    val offRouteAlert: Boolean = true,
    val offRouteMeters: Int = 50,
    /** Usar mapas offline (Mapsforge) cuando haya alguno instalado. */
    val offlineMaps: Boolean = true,
    /** Descargar automáticamente el mapa offline que necesite cada ruta importada. */
    val mapAutoDownload: Boolean = true,
    /** Descargar mapas solo con WiFi. */
    val mapWifiOnly: Boolean = true,
    val pages: List<DataPage> = DEFAULT_PAGES,
    val activeRoute: String? = null,
    val sensors: Set<String> = emptySet(),
) {
    fun recorderConfig() = RecorderConfig(
        autoPause = autoPause,
        autoPauseSpeed = autoPauseKmh / 3.6,
        autoLapDistance = autoLapKm * 1000.0,
    )
}

/** Ajustes persistidos en SharedPreferences y expuestos como flujo observable. */
class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()
    val current: AppSettings get() = _settings.value

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        save(next)
        _settings.value = next
    }

    private fun load(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            autoPause = prefs.getBoolean("autoPause", d.autoPause),
            autoPauseKmh = prefs.getFloat("autoPauseKmh", d.autoPauseKmh),
            autoLapKm = prefs.getFloat("autoLapKm", d.autoLapKm),
            wheelCircumferenceMm = prefs.getInt("wheelMm", d.wheelCircumferenceMm),
            darkTheme = prefs.getBoolean("darkTheme", d.darkTheme),
            keepScreenOn = prefs.getBoolean("keepScreenOn", d.keepScreenOn),
            offRouteAlert = prefs.getBoolean("offRouteAlert", d.offRouteAlert),
            offRouteMeters = prefs.getInt("offRouteMeters", d.offRouteMeters),
            offlineMaps = prefs.getBoolean("offlineMaps", d.offlineMaps),
            mapAutoDownload = prefs.getBoolean("mapAutoDownload", d.mapAutoDownload),
            mapWifiOnly = prefs.getBoolean("mapWifiOnly", d.mapWifiOnly),
            pages = prefs.getString("pages", null)?.let(::decodePages) ?: d.pages,
            activeRoute = prefs.getString("activeRoute", null),
            sensors = prefs.getStringSet("sensors", null)?.toSet() ?: d.sensors,
        )
    }

    private fun save(s: AppSettings) {
        prefs.edit()
            .putBoolean("autoPause", s.autoPause)
            .putFloat("autoPauseKmh", s.autoPauseKmh)
            .putFloat("autoLapKm", s.autoLapKm)
            .putInt("wheelMm", s.wheelCircumferenceMm)
            .putBoolean("darkTheme", s.darkTheme)
            .putBoolean("keepScreenOn", s.keepScreenOn)
            .putBoolean("offRouteAlert", s.offRouteAlert)
            .putInt("offRouteMeters", s.offRouteMeters)
            .putBoolean("offlineMaps", s.offlineMaps)
            .putBoolean("mapAutoDownload", s.mapAutoDownload)
            .putBoolean("mapWifiOnly", s.mapWifiOnly)
            .putString("pages", encodePages(s.pages))
            .putString("activeRoute", s.activeRoute)
            .putStringSet("sensors", s.sensors)
            .apply()
    }

    companion object {
        /** Formato: "Título:CAMPO,CAMPO|Título:CAMPO". */
        fun encodePages(pages: List<DataPage>) =
            pages.joinToString("|") { p -> p.title.replace(Regex("[|:]"), " ") + ":" + p.fields.joinToString(",") { it.name } }

        fun decodePages(s: String): List<DataPage>? = runCatching {
            s.split("|").map { page ->
                val (title, fields) = page.split(":", limit = 2)
                DataPage(title, fields.split(",").filter { it.isNotBlank() }.map { DataField.valueOf(it) })
            }.filter { it.fields.isNotEmpty() }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
}
