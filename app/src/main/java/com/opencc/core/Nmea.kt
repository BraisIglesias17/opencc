package com.opencc.core

/**
 * Lectura mínima de sentencias NMEA del chip GPS.
 *
 * En Android < 14, Location.getAltitude() es altura sobre el elipsoide WGS84, no sobre el
 * nivel del mar. La sentencia GGA trae la separación del geoide (N) calculada por el propio
 * chip, con la que se obtiene la altitud real: MSL = elipsoide − N (≈ +51 m en Madrid).
 */
object Nmea {
    /** Separación del geoide (m) de una sentencia GGA válida, o null. */
    fun ggaGeoidSeparation(sentence: String): Double? {
        val s = sentence.trim()
        if (s.length < 7 || s[0] != '$' || s.substring(3, 6) != "GGA") return null
        if (!checksumOk(s)) return null
        val fields = s.substringBefore('*').split(',')
        if (fields.size < 12) return null
        val fixQuality = fields[6].toIntOrNull() ?: return null
        if (fixQuality == 0) return null
        if (fields[12].isNotEmpty() && fields[12] != "M") return null
        return fields[11].toDoubleOrNull()
    }

    private fun checksumOk(s: String): Boolean {
        val star = s.lastIndexOf('*')
        if (star < 0) return true // sin checksum: se acepta
        val expected = s.substring(star + 1).take(2).toIntOrNull(16) ?: return false
        var sum = 0
        for (i in 1 until star) sum = sum xor s[i].code
        return sum == expected
    }
}
