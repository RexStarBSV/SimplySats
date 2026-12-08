// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage

/** Draws a page model as a PNG (Java2D), for looking at the pages without a phone. Debug tooling, not shipped. */
object PngRenderer {
    private fun color(t: Tone) = Color(t.rgb)

    fun render(page: PrintPage, scale: Double = 2.0): BufferedImage {
        val img = BufferedImage((page.paper.widthPt * scale).toInt(), (page.paper.heightPt * scale).toInt(), BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        g.color = Color.WHITE
        g.fillRect(0, 0, img.width, img.height)
        g.scale(scale, scale)
        for (item in page.items) when (item) {
            is TextItem -> text(g, item)
            is RectItem -> rect(g, item)
            is LineItem -> {
                g.color = color(item.tone)
                g.stroke = stroke(item.width, item.dashed)
                g.draw(java.awt.geom.Line2D.Double(item.x1, item.y1, item.x2, item.y2))
            }
            is QrItem -> {
                val m = QrMatrix.encode(item.payload)
                val unit = item.box.w / (m.size + 2 * QrMatrix.QUIET)
                g.color = Color.BLACK
                for (y in 0 until m.size) for (x in 0 until m.size) if (m[x, y]) {
                    g.fill(Rectangle2D.Double(item.box.x + (x + QrMatrix.QUIET) * unit, item.box.y + (y + QrMatrix.QUIET) * unit, unit + 0.03, unit + 0.03))
                }
            }
            is SealItem -> {
                val side = InkanSealProvider.canvas
                val s = BufferedImage(side, side, BufferedImage.TYPE_INT_RGB)
                s.setRGB(0, 0, side, side, InkanSealProvider.argb(item.seal), 0, side)
                g.drawImage(s, item.box.x.toInt(), item.box.y.toInt(), item.box.w.toInt(), item.box.h.toInt(), null)
            }
            is IconItem -> icon(g, item)
        }
        g.dispose()
        return img
    }

    private fun stroke(w: Double, dashed: Boolean) =
        if (dashed) BasicStroke(w.toFloat(), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(4f, 3f), 0f) else BasicStroke(w.toFloat())

    private fun text(g: Graphics2D, t: TextItem) {
        g.font = Font(if (t.mono) Font.MONOSPACED else Font.SANS_SERIF, if (t.bold) Font.BOLD else Font.PLAIN, 1).deriveFont(t.size.toFloat())
        g.color = color(t.tone)
        t.lines.forEachIndexed { i, line ->
            val w = g.fontMetrics.stringWidth(line)
            val x = when (t.align) {
                Align.LEFT -> t.box.x
                Align.CENTER -> t.box.x + (t.box.w - w) / 2
                Align.RIGHT -> t.box.right - w
            }
            g.drawString(line, x.toFloat(), (t.box.y + t.size * TextItem.BASELINE + i * t.leading).toFloat())
        }
    }

    private fun rect(g: Graphics2D, r: RectItem) {
        val shape = RoundRectangle2D.Double(r.box.x, r.box.y, r.box.w, r.box.h, r.radius * 2, r.radius * 2)
        r.fill?.let { g.color = color(it); g.fill(shape) }
        r.stroke?.let {
            g.color = color(it)
            g.stroke = stroke(r.strokeWidth, r.dashed)
            g.draw(shape)
        }
    }

    private fun icon(g: Graphics2D, i: IconItem) {
        val b = i.box
        g.color = color(Tone.BRAND)
        g.fill(RoundRectangle2D.Double(b.x, b.y, b.w, b.h, b.w * 0.44, b.w * 0.44))
        g.color = color(Tone.INK)
        g.font = Font(Font.SANS_SERIF, Font.BOLD, 1).deriveFont((b.h * 0.66).toFloat())
        val w = g.fontMetrics.stringWidth("S")
        g.drawString("S", (b.x + b.w * 0.44 - w / 2).toFloat(), (b.y + b.h * 0.76).toFloat())
        val p = Path2D.Double()
        i.spark().forEachIndexed { n, (x, y) -> if (n == 0) p.moveTo(x, y) else p.lineTo(x, y) }
        p.closePath()
        g.fill(p)
    }
}
