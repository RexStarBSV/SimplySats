// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.print

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import io.github.rexstarbsv.simplysats.core.print.Paper
import io.github.rexstarbsv.simplysats.core.print.PrintDocument
import java.io.FileOutputStream

/**
 * Hands a page model to Android's print framework. The pages are built when the system asks for a layout (so for the
 * paper size it chose) and dropped in [onFinish], which the framework calls when the job is done or cancelled.
 */
class SheetPrintAdapter(
    private val context: Context,
    private val jobName: String,
    build: (Paper) -> PrintDocument,
    private val onEnd: () -> Unit,
) : PrintDocumentAdapter() {
    private var builder: ((Paper) -> PrintDocument)? = build
    private var document: PrintDocument? = null
    private var attributes: PrintAttributes? = null

    override fun onLayout(
        old: PrintAttributes?,
        new: PrintAttributes,
        cancel: CancellationSignal,
        callback: LayoutResultCallback,
        extras: Bundle?,
    ) {
        if (cancel.isCanceled) return callback.onLayoutCancelled()
        val build = builder ?: return callback.onLayoutFailed(null)
        attributes = new
        val paper = paperFor(new.mediaSize)
        // The page may be asked for again (another paper size) after the app locked and let the secrets go: fail the
        // layout then, never crash the app on the main thread.
        val doc = try { build(paper) } catch (e: IllegalStateException) { return callback.onLayoutFailed(null) }
        document = doc
        val info = PrintDocumentInfo.Builder(jobName)
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(doc.pages.size)
            .build()
        callback.onLayoutFinished(info, old?.mediaSize != new.mediaSize)
    }

    override fun onWrite(
        pages: Array<out PageRange>?,
        destination: ParcelFileDescriptor,
        cancel: CancellationSignal,
        callback: WriteResultCallback,
    ) {
        val doc = document
        val attrs = attributes
        if (doc == null || attrs == null) return callback.onWriteFailed(null)
        val pdf = PrintedPdfDocument(context, attrs)
        try {
            doc.pages.forEachIndexed { i, model ->
                if (cancel.isCanceled) return callback.onWriteCancelled()
                val page = pdf.startPage(i)
                val canvas = page.canvas
                val scale = minOf(canvas.width.toFloat() / model.paper.widthPt, canvas.height.toFloat() / model.paper.heightPt)
                canvas.scale(scale, scale)
                SheetCanvas.draw(canvas, model)
                pdf.finishPage(page)
            }
            FileOutputStream(destination.fileDescriptor).use { pdf.writeTo(it) }
            callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: Exception) {
            callback.onWriteFailed(null)
        } finally {
            pdf.close()
        }
    }

    /** Lets go of the page while the dialog is still open: a later layout or write then fails. */
    fun drop() {
        builder = null
        document = null
        attributes = null
    }

    override fun onFinish() {
        drop()
        onEnd()
    }

    companion object {
        /** US Letter and anything shorter than A4 get the Letter layout, everything else A4. */
        fun paperFor(size: PrintAttributes.MediaSize?): Paper {
            if (size == null) return Paper.A4
            val tall = maxOf(size.widthMils, size.heightMils)
            return if (tall < 11_300) Paper.LETTER else Paper.A4
        }
    }
}

fun startPrint(context: Context, jobName: String, build: (Paper) -> PrintDocument, onEnd: () -> Unit = {}): SheetPrintAdapter {
    val manager = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
    val attributes = PrintAttributes.Builder().setMinMargins(PrintAttributes.Margins.NO_MARGINS).build()
    val adapter = SheetPrintAdapter(context, jobName, build, onEnd)
    manager.print(jobName, adapter, attributes)
    return adapter
}
