// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.startup.CubicBezier
import io.github.rexstarbsv.simplysats.core.startup.StartupArt
import io.github.rexstarbsv.simplysats.core.startup.StartupColors
import io.github.rexstarbsv.simplysats.core.startup.StartupTimeline
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StartupTimelineTest {
    private fun f(t: Double) = StartupTimeline.frame(t)
    private val steps = (0..200).map { it * StartupTimeline.TOTAL / 200 }

    @Test
    fun cubicBezierMatchesKnownCurves() {
        val linear = CubicBezier(0.0, 0.0, 1.0, 1.0)
        for (x in listOf(0.0, 0.1, 0.5, 0.9, 1.0)) assertEquals(x, linear.at(x), 1e-6)
        val ease = CubicBezier(0.25, 0.1, 0.25, 1.0)             // CSS "ease": 0.5 -> 0.8024
        assertEquals(0.8024, ease.at(0.5), 1e-3)
        assertEquals(0.0, StartupTimeline.SPRING.at(0.0))
        assertEquals(1.0, StartupTimeline.SPRING.at(1.0))
        assertTrue(StartupTimeline.SPRING.at(0.6) > 1.0, "the spring overshoots")
    }

    @Test
    fun theTileSpringsInFrom55PercentWithAnOvershootInHalfASecond() {
        assertEquals(0.55, f(0.0).tileScale, 1e-9)
        assertEquals(1.0, f(0.5).tileScale, 1e-9)
        assertEquals(1.0, f(2.0).tileScale, 1e-9)
        val peak = (1..49).maxOf { f(it / 100.0).tileScale }
        assertTrue(peak > 1.03 && peak < 1.2, "overshoot $peak")
        assertTrue(f(0.1).tileScale > 0.55)
    }

    @Test
    fun theSDrawsItselfAsOneStrokeBetweenQuarterAndEightyFiveHundredths() {
        assertEquals(0.0, f(0.0).strokeEnd)
        assertEquals(0.0, f(0.25).strokeEnd)
        assertEquals(1.0, f(0.85).strokeEnd, 1e-12)
        assertEquals(1.0, f(1.5).strokeEnd)
        var last = -1.0
        for (t in steps) { val s = f(t).strokeEnd; assertTrue(s >= last - 1e-12, "monotone at $t"); last = s }
        assertEquals(0.5, f(0.55).strokeEnd, 1e-6)              // ease-in-out is symmetric
        assertTrue(f(0.35).strokeEnd < 0.2 && f(0.75).strokeEnd > 0.8, "ease-in-out is slow at both ends")
    }

    @Test
    fun theSparkPopsInAtPointEightWithAQuarterTurnThenTwinklesTwice() {
        assertEquals(0.0, f(0.79).sparkAlpha)
        assertEquals(0.0, f(0.8).sparkScale, 1e-9)
        assertEquals(-90.0, f(0.8).sparkRotation, 1e-9)
        assertEquals(0.0, f(1.1).sparkRotation, 1e-9)
        assertEquals(1.0, f(1.1).sparkScale, 1e-9)
        assertTrue((81..109).any { f(it / 100.0).sparkScale > 1.0 }, "the pop overshoots")
        for (t in steps.filter { it in 0.8..1.1 }) assertTrue(f(t).sparkRotation in -90.0..0.0, "turns a quarter, no more")
        // two dips, at 1.25 and 1.55, back to full between and after
        for (mid in listOf(1.25, 1.55)) assertTrue(f(mid).sparkAlpha < 0.6 && f(mid).sparkScale < 0.8, "twinkle at $mid")
        for (rest in listOf(1.1, 1.4, 1.7, 2.0)) assertEquals(1.0, f(rest).sparkAlpha, 1e-9, "rest at $rest")
        val alphas = steps.filter { it > 1.1 }.map { f(it).sparkAlpha }
        val dips = (1 until alphas.size - 1).count { alphas[it] < alphas[it - 1] && alphas[it] <= alphas[it + 1] }
        assertEquals(2, dips)
    }

    @Test
    fun theNameAndTaglineRiseInBetweenPointNineAndOnePointTwo() {
        assertEquals(0.0, f(0.9).textAlpha)
        assertEquals(StartupTimeline.RISE_DP, f(0.9).textRiseDp, 1e-9)
        assertEquals(1.0, f(1.2).textAlpha, 1e-9)
        assertEquals(0.0, f(1.2).textRiseDp, 1e-9)
        assertTrue(f(1.05).textAlpha in 0.2..0.99)
    }

    @Test
    fun theFinalFrameIsTheSettledIcon() {
        val end = StartupTimeline.FINAL
        assertEquals(1.0, end.tileScale, 1e-9)
        assertEquals(1.0, end.strokeEnd, 1e-9)
        assertEquals(1.0, end.sparkScale, 1e-9)
        assertEquals(0.0, end.sparkRotation, 1e-9)
        assertEquals(1.0, end.sparkAlpha, 1e-9)
        assertEquals(1.0, end.textAlpha, 1e-9)
        assertEquals(0.0, end.textRiseDp, 1e-9)
        assertEquals(end, f(100.0))
        assertEquals(1.7, StartupTimeline.TOTAL, 1e-9)
    }

    @Test
    fun theColoursAreTheApprovedOnes() {
        assertEquals(Triple(0xeab300, 0x1d140a, 0xfffaf3), StartupColors.LIGHT.let { Triple(it.tile, it.ink, it.ground) })
        assertEquals(Triple(0xeab300, 0x1a1007, 0x120d07), StartupColors.DARK.let { Triple(it.tile, it.ink, it.ground) })
        for (c in listOf(StartupColors.LIGHT, StartupColors.DARK)) {
            assertTrue(Contrast.ratio(c.ink, c.tile) >= 4.5, "ink on tile")
            assertTrue(Contrast.ratio(c.tile, c.ground) >= 1.5, "tile stands out from the ground")
        }
    }

    // The Android resources carry the same art and colours as this code.

    private fun res(path: String): String {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "app/src/main/res/$path")
            if (f.isFile) return f.readText()
            d = d.parentFile
        }
        error("no $path")
    }

    @Test
    fun theLauncherArtUsesTheSameVectorPaths() {
        val icon = res("drawable/ic_launcher_foreground.xml")
        assertTrue(icon.contains("android:pathData=\"${StartupArt.S_PATH}\""))
        assertTrue(icon.contains("android:pathData=\"${StartupArt.SPARK_PATH}\""))
        assertTrue(icon.contains("android:strokeWidth=\"${StartupArt.S_STROKE}\""))
        val splash = res("drawable/splash_icon.xml")
        assertTrue(splash.contains(StartupArt.S_PATH) && splash.contains(StartupArt.SPARK_PATH))
    }

    private fun points(path: String): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>()
        val tok = Regex("[MmCcLlz]|-?[0-9.]+").findAll(path).map { it.value }.toList()
        var i = 0
        var cx = 0.0
        var cy = 0.0
        var cmd = ' '
        fun n() = tok[i++].toDouble()
        while (i < tok.size) {
            if (tok[i][0].isLetter()) cmd = tok[i++][0]
            when (cmd) {
                'M' -> { cx = n(); cy = n(); out += cx to cy; cmd = 'L' }
                'l' -> { cx += n(); cy += n(); out += cx to cy }
                'z' -> {}
                'c' -> {
                    val x1 = cx + n(); val y1 = cy + n(); val x2 = cx + n(); val y2 = cy + n()
                    val x3 = cx + n(); val y3 = cy + n()
                    for (k in 0..200) {
                        val u = k / 200.0; val v = 1 - u
                        out += (v * v * v * cx + 3 * v * v * u * x1 + 3 * v * u * u * x2 + u * u * u * x3) to
                            (v * v * v * cy + 3 * v * v * u * y1 + 3 * v * u * u * y2 + u * u * u * y3)
                    }
                    cx = x3; cy = y3
                }
                else -> error("path command $cmd")
            }
        }
        return out
    }

    @Test
    fun theSLetterSitsAtTheOwnersOpticalNudgeAndTheGlyphFitsTheBox() {
        val nudge = -1.5
        val half = StartupArt.S_STROKE / 2
        val s = points(StartupArt.S_PATH)
        val cxs = (s.minOf { it.first } - half + s.maxOf { it.first } + half) / 2
        val cys = (s.minOf { it.second } - half + s.maxOf { it.second } + half) / 2
        assertTrue(Math.abs(cxs - (50.0 + nudge)) <= 0.1, "S x centre $cxs")
        assertTrue(Math.abs(cys - 50.0) <= 0.1, "S y centre $cys")
        val star = points(StartupArt.SPARK_PATH)
        val radius = maxOf(
            s.maxOf { Math.hypot(it.first - 50.0, it.second - 50.0) + half },
            star.maxOf { Math.hypot(it.first - 50.0, it.second - 50.0) },
        )
        assertTrue(radius <= 44.5, "ink radius $radius")
    }

    @Test
    fun theStarIsSymmetricAroundItsPivot() {
        val star = points(StartupArt.SPARK_PATH)
        val ax = star.map { Math.abs(it.first - StartupArt.SPARK_CX) }.max()
        val ay = star.map { Math.abs(it.second - StartupArt.SPARK_CY) }.max()
        assertTrue(Math.abs(ax - ay) <= 0.05, "arms $ax $ay")
        assertTrue(Math.abs(star.minOf { it.first } + star.maxOf { it.first } - 2 * StartupArt.SPARK_CX) <= 0.05)
        assertTrue(Math.abs(star.minOf { it.second } + star.maxOf { it.second } - 2 * StartupArt.SPARK_CY) <= 0.05)
    }

    @Test
    fun theLauncherGroupKeepsTheInkInsideTheSafeZone() {
        val icon = res("drawable/ic_launcher_foreground.xml")
        assertTrue(icon.contains("android:scaleX=\"0.8\"") && icon.contains("android:translateX=\"14\"") &&
            icon.contains("android:translateY=\"14\""))
        val splash = res("drawable/splash_icon.xml")
        assertTrue(splash.contains("android:translateX=\"69\"") && splash.contains("android:scaleX=\"1.5\""))
    }

    @Test
    fun theResourcesCarryTheApprovedColours() {
        fun hex(v: Int) = "#%06x".format(v)
        // Dark is the default from the first frame, so the base resources carry the dark set, as the night ones do
        val base = res("values/colors.xml")
        val dark = res("values-night/colors.xml")
        for ((text, set) in listOf(base to StartupColors.DARK, dark to StartupColors.DARK)) {
            assertTrue(text.contains("name=\"splash_tile\">${hex(set.tile)}<"), "tile ${hex(set.tile)}")
            assertTrue(text.contains("name=\"splash_ink\">${hex(set.ink)}<"), "ink ${hex(set.ink)}")
            assertTrue(text.contains("name=\"splash_ground\">${hex(set.ground)}<"), "ground ${hex(set.ground)}")
        }
    }
}
