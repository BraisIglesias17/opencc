package com.opencc

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.opencc.data.ActivityStore
import com.opencc.data.BRouter
import com.opencc.data.MapDownloader
import com.opencc.data.OfflineMaps
import com.opencc.data.Ride
import com.opencc.data.SettingsRepository
import com.opencc.sensors.BleSensorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.osmdroid.config.Configuration
import org.osmdroid.mapsforge.MapsForgeTileSource
import java.io.File

class OpenCCApp : Application() {
    lateinit var store: ActivityStore
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var ble: BleSensorManager
        private set
    lateinit var offlineMaps: OfflineMaps
        private set
    lateinit var mapDownloader: MapDownloader
        private set
    /** Rutas por carretera con la app BRouter (si está instalada). */
    val brouter by lazy { BRouter(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        store = ActivityStore(filesDir)
        settings = SettingsRepository(this)
        ble = BleSensorManager(this).apply {
            wheelCircumferenceM = settings.current.wheelCircumferenceMm / 1000.0
        }

        Configuration.getInstance().apply {
            userAgentValue = "OpenCC/${BuildConfig.VERSION_NAME} (Android)"
            osmdroidBasePath = File(filesDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "osmdroid-tiles")
            // Ajustado a móviles modestos: caché de teselas online acotada y pocos hilos.
            tileFileSystemCacheMaxBytes = 100L * 1024 * 1024
            tileFileSystemCacheTrimBytes = 80L * 1024 * 1024
            tileFileSystemThreads = 2
            tileDownloadThreads = 2
        }
        // Render de mapas vectoriales offline (Mapsforge).
        AndroidGraphicFactory.createInstance(this)
        MapsForgeTileSource.createInstance(this)
        offlineMaps = OfflineMaps(this)
        mapDownloader = MapDownloader(this, offlineMaps)
        // Antes de que se pueda iniciar otra: si quedó una salida a medias (cierre inesperado),
        // se guarda ya. Hacerlo en segundo plano dejaba una carrera con el botón INICIAR, que
        // podía borrar el fichero de la salida nueva. Solo ocurre tras un cierre, así que es raro.
        store.recoverUnfinished()
        Ride.init(store, settings)

        // Trabajo de arranque fuera del hilo principal para que la app abra rápido.
        appScope.launch(Dispatchers.IO) {
            offlineMaps.refresh()
            mapDownloader.restore()
            mapDownloader.queueInitialMaps(settings.current.mapWifiOnly)
        }

        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_RIDE, "Grabación de actividad", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    companion object {
        const val CHANNEL_RIDE = "ride"
        lateinit var instance: OpenCCApp
            private set
    }
}
