package com.opencc.data

import android.hardware.SensorManager
import android.location.Location
import android.os.Build
import com.opencc.core.ActivitySummary
import com.opencc.core.AltitudeFusion
import com.opencc.core.Geo
import com.opencc.core.Nmea
import com.opencc.core.LocationSample
import com.opencc.core.RideRecorder
import com.opencc.core.RideSnapshot
import com.opencc.core.RideStatus
import com.opencc.core.SensorValues
import com.opencc.core.route.Route
import com.opencc.core.route.RouteProgress
import com.opencc.core.route.RouteTracker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LatLon(val lat: Double, val lon: Double)

/**
 * Estado central de la salida en curso. Lo alimenta [com.opencc.recording.RecordingService]
 * y lo observa la interfaz.
 */
object Ride {
    private lateinit var store: ActivityStore
    private lateinit var settings: SettingsRepository

    private val recorder = RideRecorder()
    private val fusion = AltitudeFusion()
    private var tracker: RouteTracker? = null
    private var smoothedBaro: Double? = null
    private var smoothedGpsAlt: Double? = null

    private val _snapshot = MutableStateFlow(RideSnapshot())
    val snapshot: StateFlow<RideSnapshot> = _snapshot.asStateFlow()

    private val _route = MutableStateFlow<Route?>(null)
    val route: StateFlow<Route?> = _route.asStateFlow()

    private val _progress = MutableStateFlow<RouteProgress?>(null)
    val progress: StateFlow<RouteProgress?> = _progress.asStateFlow()

    private val track = ArrayList<LatLon>()
    private val _trackVersion = MutableStateFlow(0)
    /** Cambia cada vez que se añade un punto al track grabado. */
    val trackVersion: StateFlow<Int> = _trackVersion.asStateFlow()

    val hasBarometer: Boolean get() = fusion.hasBarometer

    /** Separación del geoide (m) leída de las sentencias NMEA GGA del chip GPS. */
    @Volatile
    var geoidSeparation: Double? = null
        private set

    fun onNmea(sentence: String) {
        Nmea.ggaGeoidSeparation(sentence)?.let { geoidSeparation = it }
    }

    /** El servicio indica si el móvil tiene barómetro: sin él, el umbral de desnivel es mayor. */
    @Volatile
    private var barometerAvailable = false

    fun setBarometerAvailable(available: Boolean) {
        barometerAvailable = available
        applySettings(settings.current)
    }

    fun init(store: ActivityStore, settings: SettingsRepository) {
        this.store = store
        this.settings = settings
        applySettings(settings.current)
        settings.current.activeRoute?.let { setRoute(it, persist = false) }
    }

    @Synchronized
    fun applySettings(s: AppSettings) {
        recorder.config = s.recorderConfig().copy(elevationThreshold = if (barometerAvailable) 2.0 else 5.0)
        tracker?.offRouteThreshold = s.offRouteMeters.toDouble()
    }

    @Synchronized
    fun setRoute(fileName: String?, persist: Boolean = true) {
        val r = fileName?.let { store.loadRoute(it) }
        tracker = r?.let { RouteTracker(it, settings.current.offRouteMeters.toDouble()) }
        routeDisplay = tracker?.displayPoints?.map { LatLon(it.lat, it.lon) }
        _route.value = r
        _progress.value = null
        if (persist) settings.update { it.copy(activeRoute = if (r != null) fileName else null) }
        val s = _snapshot.value
        if (tracker != null && s.lat != null && s.lon != null) _progress.value = tracker!!.update(s.lat, s.lon)
    }

    /** Puntos simplificados de la ruta activa para dibujar en el mapa. */
    @Volatile
    var routeDisplay: List<LatLon>? = null
        private set

    fun trackCopy(): List<LatLon> = synchronized(track) { ArrayList(track) }

    @Synchronized
    fun onLocation(loc: Location) {
        val gpsAlt: Double? = when {
            Build.VERSION.SDK_INT >= 34 && loc.hasMslAltitude() -> loc.mslAltitudeMeters
            // Altura elipsoidal → nivel del mar con la separación del geoide que da el propio chip.
            loc.hasAltitude() -> loc.altitude - (geoidSeparation ?: 0.0)
            else -> null
        }
        val vAcc = if (loc.hasVerticalAccuracy()) loc.verticalAccuracyMeters.toDouble() else null
        gpsAlt?.let {
            fusion.onGps(it, vAcc)
            // Sin barómetro la altitud GPS es ruidosa (±10 m): se suaviza más.
            smoothedGpsAlt = smoothedGpsAlt?.let { s -> s + 0.1 * (it - s) } ?: it
        }
        val sample = LocationSample(
            time = System.currentTimeMillis(),
            lat = loc.latitude,
            lon = loc.longitude,
            altitude = if (fusion.hasBarometer) fusion.altitude(gpsAlt) else smoothedGpsAlt,
            gainAltitude = fusion.barometricAltitude ?: smoothedGpsAlt,
            speed = if (loc.hasSpeed()) loc.speed.toDouble() else null,
            accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null,
            bearing = if (loc.hasBearing()) loc.bearing.toDouble() else null,
        )
        val point = recorder.onLocation(sample)
        if (point != null) {
            store.append(point)
            // Para el mapa solo se guardan puntos separados al menos 10 m: menos memoria y render.
            val added = synchronized(track) {
                val lastShown = track.lastOrNull()
                if (lastShown == null || Geo.distance(lastShown.lat, lastShown.lon, point.lat, point.lon) >= 10.0) {
                    track += LatLon(point.lat, point.lon)
                    true
                } else false
            }
            if (added) _trackVersion.value++
        }
        tracker?.let { _progress.value = it.update(loc.latitude, loc.longitude) }
        publish()
    }

    @Synchronized
    fun onPressure(hPa: Float) {
        val alt = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, hPa).toDouble()
        val s = smoothedBaro?.let { it + 0.1 * (alt - it) } ?: alt
        smoothedBaro = s
        fusion.onBarometer(s)
    }

    @Synchronized
    fun onSensors(values: SensorValues) {
        recorder.onSensors(values, System.currentTimeMillis())
    }

    @Synchronized
    fun tick() {
        recorder.tick(System.currentTimeMillis())
        publish()
    }

    @Synchronized
    fun start() {
        if (recorder.status != RideStatus.IDLE) return
        val now = System.currentTimeMillis()
        recorder.start(now)
        store.beginCurrent(now)
        synchronized(track) { track.clear() }
        _trackVersion.value++
        tracker?.reset()
        publish()
    }

    @Synchronized
    fun pause() { recorder.pause(System.currentTimeMillis()); publish() }

    @Synchronized
    fun resume() { recorder.resume(System.currentTimeMillis()); publish() }

    @Synchronized
    fun lap() { recorder.lap(System.currentTimeMillis()); publish() }

    /** Termina la salida. Si [save] es false se descarta. */
    @Synchronized
    fun stop(save: Boolean): ActivitySummary? {
        if (recorder.status == RideStatus.IDLE) return null
        val now = System.currentTimeMillis()
        val final = recorder.stop(now)
        var summary: ActivitySummary? = null
        if (save && final.distance > 0) {
            val start = final.startTime ?: now
            summary = ActivitySummary.fromSnapshot(ActivityStore.newId(start), ActivityStore.defaultName(start), final, now)
            store.finishCurrent(summary)
        } else {
            store.discardCurrent()
        }
        publish()
        return summary
    }

    private fun publish() {
        _snapshot.value = recorder.snapshot()
    }
}
