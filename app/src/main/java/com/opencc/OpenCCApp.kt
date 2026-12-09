package com.opencc

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.opencc.data.ActivityStore
import com.opencc.data.Ride
import com.opencc.data.SettingsRepository
import com.opencc.sensors.BleSensorManager
import org.osmdroid.config.Configuration
import java.io.File

class OpenCCApp : Application() {
    lateinit var store: ActivityStore
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var ble: BleSensorManager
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
        }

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
