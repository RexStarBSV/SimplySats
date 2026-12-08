// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.Deflater

/** A page holding words or a key was handed to a PDF writer that is not the encrypted backup's. */
class SecretPageException : IllegalStateException("a page with secrets cannot be written as a plain PDF")

/** Marks the one entry point that may write a secret page: the encrypted backup (`core/backup/BackupSheets`). */
@RequiresOptIn(level = RequiresOptIn.Level.ERROR, message = "Only the encrypted backup may write a secret page as a PDF")
annotation class EncryptedBackupOnly

/**
 * The page model as a PDF, with no library: the four standard fonts (not embedded), vector text, rules and QR, and the
 * seal pictures as small Flate images. The same model the print adapter and the previews draw. Nothing is dated or named,
 * so the same model always gives the same bytes.
 *
 * [write] refuses a document with a secret page ([SecretPageException]). Words and keys reach a PDF only through
 * [writeForEncryptedBackup], whose output goes straight into the backup file's encrypted payload.
 */
object PdfWriter {
    fun write(doc: PrintDocument): ByteArray {
        if (doc.hasSecret) throw SecretPageException()
        return render(doc)
    }

    @EncryptedBackupOnly
    fun writeForEncryptedBackup(doc: PrintDocument): ByteArray = render(doc)

    private val FONTS = listOf("Helvetica", "Helvetica-Bold", "Courier", "Courier-Bold")

    private fun render(doc: PrintDocument): ByteArray {
        require(doc.pages.isNotEmpty()) { "no pages" }
        val objs = ArrayList<ByteArray>()
        fun add(b: ByteArray): Int { objs += b; return objs.size }
        fun reserve(): Int { objs += ByteArray(0); return objs.size }

        val catalog = reserve()
        val pages = reserve()
        val fontIds = FONTS.map { add("<< /Type /Font /Subtype /Type1 /BaseFont /$it /Encoding /WinAnsiEncoding >>".toByteArray()) }
        val fontRes = FONTS.indices.joinToString(" ") { "/F$it ${fontIds[it]} 0 R" }

        val pageIds = ArrayList<Int>()
        for (page in doc.pages) {
            val images = ArrayList<Pair<String, Int>>()
            val content = Content(page, images) { rgb, side -> add(imageObject(rgb, side)) }.build()
            val contentId = add(stream("", flate(content)))
            val xobjects = if (images.isEmpty()) "" else " /XObject << " + images.joinToString(" ") { "/${it.first} ${it.second} 0 R" } + " >>"
            val pageId = add(
                ("<< /Type /Page /Parent $pages 0 R /MediaBox [0 0 ${page.paper.widthPt} ${page.paper.heightPt}] " +
                    "/Contents $contentId 0 R /Resources << /Font << $fontRes >>$xobjects >> >>").toByteArray(),
            )
            pageIds += pageId
        }
        objs[pages - 1] = "<< /Type /Pages /Count ${pageIds.size} /Kids [${pageIds.joinToString(" ") { "$it 0 R" }}] >>".toByteArray()
        objs[catalog - 1] = "<< /Type /Catalog /Pages $pages 0 R >>".toByteArray()

        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n%âãÏÓ\n".toByteArray(Charsets.ISO_8859_1))
        val offsets = IntArray(objs.size)
        objs.forEachIndexed { i, body ->
            offsets[i] = out.size()
            out.write("${i + 1} 0 obj\n".toByteArray())
            out.write(body)
            out.write("\nendobj\n".toByteArray())
        }
        val xref = out.size()
        val sb = StringBuilder("xref\n0 ${objs.size + 1}\n0000000000 65535 f \n")
        for (o in offsets) sb.append(String.format(Locale.ROOT, "%010d 00000 n \n", o))
        sb.append("trailer\n<< /Size ${objs.size + 1} /Root $catalog 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.write(sb.toString().toByteArray())
        return out.toByteArray()
    }

    private fun flate(b: ByteArray): ByteArray {
        val d = Deflater(9)
        d.setInput(b)
        d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    private fun stream(dict: String, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("<< $dict /Filter /FlateDecode /Length ${data.size} >>\nstream\n".toByteArray())
        out.write(data)
        out.write("\nendstream".toByteArray())
        return out.toByteArray()
    }

    private fun imageObject(rgb: ByteArray, side: Int): ByteArray =
        stream("/Type /XObject /Subtype /Image /Width $side /Height $side /ColorSpace /DeviceRGB /BitsPerComponent 8", flate(rgb))

    private class Content(
        private val page: PrintPage,
        private val images: MutableList<Pair<String, Int>>,
        private val image: (ByteArray, Int) -> Int,
    ) {
        private val sb = StringBuilder()

        private fun n(v: Double): String {
            val r = Math.round(v * 100.0) / 100.0
            return if (r == Math.rint(r)) r.toLong().toString() else String.format(Locale.ROOT, "%.2f", r).trimEnd('0')
        }

        private fun rgb(t: Tone) = "${n(((t.rgb shr 16) and 0xFF) / 255.0)} ${n(((t.rgb shr 8) and 0xFF) / 255.0)} ${n((t.rgb and 0xFF) / 255.0)}"

        fun build(): ByteArray {
            sb.append("1 0 0 -1 0 ${page.paper.heightPt} cm\n")
            for (item in page.items) when (item) {
                is TextItem -> text(item)
                is RectItem -> rect(item)
                is LineItem -> line(item)
                is QrItem -> qr(item)
                is SealItem -> seal(item)
                is IconItem -> icon(item)
            }
            return sb.toString().toByteArray(Charsets.ISO_8859_1)
        }

        private fun dash(on: Boolean) = if (on) "[4 3] 0 d\n" else "[] 0 d\n"

        private fun line(l: LineItem) {
            sb.append("q ${rgb(l.tone)} RG ${n(l.width)} w ${dash(l.dashed)}${n(l.x1)} ${n(l.y1)} m ${n(l.x2)} ${n(l.y2)} l S Q\n")
        }

        private fun roundPath(b: Box, r: Double) {
            if (r <= 0.0) {
                sb.append("${n(b.x)} ${n(b.y)} ${n(b.w)} ${n(b.h)} re\n")
                return
            }
            val k = r * 0.5523
            val x0 = b.x; val y0 = b.y; val x1 = b.right; val y1 = b.bottom
            sb.append("${n(x0 + r)} ${n(y0)} m ${n(x1 - r)} ${n(y0)} l ${n(x1 - r + k)} ${n(y0)} ${n(x1)} ${n(y0 + r - k)} ${n(x1)} ${n(y0 + r)} c\n")
            sb.append("${n(x1)} ${n(y1 - r)} l ${n(x1)} ${n(y1 - r + k)} ${n(x1 - r + k)} ${n(y1)} ${n(x1 - r)} ${n(y1)} c\n")
            sb.append("${n(x0 + r)} ${n(y1)} l ${n(x0 + r - k)} ${n(y1)} ${n(x0)} ${n(y1 - r + k)} ${n(x0)} ${n(y1 - r)} c\n")
            sb.append("${n(x0)} ${n(y0 + r)} l ${n(x0)} ${n(y0 + r - k)} ${n(x0 + r - k)} ${n(y0)} ${n(x0 + r)} ${n(y0)} c h\n")
        }

        private fun rect(r: RectItem) {
            if (r.fill == null && r.stroke == null) return
            sb.append("q ")
            r.fill?.let { sb.append("${rgb(it)} rg ") }
            r.stroke?.let { sb.append("${rgb(it)} RG ${n(r.strokeWidth)} w ${dash(r.dashed)}") }
            roundPath(r.box, r.radius)
            sb.append(if (r.fill != null && r.stroke != null) "B" else if (r.fill != null) "f" else "S").append(" Q\n")
        }

        private fun qr(q: QrItem) {
            val m = QrMatrix.encode(q.payload)
            val unit = q.box.w / (m.size + 2 * QrMatrix.QUIET)
            sb.append("q 0 0 0 rg\n")
            for (y in 0 until m.size) {
                var x = 0
                while (x < m.size) {
                    if (!m[x, y]) { x++; continue }
                    val start = x
                    while (x < m.size && m[x, y]) x++
                    sb.append("${n(q.box.x + (start + QrMatrix.QUIET) * unit)} ${n(q.box.y + (y + QrMatrix.QUIET) * unit)} ${n((x - start) * unit + 0.03)} ${n(unit + 0.03)} re\n")
                }
            }
            sb.append("f Q\n")
        }

        private fun seal(s: SealItem) {
            val side = InkanSealProvider.canvas
            val px = InkanSealProvider.rgb(s.seal)
            val bytes = ByteArray(px.size) { px[it].toByte() }
            val name = "Im${images.size + 1}"
            images += name to image(bytes, side)
            val b = s.box
            sb.append("q ${n(b.w)} 0 0 ${n(-b.h)} ${n(b.x)} ${n(b.bottom)} cm /$name Do Q\n")
        }

        private fun icon(i: IconItem) {
            val b = i.box
            sb.append("q ${rgb(Tone.BRAND)} rg\n")
            roundPath(b, b.w * 0.22)
            sb.append("f Q\n")
            val size = b.h * 0.66
            sb.append("q ${rgb(Tone.INK)} rg BT /F1 ${n(size)} Tf 1 0 0 -1 ${n(b.x + b.w * 0.44 - width("S", size, true, false) / 2)} ${n(b.y + b.h * 0.76)} Tm (S) Tj ET\n")
            val pts = i.spark()
            sb.append("${n(pts[0].first)} ${n(pts[0].second)} m ")
            for (p in pts.drop(1)) sb.append("${n(p.first)} ${n(p.second)} l ")
            sb.append("h f Q\n")
        }

        private fun text(t: TextItem) {
            val font = if (t.mono) (if (t.bold) 3 else 2) else (if (t.bold) 1 else 0)
            val widest = t.lines.maxOf { width(it, t.size, t.bold, t.mono) }
            val size = if (widest > t.box.w) t.size * t.box.w / widest else t.size
            t.lines.forEachIndexed { i, line ->
                val w = width(line, size, t.bold, t.mono)
                val x = when (t.align) {
                    Align.LEFT -> t.box.x
                    Align.CENTER -> t.box.x + (t.box.w - w) / 2
                    Align.RIGHT -> t.box.right - w
                }
                val y = t.box.y + t.size * TextItem.BASELINE + i * t.leading
                sb.append("q ${rgb(t.tone)} rg BT /F$font ${n(size)} Tf 1 0 0 -1 ${n(x)} ${n(y)} Tm (${escape(line)}) Tj ET Q\n")
            }
        }
    }

    /** Characters the standard fonts have (Latin-1); anything else becomes a question mark. */
    private fun escape(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            when {
                c == '\\' || c == '(' || c == ')' -> sb.append('\\').append(c)
                WinAnsi.has(c) -> sb.append(c)
                else -> sb.append('?')
            }
        }
        return sb.toString()
    }

    private fun width(s: String, size: Double, bold: Boolean, mono: Boolean): Double {
        if (mono) return s.length * size * 0.6
        val table = if (bold) HELVETICA_BOLD else HELVETICA
        var w = 0
        for (c in s) w += if (c.code in 32..126) table[c.code - 32] else 556
        return w * size / 1000.0
    }

    private val HELVETICA = intArrayOf(
        278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556,
        1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778,
        667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556,
        333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556,
        556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584,
    )

    private val HELVETICA_BOLD = intArrayOf(
        278, 333, 474, 556, 556, 889, 722, 238, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 333, 333, 584, 584, 584, 611,
        975, 722, 722, 722, 722, 667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778,
        667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 333, 278, 333, 584, 556,
        333, 556, 611, 556, 611, 556, 333, 611, 611, 278, 278, 556, 278, 889, 611, 611,
        611, 611, 389, 556, 333, 611, 556, 778, 556, 556, 500, 389, 280, 389, 584,
    )
}
