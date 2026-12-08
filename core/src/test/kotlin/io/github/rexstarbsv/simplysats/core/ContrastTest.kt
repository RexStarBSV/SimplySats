// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.print.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastTest {
    private val modes = mapOf("light" to SatsAmber.light, "dark" to SatsAmber.dark)

    @Test
    fun knownRatios() {
        assertEquals(21.0, Contrast.ratio(0x000000, 0xFFFFFF), 0.001)
        assertEquals(1.0, Contrast.ratio(0x123456, 0x123456), 0.001)
    }

    @Test
    fun bodyTextPairsReachAA() {
        for ((mode, p) in modes) {
            val pairs = mapOf(
                "text/ground" to (p.text to p.ground),
                "text/surface" to (p.text to p.surface),
                "text/tint" to (p.text to p.tint),
                "muted/ground" to (p.muted to p.ground),
                "muted/surface" to (p.muted to p.surface),
                "muted/tint" to (p.muted to p.tint),
                "onPrimary/primary" to (p.onPrimary to p.primary),
                "onPrimary/banner" to (p.onPrimary to p.banner),
                "onAccent/accent" to (p.onAccent to p.accent),
                "accent/ground" to (p.accent to p.ground),
                "accent/surface" to (p.accent to p.surface),
                "accent/tint" to (p.accent to p.tint),
                "warning/ground" to (p.warning to p.ground),
                "warning/surface" to (p.warning to p.surface),
                "warning/tint" to (p.warning to p.tint),
                "error/ground" to (p.error to p.ground),
                "error/surface" to (p.error to p.surface),
                "error/tint" to (p.error to p.tint),
                "positive/ground" to (p.positive to p.ground),
                "positive/surface" to (p.positive to p.surface),
                "positive/tint" to (p.positive to p.tint),
            )
            for ((name, c) in pairs) {
                val r = Contrast.ratio(c.first, c.second)
                assertTrue("$mode $name is $r, needs 4.5", r >= 4.5)
            }
        }
    }

    @Test
    fun linesAndSmallControlsReach3() {
        for ((mode, p) in modes) {
            for ((name, bg) in mapOf("ground" to p.ground, "surface" to p.surface)) {
                val r = Contrast.ratio(p.accent, bg)
                assertTrue("$mode accent/$name is $r, needs 3", r >= 3.0)
            }
        }
        assertTrue(Contrast.ratio(SatsAmber.dark.primary, SatsAmber.dark.ground) >= 3.0)
    }

    @Test
    fun theBrandYellowIsAFillNeverTextOrALineOnTheLightGround() {
        assertEquals(0xEAB300, SatsAmber.light.primary)
        assertEquals(0xEAB300, SatsAmber.dark.primary)
        assertTrue(Contrast.ratio(SatsAmber.light.primary, SatsAmber.light.ground) < 3.0)
        assertTrue(Contrast.ratio(SatsAmber.light.accent, SatsAmber.light.ground) >= 4.5)
    }

    @Test
    fun theBannersMatchTheApprovedColoursAndKeepTheirInk() {
        assertEquals(0xE8A200, SatsAmber.light.banner)
        assertEquals(0xC98A00, SatsAmber.dark.banner)
        assertTrue(Contrast.ratio(SatsAmber.light.onPrimary, SatsAmber.light.banner) >= 8.0)
        assertTrue(Contrast.ratio(SatsAmber.dark.onPrimary, SatsAmber.dark.banner) >= 6.2)
    }

    @Test
    fun warningStaysApartFromThePrimaryYellow() {
        for ((mode, p) in modes) {
            val ratio = Contrast.ratio(p.warning, p.primary)
            val gap = Math.abs(hue(p.warning) - hue(p.primary))
            assertTrue("$mode warning against primary: ratio $ratio, hue gap $gap", ratio >= 3.0 || gap >= 15.0)
        }
    }

    private fun hue(rgb: Int): Double {
        val r = ((rgb shr 16) and 0xFF) / 255.0
        val g = ((rgb shr 8) and 0xFF) / 255.0
        val b = (rgb and 0xFF) / 255.0
        val max = maxOf(r, g, b)
        val d = max - minOf(r, g, b)
        val h = when (max) {
            r -> ((g - b) / d) % 6
            g -> (b - r) / d + 2
            else -> (r - g) / d + 4
        }
        return (h * 60 + 360) % 360
    }

    @Test
    fun iconPairsReach3() {
        for (ink in listOf(0x1D140A, 0x1A1007)) {
            val r = Contrast.ratio(ink, 0xEAB300)
            assertTrue("launcher and splash ink $ink on the brand yellow is $r", r >= 4.5)
        }
    }

    @Test
    fun theSheetKeepsALegibleAmberAndOnlyTheIconTileIsBrandYellow() {
        assertEquals(0xEAB300, Tone.BRAND.rgb)
        assertTrue(Contrast.ratio(Tone.AMBER.rgb, Tone.WHITE.rgb) >= 4.5)
        assertTrue(Contrast.ratio(Tone.INK.rgb, Tone.BRAND.rgb) >= 4.5)
    }
}
