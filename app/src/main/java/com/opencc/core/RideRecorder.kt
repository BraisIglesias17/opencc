package com.opencc.core

import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** Velocidad (m/s) por debajo de la cual se considera que se está parado. */
private const val STILL_SPEED = 0.3

enum class RideStatus { IDLE, RECORDING, PAUSED }

data class RecorderConfig(
    val autoPause: Boolean = true,
    /** Por debajo de esta velocidad (m/s) se considera detenido. */
    val autoPauseSpeed: Double = 1.0,
    /** Fijos GPS con precisión peor que esta (m) no suman distancia. */
    val maxAccuracy: Double = 30.0,
    /** Vuelta automática cada X metros (0 = desactivada). */
    val autoLapDistance: Double = 0.0,
    /** Umbral de histéresis del desnivel (m). */
    val elevationThreshold: Double = 3.0,
    /** Saltos de posición que implican más de esta velocidad (m/s) se descartan (fijos obsoletos). */
    val maxPlausibleSpeed: Double = 35.0,
)

/** Muestra de localización ya preparada (altitud fusionada). */
data class LocationSample(
    val time: Long,
    val lat: Double,
    val lon: Double,
    /** Altitud absoluta a mostrar. */
    val altitude: Double? = null,
    /** Altitud usada para el desnivel (barométrica relativa si existe). */
    val gainAltitude: Double? = null,
    val speed: Double? = null,
    val accuracy: Double? = null,
    val bearing: Double? = null,
)

/** Valores instantáneos de los sensores externos (null = sin dato). */
data class SensorValues(
    val heartRate: Int? = null,
    val cadence: Int? = null,
    val power: Int? = null,
    /** Velocidad del sensor de rueda (m/s). */
    val speed: Double? = null,
)

data class LapStats(
    val index: Int = 0,
    val startTime: Long = 0,
    val endTime: Long = 0,
    val movingMs: Long = 0,
    val distance: Double = 0.0,
    val ascent: Double = 0.0,
    val maxSpeed: Double = 0.0,
    val avgHeartRate: Int? = null,
    val avgCadence: Int? = null,
    val avgPower: Int? = null,
) {
    val avgSpeed: Double? get() = if (movingMs > 0) distance / (movingMs / 1000.0) else null
}

data class RideSnapshot(
    val status: RideStatus = RideStatus.IDLE,
    val autoPaused: Boolean = false,
    val startTime: Long? = null,
    val elapsedMs: Long = 0,
    val movingMs: Long = 0,
    val distance: Double = 0.0,
    val speed: Double? = null,
    val maxSpeed: Double = 0.0,
    val altitude: Double? = null,
    val ascent: Double = 0.0,
    val descent: Double = 0.0,
    /** Pendiente en % (positivo = subida). */
    val grade: Double? = null,
    val heartRate: Int? = null,
    val avgHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
    val cadence: Int? = null,
    val avgCadence: Int? = null,
    val maxCadence: Int? = null,
    val power: Int? = null,
    val power3s: Int? = null,
    val avgPower: Int? = null,
    val maxPower: Int? = null,
    val normalizedPower: Int? = null,
    val lap: LapStats = LapStats(),
    val laps: List<LapStats> = emptyList(),
    val lat: Double? = null,
    val lon: Double? = null,
    val accuracy: Double? = null,
    val bearing: Double? = null,
    val lastFixTime: Long? = null,
) {
    val avgSpeed: Double? get() = if (movingMs > 0) distance / (movingMs / 1000.0) else null
}

/** Media ponderada por tiempo. */
private class TimeAverage(private val skipZeros: Boolean = false) {
    private var sum = 0.0
    private var time = 0.0
    var max = 0
        private set

    fun add(value: Int?, dtSeconds: Double) {
        if (value == null || dtSeconds <= 0) return
        if (value > max) max = value
        if (skipZeros && value == 0) return
        sum += value * dtSeconds
        time += dtSeconds
    }

    val average: Int? get() = if (time > 0) (sum / time).roundToInt() else null
}

private class LapAccumulator(val index: Int, val startTime: Long, val startDistance: Double, val startAscent: Double) {
    var movingMs = 0L
    var maxSpeed = 0.0
    val hr = TimeAverage()
    val cadence = TimeAverage(skipZeros = true)
    val power = TimeAverage()

    fun stats(endTime: Long, distance: Double, ascent: Double) = LapStats(
        index = index,
        startTime = startTime,
        endTime = endTime,
        movingMs = movingMs,
        distance = distance - startDistance,
        ascent = ascent - startAscent,
        maxSpeed = maxSpeed,
        avgHeartRate = hr.average,
        avgCadence = cadence.average,
        avgPower = power.average,
    )
}

/**
 * Motor del ciclocomputador: recibe localizaciones, datos de sensores y ticks de reloj
 * y calcula todas las métricas de la actividad. Es Kotlin puro para poder testearlo.
 */
class RideRecorder(var config: RecorderConfig = RecorderConfig()) {
    var status = RideStatus.IDLE
        private set

    private var startTime: Long? = null
    private var now = 0L
    private var distance = 0.0
    private var movingMs = 0L
    private var maxSpeed = 0.0
    private var speed: Double? = null
    private var autoPaused = false
    private var last: LocationSample? = null
    private var lastFix: LocationSample? = null
    private var elevation = ElevationAccumulator(config.elevationThreshold)
    private var altitude: Double? = null

    private val gradeWindow = ArrayDeque<Pair<Double, Double>>() // (distancia, altitud)
    private var grade: Double? = null

    private var sensors = SensorValues()
    private var hr = TimeAverage()
    private var cadence = TimeAverage(skipZeros = true)
    private var power = TimeAverage()
    private val power3s = ArrayDeque<Pair<Long, Int>>()
    private val np30 = ArrayDeque<Int>()
    private var npSum = 0.0
    private var npCount = 0

    private val laps = mutableListOf<LapStats>()
    private var lap = LapAccumulator(0, 0, 0.0, 0.0)

    fun start(time: Long) {
        check(status == RideStatus.IDLE) { "La actividad ya está iniciada" }
        reset()
        status = RideStatus.RECORDING
        startTime = time
        now = time
        lap = LapAccumulator(0, time, 0.0, 0.0)
    }

    fun pause(time: Long) {
        if (status != RideStatus.RECORDING) return
        now = time
        status = RideStatus.PAUSED
        last = null
    }

    fun resume(time: Long) {
        if (status != RideStatus.PAUSED) return
        now = time
        status = RideStatus.RECORDING
        last = null
    }

    /** Cierra la vuelta actual y abre una nueva. */
    fun lap(time: Long) {
        if (status == RideStatus.IDLE) return
        laps += lap.stats(time, distance, elevation.ascent)
        lap = LapAccumulator(laps.size, time, distance, elevation.ascent)
    }

    /** Finaliza la actividad y devuelve el estado final. */
    fun stop(time: Long): RideSnapshot {
        now = time
        val final = snapshot().let { it.copy(laps = it.laps + it.lap) }
        status = RideStatus.IDLE
        return final
    }

    val currentLapIndex: Int get() = lap.index

    fun onSensors(values: SensorValues, time: Long) {
        sensors = values
        values.power?.let {
            power3s.addLast(time to it)
        }
        while (power3s.isNotEmpty() && time - power3s.first().first > 3000) power3s.removeFirst()
    }

    /**
     * Procesa una localización. Devuelve el punto a guardar si se está grabando, o null.
     */
    fun onLocation(s: LocationSample): TrackPoint? {
        s.altitude?.let { altitude = it }
        val sensorSpeed = sensors.speed
        val prev = lastFix
        val derived = prev?.let {
            val dt = (s.time - it.time) / 1000.0
            if (dt !in 0.5..10.0) return@let null
            val d = Geo.distance(it.lat, it.lon, s.lat, s.lon)
            // Parado, la posición "baila" dentro del margen de error del GPS: un desplazamiento
            // menor que ese margen es ruido, no movimiento.
            val noise = max(s.accuracy ?: 0.0, it.accuracy ?: 0.0)
            if (d <= noise) 0.0 else d / dt
        }?.takeIf { it <= config.maxPlausibleSpeed }
        // Algunos receptores informan velocidad 0 aunque la posición avance: en ese caso,
        // si el fijo es preciso, se usa la velocidad calculada por desplazamiento.
        val reliableFix = (s.accuracy ?: 0.0) <= 15.0
        val gpsSpeed = when {
            s.speed == null -> derived
            derived != null && reliableFix && s.speed < config.autoPauseSpeed && derived > 2.5 * config.autoPauseSpeed -> derived
            else -> s.speed
        }
        val rawSpeed = sensorSpeed ?: gpsSpeed
        val smoothed = when {
            rawSpeed == null -> speed
            speed == null -> rawSpeed
            else -> speed!! + 0.6 * (rawSpeed - speed!!)
        }
        // Por debajo de ~1 km/h se muestra 0: evita que la cifra oscile estando parado.
        speed = smoothed?.let { if (it < STILL_SPEED) 0.0 else it }
        lastFix = s
        val prevRecorded = last

        if (status != RideStatus.RECORDING) return null
        now = max(now, s.time)
        if (s.accuracy != null && s.accuracy > config.maxAccuracy) return null

        val currentSpeed = speed ?: 0.0
        val moving = !config.autoPause || currentSpeed >= config.autoPauseSpeed
        autoPaused = !moving

        if (prevRecorded != null) {
            val dtMs = s.time - prevRecorded.time
            val d = Geo.distance(prevRecorded.lat, prevRecorded.lon, s.lat, s.lon)
            val jump = dtMs > 0 && d / (dtMs / 1000.0) > config.maxPlausibleSpeed
            if (dtMs > 0 && moving && !jump) {
                distance += d
                movingMs += dtMs
                lap.movingMs += dtMs
                if (currentSpeed > maxSpeed) maxSpeed = currentSpeed
                if (currentSpeed > lap.maxSpeed) lap.maxSpeed = currentSpeed
                val dt = dtMs / 1000.0
                hr.add(sensors.heartRate, dt); lap.hr.add(sensors.heartRate, dt)
                cadence.add(sensors.cadence, dt); lap.cadence.add(sensors.cadence, dt)
                power.add(sensors.power, dt); lap.power.add(sensors.power, dt)
            }
        }
        last = s

        (s.gainAltitude ?: s.altitude)?.let {
            // Solo cuenta desnivel en marcha (con o sin autopausa activada).
            if (currentSpeed >= config.autoPauseSpeed) elevation.add(it) else elevation.rebase(it)
        }
        s.altitude?.let { updateGrade(it) }

        if (config.autoLapDistance > 0 && distance - lap.startDistance >= config.autoLapDistance) {
            lap(s.time)
        }

        return TrackPoint(
            time = s.time,
            lat = s.lat,
            lon = s.lon,
            altitude = s.altitude,
            speed = speed,
            distance = distance,
            heartRate = sensors.heartRate,
            cadence = sensors.cadence,
            power = sensors.power,
            lap = lap.index,
        )
    }

    /** Tick de reloj (1 Hz): actualiza tiempos y potencia normalizada. */
    fun tick(time: Long) {
        if (status == RideStatus.IDLE) return
        now = max(now, time)
        if (status == RideStatus.RECORDING && !autoPaused) {
            val p = sensors.power ?: return
            np30.addLast(p)
            if (np30.size > 30) np30.removeFirst()
            if (np30.size == 30) {
                npSum += np30.average().pow(4)
                npCount++
            }
        }
    }

    private fun updateGrade(alt: Double) {
        gradeWindow.addLast(distance to alt)
        while (gradeWindow.size > 2 && distance - gradeWindow[1].first >= 100.0) gradeWindow.removeFirst()
        val first = gradeWindow.first()
        val dd = distance - first.first
        grade = if (dd >= 30.0) (alt - first.second) / dd * 100.0 else grade
    }

    fun snapshot(): RideSnapshot {
        val fix = lastFix
        return RideSnapshot(
            status = status,
            autoPaused = status == RideStatus.RECORDING && autoPaused,
            startTime = startTime,
            elapsedMs = startTime?.let { now - it } ?: 0,
            movingMs = movingMs,
            distance = distance,
            speed = speed,
            maxSpeed = maxSpeed,
            altitude = altitude,
            ascent = elevation.ascent,
            descent = elevation.descent,
            grade = grade,
            heartRate = sensors.heartRate,
            avgHeartRate = hr.average,
            maxHeartRate = hr.max.takeIf { it > 0 },
            cadence = sensors.cadence,
            avgCadence = cadence.average,
            maxCadence = cadence.max.takeIf { it > 0 },
            power = sensors.power,
            power3s = power3s.takeIf { it.isNotEmpty() }?.map { it.second }?.average()?.roundToInt(),
            avgPower = power.average,
            maxPower = power.max.takeIf { it > 0 },
            normalizedPower = if (npCount > 0) (npSum / npCount).pow(0.25).roundToInt() else null,
            lap = lap.stats(now, distance, elevation.ascent),
            laps = laps.toList(),
            lat = fix?.lat,
            lon = fix?.lon,
            accuracy = fix?.accuracy,
            bearing = fix?.bearing,
            lastFixTime = fix?.time,
        )
    }

    private fun reset() {
        startTime = null
        distance = 0.0
        movingMs = 0
        maxSpeed = 0.0
        autoPaused = false
        last = null
        elevation = ElevationAccumulator(config.elevationThreshold)
        gradeWindow.clear()
        grade = null
        power3s.clear()
        np30.clear()
        npSum = 0.0
        npCount = 0
        laps.clear()
        hr = TimeAverage()
        cadence = TimeAverage(skipZeros = true)
        power = TimeAverage()
    }
}
