package com.opencc.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ElevationTest {
    @Test
    fun noiseBelowThresholdIsIgnored() {
        val acc = ElevationAccumulator(3.0)
        listOf(100.0, 101.0, 99.5, 101.5, 100.0, 102.0).forEach(acc::add)
        assertEquals(0.0, acc.ascent, 1e-9)
        assertEquals(0.0, acc.descent, 1e-9)
    }

    @Test
    fun steadyClimbIsAccumulated() {
        val acc = ElevationAccumulator(3.0)
        (0..100).forEach { acc.add(100.0 + it) }
        assertEquals(99.0, acc.ascent, 1e-9) // se pierde < umbral al final
        (0..50).forEach { acc.add(200.0 - it * 2) }
        assertEquals(100.0, acc.descent, 3.0)
    }

    @Test
    fun fusionAnchorsBarometerToGps() {
        val f = AltitudeFusion()
        f.onBarometer(50.0)
        repeat(20) { f.onGps(150.0 + if (it % 2 == 0) 5 else -5, 5.0) }
        assertEquals(150.0, f.altitude(null)!!, 3.0)
        f.onBarometer(60.0)
        assertEquals(160.0, f.altitude(140.0)!!, 3.0)
    }

    @Test
    fun fusionWithoutBarometerUsesGps() {
        val f = AltitudeFusion()
        assertEquals(321.0, f.altitude(321.0)!!, 1e-9)
    }
}
