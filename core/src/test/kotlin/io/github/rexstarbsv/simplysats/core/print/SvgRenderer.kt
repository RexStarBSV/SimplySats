// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO

/** Draws a page model as SVG, for looking at the pages without a phone. Debug tooling, not shipped. */
object SvgRenderer {
    private fun hex(t: Tone) = "#%06x".format(t.rgb)

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun n(v: Double) = "%.2f".format(java.util.Locale.ROOT, v)

    fun render(page: PrintPage): String {
        val sb = StringBuilder()
        val w = page.paper.widthPt
        val h = page.paper.heightPt
        sb.append("""<svg xmlns="http://www.w3.org/2000/svg" width="${w}pt" height="${h}pt" viewBox="0 0 $w $h">""").append('\n')
        sb.append("""<rect width="$w" height="$h" fill="#ffffff"/>""").append('\n')
        for (item in page.items) when (item) {
            is TextItem -> text(sb, item)
            is RectItem -> rect(sb, item)
            is LineItem -> sb.append(
                """<line x1="${n(item.x1)}" y1="${n(item.y1)}" x2="${n(item.x2)}" y2="${n(item.y2)}" stroke="${hex(item.tone)}" """ +
                    """stroke-width="${n(item.width)}"${if (item.dashed) """ stroke-dasharray="4 3"""" else ""}/>""",
            ).append('\n')
            is QrItem -> qr(sb, item)
            is SealItem -> seal(sb, item)
            is IconItem -> icon(sb, item)
        }
        return sb.append("</svg>\n").toString()
    }

    private fun text(sb: StringBuilder, t: TextItem) {
        val family = if (t.mono) "DejaVu Sans Mono, Roboto Mono, monospace" else "Roboto, Helvetica, Arial, sans-serif"
        val (x, anchor) = when (t.align) {
            Align.LEFT -> t.box.x to "start"
            Align.CENTER -> t.box.x + t.box.w / 2 to "middle"
            Align.RIGHT -> t.box.right to "end"
        }
        t.lines.forEachIndexed { i, line ->
            val y = t.box.y + t.size * TextItem.BASELINE + i * t.leading
            sb.append(
                """<text x="${n(x)}" y="${n(y)}" font-family="$family" font-size="${n(t.size)}" """ +
                    """${if (t.bold) """font-weight="700" """ else ""}fill="${hex(t.tone)}" text-anchor="$anchor" xml:space="preserve">${esc(line)}</text>""",
            ).append('\n')
        }
    }

    private fun rect(sb: StringBuilder, r: RectItem) {
        sb.append(
            """<rect x="${n(r.box.x)}" y="${n(r.box.y)}" width="${n(r.box.w)}" height="${n(r.box.h)}" rx="${n(r.radius)}" """ +
                """fill="${r.fill?.let { hex(it) } ?: "none"}" stroke="${r.stroke?.let { hex(it) } ?: "none"}" stroke-width="${n(r.strokeWidth)}"""" +
                """${if (r.dashed) """ stroke-dasharray="4 3"""" else ""}/>""",
        ).append('\n')
    }

    private fun qr(sb: StringBuilder, q: QrItem) {
        val m = QrMatrix.encode(q.payload)
        val unit = q.box.w / (m.size + 2 * QrMatrix.QUIET)
        sb.append("""<g fill="#000000">""")
        for (y in 0 until m.size) {
            var x = 0
            while (x < m.size) {
                if (!m[x, y]) { x++; continue }
                var run = x
                while (run < m.size && m[run, y]) run++
                sb.append(
                    """<rect x="${n(q.box.x + (x + QrMatrix.QUIET) * unit)}" y="${n(q.box.y + (y + QrMatrix.QUIET) * unit)}" """ +
                        """width="${n((run - x) * unit + 0.05)}" height="${n(unit + 0.05)}"/>""",
                )
                x = run
            }
        }
        sb.append("</g>\n")
    }

    private fun seal(sb: StringBuilder, s: SealItem) {
        val side = InkanSealProvider.canvas
        val img = BufferedImage(side, side, BufferedImage.TYPE_INT_RGB)
        img.setRGB(0, 0, side, side, InkanSealProvider.argb(s.seal), 0, side)
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "png", out)
        val uri = "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray())
        sb.append(
            """<image x="${n(s.box.x)}" y="${n(s.box.y)}" width="${n(s.box.w)}" height="${n(s.box.h)}" """ +
                """image-rendering="pixelated" preserveAspectRatio="none" href="$uri"/>""",
        ).append('\n')
    }

    private fun icon(sb: StringBuilder, i: IconItem) {
        val b = i.box
        sb.append("""<rect x="${n(b.x)}" y="${n(b.y)}" width="${n(b.w)}" height="${n(b.h)}" rx="${n(b.w * 0.22)}" fill="${hex(Tone.BRAND)}"/>""").append('\n')
        sb.append(
            """<text x="${n(b.x + b.w * 0.44)}" y="${n(b.y + b.h * 0.76)}" font-family="Roboto, Helvetica, Arial, sans-serif" """ +
                """font-size="${n(b.h * 0.66)}" font-weight="700" fill="${hex(Tone.INK)}" text-anchor="middle">S</text>""",
        ).append('\n')
        val pts = i.spark().joinToString(" ") { "${n(it.first)},${n(it.second)}" }
        sb.append("""<polygon points="$pts" fill="${hex(Tone.INK)}"/>""").append('\n')
    }
}
