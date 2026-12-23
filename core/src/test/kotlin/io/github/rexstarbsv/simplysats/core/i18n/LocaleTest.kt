// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.i18n

import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupKind
import io.github.rexstarbsv.simplysats.core.backup.BackupPayload
import io.github.rexstarbsv.simplysats.core.backup.BackupWallet
import io.github.rexstarbsv.simplysats.core.TestEnv
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.model.Amounts
import io.github.rexstarbsv.simplysats.core.model.LanguageChoice
import io.github.rexstarbsv.simplysats.core.model.MemoryLanguageStore
import io.github.rexstarbsv.simplysats.core.model.PaymentInput
import io.github.rexstarbsv.simplysats.core.print.Box
import io.github.rexstarbsv.simplysats.core.print.IconItem
import io.github.rexstarbsv.simplysats.core.print.Item
import io.github.rexstarbsv.simplysats.core.print.PageSeals
import io.github.rexstarbsv.simplysats.core.print.SealLabels
import io.github.rexstarbsv.simplysats.core.print.TextMeasure
import io.github.rexstarbsv.simplysats.core.print.Tone
import io.github.rexstarbsv.simplysats.core.print.LineItem
import io.github.rexstarbsv.simplysats.core.print.PageMarks
import io.github.rexstarbsv.simplysats.core.print.PrintDocument
import io.github.rexstarbsv.simplysats.core.print.PrintStamp
import io.github.rexstarbsv.simplysats.core.print.QrItem
import io.github.rexstarbsv.simplysats.core.print.RectItem
import io.github.rexstarbsv.simplysats.core.print.SealItem
import io.github.rexstarbsv.simplysats.core.print.TextItem
import io.github.rexstarbsv.simplysats.core.print.Paper
import io.github.rexstarbsv.simplysats.core.print.PdfWriter
import io.github.rexstarbsv.simplysats.core.print.PrintFixtures
import io.github.rexstarbsv.simplysats.core.print.PrintSheets
import io.github.rexstarbsv.simplysats.core.print.QrMatrix
import io.github.rexstarbsv.simplysats.core.print.SheetTexts
import io.github.rexstarbsv.simplysats.core.print.WinAnsi
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.SendError
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import java.io.File
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocaleTest {
    private val ADDRESS = "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa"

    private val saved = Locale.getDefault()

    @AfterTest
    fun restore() = Locale.setDefault(saved)

    /** The seven translations, English, and two locales with other digits and case rules, to flush out anything that follows the default locale. */
    private val locales = listOf("en", "de", "es", "fr", "ja", "pt-BR", "ru", "zh-CN", "ar-EG", "tr-TR", "hi-IN").map(Locale::forLanguageTag)

    private fun <T> inEveryLocale(block: () -> T): List<T> = locales.map { Locale.setDefault(it); block() }

    @Test
    fun theChoiceMapsToItsTagAndBack() {
        assertNull(LanguageChoice.SYSTEM.tag)
        assertEquals(
            listOf(null, "en", "de", "es", "fr", "ja", "pt", "ru", "zh-CN"),
            LanguageChoice.values().map { it.tag },
        )
        for (c in LanguageChoice.values()) assertEquals(c, LanguageChoice.fromTag(c.tag))
        assertEquals(LanguageChoice.SYSTEM, LanguageChoice.fromTag("xx"))
        assertEquals(LanguageChoice.GERMAN, LanguageChoice.resourceLanguage(Locale.forLanguageTag("de-AT")))
        assertEquals(LanguageChoice.CHINESE, LanguageChoice.resourceLanguage(Locale.forLanguageTag("zh-Hans-CN")))
        assertEquals(LanguageChoice.ENGLISH, LanguageChoice.resourceLanguage(Locale.forLanguageTag("zh-TW")))
        assertEquals(LanguageChoice.ENGLISH, LanguageChoice.resourceLanguage(Locale.forLanguageTag("it")))
    }

    @Test
    fun aLanguageOutsideTheEightGetsEnglishAndStaysLeftToRight() {
        for (tag in listOf("ar-EG", "he-IL", "fa-IR", "ur-PK", "hi-IN", "ne-NP", "zh-TW", "it")) {
            val l = LanguageChoice.textLocale(Locale.forLanguageTag(tag))
            assertEquals("en", l.language, tag)
            assertEquals("12,345", java.text.NumberFormat.getIntegerInstance(l).format(12345L), tag)
        }
        for (tag in listOf("en-GB", "de-CH", "pt-BR", "zh-CN", "ja-JP", "ru-RU")) {
            assertEquals(Locale.forLanguageTag(tag), LanguageChoice.textLocale(Locale.forLanguageTag(tag)), tag)
        }
    }

    @Test
    fun theStoredChoiceIsAppliedAfterARestartAndTheDefaultFollowsThePhone() {
        val env = io.github.rexstarbsv.simplysats.core.TestEnv()
        val store = MemoryLanguageStore()
        val first = SettingsViewModel(env.services, store)
        assertEquals(LanguageChoice.SYSTEM, first.state.language)
        first.setLanguage(LanguageChoice.JAPANESE)
        assertEquals(LanguageChoice.JAPANESE, store.load())
        val restarted = SettingsViewModel(env.services, store)
        assertEquals(LanguageChoice.JAPANESE, restarted.state.language)
        restarted.setLanguage(LanguageChoice.SYSTEM)
        assertEquals(LanguageChoice.SYSTEM, SettingsViewModel(env.services, store).state.language)
        assertNull(LanguageChoice.SYSTEM.locale)
        assertEquals(Locale.forLanguageTag("zh-CN"), LanguageChoice.CHINESE.locale)
    }

    @Test
    fun typedAmountsAreParsedTheSameInEveryLocale() {
        val typed = listOf("0,5", "0.5", "1,000.25", "12", ".5", "1.", "abc", "", "0,00000001", "21,000,000", " 3 ", ",", "5,", "1 000")
        val expected = typed.map { Amounts.parse(it, AmountUnit.BSV) to Amounts.parse(it, AmountUnit.SATS) }
        assertEquals(50_000_000L, Amounts.parse("0.5", AmountUnit.BSV))
        assertEquals(5L, Amounts.parse("5", AmountUnit.SATS))
        for (got in inEveryLocale { typed.map { Amounts.parse(it, AmountUnit.BSV) to Amounts.parse(it, AmountUnit.SATS) } }) {
            assertEquals(expected, got)
        }
    }

    @Test
    fun anyCommaInATypedAmountIsRefusedInEveryLocale() {
        val typed = listOf("0,5", ",", "5,", ",5", "1,0", "1,00,000", "1,5")
        inEveryLocale {
            for (t in typed) {
                assertNull(Amounts.parse(t, AmountUnit.BSV), t)
                assertNull(Amounts.parse(t, AmountUnit.SATS), t)
                assertTrue(Amounts.hasComma(t), t)
                assertEquals(PaymentInput.Invalid, PaymentInput.parse("bitcoin:$ADDRESS?amount=$t"), t)
            }
            assertEquals(50_000_000L, Amounts.parse("0.5", AmountUnit.BSV))
        }
        assertFalse(Amounts.hasComma("0.5"))
    }

    @Test
    fun theSendAmountFieldRefusesACommaBeforeAnythingElse() {
        val env = TestEnv(seeded = 2)
        val services = Services(env.backend, env.backend, env.backend, env.backend, env.backend, env.backend, env.lock, SampleWordList(), env.seals, secrets = env.backend) { env.now }
        for (locale in locales) {
            Locale.setDefault(locale)
            val vm = SendViewModel(services, env.settings)
            vm.setInput("not an address")
            vm.setAmount("1,5")
            assertEquals(SendError.AMOUNT_COMMA, vm.state.error)
            vm.send()
            assertEquals(SendError.AMOUNT_COMMA, vm.state.error)
            assertEquals(SendPhase.EDIT, vm.state.phase)
            vm.setAmount("0.5")
            assertNull(vm.state.error)
            vm.send()
            assertEquals(SendError.ADDRESS_INVALID, vm.state.error)
        }
    }

    @Test
    fun theRequestAmountFieldRefusesAComma() {
        val env = TestEnv(seeded = 1)
        val home = HomeViewModel(env.services, env.settings)
        home.setRequestText("1,001")
        assertEquals(1_001L * Amounts.SATS_PER_BSV, home.state.requestSats)
        home.setRequestText("1,5")
        assertTrue(home.state.requestComma)
        assertNull(home.state.requestSats)
        home.setRequestText("0,001")
        assertEquals(io.github.rexstarbsv.simplysats.core.model.AmountProblem.COMMA_USE, home.state.requestProblem)
        home.setRequestText("0.001")
        assertFalse(home.state.requestComma)
        assertEquals(100_000L, home.state.requestSats)
        home.setRequestText("1,5")
        home.clearRequest()
        assertFalse(home.state.requestComma)
    }

    @Test
    fun theFieldIsFilledWithoutGroupingSoItIsNeverRefused() {
        val env = TestEnv(seeded = 2)
        val services = Services(env.backend, env.backend, env.backend, env.backend, env.backend, env.backend, env.lock, SampleWordList(), env.seals, secrets = env.backend) { env.now }
        val vm = SendViewModel(services, env.settings)
        vm.setInput("bitcoin:$ADDRESS?amount=1234.5")
        assertEquals("1234.50000000", vm.state.amountText)
        assertFalse(Amounts.hasComma(vm.state.amountText))
        vm.toggleUnit()
        assertEquals("123450000000", vm.state.amountText)
        vm.sendMax()
        assertFalse(Amounts.hasComma(vm.state.amountText))
        assertEquals("1,000", Amounts.format(1000, AmountUnit.SATS))
        assertEquals("1000", Amounts.formatPlain(1000, AmountUnit.SATS))
    }

    @Test
    fun theCommaLineIsTranslatedIntoEveryLanguageWithItsExample() {
        for (folder in listOf("values", "values-de", "values-es", "values-fr", "values-ja", "values-pt", "values-ru", "values-zh-rCN")) {
            val xml = File("../app/src/main/res/$folder/strings.xml").readText()
            val line = Regex("""<string name="error_amount_comma">(.*)</string>""").find(xml)!!.groupValues[1]
            assertTrue(line.contains("0.5"), folder)
        }
    }

    @Test
    fun theAmountTextOfTheFieldNeverFollowsTheLocale() {
        val sats = listOf(0L, 1L, 123_456_789L, 2_100_000_000_000_000L, -5L)
        val expected = sats.map { Amounts.format(it, AmountUnit.BSV) to Amounts.format(it, AmountUnit.SATS) }
        for (got in inEveryLocale { sats.map { Amounts.format(it, AmountUnit.BSV) to Amounts.format(it, AmountUnit.SATS) } }) {
            assertEquals(expected, got)
        }
        assertEquals("1.23456789", Amounts.format(123_456_789L, AmountUnit.BSV))
        assertEquals("123,456,789", Amounts.format(123_456_789L, AmountUnit.SATS))
    }

    @Test
    fun amountsAreWrittenTheSameWayInEveryLanguage() {
        val n = 123_456_789L
        for (tag in listOf("en", "de", "es", "fr", "ja", "pt-BR", "ru", "zh-CN")) {
            val l = Locale.forLanguageTag(tag)
            assertEquals("1.23456789", Amounts.formatShown(n, AmountUnit.BSV, l), tag)
            assertEquals("123,456,789", Amounts.formatShown(n, AmountUnit.SATS, l), tag)
            assertEquals("-1.00000000", Amounts.formatShown(-100_000_000L, AmountUnit.BSV, l), tag)
            assertEquals("1,234,567", Amounts.groupShown(1_234_567L, l), tag)
        }
    }

    @Test
    fun aUriIsTheSameInEveryLocale() {
        val address = PrintFixtures.wallets().first().address
        val sats = listOf(null, 1L, 150_000_000L, 99_999_999L, 2_100_000_000_000_000L)
        val expected = sats.map { PaymentInput.buildUri(address, it) }
        assertEquals("bitcoin:$address?amount=1.5", PaymentInput.buildUri(address, 150_000_000L))
        for (got in inEveryLocale { sats.map { PaymentInput.buildUri(address, it) } }) assertEquals(expected, got)
    }

    @Test
    fun aQrCodeIsTheSameInEveryLocale() {
        val w = PrintFixtures.wallets().first()
        val payloads = listOf(w.address, PaymentInput.buildUri(w.address, 12_345_678L), w.xpub)
        fun modules(p: String) = QrMatrix.encode(p).let { m -> m.pixels(1).second.toList() }
        val expected = payloads.map { modules(it) }
        for (got in inEveryLocale { payloads.map { modules(it) } }) assertEquals(expected, got)
    }

    @Test
    fun aFileIsTheSameInEveryLocale() {
        val w = PrintFixtures.wallets().first()
        val pdfs = { Paper.values().map { PdfWriter.write(PrintSheets.standard(w.input(), it)).toList() } }
        val payload = {
            BackupFormat.encode(
                BackupPayload("2026-12-01", listOf(BackupWallet("Everyday", 1, BackupKind.WORDS, w.words.joinToString(" ").toCharArray(), w.words.size, false, null, null, "2026-11-30"))),
            ).toList()
        }
        val expectedPdf = pdfs()
        val expectedBackup = payload()
        val results = inEveryLocale { pdfs() to payload() }
        for ((p, b) in results) {
            assertEquals(expectedPdf, p)
            assertEquals(expectedBackup, b)
        }
    }

    private val res = File("../app/src/main/res")

    /** The unescaped text of every `sheet_*` string of one language's file. */
    private fun sheetStrings(folder: String): (String) -> String {
        val xml = File(res, "$folder/strings.xml").readText()
        val all = TranslationCheck.parse(xml)
        return { name -> all.getValue(name).items.getValue("").replace("\\'", "'").replace("\\\"", "\"") }
    }

    @Test
    fun theEnglishResourcesAreTheTextsTheGoldFilesPin() {
        val english = SheetTexts.fromResources(sheetStrings("values"))
        assertEquals(SheetTexts.ENGLISH.all(), english.all())
        assertEquals(SheetTexts.ENGLISH.stepsStandard, english.stepsStandard)
        assertEquals(SheetTexts.ENGLISH.stepsPrinted, english.stepsPrinted)
    }

    @Test
    fun theSheetAndThePdfUseTheAppLanguageOnlyWhenEveryCharacterFitsThePdf() {
        val usesOwn = mapOf(
            "values-de" to true, "values-es" to true, "values-fr" to true, "values-pt" to true,
            "values-ja" to false, "values-ru" to false, "values-zh-rCN" to false,
        )
        for ((folder, own) in usesOwn) {
            val get = sheetStrings(folder)
            val texts = SheetTexts.fromResources(get)
            assertEquals(own, texts.fitsPdf, "$folder: the texts ${if (own) "fit" else "do not fit"} the PDF writer")
            assertEquals(own, SheetTexts.followsAppLanguage(get), folder)
            val used = SheetTexts.forLanguage(get)
            if (own) {
                assertEquals(texts.all(), used.all(), folder)
                assertNotEquals(SheetTexts.ENGLISH.all(), used.all(), folder)
                assertTrue(used.all().all { WinAnsi.fits(it) }, folder)
            } else {
                assertEquals(SheetTexts.ENGLISH.all(), used.all(), folder)
                assertFalse(texts.all().all { WinAnsi.fits(it) }, folder)
            }
        }
    }

    @Test
    fun thePageMarkClearsTheContentOfEverySheetInEveryLanguageOnA4AndLetter() {
        for (folder in listOf("values", "values-de", "values-es", "values-fr", "values-pt", "values-ru", "values-ja", "values-zh-rCN")) {
            val texts = SheetTexts.forLanguage(sheetStrings(folder))
            val stamp = PrintStamp.create(null, 1_796_463_000_000L, ByteArray(8))
            for (paper in Paper.values()) for (w in PrintFixtures.wallets()) {
                val docs = listOf(
                    PrintSheets.standard(w.input(), paper, t = texts),
                    PrintDocument(listOf(PrintSheets.printed(w.input(), w.secret(), paper, texts))),
                    PrintDocument(listOf(PrintSheets.receiveCard(w.address, w.addressSeal, paper, texts))),
                    PrintSheets.standard(w.input(), paper, watchOnly = true, t = texts),
                )
                for (doc in docs) {
                    val marked = PageMarks.stamped(doc, stamp, texts)
                    for ((plain, page) in doc.pages.zip(marked.pages)) {
                        val top = PageMarks.top(paper)
                        for (item in plain.items) {
                            val bottom = when (item) {
                                is TextItem -> item.box.bottom
                                is RectItem -> item.box.bottom
                                is QrItem -> item.box.bottom
                                is SealItem -> item.box.bottom
                                is IconItem -> item.box.bottom
                                is LineItem -> maxOf(item.y1, item.y2)
                            }
                            assertTrue(bottom <= top, "$folder ${plain.name} $paper ${w.id}: $item reaches the page mark")
                        }
                        assertTrue(page.lines().any { it.startsWith("Print ${stamp.id}, page ") }, folder)
                    }
                }
            }
        }
    }

    @Test
    fun theSealLabelsAreEnglishAndFitBesideEverySealInEveryLanguageOnA4AndLetter() {
        val english = mapOf(
            "account" to SealLabels.WALLET, "address" to SealLabels.ADDRESS, PageSeals.KIND to SealLabels.PAGE,
        )
        fun box(item: Item): Box = when (item) {
            is TextItem -> item.box
            is RectItem -> item.box
            is QrItem -> item.box
            is SealItem -> item.box
            is IconItem -> item.box
            is LineItem -> Box(minOf(item.x1, item.x2), minOf(item.y1, item.y2), kotlin.math.abs(item.x2 - item.x1), kotlin.math.abs(item.y2 - item.y1))
        }
        var labelled = 0
        for (folder in listOf("values", "values-de", "values-es", "values-fr", "values-pt", "values-ru", "values-ja", "values-zh-rCN")) {
            val texts = SheetTexts.forLanguage(sheetStrings(folder))
            assertEquals(SealLabels.WALLET, texts.lSealWallet, folder)
            assertEquals(SealLabels.ADDRESS, texts.lSealAddress, folder)
            assertEquals(SealLabels.PAGE, texts.lSealPage, folder)
            assertTrue(texts.fitsPdf, folder)
            val stamp = PrintStamp.create(null, 1_796_463_000_000L, ByteArray(8))
            for (paper in Paper.values()) for (w in PrintFixtures.wallets()) {
                val docs = listOf(
                    PrintSheets.standard(w.input(), paper, t = texts),
                    PrintDocument(listOf(PrintSheets.printed(w.input(), w.secret(), paper, texts))),
                    PrintDocument(listOf(PrintSheets.receiveCard(w.address, w.addressSeal, paper, texts))),
                    PrintSheets.standard(w.input(), paper, watchOnly = true, t = texts),
                )
                for (page in docs.flatMap { PageMarks.stamped(it, stamp, texts).pages }) {
                    for (seal in page.seals) {
                        val label = page.texts.single { it.lines.joinToString(" ") == english.getValue(seal.seal.kind) }
                        labelled++
                        assertEquals(SealLabels.SIZE, label.size)
                        assertEquals(Tone.MUTED, label.tone)
                        for (line in label.lines) assertTrue(TextMeasure.width(line, label.size, false, false) <= label.box.w + 0.01, "$folder ${page.name}: $line")
                        assertTrue(label.box.bottom <= page.paper.heightPt - PageMarks.EDGE + 0.01, "$folder ${page.name} $paper ${w.id}")
                        for (other in page.items) if (other !== label && (other is TextItem || other is QrItem || other is SealItem || other is IconItem)) {
                            assertFalse(box(other).overlaps(label.box), "$folder ${page.name} $paper ${w.id}: $other overlaps the label of ${seal.seal.kind}")
                        }
                    }
                }
            }
        }
        assertTrue(labelled > 500, "$labelled")
    }

    @Test
    fun aSheetInTheAppLanguagePrintsWithoutQuestionMarksAndKeepsItsPageModel() {
        val w = PrintFixtures.wallets().first()
        for (folder in listOf("values-de", "values-es", "values-fr", "values-pt")) {
            val texts = SheetTexts.forLanguage(sheetStrings(folder))
            for (paper in Paper.values()) {
                val doc = PrintSheets.standard(w.input(), paper, t = texts)
                assertTrue(doc.pages.all { p -> p.lines().all { WinAnsi.fits(it) } }, folder)
                val english = PrintSheets.standard(w.input(), paper)
                assertEquals(english.pages.map { it.name }, doc.pages.map { it.name })
                assertEquals(english.pages.map { it.qrs.map { q -> q.payload } }, doc.pages.map { it.qrs.map { q -> q.payload } })
                PdfWriter.write(doc)
            }
        }
    }

    @Test
    fun aRequestTextFollowsTheUnitExactly() {
        val env = TestEnv(seeded = 1)
        val home = HomeViewModel(env.services, env.settings)
        home.unitChanged(env.settings.state.unit)
        home.setRequestText("1.5")
        assertEquals(150_000_000L, home.state.requestSats)
        env.settings.setUnit(AmountUnit.SATS)
        home.unitChanged(AmountUnit.SATS)
        assertEquals("150000000", home.state.requestText)
        assertEquals(150_000_000L, home.state.requestSats)
        env.settings.setUnit(AmountUnit.BSV)
        home.unitChanged(AmountUnit.BSV)
        assertEquals("1.50000000", home.state.requestText)
        home.setRequestText("1,5")
        env.settings.setUnit(AmountUnit.SATS)
        home.unitChanged(AmountUnit.SATS)
        assertEquals("", home.state.requestText)
    }
}
