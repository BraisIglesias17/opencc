package com.opencc.core

/**
 * Acumula desnivel positivo/negativo con histéresis: solo cuenta un cambio cuando supera
 * [threshold] metros respecto a la última referencia, filtrando el ruido del sensor.
 */
class ElevationAccumulator(private val threshold: Double = 3.0) {
    var ascent = 0.0
        private set
    var descent = 0.0
        private set
    private var reference: Double? = null

    fun add(altitude: Double) {
        val ref = reference
        if (ref == null) {
            reference = altitude
            return
        }
        val diff = altitude - ref
        if (diff >= threshold) {
            ascent += diff
            reference = altitude
        } else if (diff <= -threshold) {
            descent -= diff
            reference = altitude
        }
    }

    /**
     * Toma [altitude] como nueva referencia sin sumar nada. Parado, la altitud del GPS deriva
     * decenas de metros mientras se estabiliza: eso no es desnivel.
     */
    fun rebase(altitude: Double) {
        reference = altitude
    }
}
