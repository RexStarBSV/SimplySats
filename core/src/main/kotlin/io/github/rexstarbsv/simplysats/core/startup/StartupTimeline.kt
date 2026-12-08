// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.startup

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** A CSS style cubic-bezier easing: the curve from (0,0) to (1,1) with two control points. */
class CubicBezier(private val x1: Double, private val y1: Double, private val x2: Double, private val y2: Double) {
    private fun bx(t: Double) = 3 * (1 - t) * (1 - t) * t * x1 + 3 * (1 - t) * t * t * x2 + t * t * t
    private fun by(t: Double) = 3 * (1 - t) * (1 - t) * t * y1 + 3 * (1 - t) * t * t * y2 + t * t * t

    /** The eased value for a time fraction [x] in 0..1. */
    fun at(x: Double): Double {
        if (x <= 0.0) return 0.0
        if (x >= 1.0) return 1.0
        var lo = 0.0
        var hi = 1.0
        var t = x
        repeat(60) {
            t = (lo + hi) / 2
            val v = bx(t)
            if (abs(v - x) < 1e-12) return by(t)
            if (v < x) lo = t else hi = t
        }
        return by(t)
    }
}

/** What the animated icon looks like at one moment. */
data class StartupFrame(
    /** Tile scale: 0.55 at the start, a little over 1 at the overshoot, 1 at the end. */
    val tileScale: Double,
    /** How much of the S stroke is drawn, 0 to 1. */
    val strokeEnd: Double,
    val sparkScale: Double,
    /** Degrees; the spark turns a quarter as it pops in. */
    val sparkRotation: Double,
    val sparkAlpha: Double,
    val textAlpha: Double,
    /** How far below its place the name and tagline still are, in dp. */
    val textRiseDp: Double,
)

/**
 * The start-up animation of the owner's approval, as pure numbers so it can be tested:
 *  - 0 to 0.5 s: the tile springs in from 55 percent with cubic-bezier(.34,1.56,.64,1);
 *  - 0.25 to 0.85 s: the S draws itself as one stroke, ease-in-out;
 *  - 0.8 s: the four-point spark pops in with a quarter turn, then twinkles twice;
 *  - 0.9 to 1.2 s: the name and the tagline rise in.
 * The pop (0.8 to 1.1 s) and the twinkles (0.3 s each) are not in the approval text; their lengths are this code's choice.
 */
object StartupTimeline {
    const val TILE_START_SCALE = 0.55
    const val TILE_END = 0.5
    const val STROKE_START = 0.25
    const val STROKE_END = 0.85
    const val SPARK_START = 0.8
    const val SPARK_POP = 0.3
    const val TWINKLE = 0.3
    const val TWINKLES = 2
    const val TEXT_START = 0.9
    const val TEXT_END = 1.2
    const val RISE_DP = 12.0

    /** When everything has settled, in seconds. */
    const val TOTAL = SPARK_START + SPARK_POP + TWINKLE * TWINKLES

    val SPRING = CubicBezier(0.34, 1.56, 0.64, 1.0)
    val EASE_IN_OUT = CubicBezier(0.42, 0.0, 0.58, 1.0)
    val EASE_OUT = CubicBezier(0.0, 0.0, 0.58, 1.0)

    /** The last frame, shown at once when the system's "remove animations" setting is on, and on the error panels. */
    val FINAL: StartupFrame = frame(TOTAL)

    private fun part(t: Double, from: Double, to: Double) = ((t - from) / (to - from)).coerceIn(0.0, 1.0)

    fun frame(t: Double): StartupFrame {
        val tile = TILE_START_SCALE + (1 - TILE_START_SCALE) * SPRING.at(part(t, 0.0, TILE_END))
        val stroke = EASE_IN_OUT.at(part(t, STROKE_START, STROKE_END))
        val pop = part(t, SPARK_START, SPARK_START + SPARK_POP)
        val sinceTwinkle = (t - (SPARK_START + SPARK_POP)).coerceIn(0.0, TWINKLE * TWINKLES)
        val dip = if (t < SPARK_START + SPARK_POP || sinceTwinkle >= TWINKLE * TWINKLES) 0.0
        else sin(PI * ((sinceTwinkle / TWINKLE) % 1.0))
        val text = EASE_OUT.at(part(t, TEXT_START, TEXT_END))
        return StartupFrame(
            tileScale = tile,
            strokeEnd = stroke,
            sparkScale = SPRING.at(pop) * (1 - 0.3 * dip),
            sparkRotation = -90.0 * (1 - EASE_OUT.at(pop)),
            sparkAlpha = if (t < SPARK_START) 0.0 else 1 - 0.5 * dip,
            textAlpha = text,
            textRiseDp = RISE_DP * (1 - text),
        )
    }
}

/** The colours of the start-up icon and ground, light and dark, as the owner approved them. */
object StartupColors {
    data class Set(val tile: Int, val ink: Int, val ground: Int)

    val LIGHT = Set(tile = 0xeab300, ink = 0x1d140a, ground = 0xfffaf3)
    val DARK = Set(tile = 0xeab300, ink = 0x1a1007, ground = 0x120d07)

    fun of(dark: Boolean): Set = if (dark) DARK else LIGHT
}

/** The vector geometry in a 100 unit box. */
object StartupArt {
    const val BOX = 100.0
    const val S_PATH = "M63.45 32.56c-3.32 -7.75 -28.79 -9.97 -28.79 5.54c0 14.4 28.79 8.86 28.79 24.36c0 14.4 -25.47 13.29 -29.9 4.43"
    const val S_STROKE = 9.97
    const val SPARK_PATH = "M73.42 13.73l3.32 6.64 6.64 3.32 -6.64 3.32 -3.32 6.64 -3.32 -6.64 -6.64 -3.32 6.64 -3.32z"

    /** The spark's centre, for scaling and turning it in place. */
    const val SPARK_CX = 73.42
    const val SPARK_CY = 23.7
}
