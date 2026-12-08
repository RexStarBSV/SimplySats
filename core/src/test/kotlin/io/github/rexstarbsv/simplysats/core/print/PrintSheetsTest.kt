// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PrintSheetsTest {
    private val wallets = PrintFixtures.wallets()
    private val plain = wallets.filter { it.passphrase.isEmpty() }
    private val withPass = wallets.filter { it.passphrase.isNotEmpty() }

    private fun decode(payload: String): String {
        val (side, px) = QrMatrix.encode(payload).pixels(4)
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, px)))
        return QRCodeReader().decode(bitmap).text
    }

    private fun secrets(w: SampleWallet): List<String> = buildList {
        add(w.words.joinToString(" "))
        for (i in 0..w.words.size - 3) add(w.words.subList(i, i + 3).joinToString(" "))
        add(w.xprv)
        add(w.account.xprv())
        add(Hex.encode(io.github.rexstarbsv.simplysats.core.Bip39.seed(w.words.joinToString(" "), w.passphrase)))
        if (w.passphrase.isNotEmpty()) add(w.passphrase)
    }

    private fun standardPages(w: SampleWallet, paper: Paper) = PrintSheets.standard(w.input(), paper).pages

    /** The watch-only card: the back of the words sheet, or the own page of a passphrase wallet. */
    private fun cardOf(w: SampleWallet, paper: Paper = Paper.A4) = standardPages(w, paper).last()

    @Test
    fun a_passphrase_wallet_prints_its_card_on_its_own_page_never_on_the_back_of_the_words() {
        for (w in withPass) for (paper in Paper.values()) {
            val pages = standardPages(w, paper)
            assertEquals(listOf("front", "spacer", "card"), pages.map { it.name }, w.id)
            assertTrue(PrintText.TITLE_CARD_APART in pages[2].lines(), "the card is headed to be kept apart")
            assertEquals("Keep this card apart from your recovery words", PrintText.TITLE_CARD_APART)
            assertEquals(listOf(w.xpub, w.address), pages[2].qrs.map { it.payload })
            // a page between the words and the card, so two-sided printing cannot put the card on the back of the words
            assertTrue(pages[0].qrs.isEmpty() && pages[1].qrs.isEmpty() && pages[1].seals.isEmpty())
            assertEquals(PrintText.SPACER, pages[1].lines().joinToString(" "))
            assertTrue(pages[0].lines().none { it == PrintText.TITLE_CARD_APART || it == PrintText.TITLE_BACK })
            assertTrue(pages[0].lines().none { it == w.xpub })
        }
    }

    @Test
    fun a_standard_wallet_keeps_the_two_sided_sheet() {
        for (w in plain) for (paper in Paper.values()) {
            assertEquals(listOf("front", "back"), standardPages(w, paper).map { it.name }, w.id)
            assertTrue(PrintText.TITLE_CARD_APART !in standardPages(w, paper)[1].lines())
        }
        assertFailsWith(IllegalArgumentException::class) { PrintSheets.card(plain.first().input(), Paper.A4) }
        assertFailsWith(IllegalArgumentException::class) { PrintSheets.back(withPass.first().input(), Paper.A4) }
    }

    @Test
    fun the_sample_set_has_both_kinds_of_wallet() {
        assertEquals(10, wallets.size)
        assertTrue(plain.isNotEmpty() && withPass.isNotEmpty())
    }

    @Test
    fun the_standard_sheet_holds_no_secret() {
        for (paper in Paper.values()) for (w in wallets) {
            val content = PrintSheets.standard(w.input(), paper).content()
            val everything = content.joinToString("\n")
            for (secret in secrets(w)) assertFalse(everything.contains(secret), "${w.id}: standard sheet shows a secret")
            assertFalse(w.xprv in content)
            assertFalse(content.any { it.startsWith("xprv") }, w.id)
        }
    }

    @Test
    fun the_sheet_input_has_no_place_for_a_secret() {
        val fields = SheetInput::class.java.declaredFields.map { it.name }.toSet()
        assertEquals(
            setOf("walletName", "wordCount", "passphraseUsed", "created", "xpub", "receiveAddress", "walletSeal", "addressSeal"),
            fields,
        )
    }

    @Test
    fun the_front_has_empty_numbered_boxes_with_a_baseline() {
        for (w in wallets) {
            val page = standardPages(w, Paper.A4)[0]
            val boxes = page.items.filterIsInstance<RectItem>().filter { it.stroke == Tone.HAIRLINE && it.radius == 3.0 }
            assertEquals(w.words.size, boxes.size)
            val numbers = page.texts.filter { it.size == 8.0 && it.tone == Tone.MUTED && it.lines.all { l -> l.all(Char::isDigit) } }.flatMap { it.lines }
            assertEquals((1..w.words.size).map { it.toString() }, numbers)
            val baselines = page.items.filterIsInstance<LineItem>().filter { it.tone == Tone.INK }
            assertEquals(w.words.size, baselines.size)
            assertEquals(w.words.size / 3, boxes.map { it.box.y }.distinct().size)
            assertEquals(3, boxes.map { it.box.x }.distinct().size)
            for (word in w.words.toSet()) assertFalse(page.lines().contains(word), "a word is printed in an empty box")
        }
    }

    @Test
    fun the_front_fields_and_strings() {
        val w = PrintFixtures.wallet("W24-B")
        val page = standardPages(w, Paper.A4)[0]
        val lines = page.lines()
        for (s in listOf(
            PrintText.TITLE_FRONT, "Keep this sheet offline, private and dry.", "FRONT", "Wallet", "W24-B", "Seal code", w.walletSeal.code,
            "Path", "m/44'/0'/0'", "Words", "24", "Passphrase", "yes", "no", "Created", "2026-12-01",
        )) assertTrue(s in lines, "missing: $s")
        assertEquals(1, page.seals.size)
        assertEquals(w.walletSeal, page.seals[0].seal)
        assertEquals(2, page.items.filterIsInstance<RectItem>().count { it.stroke == Tone.INK }, "two empty tick boxes")
        assertEquals(PrintText.STEPS_STANDARD, page.texts.filter { it.size == 9.0 && it.tone == Tone.INK }.map { it.lines.joinToString(" ") })
        assertTrue(PrintText.STEPS_STANDARD[1].contains("m/44'/0'/0'"))
        assertTrue(PrintText.STEPS_STANDARD[2].contains("different, empty wallet"))
    }

    @Test
    fun twelve_word_wallets_print_twelve_boxes() {
        val w = wallets.first { it.words.size == 12 }
        assertEquals("12", standardPages(w, Paper.A4)[0].lines().let { it[it.indexOf("Words") + 1] })
    }

    @Test
    fun created_is_a_line_to_fill_in_when_unknown() {
        val w = plain.first()
        val page = PrintSheets.front(w.input(created = null), Paper.A4)
        assertTrue("Created" in page.lines())
        assertFalse(page.lines().any { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) })
    }

    @Test
    fun the_back_has_the_card_and_the_receive_card() {
        val w = PrintFixtures.wallet("W24-B")
        val page = standardPages(w, Paper.A4)[1]
        val lines = page.lines()
        for (s in listOf(
            PrintText.TITLE_BACK, "Anyone who sees this card can see every payment of this wallet. Keep it private.", "BACK", w.walletSeal.code, "W24-B",
            "Scan with SimplySats on any phone to watch this wallet: receive and see the balance. Match the seal with the one on the front.",
            "cut here for a receive card",
            "Pay only to this address. Check its seal in the app before sending a large amount.",
        )) assertTrue(lines.contains(s) || lines.joinToString(" ").contains(s), "missing: $s")
        assertEquals(listOf(w.xpub, w.address), page.qrs.map { it.payload })
        assertEquals(listOf(w.walletSeal, w.addressSeal), page.seals.map { it.seal })
        assertTrue(page.items.filterIsInstance<LineItem>().any { it.dashed })
        val short = w.address.take(4) + "..." + w.address.takeLast(4)
        assertTrue(short in lines)
        assertEquals(1, lines.count { it == w.address }, "the full address is printed once, small, so its seal can be recreated from the paper")
        assertTrue(lines.none { it.contains(w.address) && it != w.address }, "never inside a longer line")
    }

    @Test
    fun the_short_address_is_first_four_and_last_four() {
        assertEquals("1Abc...wxyz", PrintText.shortAddress("1Abcdefghijklmnopqrstuvwxyz"))
    }

    @Test
    fun every_qr_decodes_to_exactly_its_string() {
        for (w in wallets) {
            for (paper in Paper.values()) {
                for (page in standardPages(w, paper)) for (qr in page.qrs) assertEquals(qr.payload, decode(qr.payload), w.id)
                val printed = PrintSheets.printed(w.input(), w.secret(), paper)
                assertEquals(w.xprv, printed.qrs.single().payload)
                assertEquals(w.xprv, decode(printed.qrs.single().payload), w.id)
            }
            val back = cardOf(w)
            assertEquals(w.xpub, decode(back.qrs[0].payload))
            assertEquals(w.address, decode(back.qrs[1].payload))
            assertTrue(w.xpub.startsWith("xpub") && w.xprv.startsWith("xprv"))
        }
    }

    @Test
    fun the_qr_payloads_equal_the_g5_gold_strings() {
        val root = JsonReader.parseObject(File(PrintFixtures.goldDir(), "g5-watch-only-qr.json").readText())

        @Suppress("UNCHECKED_CAST")
        for (s in root["sheets"] as List<Map<String, Any?>>) {
            val w = PrintFixtures.wallet(s["wallet"] as String)
            val qr = s["qr"] as Map<String, Map<String, Any?>>
            val back = cardOf(w)
            assertEquals(qr.getValue("watch_only_xpub")["payload"], back.qrs[0].payload)
            assertEquals(qr.getValue("receive_address")["payload"], back.qrs[1].payload)
            assertEquals(qr.getValue("opt_in_account_xprv")["payload"], PrintSheets.printed(w.input(), w.secret(), Paper.A4).qrs.single().payload)
        }
    }

    // Passphrase wallets

    @Test
    fun a_passphrase_wallet_prints_no_seal_and_no_code() {
        for (w in withPass) for (paper in Paper.values()) {
            val pages = standardPages(w, paper) + PrintSheets.printed(w.input(), w.secret(), paper)
            for (p in pages) {
                val text = p.content().joinToString("\n")
                assertFalse(text.contains(w.walletSeal.code), "${w.id} ${p.name}: seal code printed")
                assertFalse(text.contains(w.walletSeal.anchor), "${w.id} ${p.name}: seal anchor printed")
                assertFalse(text.contains(w.walletSeal.code.removePrefix("ik1")), "${w.id} ${p.name}: seal code printed")
                assertTrue(p.seals.none { it.seal == w.walletSeal }, "${w.id} ${p.name}: seal picture printed")
            }
            for (p in listOf(pages[0], pages[2], pages[3])) assertTrue(p.lines().joinToString(" ").contains(PrintText.SEAL_OMITTED), "${w.id} ${p.name}")
            assertFalse(PrintText.L_SEAL in pages[0].lines(), "no seal code field on the front")
            assertFalse(pages[2].lines().joinToString(" ").contains(PrintText.MATCH), "nothing to match on the front")
        }
    }

    @Test
    fun the_wallet_seal_picture_is_derivable_into_the_code_so_it_is_left_out_with_it() {
        val w = withPass.first()
        val shown = InkanSealProvider.rgb(w.walletSeal)
        assertTrue(shown.contentEquals(InkanSealProvider.rgb(InkanSealProvider().wallet(w.account.pubKey))))
        val otherKey = PrintFixtures.wallet("W24-B").account.pubKey
        assertFalse(shown.contentEquals(InkanSealProvider.rgb(InkanSealProvider().wallet(otherKey))))
    }

    @Test
    fun a_wallet_without_a_passphrase_prints_its_seal_and_code() {
        for (w in plain) {
            val pages = standardPages(w, Paper.A4)
            assertTrue(pages[0].seals.any { it.seal == w.walletSeal })
            assertTrue(w.walletSeal.code in pages[0].lines())
            assertTrue(pages[1].seals.any { it.seal == w.walletSeal })
            assertFalse(pages.flatMap { it.lines() }.joinToString(" ").contains("Seal not printed"))
        }
    }

    @Test
    fun the_receive_card_seal_is_the_address_seal() {
        for (w in wallets) assertTrue(cardOf(w).seals.any { it.seal == w.addressSeal })
    }

    // Opt-in variant

    @Test
    fun the_printed_variant_prints_the_words_in_the_boxes() {
        val w = PrintFixtures.wallet("W24-B")
        val page = PrintSheets.printed(w.input(), w.secret(), Paper.A4)
        val lines = page.lines()
        for (s in listOf(
            "SimplySats backup, printed", "Opt-in. Anyone who sees this sheet can take everything.", "SECRET", "Printed", "2026-12-02",
            "Passphrase", "not printed", "Private key (xprv)",
        )) assertTrue(s in lines, "missing: $s")
        assertTrue(lines.joinToString(" ").contains("Restores and spends this whole wallet, like the words. Store it as you store the words. Never photograph it."))
        assertFalse("Created" in lines)
        assertFalse("yes" in lines || "no" in lines, "no tick boxes")
        val words = page.texts.filter { it.mono && it.size == 10.5 }.flatMap { it.lines }.takeLast(w.words.size)
        assertEquals(w.words, words)
        assertTrue(page.items.filterIsInstance<RectItem>().none { it.stroke == Tone.INK }, "no tick boxes")
        val tag = page.texts.first { it.lines == listOf("SECRET") }
        assertEquals(Tone.RED, tag.tone)
        val xprvTitle = page.texts.first { it.lines == listOf("Private key (xprv)") }
        assertEquals(Tone.RED, xprvTitle.tone)
        assertTrue(page.items.filterIsInstance<RectItem>().any { it.stroke == Tone.RED && it.strokeWidth > 1.0 })
        assertTrue(page.items.none { it is TextItem && it.tone == Tone.RED && it.lines.joinToString().contains("Created") })
    }

    @Test
    fun red_is_only_on_the_printed_variant() {
        for (w in wallets) for (p in standardPages(w, Paper.A4) + PrintSheets.receiveCard(w.address, w.addressSeal, Paper.A4)) {
            assertTrue(p.items.none { (it is TextItem && it.tone == Tone.RED) || (it is RectItem && it.stroke == Tone.RED) || (it is LineItem && it.tone == Tone.RED) }, p.name)
        }
    }

    @Test
    fun the_printed_variant_never_prints_the_passphrase() {
        for (w in withPass) for (paper in Paper.values()) {
            val page = PrintSheets.printed(w.input(), w.secret(), paper)
            val text = page.content().joinToString("\n")
            assertFalse(text.contains(w.passphrase), w.id)
            assertTrue("not printed" in page.lines())
        }
        val fields = SecretInput::class.java.declaredFields.map { it.name }.toSet()
        assertEquals(setOf("words", "xprv", "printedDate"), fields)
    }

    @Test
    fun the_printed_variant_needs_the_matching_word_count() {
        val w = PrintFixtures.wallet("W24-B")
        val short = SecretInput(w.words.take(12), w.xprv, "2026-12-02")
        assertFailsWith(IllegalArgumentException::class) { PrintSheets.printed(w.input(), short, Paper.A4) }
    }

    private fun <T : Throwable> assertFailsWith(c: kotlin.reflect.KClass<T>, block: () -> Unit) {
        kotlin.test.assertFailsWith(c) { block() }
    }

    // Layout

    private fun allPages(): List<PrintPage> = Paper.values().flatMap { paper ->
        wallets.flatMap { w ->
            PrintSheets.standard(w.input(), paper).pages + PrintSheets.printed(w.input(), w.secret(), paper) +
                PrintSheets.receiveCard(w.address, w.addressSeal, paper)
        }
    }

    private fun Item.box(): Box? = when (this) {
        is TextItem -> box
        is RectItem -> box
        is QrItem -> box
        is SealItem -> box
        is IconItem -> box
        is LineItem -> Box(minOf(x1, x2), minOf(y1, y2), kotlin.math.abs(x2 - x1), kotlin.math.abs(y2 - y1))
    }

    @Test
    fun everything_sits_inside_the_margins_on_a4_and_letter() {
        for (p in allPages()) for (item in p.items) {
            val b = item.box()!!
            val m = PrintSheets.MARGIN - 0.01
            assertTrue(b.x >= m && b.right <= p.paper.widthPt - m && b.y >= m && b.bottom <= p.paper.heightPt - m, "${p.name} ${p.paper}: $item")
        }
    }

    @Test
    fun text_fits_its_box() {
        for (p in allPages()) for (t in p.texts) {
            for (line in t.lines) assertTrue(TextMeasure.width(line, t.size, t.bold, t.mono) <= t.box.w + 0.01, "${p.name}: '$line' is too wide")
            assertTrue(t.lines.size * t.leading <= t.box.h + t.leading * 0.35, "${p.name}: ${t.lines} is too tall")
        }
    }

    @Test
    fun text_qr_seal_and_icon_never_overlap() {
        for (p in allPages()) {
            val blocks = p.items.filter { it is TextItem || it is QrItem || it is SealItem || it is IconItem }
            for (i in blocks.indices) for (j in i + 1 until blocks.size) {
                assertFalse(blocks[i].box()!!.overlaps(blocks[j].box()!!), "${p.name} ${p.paper}: ${blocks[i]} overlaps ${blocks[j]}")
            }
        }
    }

    @Test
    fun the_text_is_the_same_on_a4_and_letter() {
        for (w in wallets) {
            assertEquals(PrintSheets.standard(w.input(), Paper.A4).content(), PrintSheets.standard(w.input(), Paper.LETTER).content())
            assertEquals(
                PrintSheets.printed(w.input(), w.secret(), Paper.A4).content(),
                PrintSheets.printed(w.input(), w.secret(), Paper.LETTER).content(),
            )
        }
        assertEquals(595, Paper.A4.widthPt)
        assertEquals(842, Paper.A4.heightPt)
        assertEquals(612, Paper.LETTER.widthPt)
        assertEquals(792, Paper.LETTER.heightPt)
    }

    @Test
    fun a_watch_only_wallet_prints_only_the_back() {
        val w = plain.first()
        val doc = PrintSheets.standard(SheetInput(w.id, 0, false, null, w.xpub, w.address, w.walletSeal, w.addressSeal), Paper.A4, watchOnly = true)
        assertEquals(listOf("back"), doc.pages.map { it.name })
    }

    @Test
    fun the_receive_card_page() {
        val w = plain.first()
        val page = PrintSheets.receiveCard(w.address, w.addressSeal, Paper.LETTER)
        assertEquals(listOf(w.address), page.qrs.map { it.payload })
        assertEquals(listOf(w.addressSeal), page.seals.map { it.seal })
        assertTrue(PrintText.PAY_ONLY in page.lines().joinToString(" "))
        assertNotEquals(0, page.items.size)
    }

    @Test
    fun the_path_is_the_fixed_one() {
        assertEquals("m/44'/0'/0'", Keygen.PATH)
        for (w in wallets) assertTrue("m/44'/0'/0'" in standardPages(w, Paper.A4)[0].lines())
    }

    // Gold

    @Test
    fun g7_print_gold() {
        val file = File(PrintFixtures.goldDir(), "g7-print.json")
        val root = JsonReader.parseObject(file.readText(Charsets.UTF_8))
        assertEquals(file.readText(Charsets.UTF_8), G7Gold.build(), "gold/g7-print.json is out of date (gradle :core:writeG7Gold)")

        @Suppress("UNCHECKED_CAST")
        val sheets = root["sheets"] as List<Map<String, Any?>>
        assertEquals(wallets.map { it.id }, sheets.map { it["wallet"] })
        for (s in sheets) {
            val w = PrintFixtures.wallet(s["wallet"] as String)
            for (paper in Paper.values()) {
                val pages = standardPages(w, paper)
                assertEquals(s["pages"], pages.map { it.name })
                assertEquals(s["front_text"], pages[0].lines())
                if (w.passphrase.isEmpty()) {
                    assertEquals(s["back_text"], pages[1].lines())
                } else {
                    assertEquals(s["spacer_text"], pages[1].lines())
                    assertEquals(s["card_text"], pages[2].lines())
                }
            }
            val joined = listOf("front_text", "back_text", "spacer_text", "card_text").flatMap { (s[it] as? List<*>).orEmpty() }
            for (secret in secrets(w)) assertFalse(joined.joinToString("\n").contains(secret), "g7 holds a secret")
            if (s["passphrase_used"] == true) {
                assertEquals(null, s["wallet_seal_code"])
                assertFalse(joined.joinToString("\n").contains(w.walletSeal.code))
            }
        }
    }
}
