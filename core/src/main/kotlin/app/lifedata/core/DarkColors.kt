package app.lifedata.core

import kotlin.math.abs
import kotlin.math.roundToInt

/** The colours of groups and trips on a dark background. */
object DarkColors {
    /** A grey this pale marks something unknown, which should stay in the background in the dark too. */
    private const val FAINT = 0xFF4A4F57

    /**
     * [argb] made light enough to see on near black, keeping its hue. Darker ones stay darker than
     * lighter ones, so two shades of blue can still be told apart.
     */
    fun of(argb: Long): Long {
        val r = (argb shr 16 and 0xFF) / 255.0; val g = (argb shr 8 and 0xFF) / 255.0; val b = (argb and 0xFF) / 255.0
        val max = maxOf(r, g, b); val min = minOf(r, g, b); val l = (max + min) / 2; val c = max - min
        if (l > 0.8 && c < 0.06) return FAINT
        val s = if (c == 0.0) 0.0 else c / (1 - abs(2 * l - 1))
        val h = when { c == 0.0 -> 0.0; max == r -> ((g - b) / c).mod(6.0); max == g -> (b - r) / c + 2; else -> (r - g) / c + 4 }
        val light = 0.42 + 0.5 * l
        val c2 = (1 - abs(2 * light - 1)) * s; val x = c2 * (1 - abs(h.mod(2.0) - 1)); val m = light - c2 / 2
        val (r2, g2, b2) = when (h.toInt()) { 0 -> Triple(c2, x, 0.0); 1 -> Triple(x, c2, 0.0); 2 -> Triple(0.0, c2, x); 3 -> Triple(0.0, x, c2); 4 -> Triple(x, 0.0, c2); else -> Triple(c2, 0.0, x) }
        fun byte(v: Double) = ((v + m) * 255).roundToInt().coerceIn(0, 255).toLong()
        return (argb and 0xFF000000) or (byte(r2) shl 16) or (byte(g2) shl 8) or byte(b2)
    }

    /** How well two colours can be told apart, from 1 to 21. Text needs 4.5, and shapes 3. */
    fun contrast(a: Long, b: Long): Double {
        fun part(v: Long) = (v and 0xFF) / 255.0
        fun lin(v: Double) = if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        fun lum(c: Long) = 0.2126 * lin(part(c shr 16)) + 0.7152 * lin(part(c shr 8)) + 0.0722 * lin(part(c))
        val x = lum(a) + 0.05; val y = lum(b) + 0.05
        return maxOf(x, y) / minOf(x, y)
    }
}
