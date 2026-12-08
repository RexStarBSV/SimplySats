// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * Sats Amber colours as 0xRRGGBB values. The app maps these to Compose colours. [primary] is the brand yellow and is only ever a fill
 * (buttons, the icon tile); [accent] is the amber for text, links, thin lines and small controls, and [banner] the top bar.
 */
data class Palette(
    val ground: Int,
    val surface: Int,
    val text: Int,
    val muted: Int,
    val primary: Int,
    val onPrimary: Int,
    val accent: Int,
    val onAccent: Int,
    val banner: Int,
    val tint: Int,
    val line: Int,
    val warning: Int,
    val error: Int,
    val positive: Int,
)

object SatsAmber {
    val light = Palette(
        ground = 0xFFFAF3,
        surface = 0xFFFFFF,
        text = 0x1D140A,
        muted = 0x6D5D4B,
        primary = 0xEAB300,
        onPrimary = 0x1D140A,
        accent = 0x7A5600,
        onAccent = 0xFFFFFF,
        banner = 0xE8A200,
        tint = 0xFFF1BF,
        line = 0xF0E3D2,
        warning = 0x8A4A00,
        error = 0xB3261E,
        positive = 0x1E6B34,
    )

    val dark = Palette(
        ground = 0x120D07,
        surface = 0x1E1610,
        text = 0xF6EDE2,
        muted = 0xB09C86,
        primary = 0xEAB300,
        onPrimary = 0x1A1007,
        accent = 0xEAB300,
        onAccent = 0x1A1007,
        banner = 0xC98A00,
        tint = 0x3A2E0C,
        line = 0x33281D,
        warning = 0xFF9F5A,
        error = 0xFF8A7A,
        positive = 0x7ED69A,
    )
}

object Contrast {
    private fun channel(v: Int): Double {
        val c = v / 255.0
        return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    }

    fun luminance(rgb: Int): Double =
        0.2126 * channel((rgb shr 16) and 0xFF) +
            0.7152 * channel((rgb shr 8) and 0xFF) +
            0.0722 * channel(rgb and 0xFF)

    fun ratio(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }
}
