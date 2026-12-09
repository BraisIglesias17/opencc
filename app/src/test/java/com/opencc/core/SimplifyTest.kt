package com.opencc.core

import com.opencc.core.route.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimplifyTest {
    @Test
    fun straightLineCollapsesToEndpoints() {
        val line = (0..1000).map { RoutePoint(42.0 + it * 0.0001, -8.0) }
        val s = Simplify.douglasPeucker(line, 5.0)
        assertEquals(listOf(line.first(), line.last()), s)
    }

    @Test
    fun cornersAreKept() {
        val l = (0..100).map { RoutePoint(42.0 + it * 0.0001, -8.0) } +
            (1..100).map { RoutePoint(42.01, -8.0 + it * 0.0001) }
        val s = Simplify.douglasPeucker(l, 5.0)
        assertEquals(3, s.size)
        assertTrue(RoutePoint(42.01, -8.0) in s || s[1].lat > 42.0099)
    }

    @Test
    fun largeInputDoesNotOverflowStack() {
        val zigzag = (0..200_000).map { RoutePoint(42.0 + it * 0.00001, -8.0 + if (it % 2 == 0) 0.0 else 0.001) }
        assertTrue(Simplify.douglasPeucker(zigzag, 5.0).size > 1000)
    }
}
