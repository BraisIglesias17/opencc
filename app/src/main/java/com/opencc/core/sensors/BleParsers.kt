package com.opencc.core.sensors

import java.util.UUID

/** UUIDs estándar de Bluetooth SIG para sensores de ciclismo. */
object BleUuids {
    private fun short(id: Int): UUID = UUID.fromString(String.format("%08x-0000-1000-8000-00805f9b34fb", id))

    val HEART_RATE_SERVICE: UUID = short(0x180D)
    val HEART_RATE_MEASUREMENT: UUID = short(0x2A37)
    val CSC_SERVICE: UUID = short(0x1816)
    val CSC_MEASUREMENT: UUID = short(0x2A5B)
    val POWER_SERVICE: UUID = short(0x1818)
    val POWER_MEASUREMENT: UUID = short(0x2A63)
    val CLIENT_CONFIG: UUID = short(0x2902)
}

data class CscMeasurement(
    val wheelRevolutions: Long? = null,
    /** Unidades de 1/1024 s. */
    val wheelEventTime: Int? = null,
    val crankRevolutions: Int? = null,
    /** Unidades de 1/1024 s. */
    val crankEventTime: Int? = null,
)

data class PowerMeasurement(
    val power: Int,
    val crankRevolutions: Int? = null,
    val crankEventTime: Int? = null,
)

object BleParsers {
    private fun u8(d: ByteArray, i: Int) = d[i].toInt() and 0xFF
    private fun u16(d: ByteArray, i: Int) = u8(d, i) or (u8(d, i + 1) shl 8)
    private fun s16(d: ByteArray, i: Int) = u16(d, i).toShort().toInt()
    private fun u32(d: ByteArray, i: Int) = u16(d, i).toLong() or (u16(d, i + 2).toLong() shl 16)

    /** Heart Rate Measurement (0x2A37). */
    fun heartRate(d: ByteArray): Int? {
        if (d.size < 2) return null
        val uint16 = u8(d, 0) and 0x01 != 0
        return if (uint16) (if (d.size >= 3) u16(d, 1) else null) else u8(d, 1)
    }

    /** CSC Measurement (0x2A5B). */
    fun csc(d: ByteArray): CscMeasurement? {
        if (d.isEmpty()) return null
        val flags = u8(d, 0)
        var o = 1
        var wheel: Long? = null
        var wheelTime: Int? = null
        var crank: Int? = null
        var crankTime: Int? = null
        if (flags and 0x01 != 0) {
            if (d.size < o + 6) return null
            wheel = u32(d, o); wheelTime = u16(d, o + 4); o += 6
        }
        if (flags and 0x02 != 0) {
            if (d.size < o + 4) return null
            crank = u16(d, o); crankTime = u16(d, o + 2)
        }
        return CscMeasurement(wheel, wheelTime, crank, crankTime)
    }

    /** Cycling Power Measurement (0x2A63). */
    fun power(d: ByteArray): PowerMeasurement? {
        if (d.size < 4) return null
        val flags = u16(d, 0)
        val watts = s16(d, 2).coerceAtLeast(0)
        var o = 4
        if (flags and 0x01 != 0) o += 1 // pedal power balance
        if (flags and 0x04 != 0) o += 2 // accumulated torque
        if (flags and 0x10 != 0) o += 6 // wheel revolution data
        if (flags and 0x20 != 0 && d.size >= o + 4) {
            return PowerMeasurement(watts, u16(d, o), u16(d, o + 2))
        }
        return PowerMeasurement(watts)
    }
}

/**
 * Calcula cadencia (rpm) a partir de revoluciones acumuladas y tiempo del último evento,
 * gestionando el desbordamiento de los contadores de 16 bits.
 */
class CadenceCalculator(private val timeoutMs: Long = 3000) {
    private var prevRevs = -1
    private var prevTime = 0
    private var lastChange = 0L
    private var cadence: Int? = null

    fun update(revs: Int, eventTime: Int, now: Long): Int? {
        if (prevRevs < 0) {
            prevRevs = revs; prevTime = eventTime; lastChange = now
            return null
        }
        val dRevs = (revs - prevRevs) and 0xFFFF
        val dt = (eventTime - prevTime) and 0xFFFF
        if (dRevs == 0 || dt == 0) {
            if (now - lastChange > timeoutMs) cadence = 0
            return cadence
        }
        prevRevs = revs; prevTime = eventTime; lastChange = now
        val rpm = dRevs * 60.0 * 1024.0 / dt
        if (rpm <= 250) cadence = rpm.toInt()
        return cadence
    }
}

/** Calcula velocidad (m/s) a partir de un sensor de rueda. */
class WheelSpeedCalculator(var circumferenceM: Double = 2.105, private val timeoutMs: Long = 3000) {
    private var prevRevs = -1L
    private var prevTime = 0
    private var lastChange = 0L
    private var speed: Double? = null

    fun update(revs: Long, eventTime: Int, now: Long): Double? {
        if (prevRevs < 0) {
            prevRevs = revs; prevTime = eventTime; lastChange = now
            return null
        }
        val dRevs = (revs - prevRevs) and 0xFFFFFFFFL
        val dt = (eventTime - prevTime) and 0xFFFF
        if (dRevs == 0L || dt == 0) {
            if (now - lastChange > timeoutMs) speed = 0.0
            return speed
        }
        prevRevs = revs; prevTime = eventTime; lastChange = now
        val v = dRevs * circumferenceM * 1024.0 / dt
        if (v < 40.0) speed = v
        return speed
    }
}
