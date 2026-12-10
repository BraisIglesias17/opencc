package com.opencc.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class HeadingTest {
    /**
     * Matriz dispositivo → mundo (E, N, Arriba) de un móvil con la parte de arriba hacia [yaw]
     * (grados desde el norte) e inclinado [pitch] grados hacia atrás desde plano (90 = de pie
     * mirando al ciclista).
     */
    private fun matrix(yaw: Double, pitch: Double): FloatArray {
        val y = Math.toRadians(yaw)
        val p = Math.toRadians(pitch)
        val fwd = doubleArrayOf(sin(y), cos(y), 0.0) // dirección de la marcha
        val right = doubleArrayOf(cos(y), -sin(y), 0.0)
        val up = doubleArrayOf(0.0, 0.0, 1.0)
        // Ejes del móvil en el mundo: X = derecha; Y = arriba del móvil; Z = sale de la pantalla.
        val yAxis = DoubleArray(3) { fwd[it] * cos(p) + up[it] * sin(p) }
        val zAxis = DoubleArray(3) { up[it] * cos(p) - fwd[it] * sin(p) }
        return FloatArray(9) { i ->
            val row = i / 3
            when (i % 3) {
                0 -> right[row]
                1 -> yAxis[row]
                else -> zAxis[row]
            }.toFloat()
        }
    }

    @Test
    fun headingWorksAtAnyHandlebarTilt() {
        for (pitch in listOf(0.0, 30.0, 60.0, 90.0)) {
            for (yaw in listOf(0.0, 45.0, 90.0, 200.0, 315.0)) {
                val h = Heading.fromRotationMatrix(matrix(yaw, pitch))!!
                assertEquals("yaw=$yaw pitch=$pitch", 0.0, Heading.delta(yaw, h), 0.01)
            }
        }
    }

    @Test
    fun upsideDownIsUnreliable() {
        // Pantalla hacia abajo y arriba del móvil apuntando abajo: Y − Z casi vertical.
        assertNull(Heading.fromRotationMatrix(matrix(0.0, 225.0).also { it[1] = 0f; it[2] = 0f; it[4] = 0f; it[5] = 0f }))
    }

    @Test
    fun smoothingWrapsAroundNorth() {
        assertEquals(0.0, Heading.smooth(350.0, 10.0, 0.5), 1e-9)
        assertEquals(355.0, Heading.smooth(350.0, 0.0, 0.5), 1e-9)
        assertEquals(-20.0, Heading.delta(10.0, 350.0), 1e-9)
    }

    @Test
    fun gpsWhenMovingCompassWhenStill() {
        assertEquals(90.0, Heading.choose(90.0, 5.0, 10.0)!!, 0.0)
        assertEquals(10.0, Heading.choose(90.0, 0.5, 10.0)!!, 0.0)
        assertEquals(10.0, Heading.choose(null, 5.0, 10.0)!!, 0.0)
        assertNull(Heading.choose(null, 0.0, null))
    }

    @Test
    fun changeThreshold() {
        assertTrue(Heading.changed(358.0, 2.0))
        assertFalse(Heading.changed(359.0, 1.0))
        assertTrue(Heading.changed(null, 1.0))
    }
}
