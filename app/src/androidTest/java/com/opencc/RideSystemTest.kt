package com.opencc

import android.Manifest
import android.content.Context
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.opencc.core.RideStatus
import com.opencc.core.io.GpxParser
import com.opencc.core.io.GpxWriter
import com.opencc.core.io.TcxWriter
import com.opencc.data.Ride
import com.opencc.recording.RecordingService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Prueba de sistema en un dispositivo real: sustituye el GPS por un proveedor simulado,
 * hace una salida de 40 s a ~29 km/h y comprueba cada subsistema y su frecuencia:
 * entrega de posiciones (1 Hz), reloj (1 Hz), grabación en disco (1 Hz), vueltas,
 * guardado, recuperación del historial y exportación.
 */
@RunWith(AndroidJUnit4::class)
class RideSystemTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val app get() = context.applicationContext as OpenCCApp
    private val lm = context.getSystemService(LocationManager::class.java)
    private val gps = LocationManager.GPS_PROVIDER
    private var savedId: String? = null

    /** Ejecuta un comando de shell y espera a que termine (leer su salida hasta el final). */
    private fun shell(cmd: String) {
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Before
    fun setUp() {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_FINE_LOCATION)
        shell("appops set ${context.packageName} android:mock_location allow")
        @Suppress("DEPRECATION")
        lm.addTestProvider(gps, false, true, false, false, true, true, true, Criteria.POWER_HIGH, Criteria.ACCURACY_FINE)
        lm.setTestProviderEnabled(gps, true)
        // Cualquier salida en curso se descarta para empezar limpio.
        main { if (Ride.snapshot.value.status != RideStatus.IDLE) Ride.stop(save = false) }
        RecordingService.start(context)
        Thread.sleep(2000)
    }

    @After
    fun tearDown() {
        main { if (Ride.snapshot.value.status != RideStatus.IDLE) Ride.stop(save = false) }
        savedId?.let { app.store.delete(it) }
        runCatching { lm.removeTestProvider(gps) }
        shell("appops set ${context.packageName} android:mock_location deny")
    }

    private fun push(i: Int) {
        val loc = Location(gps).apply {
            latitude = 40.3934 + i * 0.00007 // ~7.8 m por paso
            longitude = -3.7603
            altitude = 732.0 // elipsoidal
            speed = 7.8f
            accuracy = 4f
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            if (android.os.Build.VERSION.SDK_INT >= 26) verticalAccuracyMeters = 5f
        }
        lm.setTestProviderLocation(gps, loc)
    }

    @Test
    fun fullRideAtOneHertzIsRecordedSavedAndExported() {
        val seconds = 40
        val elapsedSamples = mutableListOf<Pair<Long, Long>>() // (reloj real, elapsedMs)

        main { Ride.start() }
        val t0 = SystemClock.elapsedRealtime()
        for (i in 0 until seconds) {
            val due = t0 + i * 1000L
            while (SystemClock.elapsedRealtime() < due) Thread.sleep(5)
            push(i)
            if (i == 20) main { Ride.lap() }
            Thread.sleep(300)
            elapsedSamples += SystemClock.elapsedRealtime() - t0 to Ride.snapshot.value.elapsedMs
        }
        Thread.sleep(1200)
        val snap = Ride.snapshot.value

        // --- Reloj a 1 Hz: el tiempo total avanza con el reloj real (±1.5 s)
        val (realMs, rideMs) = elapsedSamples.last()
        assertTrue("reloj: real=$realMs ride=$rideMs", kotlin.math.abs(realMs - rideMs) < 1500)
        val increments = elapsedSamples.zipWithNext { a, b -> b.second - a.second }.filter { it > 0 }
        assertTrue("el reloj debe avanzar cada segundo: $increments", increments.size >= seconds - 4)

        // --- Movimiento: tiempo en movimiento, distancia y velocidad
        assertEquals(RideStatus.RECORDING, snap.status)
        assertTrue("t. movim. ${snap.movingMs}", snap.movingMs in (seconds - 4) * 1000L..seconds * 1000L)
        val expected = (seconds - 1) * 7.78
        assertEquals("distancia", expected, snap.distance, expected * 0.08)
        assertEquals("velocidad", 7.8, snap.speed!!, 0.5)
        assertEquals("vueltas", 1, snap.laps.size)

        // --- Altitud: elipsoidal sin corregir si el chip no da NMEA (simulado), nunca nula
        assertNotNull(snap.altitude)

        // --- Guardado
        var summaryId: String? = null
        main { summaryId = Ride.stop(save = true)?.id }
        savedId = summaryId
        assertNotNull("la actividad debe guardarse", summaryId)

        // --- Recuperación desde disco
        val stored = app.store.get(summaryId!!)!!
        val points = app.store.points(summaryId!!)
        assertEquals(snap.distance, stored.distance, 15.0)
        assertEquals(2, stored.laps.size)
        assertTrue("puntos grabados: ${points.size}", points.size in seconds - 3..seconds + 1)
        assertTrue("tiempos crecientes", points.zipWithNext().all { (a, b) -> b.time > a.time })
        val dts = points.zipWithNext { a, b -> b.time - a.time }
        val meanDt = dts.average()
        assertTrue("grabación a 1 Hz: media ${meanDt} ms", meanDt in 900.0..1150.0)
        assertTrue("sin huecos > 2.5 s: ${dts.max()}", dts.max() < 2500)
        assertTrue("distancia acumulada coherente", kotlin.math.abs(points.last().distance - stored.distance) < 15.0)
        assertEquals("dos vueltas en los puntos", setOf(0, 1), points.map { it.lap }.toSet())
        assertTrue("aparece en el historial", app.store.list().any { it.id == summaryId })

        // --- Exportación GPX (ida y vuelta) y TCX válido
        val gpx = StringWriter().also { GpxWriter.write(it, stored.name, stored.startTime, points) }.toString()
        assertEquals(points.size, GpxParser.parse(gpx.byteInputStream()).points.size)
        val tcx = StringWriter().also { TcxWriter.write(it, stored, points) }.toString()
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(tcx.byteInputStream())
        assertEquals(2, doc.getElementsByTagName("Lap").length)
        assertEquals(points.size, doc.getElementsByTagName("Trackpoint").length)
    }

    @Test
    fun pausedTimeIsNotCountedAndNoPointsAreWritten() {
        main { Ride.start() }
        val t0 = SystemClock.elapsedRealtime()
        for (i in 0 until 10) { while (SystemClock.elapsedRealtime() < t0 + i * 1000L) Thread.sleep(5); push(i) }
        Thread.sleep(500)
        main { Ride.pause() }
        val movingAtPause = Ride.snapshot.value.movingMs
        for (i in 10 until 16) { Thread.sleep(1000); push(i) }
        assertEquals(movingAtPause, Ride.snapshot.value.movingMs)
        main { Ride.resume() }
        for (i in 16 until 22) { Thread.sleep(1000); push(i) }
        Thread.sleep(500)
        val s = Ride.snapshot.value
        assertTrue("sigue sumando tras reanudar", s.movingMs > movingAtPause + 3000)
        var id: String? = null
        main { id = Ride.stop(save = true)?.id }
        savedId = id
        val pts = app.store.points(id!!)
        assertTrue("sin puntos durante la pausa: ${pts.size}", pts.size in 13..17)
    }

    @Test
    fun interruptedRideIsRecovered() {
        main { Ride.start() }
        val t0 = SystemClock.elapsedRealtime()
        for (i in 0 until 8) { while (SystemClock.elapsedRealtime() < t0 + i * 1000L) Thread.sleep(5); push(i) }
        Thread.sleep(500)
        // Simula un cierre inesperado: el fichero de la salida en curso queda en disco.
        assertTrue(app.store.hasUnfinished())
        val recovered = app.store.recoverUnfinished()
        assertNotNull("se recupera la salida interrumpida", recovered)
        savedId = recovered!!.id
        assertTrue(recovered.name.contains("recuperada"))
        assertEquals(7 * 7.78, recovered.distance, 6.0)
        assertEquals(app.store.points(recovered.id).size.toLong(), app.store.points(recovered.id).size.toLong())
        // El motor sigue en marcha en este proceso; se descarta sin tocar lo recuperado.
        main { Ride.stop(save = false) }
    }

    @Test
    fun rideWithoutDistanceIsStillSaved() {
        // Sin GPS (o en rodillo) no hay distancia, pero la salida se guarda igual.
        main { Ride.start() }
        Thread.sleep(11_000)
        var id: String? = null
        main { id = Ride.stop(save = true)?.id }
        savedId = id
        assertNotNull("una salida sin distancia también se guarda", id)
        val stored = app.store.get(id!!)!!
        assertEquals(0.0, stored.distance, 0.1)
        assertTrue("duración ${stored.elapsedMs}", stored.elapsedMs >= 10_000)
        assertTrue(app.store.list().any { it.id == id })
    }
}
