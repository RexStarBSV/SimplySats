// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/** Reads back what [PdfWriter] wrote, with no PDF library: page sizes and count, every stream inflated, the QR blocks decoded. */
class PdfInspect(val bytes: ByteArray) {
    private val text = String(bytes, Charsets.ISO_8859_1)

    val pageCount: Int = Regex("/Type /Page /Parent").findAll(text).count()
    val declaredCount: Int = Regex("/Type /Pages /Count (\\d+)").find(text)!!.groupValues[1].toInt()
    val mediaBoxes: List<Pair<Int, Int>> = Regex("/MediaBox \\[0 0 (\\d+) (\\d+)]").findAll(text).map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()

    /** Every Flate stream, inflated. */
    val streams: List<ByteArray> = run {
        val out = ArrayList<ByteArray>()
        var from = 0
        while (true) {
            val s = text.indexOf("\nstream\n", from)
            if (s < 0) break
            val e = text.indexOf("\nendstream", s)
            val inf = Inflater()
            inf.setInput(bytes, s + 8, e - (s + 8))
            val buf = ByteArray(65536)
            val o = ByteArrayOutputStream()
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                o.write(buf, 0, n)
            }
            inf.end()
            out += o.toByteArray()
            from = e + 10
        }
        out
    }

    /** Everything a text search could find: the file itself and every inflated stream. */
    val searchable: String = text + "\n" + streams.joinToString("\n") { String(it, Charsets.ISO_8859_1) }

    /** The page content streams (the ones with a text or path operator, not an image). */
    private val contents: List<String> = streams.map { String(it, Charsets.ISO_8859_1) }.filter { it.startsWith("1 0 0 -1 0 ") }

    fun pageText(page: Int): List<String> = Regex("\\((.*)\\) Tj").findAll(contents[page]).map { it.groupValues[1].replace("\\(", "(").replace("\\)", ")").replace("\\\\", "\\") }.toList()

    /** Every text run of every page. */
    fun allText(): List<String> = contents.indices.flatMap { pageText(it) }

    /** The number of images (the seal pictures are images). */
    val imageCount: Int = Regex("/Subtype /Image").findAll(text).count()

    /** Every QR code on every page, decoded from the dark rectangles alone, with no page model to tell where the code is. */
    fun decodeAllQrs(): List<String> = contents.flatMap { page ->
        Regex("q 0 0 0 rg\n((?:[-0-9. ]+ re\n)+)f Q").findAll(page).map { b ->
            val rects = b.groupValues[1].lines().filter { it.isNotBlank() }.map { l -> l.removeSuffix(" re").split(' ').map { it.toDouble() } }
            val x0 = rects.minOf { it[0] }
            val y0 = rects.minOf { it[1] }
            val span = rects.maxOf { it[0] + it[2] } - x0
            val unit = rects.minOf { minOf(it[2], it[3]) }
            val n = (21..177 step 4).minByOrNull { Math.abs(it - span / unit) }!!
            val u = span / n
            val scale = 4
            val side = (n + 8) * scale
            val px = IntArray(side * side) { -1 }
            for (r in rects) {
                val c0 = Math.round((r[0] - x0) / u * scale).toInt() + 4 * scale
                val c1 = Math.round((r[0] - x0 + r[2]) / u * scale).toInt() + 4 * scale
                val r0 = Math.round((r[1] - y0) / u * scale).toInt() + 4 * scale
                val r1 = Math.round((r[1] - y0 + r[3]) / u * scale).toInt() + 4 * scale
                for (y in r0 until r1) for (x in c0 until c1) px[y * side + x] = 0xFF000000.toInt()
            }
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, px)))).text
        }.toList()
    }

    /** The QR codes of a page in drawing order, each decoded from the rectangles in the PDF alone. */
    fun decodeQrs(page: Int, model: PrintPage): List<String> {
        val blocks = Regex("q 0 0 0 rg\n((?:[-0-9. ]+ re\n)+)f Q").findAll(contents[page]).toList()
        val boxes = model.qrs
        check(blocks.size == boxes.size) { "QR blocks ${blocks.size} vs model ${boxes.size}" }
        return blocks.mapIndexed { i, b ->
            val box = boxes[i].box
            val m = QrMatrix.encode(boxes[i].payload)
            val unit = box.w / (m.size + 2 * QrMatrix.QUIET)
            val scale = 4
            val side = (m.size + 2 * QrMatrix.QUIET) * scale
            val px = IntArray(side * side) { -1 }
            for (line in b.groupValues[1].lines().filter { it.isNotBlank() }) {
                val (x, y, w, h) = line.removeSuffix(" re").split(' ').map { it.toDouble() }
                val c0 = Math.round((x - box.x) / unit * scale).toInt()
                val c1 = Math.round((x - box.x + w - 0.03) / unit * scale).toInt()
                val r0 = Math.round((y - box.y) / unit * scale).toInt()
                val r1 = Math.round((y - box.y + h - 0.03) / unit * scale).toInt()
                for (r in r0 until r1) for (c in c0 until c1) px[r * side + c] = 0xFF000000.toInt()
            }
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, px)))).text
        }
    }
}
