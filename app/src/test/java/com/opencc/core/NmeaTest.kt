package com.opencc.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NmeaTest {
    private fun withChecksum(body: String): String {
        var sum = 0
        for (c in body) sum = sum xor c.code
        return "$" + body + "*" + String.format("%02X", sum)
    }

    @Test
    fun parsesGeoidSeparation() {
        val s = withChecksum("GPGGA,123519,4023.606,N,00345.616,W,1,08,0.9,681.4,M,51.2,M,,")
        assertEquals(51.2, Nmea.ggaGeoidSeparation(s)!!, 1e-9)
    }

    @Test
    fun acceptsOtherTalkers() {
        val s = withChecksum("GNGGA,123519,4023.606,N,00345.616,W,1,12,0.7,681.4,M,-3.5,M,,")
        assertEquals(-3.5, Nmea.ggaGeoidSeparation(s)!!, 1e-9)
    }

    @Test
    fun rejectsNoFixBadChecksumAndOtherSentences() {
        assertNull(Nmea.ggaGeoidSeparation(withChecksum("GPGGA,123519,,,,,0,00,,,M,,M,,")))
        assertNull(Nmea.ggaGeoidSeparation("\$GPGGA,123519,4023.606,N,00345.616,W,1,08,0.9,681.4,M,51.2,M,,*00"))
        assertNull(Nmea.ggaGeoidSeparation(withChecksum("GPRMC,123519,A,4023.606,N,00345.616,W,0.0,0.0,091226,,")))
    }
}
