package com.opencc.core.io

import java.time.Instant
import java.util.Locale

internal fun isoTime(epochMs: Long): String = Instant.ofEpochMilli(epochMs).toString()

internal fun fmt(value: Double, decimals: Int): String = String.format(Locale.US, "%.${decimals}f", value)

internal fun escapeXml(text: String): String = buildString(text.length) {
    for (c in text) when (c) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '"' -> append("&quot;")
        '\'' -> append("&apos;")
        else -> append(c)
    }
}
