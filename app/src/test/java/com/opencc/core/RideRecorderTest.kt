package com.opencc.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideRecorderTest {
    /** ~0.0001º de latitud ≈ 11.1 m. */
    private fun sample(t: Int, i: Int, speed: Double = 11.1, alt: Double? = null) = LocationSample(
        time = t * 1000L,
        lat = 42.0 + i * 0.0001,
        lon = -8.0,
        altitude = alt,
        speed = speed,
        accuracy = 5.0,
    )

    @Test
    fun accumulatesDistanceAndMovingTime() {
        val r = RideRecorder()
        r.start(0)
        for (i in 0..100) r.onLocation(sample(i, i))
        r.tick(100_000)
        val s = r.snapshot()
        assertEquals(1112.0, s.distance, 5.0)
        assertEquals(100_000L, s.movingMs)
        assertEquals(100_000L, s.elapsedMs)
        assertEquals(11.1, s.avgSpeed!!, 0.1)
    }

    @Test
    fun autoPauseStopsMovingTime() {
        val r = RideRecorder()
        r.start(0)
        for (i in 0..10) r.onLocation(sample(i, i))
        // parado 20 s
        for (t in 11..30) r.onLocation(sample(t, 10, speed = 0.0))
        r.tick(30_000)
        val s = r.snapshot()
        assertTrue(s.autoPaused)
        assertTrue("moving=${s.movingMs}", s.movingMs in 10_000L..12_000L)
        assertEquals(30_000L, s.elapsedMs)
    }

    @Test
    fun manualPauseIgnoresLocations() {
        val r = RideRecorder()
        r.start(0)
        for (i in 0..10) r.onLocation(sample(i, i))
        r.pause(10_000)
        for (i in 11..20) assertNull(r.onLocation(sample(i, i)))
        r.resume(20_000)
        for (i in 21..30) r.onLocation(sample(i, i))
        val s = r.snapshot()
        // 10 tramos antes + 9 después (el primero tras reanudar no suma)
        assertEquals(19 * 11.12, s.distance, 3.0)
    }

    @Test
    fun zeroReportedSpeedWhileMovingUsesDerivedSpeed() {
        val r = RideRecorder()
        r.start(0)
        for (i in 0..20) r.onLocation(sample(i, i, speed = 0.0))
        val s = r.snapshot()
        assertEquals(20 * 11.12, s.distance, 3.0)
        assertEquals(11.1, s.speed!!, 0.5)
    }

    /** Datos reales del Mi A2 Lite parado en interior: velocidad 0 y saltos de hasta ~25 m con ±16 m. */
    private fun stillSamples(speed: Double?) = listOf(0.0, 3e-6, -2e-6, 6e-5, 1e-5, -9e-5, 4e-6, 2e-4, 0.0, -3e-6)
        .mapIndexed { t, dLat ->
            LocationSample(
                time = t * 1000L, lat = 40.393475 + dLat, lon = -3.760179 + dLat / 2,
                speed = speed, accuracy = if (t == 7) 45.0 else 16.0,
            )
        }

    @Test
    fun gpsJitterWhileStillShowsZeroSpeed() {
        for (reported in listOf(0.0, null, 0.2)) {
            val r = RideRecorder()
            r.start(0)
            for (s in stillSamples(reported)) {
                r.onLocation(s)
                assertEquals("velocidad GPS=$reported t=${s.time}", 0.0, r.snapshot().speed ?: 0.0, 0.0)
            }
            r.tick(10_000)
            val snap = r.snapshot()
            assertEquals(0.0, snap.distance, 0.0)
            assertEquals(0L, snap.movingMs)
            assertEquals(0.0, snap.maxSpeed, 0.0)
        }
    }

    @Test
    fun staleFixJumpIsNotCounted() {
        val r = RideRecorder()
        r.start(0)
        r.onLocation(sample(0, 500)) // posición obsoleta ~5.5 km más allá
        for (i in 1..11) r.onLocation(sample(i, i))
        assertEquals(10 * 11.12, r.snapshot().distance, 2.0)
    }

    @Test
    fun badAccuracyIsIgnored() {
        val r = RideRecorder()
        r.start(0)
        r.onLocation(sample(0, 0))
        assertNull(r.onLocation(sample(1, 50).copy(accuracy = 200.0)))
        r.onLocation(sample(2, 1))
        assertEquals(11.1, r.snapshot().distance, 0.5)
    }

    @Test
    fun ascentAndGrade() {
        val r = RideRecorder()
        r.start(0)
        // 5 % de pendiente: 0.555 m por cada 11.1 m
        for (i in 0..100) r.onLocation(sample(i, i, alt = 100.0 + i * 0.555))
        val s = r.snapshot()
        assertEquals(55.5, s.ascent, 3.0)
        assertEquals(5.0, s.grade!!, 0.3)
    }

    @Test
    fun lapsSplitDistance() {
        val r = RideRecorder()
        r.start(0)
        for (i in 0..10) r.onLocation(sample(i, i))
        r.lap(10_000)
        for (i in 11..30) r.onLocation(sample(i, i))
        val s = r.snapshot()
        assertEquals(1, s.laps.size)
        assertEquals(111.2, s.laps[0].distance, 1.0)
        assertEquals(1, s.lap.index)
        assertEquals(222.4, s.lap.distance, 2.0)
        val final = r.stop(30_000)
        assertEquals(2, final.laps.size)
        assertEquals(RideStatus.IDLE, r.status)
    }

    @Test
    fun autoLap() {
        val r = RideRecorder(RecorderConfig(autoLapDistance = 100.0))
        r.start(0)
        for (i in 0..45) r.onLocation(sample(i, i))
        assertEquals(5, r.snapshot().laps.size)
    }

    @Test
    fun sensorAveragesAndNormalizedPower() {
        val r = RideRecorder()
        r.start(0)
        for (i in 0..60) {
            val p = if (i < 30) 100 else 300
            r.onSensors(SensorValues(heartRate = 140, cadence = if (i == 40) 110 else 90, power = p), i * 1000L)
            r.onLocation(sample(i, i))
            r.tick(i * 1000L)
        }
        val s = r.snapshot()
        assertEquals(140, s.avgHeartRate)
        assertEquals(90.0, s.avgCadence!!.toDouble(), 1.0)
        assertEquals(110, s.maxCadence)
        // El resumen guardado conserva la cadencia máxima.
        assertEquals(110, ActivitySummary.fromSnapshot("id", "n", r.stop(61_000), 61_000).maxCadence)
        assertEquals(200.0, s.avgPower!!.toDouble(), 5.0)
        assertEquals(300, s.maxPower)
        assertTrue("NP ${s.normalizedPower} >= avg", s.normalizedPower!! >= s.avgPower!!)
        assertEquals(300, s.power3s)
    }

    @Test
    fun altitudeDriftWhileStoppedIsNotElevation() {
        val r = RideRecorder()
        r.start(0)
        // Parado: la altitud GPS baja 40 m mientras se estabiliza.
        for (i in 0..40) r.onLocation(LocationSample(i * 1000L, 42.0, -8.0, altitude = 727.0 - i, speed = 0.0, accuracy = 5.0))
        assertEquals(0.0, r.snapshot().ascent, 0.01)
        assertEquals(0.0, r.snapshot().descent, 0.01)
        // En marcha una subida real sí cuenta, desde la altitud a la que se arrancó.
        for (i in 41..80) r.onLocation(LocationSample(i * 1000L, 42.0 + (i - 40) * 0.00005, -8.0, altitude = 687.0 + (i - 40) * 0.5, speed = 5.5, accuracy = 5.0))
        assertEquals(20.0, r.snapshot().ascent, 3.0)
        assertEquals(0.0, r.snapshot().descent, 0.01)
    }
}
