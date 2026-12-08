// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.print

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.print.Align
import io.github.rexstarbsv.simplysats.core.print.IconItem
import io.github.rexstarbsv.simplysats.core.print.LineItem
import io.github.rexstarbsv.simplysats.core.print.PrintPage
import io.github.rexstarbsv.simplysats.core.print.QrItem
import io.github.rexstarbsv.simplysats.core.print.QrMatrix
import io.github.rexstarbsv.simplysats.core.print.RectItem
import io.github.rexstarbsv.simplysats.core.print.SealItem
import io.github.rexstarbsv.simplysats.core.print.TextItem
import io.github.rexstarbsv.simplysats.core.print.Tone

/** Draws a page model on a canvas in points. The same model the SVG and PNG previews draw. */
object SheetCanvas {
    private val sans = Typeface.SANS_SERIF
    private val sansBold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val mono = Typeface.MONOSPACE
    private val monoBold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    private fun color(t: Tone): Int = Color.rgb((t.rgb shr 16) and 0xFF, (t.rgb shr 8) and 0xFF, t.rgb and 0xFF)

    fun draw(canvas: Canvas, page: PrintPage) {
        canvas.drawColor(Color.WHITE)
        for (item in page.items) when (item) {
            is TextItem -> text(canvas, item)
            is RectItem -> rect(canvas, item)
            is LineItem -> canvas.drawLine(
                item.x1.toFloat(), item.y1.toFloat(), item.x2.toFloat(), item.y2.toFloat(),
                stroke(item.tone, item.width, item.dashed),
            )
            is QrItem -> qr(canvas, item)
            is SealItem -> seal(canvas, item)
            is IconItem -> icon(canvas, item)
        }
    }

    private fun stroke(tone: Tone, width: Double, dashed: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        this.color = color(tone)
        strokeWidth = width.toFloat()
        if (dashed) pathEffect = DashPathEffect(floatArrayOf(4f, 3f), 0f)
    }

    private fun text(canvas: Canvas, t: TextItem) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = color(t.tone)
            textSize = t.size.toFloat()
            typeface = if (t.mono) (if (t.bold) monoBold else mono) else (if (t.bold) sansBold else sans)
            textAlign = when (t.align) {
                Align.LEFT -> Paint.Align.LEFT
                Align.CENTER -> Paint.Align.CENTER
                Align.RIGHT -> Paint.Align.RIGHT
            }
        }
        val widest = t.lines.maxOf { p.measureText(it) }
        if (widest > t.box.w) p.textSize = (t.size * t.box.w / widest).toFloat()
        val x = when (t.align) {
            Align.LEFT -> t.box.x
            Align.CENTER -> t.box.x + t.box.w / 2
            Align.RIGHT -> t.box.right
        }
        t.lines.forEachIndexed { i, line ->
            canvas.drawText(line, x.toFloat(), (t.box.y + t.size * TextItem.BASELINE + i * t.leading).toFloat(), p)
        }
    }

    private fun rect(canvas: Canvas, r: RectItem) {
        val rf = RectF(r.box.x.toFloat(), r.box.y.toFloat(), r.box.right.toFloat(), r.box.bottom.toFloat())
        val rad = r.radius.toFloat()
        r.fill?.let { canvas.drawRoundRect(rf, rad, rad, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(it) }) }
        r.stroke?.let { canvas.drawRoundRect(rf, rad, rad, stroke(it, r.strokeWidth, r.dashed)) }
    }

    private fun qr(canvas: Canvas, q: QrItem) {
        val m = QrMatrix.encode(q.payload)
        val unit = q.box.w / (m.size + 2 * QrMatrix.QUIET)
        val p = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
        for (y in 0 until m.size) for (x in 0 until m.size) if (m[x, y]) {
            val l = (q.box.x + (x + QrMatrix.QUIET) * unit).toFloat()
            val t = (q.box.y + (y + QrMatrix.QUIET) * unit).toFloat()
            canvas.drawRect(l, t, l + unit.toFloat() + 0.03f, t + unit.toFloat() + 0.03f, p)
        }
    }

    private fun seal(canvas: Canvas, s: SealItem) {
        val n = InkanSealProvider.canvas
        val bitmap = Bitmap.createBitmap(InkanSealProvider.argb(s.seal), n, n, Bitmap.Config.ARGB_8888)
        val dst = RectF(s.box.x.toFloat(), s.box.y.toFloat(), s.box.right.toFloat(), s.box.bottom.toFloat())
        canvas.drawBitmap(bitmap, Rect(0, 0, n, n), dst, Paint().apply { isFilterBitmap = false; isAntiAlias = false })
        bitmap.recycle()
    }

    private fun icon(canvas: Canvas, i: IconItem) {
        val b = i.box
        val rad = (b.w * 0.22).toFloat()
        canvas.drawRoundRect(
            RectF(b.x.toFloat(), b.y.toFloat(), b.right.toFloat(), b.bottom.toFloat()), rad, rad,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(Tone.BRAND) },
        )
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = color(Tone.INK)
            typeface = sansBold
            textSize = (b.h * 0.66).toFloat()
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("S", (b.x + b.w * 0.44).toFloat(), (b.y + b.h * 0.76).toFloat(), ink)
        val path = Path()
        i.spark().forEachIndexed { n, (x, y) -> if (n == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat()) }
        path.close()
        canvas.drawPath(path, ink)
    }
}
