package com.opencc.core.sensors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BleParsersTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun heartRate8And16Bit() {
        assertEquals(72, BleParsers.heartRate(bytes(0x00, 72)))
        assertEquals(300, BleParsers.heartRate(bytes(0x01, 0x2C, 0x01)))
        assertNull(BleParsers.heartRate(bytes(0x00)))
    }

    @Test
    fun cscWheelAndCrank() {
        val m = BleParsers.csc(bytes(0x03, 0x10, 0x00, 0x00, 0x00, 0x00, 0x04, 0x05, 0x00, 0x00, 0x08))!!
        assertEquals(16L, m.wheelRevolutions)
        assertEquals(1024, m.wheelEventTime)
        assertEquals(5, m.crankRevolutions)
        assertEquals(2048, m.crankEventTime)
    }

    @Test
    fun cscCrankOnly() {
        val m = BleParsers.csc(bytes(0x02, 0x05, 0x00, 0x00, 0x08))!!
        assertNull(m.wheelRevolutions)
        assertEquals(5, m.crankRevolutions)
    }

    @Test
    fun powerWithCrankData() {
        // flags = 0x20 (crank data), 250 W, 10 revs, t=4096
        val m = BleParsers.power(bytes(0x20, 0x00, 0xFA, 0x00, 0x0A, 0x00, 0x00, 0x10))!!
        assertEquals(250, m.power)
        assertEquals(10, m.crankRevolutions)
        assertEquals(4096, m.crankEventTime)
    }

    @Test
    fun powerWithBalanceAndTorqueOffsets() {
        // flags = 0x01 | 0x04 | 0x20
        val m = BleParsers.power(bytes(0x25, 0x00, 0x2C, 0x01, 0x32, 0x11, 0x22, 0x03, 0x00, 0x00, 0x04))!!
        assertEquals(300, m.power)
        assertEquals(3, m.crankRevolutions)
        assertEquals(1024, m.crankEventTime)
    }

    @Test
    fun cadenceWithRollover() {
        val c = CadenceCalculator()
        assertNull(c.update(65535, 65000, 0))
        // 2 revoluciones en 1 s (1024 ticks) => 120 rpm; ambos contadores desbordan
        assertEquals(120, c.update(1, (65000 + 1024) and 0xFFFF, 1000))
    }

    @Test
    fun cadenceDropsToZeroAfterTimeout() {
        val c = CadenceCalculator(timeoutMs = 3000)
        c.update(0, 0, 0)
        assertEquals(60, c.update(1, 1024, 1000))
        assertEquals(60, c.update(1, 1024, 2000))
        assertEquals(0, c.update(1, 1024, 5000))
    }

    @Test
    fun wheelSpeed() {
        val w = WheelSpeedCalculator(2.1)
        w.update(100, 0, 0)
        assertEquals(8.4, w.update(104, 1024, 1000)!!, 1e-9)
    }
}
