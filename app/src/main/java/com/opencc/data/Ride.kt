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
import com.opencc.core.route.RoadRouting
import com.opencc.core.route.RoutePoint
import com.opencc.core.route.RouteProgress
import com.opencc.core.route.RouteTracker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LatLon(val lat: Double, val lon: Double)

/** Satélites que ve el GPS ([visible] con señal) y los que usa para la posición. */
data class Satellites(val used: Int, val visible: Int)

/** Tramo por carretera desde donde está el ciclista hasta el inicio de la ruta. */
data class Approach(val display: List<LatLon>, val remaining: Double)

/**
 * Estado central de la salida en curso. Lo alimenta [com.opencc.recording.RecordingService]
 * y lo observa la interfaz.
 */
/** Distancia (m) al inicio a partir de la cual se ofrece la ruta hasta él. */
private const val APPROACH_MIN_DISTANCE = 150.0
/** Duración mínima (ms) para guardar una salida sin distancia. */
private const val MIN_SAVED_MS = 10_000L
/** A menos de esta distancia (m) del inicio o de la ruta se da por llegado. */
private const val APPROACH_ARRIVED = 30.0

object Ride {
    private lateinit var store: ActivityStore
    private lateinit var settings: SettingsRepository

    private val recorder = RideRecorder()
    private val fusion = AltitudeFusion()
    private var tracker: RouteTracker? = null
    private var approachTracker: RouteTracker? = null
    private var smoothedBaro: Double? = null
    private var smoothedGpsAlt: Double? = null

    private val _snapshot = MutableStateFlow(RideSnapshot())
    val snapshot: StateFlow<RideSnapshot> = _snapshot.asStateFlow()

    private val _route = MutableStateFlow<Route?>(null)
    val route: StateFlow<Route?> = _route.asStateFlow()

    private val _progress = MutableStateFlow<RouteProgress?>(null)
    val progress: StateFlow<RouteProgress?> = _progress.asStateFlow()

    private val _approach = MutableStateFlow<Approach?>(null)
    /** Ruta hasta el inicio mientras se va hacia él; null si no hay. */
    val approach: StateFlow<Approach?> = _approach.asStateFlow()

    private val _approachComputing = MutableStateFlow(false)
    val approachComputing: StateFlow<Boolean> = _approachComputing.asStateFlow()

    private val track = ArrayList<LatLon>()
    private val _trackVersion = MutableStateFlow(0)
    /** Cambia cada vez que se añade un punto al track grabado. */
    val trackVersion: StateFlow<Int> = _trackVersion.asStateFlow()

    val hasBarometer: Boolean get() = fusion.hasBarometer

    private val _satellites = MutableStateFlow<Satellites?>(null)
    /** Estado de los satélites mientras el GPS está activo; null si está apagado. */
    val satellites: StateFlow<Satellites?> = _satellites.asStateFlow()

    fun onSatellites(value: Satellites?) {
        _satellites.value = value
    }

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
        setApproach(null)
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
        updateRoute(loc.latitude, loc.longitude)
        publish()
    }

    // ---------- Ruta hasta el inicio ----------

    /**
     * True si tiene sentido calcular cómo llegar al inicio: hay ruta y posición, se está lejos
     * de la salida y fuera del trazado (si ya se está sobre la ruta, se sigue desde ahí).
     */
    fun needsApproach(): Boolean {
        val r = _route.value ?: return false
        val s = _snapshot.value
        val lat = s.lat ?: return false
        val lon = s.lon ?: return false
        val start = r.points.first()
        val p = _progress.value
        return Geo.distance(lat, lon, start.lat, start.lon) > APPROACH_MIN_DISTANCE &&
            (p == null || p.distanceFromRoute > settings.current.offRouteMeters)
    }

    /** Calcula con BRouter la ruta hasta el inicio. Devuelve un mensaje de error, o null si ha ido bien. */
    suspend fun routeToStart(brouter: BRouter): String? {
        val r = _route.value ?: return "No hay ninguna ruta activa"
        val s = _snapshot.value
        if (s.lat == null || s.lon == null) return "Esperando señal GPS"
        if (_approachComputing.value) return null
        _approachComputing.value = true
        try {
            return when (val res = brouter.route(listOf(RoutePoint(s.lat, s.lon), r.points.first()))) {
                is RoadRouting.Result.Ok -> {
                    // La ruta puede haber cambiado mientras se calculaba.
                    if (_route.value === r) setApproach(res.points)
                    null
                }
                is RoadRouting.Result.Error -> res.message
            }
        } finally {
            _approachComputing.value = false
        }
    }

    /** Actualiza el avance sobre la ruta y, si se va hacia el inicio, sobre ese tramo. */
    private fun updateRoute(lat: Double, lon: Double) {
        val t = tracker
        val main = t?.update(lat, lon)
        if (t != null && main != null && approachTracker != null) {
            // Yendo al inicio, el camino puede pasar por encima de la ruta (el final de un
            // circuito, por ejemplo): eso no es recorrerla. El seguidor no guarda estado hasta
            // llegar y se muestra la ruta entera por delante.
            t.reset()
            _progress.value = main.copy(
                distanceAlong = 0.0,
                remainingDistance = t.route.totalDistance,
                remainingAscent = t.route.totalAscent,
                segmentIndex = 0,
            )
        } else {
            _progress.value = main
        }
        updateApproach(lat, lon, main)
    }

    @Synchronized
    fun setApproach(points: List<RoutePoint>?) {
        approachTracker = points?.takeIf { it.size >= 2 }?.let { RouteTracker(Route("Hasta el inicio", it)) }
        _approach.value = approachTracker?.let { t ->
            Approach(t.displayPoints.map { LatLon(it.lat, it.lon) }, t.route.totalDistance)
        }
        val s = _snapshot.value
        if (s.lat != null && s.lon != null) updateRoute(s.lat, s.lon)
    }

    private fun updateApproach(lat: Double, lon: Double, main: RouteProgress?) {
        val t = approachTracker ?: return
        val p = t.update(lat, lon)
        // Se da por llegado al alcanzar el inicio, o si el ciclista deja el camino propuesto y
        // entra en la ruta por otro sitio (decide unirse a ella a mitad).
        val start = tracker?.route?.points?.firstOrNull()
        val arrived = p.remainingDistance < APPROACH_ARRIVED ||
            (start != null && Geo.distance(lat, lon, start.lat, start.lon) < APPROACH_ARRIVED)
        val joinedElsewhere = p.offRoute && main != null && main.distanceFromRoute < APPROACH_ARRIVED
        if (arrived || joinedElsewhere) {
            approachTracker = null
            _approach.value = null
            // Desde la salida se empieza por el principio (en un circuito, inicio y final coinciden).
            if (arrived) tracker?.let { _progress.value = it.update(lat, lon) }
        } else {
            _approach.value = _approach.value?.copy(remaining = p.remainingDistance)
        }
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

    /**
     * Termina la salida. Si [save] es false se descarta. Se guarda aunque no haya distancia
     * (sin GPS, rodillo con sensores) siempre que haya durado algo; solo se tira un inicio
     * accidental de pocos segundos.
     */
    @Synchronized
    fun stop(save: Boolean): ActivitySummary? {
        if (recorder.status == RideStatus.IDLE) return null
        val now = System.currentTimeMillis()
        val final = recorder.stop(now)
        var summary: ActivitySummary? = null
        if (save && (final.distance > 0 || final.elapsedMs >= MIN_SAVED_MS)) {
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
