// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.model.Seal

/** Everything is in points (1/72 inch), origin at the top left of the page. */
data class Box(val x: Double, val y: Double, val w: Double, val h: Double) {
    val right: Double get() = x + w
    val bottom: Double get() = y + h
    fun overlaps(o: Box): Boolean = x < o.right && o.x < right && y < o.bottom && o.y < bottom
}

enum class Paper(val widthPt: Int, val heightPt: Int) {
    A4(595, 842),
    LETTER(612, 792),
}

enum class Tone(val rgb: Int) {
    INK(0x1d140a),
    MUTED(0x6d5d4b),
    AMBER(0x7a5600),
    BRAND(0xeab300),
    HAIRLINE(0xf0e3d2),
    RED(0xb3261e),
    WHITE(0xffffff),
}

enum class Align { LEFT, CENTER, RIGHT }

sealed interface Item

/** Line i has its baseline at box.y + size * BASELINE + i * leading. */
data class TextItem(
    val box: Box,
    val lines: List<String>,
    val size: Double,
    val tone: Tone,
    val bold: Boolean = false,
    val mono: Boolean = false,
    val align: Align = Align.LEFT,
    val leading: Double = size * 1.3,
) : Item {
    companion object {
        const val BASELINE = 0.8
    }
}

data class RectItem(
    val box: Box,
    val stroke: Tone?,
    val fill: Tone? = null,
    val strokeWidth: Double = 0.8,
    val radius: Double = 0.0,
    val dashed: Boolean = false,
) : Item

data class LineItem(
    val x1: Double, val y1: Double, val x2: Double, val y2: Double,
    val tone: Tone, val width: Double = 0.8, val dashed: Boolean = false,
) : Item

/** A QR code whose payload is exactly [payload]. The box includes the quiet zone. */
data class QrItem(val box: Box, val payload: String) : Item

/** The Inkan picture of [seal], drawn untinted. */
data class SealItem(val box: Box, val seal: Seal) : Item

/** The app icon: a brand yellow tile with the dark S and spark. */
data class IconItem(val box: Box) : Item {
    /** The four-point spark, as x, y pairs. */
    fun spark(): List<Pair<Double, Double>> {
        val cx = box.x + box.w * 0.74
        val cy = box.y + box.h * 0.27
        val r = box.w * 0.16
        val k = r * 0.28
        return listOf(
            cx to cy - r, cx + k to cy - k, cx + r to cy, cx + k to cy + k,
            cx to cy + r, cx - k to cy + k, cx - r to cy, cx - k to cy - k,
        )
    }
}

/** [secret] has no default, so a page cannot forget it. A page with [secret] set holds words or a key: only the encrypted backup may turn it into a PDF, see [PdfWriter]. */
class PrintPage(val paper: Paper, val name: String, val items: List<Item>, val secret: Boolean) {
    val texts: List<TextItem> get() = items.filterIsInstance<TextItem>()
    val qrs: List<QrItem> get() = items.filterIsInstance<QrItem>()
    val seals: List<SealItem> get() = items.filterIsInstance<SealItem>()

    /** Every line of text on the page, in order. */
    fun lines(): List<String> = texts.flatMap { it.lines }

    /** All the content a reader or scanner can get from the page. */
    fun content(): List<String> = lines() + qrs.map { it.payload }
}

class PrintDocument(val pages: List<PrintPage>) {
    val hasSecret: Boolean get() = pages.any { it.secret }
    fun content(): List<String> = pages.flatMap { it.content() }
}

object TextMeasure {
    fun width(text: String, size: Double, bold: Boolean, mono: Boolean): Double =
        text.length * size * if (mono) 0.60 else if (bold) 0.58 else 0.54

    fun wrap(text: String, width: Double, size: Double, bold: Boolean = false, mono: Boolean = false): List<String> {
        val out = ArrayList<String>()
        var line = ""
        for (word in text.split(' ')) {
            val next = if (line.isEmpty()) word else "$line $word"
            if (line.isNotEmpty() && width(next, size, bold, mono) > width) {
                out += line
                line = word
            } else {
                line = next
            }
        }
        if (line.isNotEmpty()) out += line
        return out
    }

    fun fit(text: String, width: Double, size: Double, bold: Boolean = false, mono: Boolean = false): String {
        if (width(text, size, bold, mono) <= width) return text
        var n = text.length
        while (n > 1 && width(text.substring(0, n) + "...", size, bold, mono) > width) n--
        return text.substring(0, n) + "..."
    }
}
