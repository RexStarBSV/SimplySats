// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import inkan.Inkan
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.PASSWORD
import io.github.rexstarbsv.simplysats.core.TestEnv
import io.github.rexstarbsv.simplysats.core.vm.PrintViewModel
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PageMarksTest {
    private val wallets = PrintFixtures.wallets()
    private val rnd = ByteArray(8) { (it * 17 + 3).toByte() }
    private val time = 1_796_463_000_000L

    private fun ref(w: SampleWallet) = PrintStamp.forWallet(w.walletSeal, w.passphrase.isNotEmpty())

    private fun stamp(w: SampleWallet, t: Long = time, r: ByteArray = rnd) = PrintStamp.create(ref(w), t, r)

    private fun stampedStandard(w: SampleWallet, paper: Paper, s: PrintStamp = stamp(w)) =
        PageMarks.stamped(PrintSheets.standard(w.input(), paper), s)

    @Test
    fun every_page_of_a_job_has_the_same_id_and_its_own_page_number() {
        for (w in wallets) for (paper in Paper.values()) {
            val s = stamp(w)
            val doc = stampedStandard(w, paper, s)
            val n = doc.pages.size
            assertEquals(if (w.passphrase.isEmpty()) 2 else 3, n)
            doc.pages.forEachIndexed { i, p ->
                assertTrue("Print ${s.id}, page ${i + 1} of $n" in p.lines(), "${w.id} ${p.name}")
                assertEquals(1, p.seals.count { it.seal.kind == PageSeals.KIND })
                assertEquals(PageSeals.seal(s, i + 1, n), p.seals.single { it.seal.kind == PageSeals.KIND }.seal)
            }
        }
    }

    @Test
    fun the_spacer_page_is_marked_too() {
        val w = wallets.first { it.passphrase.isNotEmpty() }
        val doc = stampedStandard(w, Paper.A4)
        assertEquals(listOf("front", "spacer", "card"), doc.pages.map { it.name })
        assertTrue(doc.pages[1].lines().any { it.endsWith("page 2 of 3") })
    }

    @Test
    fun a_secret_page_stays_secret_and_gets_a_mark() {
        val w = wallets.first { it.passphrase.isEmpty() }
        val page = PrintSheets.printed(w.input(), w.secret(), Paper.A4)
        val doc = PageMarks.stamped(PrintDocument(listOf(page)), stamp(w))
        assertTrue(doc.pages.single().secret)
        assertTrue(doc.pages.single().lines().any { it.endsWith("page 1 of 1") })
    }

    @Test
    fun anyone_can_recompute_the_page_seal_from_what_the_page_prints() {
        val w = wallets.first { it.passphrase.isEmpty() }
        val s = stamp(w)
        val page = stampedStandard(w, Paper.A4, s).pages[1]
        val line = page.lines().last { it.startsWith("Print ") }
        val m = Regex("Print ([A-Z2-9-]{9}), page (\\d+) of (\\d+)").matchEntire(line)!!
        val data = "${m.groupValues[1].replace("-", "")}|${m.groupValues[2]}|${m.groupValues[3]}|${w.walletSeal.code.removePrefix("ik1")}"
        val kind = "ss:page"
        val k = kind.toByteArray()
        val anchor = Hex.encode(MessageDigest.getInstance("SHA-256").digest("inkan/v1\u0000".toByteArray() + byteArrayOf(k.size.toByte()) + k + data.toByteArray()))
        assertEquals(anchor, page.seals.single { it.seal.kind == kind }.seal.anchor)
        assertEquals(anchor, Hex.encode(Inkan.digest(data, kind)))
    }

    @Test
    fun a_wallet_with_a_25th_word_puts_no_seal_code_in_its_marks() {
        for (w in wallets.filter { it.passphrase.isNotEmpty() }) {
            val s = stamp(w)
            assertEquals(null, s.walletRef)
            for (p in stampedStandard(w, Paper.A4, s).pages) {
                assertFalse(p.content().joinToString("\n").contains(w.walletSeal.code))
                assertTrue(p.seals.none { it.seal == w.walletSeal })
            }
            assertFalse(PageSeals.data(s.id, 1, 3, s.walletRef).contains(w.walletSeal.code))
        }
    }

    @Test
    fun the_sheet_text_without_the_mark_is_unchanged() {
        for (w in wallets) assertTrue(PrintSheets.standard(w.input(), Paper.A4).pages.all { p -> p.lines().none { it.startsWith("Print ") } })
    }

    // The view model

    private fun fixedRandom(): (Int) -> ByteArray {
        var n = 0
        return { size -> ByteArray(size) { (n + it).toByte() }.also { n += 40 } }
    }

    @Test
    fun a_print_job_keeps_one_id_across_layouts_and_papers_and_the_next_job_has_another() {
        val e = TestEnv(seeded = 1)
        e.now = time
        val vm = PrintViewModel(e.services, random = fixedRandom())
        val job1 = vm.standardJob()
        val a = job1(Paper.A4)
        val b = job1(Paper.LETTER)
        val ids = { d: PrintDocument -> d.pages.flatMap { p -> p.lines().filter { it.startsWith("Print ") }.map { it.substringBefore(",") } }.toSet() }
        assertEquals(1, ids(a).size)
        assertEquals(ids(a), ids(b))
        val job2 = vm.standardJob()
        assertNotEquals(ids(a), ids(job2(Paper.A4)))
        val w = vm.wallet
        val expected = PrintStamp.create(PrintStamp.forWallet(w.seal, w.hasPassphrase), time, ByteArray(8) { it.toByte() })
        assertEquals(setOf("Print ${expected.id}"), ids(a))
    }

    @Test
    fun the_secret_job_and_a_receive_card_are_marked_and_the_secret_id_is_kept_for_the_job_only() {
        val e = TestEnv(seeded = 1)
        val vm = PrintViewModel(e.services, random = fixedRandom())
        vm.beginSecret()
        vm.confirm(PrintViewModel.CONFIRM_PHRASE)
        vm.unlock(PASSWORD)
        assertTrue(vm.startPrinting())
        val first = vm.secretDocument(Paper.A4).pages.single().lines().last { it.startsWith("Print ") }
        assertEquals(first, vm.secretDocument(Paper.LETTER).pages.single().lines().last { it.startsWith("Print ") })
        assertTrue(first.endsWith("page 1 of 1"))
        vm.finished()
        vm.beginSecret()
        vm.confirm(PrintViewModel.CONFIRM_PHRASE)
        vm.unlock(PASSWORD)
        vm.startPrinting()
        assertNotEquals(first, vm.secretDocument(Paper.A4).pages.single().lines().last { it.startsWith("Print ") })
        val entry = io.github.rexstarbsv.simplysats.core.vm.AddressesViewModel(e.services).entry(io.github.rexstarbsv.simplysats.core.model.Chain.RECEIVE, 0)!!
        val job = vm.receiveJob(entry)
        val card = job(Paper.A4)
        assertTrue(card.pages.single().lines().last { it.startsWith("Print ") }.endsWith("page 1 of 1"))
        assertEquals(card.pages.single().lines(), job(Paper.LETTER).pages.single().lines())
        val cardPage = card.pages.single()
        val cardId = cardPage.lines().last { it.startsWith("Print ") }.removePrefix("Print ").substringBefore(",")
        val cardSeal = cardPage.seals.single { it.seal.kind == PageSeals.KIND }.seal
        assertEquals(PageSeals.seal(cardId, 1, 1, null), cardSeal, "a receive card is marked without the wallet seal")
        assertNotEquals(PageSeals.seal(cardId, 1, 1, vm.wallet.seal.code), cardSeal)
    }

    // Layout

    private fun allMarked(): List<Pair<PrintPage, PrintPage>> = Paper.values().flatMap { paper ->
        wallets.flatMap { w ->
            val s = stamp(w)
            listOf(
                PrintSheets.standard(w.input(), paper),
                PrintDocument(listOf(PrintSheets.printed(w.input(), w.secret(), paper))),
                PrintDocument(listOf(PrintSheets.receiveCard(w.address, w.addressSeal, paper))),
            ).flatMap { d -> d.pages.zip(PageMarks.stamped(d, s).pages) }
        }
    }

    @Test
    fun the_mark_sits_at_one_place_below_all_the_content_and_inside_the_margins() {
        for ((plain, marked) in allMarked()) {
            val added = marked.items.drop(plain.items.size)
            assertEquals(3, added.size)
            val seal = added.filterIsInstance<SealItem>().single().box
            val texts = added.filterIsInstance<TextItem>()
            assertEquals(2, texts.size)
            val text = texts[0]
            val label = texts[1]
            assertEquals(listOf(SheetTexts.ENGLISH.lSealPage), label.lines)
            val top = minOf(seal.y, text.box.y)
            for (item in plain.items) {
                val b = when (item) {
                    is TextItem -> item.box
                    is RectItem -> item.box
                    is QrItem -> item.box
                    is SealItem -> item.box
                    is IconItem -> item.box
                    is LineItem -> Box(minOf(item.x1, item.x2), minOf(item.y1, item.y2), kotlin.math.abs(item.x2 - item.x1), kotlin.math.abs(item.y2 - item.y1))
                }
                assertTrue(b.bottom <= top, "${plain.name} ${plain.paper}: content reaches the mark: $item")
            }
            val m = PrintSheets.MARGIN - 0.01
            for (b in listOf(seal, text.box, label.box)) {
                assertTrue(b.x >= m && b.right <= plain.paper.widthPt - m && b.y >= m && b.bottom <= plain.paper.heightPt - PageMarks.EDGE + 0.01, "${plain.name}: $b")
            }
            assertEquals(PrintSheets.MARGIN, seal.x)
            assertEquals(plain.paper.heightPt - PageMarks.EDGE, seal.bottom)
            assertFalse(seal.overlaps(text.box))
            assertFalse(seal.overlaps(label.box))
            assertFalse(text.box.overlaps(label.box))
            assertTrue(label.box.bottom <= seal.bottom + 0.01, "the label stays within the height of the seal")
            assertEquals(Tone.MUTED, label.tone)
            assertTrue(label.size in 6.0..7.0)
            assertEquals(1, label.lines.size)
            assertTrue(TextMeasure.width(label.lines.single(), label.size, false, false) <= label.box.w)
            assertEquals(Tone.MUTED, text.tone)
            assertTrue(text.size <= 8.0)
            assertTrue(TextMeasure.width(text.lines.single(), text.size, text.bold, text.mono) <= text.box.w)
        }
    }

    @Test
    fun a_marked_document_is_a_plain_pdf_unless_it_is_secret() {
        val w = wallets.first { it.passphrase.isEmpty() }
        PdfWriter.write(stampedStandard(w, Paper.A4))
        PdfWriter.write(stampedStandard(w, Paper.LETTER))
        assertFailsWith<SecretPageException> { PdfWriter.write(PageMarks.stamped(PrintDocument(listOf(PrintSheets.printed(w.input(), w.secret(), Paper.A4))), stamp(w))) }
    }

}
