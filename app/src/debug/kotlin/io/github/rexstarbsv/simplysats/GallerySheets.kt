// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.pdf.PrintedPdfDocument
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.current
import io.github.rexstarbsv.simplysats.core.print.Paper
import io.github.rexstarbsv.simplysats.core.print.PrintDocument
import io.github.rexstarbsv.simplysats.core.print.PrintPage
import io.github.rexstarbsv.simplysats.core.print.PrintSheets
import io.github.rexstarbsv.simplysats.core.print.SecretInput
import io.github.rexstarbsv.simplysats.core.print.SheetInput
import io.github.rexstarbsv.simplysats.core.print.SheetTexts
import io.github.rexstarbsv.simplysats.core.vm.PrintViewModel
import io.github.rexstarbsv.simplysats.print.SheetCanvas
import io.github.rexstarbsv.simplysats.print.SheetPrintAdapter
import java.io.File

/**
 * Debug only: the paper backup sheets, made from sample wallets by the same page model and canvas drawing as the print
 * path, written to a PDF, and page 1 shown full screen so it can be screenshotted. No real key or vault is involved.
 */
object GallerySheets {
    /** Route to the wallet (index in the seeded list) and the page of its sheet that the route shows. */
    private class Spec(val wallet: Int, val page: Int)

    private val specs = mapOf(
        "sheet-words" to Spec(0, 0),
        "sheet-card" to Spec(0, 1),
        "sheet-level2" to Spec(1, 0),
        "sheet-passphrase" to Spec(4, 0),
        "sheet-passphrase-card" to Spec(4, 2),
        "sheet-watch" to Spec(2, 0),
        "sheet-receive" to Spec(0, 0),
        "sheet-secret" to Spec(0, 0),
    )

    val routes: List<String> = specs.keys.toList()

    fun isSheet(route: String): Boolean = route in specs

    fun walletIndex(route: String): Int = specs.getValue(route).wallet

    /** A public test-vector key, shown only on the opt-in sheet's sample. */
    private const val SAMPLE_XPRV =
        "xprv9s21ZrQH143K3QTDL4LXw2F7HEK3wJUD2nW2nRk4stbPy6cq3jPPqjiChkVvvNKmPGJxWUtg6LnF5kejMRNNU3TGtRBeJgk33yuGBxrMPHi"

    private fun page(route: String, s: Services, vm: PrintViewModel, paper: Paper, t: SheetTexts): PrintPage {
        val w = s.wallets.current()!!
        if (route == "sheet-receive") return vm.receiveDocument(s.addresses.receiveAddress(w.id)!!, paper).pages[0]
        if (route == "sheet-secret") {
            val receive = s.addresses.receiveAddress(w.id)!!
            val input = SheetInput(w.title, w.wordCount, w.hasPassphrase, "2026-12-01", s.addresses.xpub(w.id), receive.address, w.seal, receive.seal)
            return PrintSheets.printed(input, SecretInput(s.backup.words(w.id)!!, SAMPLE_XPRV, "2026-12-01"), paper, t)
        }
        val doc: PrintDocument = vm.standardDocument(paper)!!
        return doc.pages[specs.getValue(route).page]
    }

    /** Draws the page as the print adapter's onWrite does, into a PDF file, and returns the file. */
    private fun writePdf(context: Context, p: PrintPage, route: String): File {
        val attrs = PrintAttributes.Builder()
            .setMediaSize(if (p.paper == Paper.LETTER) PrintAttributes.MediaSize.NA_LETTER else PrintAttributes.MediaSize.ISO_A4)
            .setResolution(PrintAttributes.Resolution("gallery", "gallery", 300, 300))
            .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
            .build()
        check(SheetPrintAdapter.paperFor(attrs.mediaSize) == p.paper)
        val pdf = PrintedPdfDocument(context, attrs)
        val file = File(context.cacheDir, "$route.pdf")
        try {
            val page = pdf.startPage(0)
            val canvas = page.canvas
            val scale = minOf(canvas.width.toFloat() / p.paper.widthPt, canvas.height.toFloat() / p.paper.heightPt)
            canvas.scale(scale, scale)
            SheetCanvas.draw(canvas, p)
            pdf.finishPage(page)
            file.outputStream().use { pdf.writeTo(it) }
        } finally {
            pdf.close()
        }
        return file
    }

    private fun renderFirstPage(file: File, widthPx: Int): Bitmap {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                r.openPage(0).use { pg ->
                    val bmp = Bitmap.createBitmap(widthPx, widthPx * pg.height / pg.width, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bmp
                }
            }
        }
    }

    @Composable
    fun Page(route: String, holder: GalleryHolder, texts: SheetTexts, letter: Boolean) {
        val context = LocalContext.current
        val widthPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
        val bitmap = remember(route, texts, letter, widthPx) {
            val s = holder.services
            val vm = PrintViewModel(s) { texts }
            val p = page(route, s, vm, if (letter) Paper.LETTER else Paper.A4, texts)
            renderFirstPage(writePdf(context, p, route), widthPx).asImageBitmap()
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Image(bitmap, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
        }
    }
}
