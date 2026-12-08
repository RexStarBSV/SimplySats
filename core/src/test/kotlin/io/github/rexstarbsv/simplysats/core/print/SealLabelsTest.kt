// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import inkan.Inkan
import inkan.SealV3
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.check.CheckResult
import io.github.rexstarbsv.simplysats.core.check.InkanChecker
import io.github.rexstarbsv.simplysats.core.model.SealDetails
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Every seal picture on paper has a small muted line that says what it is and how to recreate it. */
class SealLabelsTest {
    private val wallets = PrintFixtures.wallets()
    private val labels = mapOf(
        Inkan.KIND_ACCOUNT to SheetTexts.ENGLISH.lSealWallet,
        Inkan.KIND_ADDRESS to SheetTexts.ENGLISH.lSealAddress,
        PageSeals.KIND to SheetTexts.ENGLISH.lSealPage,
    )

    private fun stampedPages(w: SampleWallet, paper: Paper): List<PrintPage> {
        val stamp = PrintStamp.create(PrintStamp.forWallet(w.walletSeal, w.passphrase.isNotEmpty()), 1_796_463_000_000L, ByteArray(8) { (it + 1).toByte() })
        val standard = PageMarks.stamped(PrintSheets.standard(w.input(), paper), stamp).pages
        val printed = PageMarks.stamped(PrintDocument(listOf(PrintSheets.printed(w.input(), w.secret(), paper))), stamp).pages
        val receive = PageMarks.stamped(PrintDocument(listOf(PrintSheets.receiveCard(w.address, w.addressSeal, paper))), PrintStamp.create(null, 1_796_463_000_000L, ByteArray(8))).pages
        return standard + printed + receive
    }

    @Test
    fun theTextsNameTheKindTheCellsAndTheData() {
        val wallet = SealLabels.WALLET
        assertTrue(wallet.startsWith("Wallet seal: Inkan v3, kind account, ${SealV3.resolveKind("account").first} cells."), wallet)
        assertTrue("66 hex" in wallet && "tap the seal in the app" in wallet && "More > Inkan Checker" in wallet, wallet)
        val address = SealLabels.ADDRESS
        assertTrue(address.startsWith("Address seal: Inkan v3, kind address, ${SealV3.resolveKind("address").first} cells."), address)
        assertTrue("the address printed here" in address && "More > Inkan Checker" in address, address)
        val page = SealLabels.PAGE
        assertTrue(page.startsWith("Page seal: Inkan v3, kind ss:page, ${SealV3.resolveKind("ss:page").first} cells."), page)
        assertTrue("ID|n|m|ref" in page && "ik1" in page && "or -" in page && page.endsWith("More > Inkan Checker > Sheet page."), page)
        for (t in labels.values) assertTrue(t.all { it.code in 0x20..0x7E }, "plain ASCII, so the PDF prints it in every language: $t")
        assertFalse(labels.values.any { '\u2014' in it })
    }

    @Test
    fun everySealPictureHasItsLabelMutedAtAboutSixAndAHalfPointAndNothingOverlaps() {
        for (paper in Paper.values()) for (w in wallets) for (page in stampedPages(w, paper)) {
            for (seal in page.seals) {
                val text = assertNotNull(labels[seal.seal.kind], "an unlabelled kind ${seal.seal.kind}")
                val item = assertNotNull(page.texts.firstOrNull { it.lines.joinToString(" ") == text }, "${page.name} ${w.id} ${seal.seal.kind}: no label")
                assertEquals(Tone.MUTED, item.tone)
                assertTrue(item.size in 6.0..7.0, "${item.size}")
                assertFalse(item.box.overlaps(seal.box), "${page.name}: the label overlaps its seal")
            }
        }
    }

    @Test
    fun aLabelIsNeverPrintedWithoutItsSeal() {
        for (w in wallets) for (page in stampedPages(w, Paper.A4)) {
            val kinds = page.seals.map { it.seal.kind }.toSet()
            for ((kind, text) in labels) {
                val printed = page.texts.any { it.lines.joinToString(" ") == text }
                assertEquals(kind in kinds, printed, "${w.id} ${page.name} $kind")
            }
        }
    }

    @Test
    fun theLabelsFitTheirLines() {
        for (paper in Paper.values()) for (w in wallets) for (page in stampedPages(w, paper)) for (t in page.texts) {
            if (t.size != SealLabels.SIZE) continue
            val lines = t.lines.size
            val limit = when (t.lines.joinToString(" ")) {
                SealLabels.PAGE -> 1
                SealLabels.WALLET -> if (page.name == "front" || page.name == "printed") 1 else 3
                else -> 2
            }
            assertTrue(lines <= limit, "${page.name} ${w.id}: ${t.lines}")
        }
    }

    @Test
    fun theAddressOnTheReceiveCardIsPrintedInFullSoItsSealCanBeRecreatedFromPaper() {
        for (w in wallets) for (page in stampedPages(w, Paper.A4)) {
            val seal = page.seals.firstOrNull { it.seal.kind == Inkan.KIND_ADDRESS } ?: continue
            val printed = page.lines().filter { it == w.address }
            assertEquals(1, printed.size, "${page.name}: the full address text appears once")
            val r = assertIs<CheckResult.Drawn>(InkanChecker.text("address", printed.single()))
            assertEquals(seal.seal.anchor, r.seal.anchor)
        }
    }

    @Test
    fun thePageSealIsRecreatedFromWhatTheSheetPrints() {
        for (w in wallets) for (page in stampedPages(w, Paper.LETTER)) {
            val seal = page.seals.single { it.seal.kind == PageSeals.KIND }
            val mark = Regex("Print ([A-Z2-9]{4}-[A-Z2-9]{4}), page (\\d+) of (\\d+)").find(page.lines().single { it.startsWith("Print ") })!!
            val (id, n, m) = mark.destructured
            val code = page.lines().firstOrNull { Regex("ik1[0-9a-f]{16}").matches(it) }
            val r = assertIs<CheckResult.Drawn>(InkanChecker.sheetPage(id, n, m, code ?: InkanChecker.NONE))
            assertEquals(seal.seal.anchor, r.seal.anchor, "${w.id} ${page.name}")
        }
    }

    @Test
    fun theWalletSealIsRecreatedFromTheAccountKeyTheAppShows() {
        for (w in wallets.filter { it.passphrase.isEmpty() }) {
            val printed = PrintSheets.back(w.input(), Paper.A4).seals.single { it.seal.kind == Inkan.KIND_ACCOUNT }.seal
            val data = assertNotNull(SealDetails(w.walletSeal).data)
            assertEquals(Hex.encode(w.account.pubKey), data)
            val r = assertIs<CheckResult.Drawn>(InkanChecker.text("account", data))
            assertEquals(printed.anchor, r.seal.anchor, w.id)
        }
    }
}
