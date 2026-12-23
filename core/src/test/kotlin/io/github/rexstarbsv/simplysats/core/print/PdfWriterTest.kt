// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.Bip39
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.model.AddressEntry
import io.github.rexstarbsv.simplysats.core.model.Chain
import io.github.rexstarbsv.simplysats.core.model.ProofState
import io.github.rexstarbsv.simplysats.core.vm.PdfError
import io.github.rexstarbsv.simplysats.core.vm.PdfPhase
import io.github.rexstarbsv.simplysats.core.vm.PdfSaveViewModel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PdfWriterTest {
    private val wallets = PrintFixtures.wallets()
    private val plain = wallets.first { it.passphrase.isEmpty() }
    private val pass = wallets.first { it.passphrase.isNotEmpty() }

    private fun secrets(w: SampleWallet): List<String> = buildList {
        add(w.words.joinToString(" "))
        for (i in 0..w.words.size - 3) add(w.words.subList(i, i + 3).joinToString(" "))
        add(w.xprv)
        add(w.account.xprv())
        add(Hex.encode(Bip39.seed(w.words.joinToString(" "), w.passphrase)))
        if (w.passphrase.isNotEmpty()) add(w.passphrase)
    }

    @Test
    fun a_standard_sheet_is_two_pages_a_passphrase_sheet_three() {
        for (paper in Paper.values()) {
            val a = PdfInspect(PdfWriter.write(PrintSheets.standard(plain.input(), paper)))
            assertEquals(2, a.pageCount); assertEquals(2, a.declaredCount)
            assertEquals(listOf(paper.widthPt to paper.heightPt, paper.widthPt to paper.heightPt), a.mediaBoxes)
            val b = PdfInspect(PdfWriter.write(PrintSheets.standard(pass.input(), paper)))
            assertEquals(3, b.pageCount)
            val c = PdfInspect(PdfWriter.write(PrintSheets.standard(plain.input(), paper, watchOnly = true)))
            assertEquals(1, c.pageCount)
            val d = PdfInspect(PdfWriter.write(PrintDocument(listOf(PrintSheets.receiveCard(plain.address, plain.addressSeal, paper)))))
            assertEquals(1, d.pageCount)
        }
        assertEquals(listOf(595 to 842, 595 to 842), PdfInspect(PdfWriter.write(PrintSheets.standard(plain.input(), Paper.A4))).mediaBoxes)
        assertEquals(listOf(612 to 792, 612 to 792), PdfInspect(PdfWriter.write(PrintSheets.standard(plain.input(), Paper.LETTER))).mediaBoxes)
    }

    @Test
    fun the_qr_codes_in_the_pdf_decode_to_what_is_printed() {
        for (w in wallets) for (paper in Paper.values()) {
            val doc = PrintSheets.standard(w.input(), paper)
            val pdf = PdfInspect(PdfWriter.write(doc))
            for ((i, page) in doc.pages.withIndex()) {
                assertEquals(page.qrs.map { it.payload }, pdf.decodeQrs(i, page), "${w.id} ${page.name}")
            }
            val card = doc.pages.last()
            assertEquals(listOf(w.xpub, w.address), pdf.decodeQrs(doc.pages.size - 1, card), w.id)
        }
        val receive = PrintSheets.receiveCard(plain.address, plain.addressSeal, Paper.A4)
        assertEquals(listOf(plain.address), PdfInspect(PdfWriter.write(PrintDocument(listOf(receive)))).decodeQrs(0, receive))
    }

    @Test
    fun the_text_is_the_text_of_the_page_model() {
        val doc = PrintSheets.standard(plain.input(), Paper.A4)
        val pdf = PdfInspect(PdfWriter.write(doc))
        for ((i, page) in doc.pages.withIndex()) {
            // the app icon draws its S as text too
            assertEquals(page.lines(), pdf.pageText(i).filter { it != "S" }, page.name)
        }
        assertTrue(PrintText.TITLE_FRONT in pdf.pageText(0))
        assertTrue(PrintText.TITLE_BACK in pdf.pageText(1))
    }

    @Test
    fun no_word_key_or_passphrase_is_anywhere_in_a_standard_pdf() {
        for (w in wallets) for (paper in Paper.values()) {
            val docs = listOfNotNull(
                PrintSheets.standard(w.input(), paper),
                if (w.passphrase.isEmpty()) PrintSheets.standard(w.input(), paper, watchOnly = true) else null,
                PrintDocument(listOf(PrintSheets.receiveCard(w.address, w.addressSeal, paper))),
            )
            for (doc in docs) {
                val all = PdfInspect(PdfWriter.write(doc)).searchable
                for (s in secrets(w)) assertFalse(all.contains(s), "${w.id}: a secret is in the PDF")
                assertFalse(all.contains("xprv"), w.id)
                // no single word of the wallet stands alone as a shown string, the way the opt-in sheet writes them
                for (word in w.words) assertFalse(all.contains("($word) Tj"), "${w.id}: the word '$word' is shown")
            }
        }
    }

    @Test
    fun a_passphrase_sheet_has_no_seal_picture_and_no_seal_code() {
        val code = pass.walletSeal.code
        val pdf = PdfInspect(PdfWriter.write(PrintSheets.standard(pass.input(), Paper.A4)))
        assertFalse(pdf.searchable.contains(code))
        // the card of a passphrase wallet is on its own page, after the blank one
        assertEquals(listOf("front", "spacer", "card"), PrintSheets.standard(pass.input(), Paper.A4).pages.map { it.name })
        val withSeal = PdfInspect(PdfWriter.write(PrintSheets.standard(plain.input(), Paper.A4)))
        assertTrue(withSeal.searchable.contains(plain.walletSeal.code))
    }

    @Test
    fun a_saved_pdf_carries_no_metadata_at_all() {
        val text = String(PdfWriter.write(PrintSheets.standard(plain.input(), Paper.A4)), Charsets.ISO_8859_1)
        listOf("/Info", "/Metadata", "/CreationDate", "/ModDate", "/Producer", "/Creator", "/Author", "/Title", "/Subject", "/Keywords", "/ID", "xpacket")
            .forEach { assertFalse(text.contains(it), it) }
    }

    @Test
    fun the_same_model_gives_the_same_bytes_and_the_file_is_small() {
        val a = PdfWriter.write(PrintSheets.standard(plain.input(), Paper.A4))
        val b = PdfWriter.write(PrintSheets.standard(plain.input(), Paper.A4))
        assertContentEquals(a, b)
        assertTrue(String(a, Charsets.ISO_8859_1).startsWith("%PDF-1.4"))
        assertTrue(String(a, Charsets.ISO_8859_1).trimEnd().endsWith("%%EOF"))
        // vector text and QR, standard fonts not embedded, seals as small images
        assertFalse(String(a, Charsets.ISO_8859_1).contains("/FontFile"))
        println("two-page standard sheet: ${a.size} bytes; passphrase sheet: " + PdfWriter.write(PrintSheets.standard(pass.input(), Paper.A4)).size)
        assertTrue(a.size < 60_000, "${a.size} bytes")
    }

    @Test
    fun the_cross_reference_offsets_point_at_their_objects() {
        val bytes = PdfWriter.write(PrintSheets.standard(plain.input(), Paper.A4))
        val text = String(bytes, Charsets.ISO_8859_1)
        val start = text.substringAfter("startxref\n").substringBefore("\n").toInt()
        assertTrue(text.substring(start).startsWith("xref\n"))
        val rows = text.substring(start).lines().drop(3).takeWhile { it.endsWith(" n ") }
        rows.forEachIndexed { i, r -> assertTrue(text.substring(r.take(10).toInt()).startsWith("${i + 1} 0 obj"), "object ${i + 1}") }
    }

    // ── the words sheet never reaches a plain PDF writer ──

    private fun secretDoc(paper: Paper = Paper.A4) = PrintDocument(listOf(PrintSheets.printed(plain.input(), plain.secret(), paper)))

    @Test
    fun the_secret_page_is_marked_and_the_plain_writer_refuses_it() {
        val doc = secretDoc()
        assertTrue(doc.pages.single().secret && doc.hasSecret)
        assertFalse(PrintSheets.standard(plain.input(), Paper.A4).hasSecret)
        assertFailsWith<SecretPageException> { PdfWriter.write(doc) }
        // a secret page hidden among standard pages is refused too
        val mixed = PrintDocument(PrintSheets.standard(plain.input(), Paper.A4).pages + doc.pages)
        assertFailsWith<SecretPageException> { PdfWriter.write(mixed) }
        // and one rebuilt by hand from its items, since the mark is on the page and not on a name
        assertTrue(PrintSheets.printed(pass.input(), SecretInput(pass.words, null, "2026-12-02"), Paper.A4).secret)
    }

    @Test
    fun save_as_pdf_cannot_be_given_the_secret_page() {
        val saver = PdfSaveViewModel({ 0L }, { "x.pdf" }, { secretDoc(it) })
        saver.begin(); saver.continueFromNote(); saver.locationChosen("com.android.externalstorage.documents")
        assertEquals(PdfPhase.WRITING, saver.state.phase)
        assertNull(saver.bytes())
        assertEquals(PdfPhase.FAILED, saver.state.phase)
        assertEquals(PdfError.SECRET, saver.state.error)
    }

    @Test
    fun only_the_encrypted_backup_calls_the_secret_entry_point() {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").isFile) d = d.parentFile
        val root = d!!
        val users = root.walkTopDown().filter { it.isFile && it.extension == "kt" && "/build/" !in it.path && "/tor-shim/" !in it.path }
            .filter { it.readText().contains("writeForEncryptedBackup") }.map { it.name }.toSortedSet()
        assertEquals(sortedSetOf("BackupSheets.kt", "PdfWriter.kt", "PdfWriterTest.kt"), users, "who calls the secret PDF entry point")
    }

    @Test
    fun a_save_as_pdf_flow_asks_before_a_cloud_place_and_writes_the_standard_sheet() {
        val entry = AddressEntry(Chain.RECEIVE, 0, plain.address, ProofState.UNUSED, 0, plain.addressSeal, false)
        val saver = PdfSaveViewModel({ 1_764_547_200_000L }, { PdfNames.sheet("Everyday", it) }, { PrintDocument(listOf(PrintSheets.receiveCard(entry.address, entry.seal, it))) }, Paper.LETTER)
        saver.begin()
        assertEquals(PdfPhase.NOTE, saver.state.phase)
        saver.continueFromNote()
        assertEquals("simplysats-sheet-Everyday-2025-12-01.pdf", saver.state.suggestedName)
        saver.locationChosen("com.google.android.apps.docs.storage")
        assertEquals(PdfPhase.CLOUD_WARNING, saver.state.phase)
        saver.cloudBack()
        assertEquals(PdfPhase.LOCATION, saver.state.phase)
        saver.locationChosen("com.android.providers.downloads.documents")
        val bytes = saver.bytes()!!
        assertEquals(listOf(612 to 792), PdfInspect(bytes).mediaBoxes)
        saver.written(true)
        assertEquals(PdfPhase.DONE, saver.state.phase)
    }

    @Test
    fun names_are_safe_for_a_file_system_and_a_shell() {
        assertEquals("simplysats-sheet-Everyday-2026-12-01.pdf", PdfNames.sheet("Everyday", "2026-12-01"))
        assertEquals("simplysats-sheet-a-b-c-2026-12-01.pdf", PdfNames.sheet("a/b\\c", "2026-12-01"))
        assertEquals("wallet", PdfNames.safe("  .. "))
        assertTrue(PdfNames.safe("x".repeat(500)).length <= 60)
        assertTrue(PdfNames.sheet("tab\there", "d").none { it.isISOControl() })
    }
}
