package com.opencc

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.opencc.data.ActivityStore
import com.opencc.data.MapDownloader
import com.opencc.data.OfflineMaps
import com.opencc.data.Ride
import com.opencc.data.SettingsRepository
import com.opencc.sensors.BleSensorManager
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
        mapDownloader.queueInitialMaps(settings.current.mapWifiOnly)

        // Un proceso nuevo nunca tiene una salida en curso: si quedó una a medias, se guarda.
        store.recoverUnfinished()
        Ride.init(store, settings)

        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_RIDE, "Grabación de actividad", NotificationManager.IMPORTANCE_LOW)
        )
    }

    companion object {
        const val CHANNEL_RIDE = "ride"
        lateinit var instance: OpenCCApp
            private set
    }
}
