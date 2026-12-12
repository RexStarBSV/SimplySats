// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.Bip39Wordlist
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupFormatTest {
    private val words12 = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    private val seals = InkanSealProvider()

    private fun sealCode(words: String, pass: String = "") = seals.wallet(Keygen.account(words, pass).pubKey).code
    private val xpub = Keygen.account(words12, "").xpub()

    private fun wordsWallet(name: String = "Everyday", pass: Boolean = false, level: Int = 1) = BackupWallet(
        name, level, BackupKind.WORDS, words12.toCharArray(), 12, pass, null, if (pass) null else sealCode(words12), "2026-11-30",
    )

    private fun watchWallet() = BackupWallet("Signer", 3, BackupKind.WATCH, null, 0, false, xpub, sealCode(words12), "2026-11-29")
    private fun json(p: BackupPayload) = String(BackupFormat.encode(p), Charsets.UTF_8)
    private fun decode(s: String) = BackupFormat.decode(s.toByteArray(Charsets.UTF_8))
    private fun refused(s: String): FormatError = assertFailsWith<FormatException> { decode(s) }.error
    private val sample by lazy { json(BackupPayload("2026-12-01", listOf(wordsWallet(), wordsWallet("Secret", pass = true), watchWallet()))) }

    @Test
    fun theRecordHasTheDocumentedShape() {
        val s = sample
        assertTrue(s.startsWith("{\n  \"format\": \"simplysats-backup\",\n  \"version\": 1,\n  \"created\": \"2026-12-01\",\n  \"wallets\": ["))
        assertTrue(s.contains("\"kind\": \"words\""))
        assertTrue(s.contains("\"path\": \"m/44'/0'/0'\""))
        assertTrue(s.contains("\"has_passphrase\": true"))
        assertTrue(s.contains("\"kind\": \"watch\""))
        assertTrue(s.contains("\"xpub\": \"$xpub\""))
        assertTrue(s.endsWith("}\n"))
    }

    @Test
    fun aWalletWithA25thWordNeverCarriesASealCode() {
        val s = json(BackupPayload("2026-12-01", listOf(wordsWallet("Secret", pass = true))))
        assertFalse(s.contains("ik1"))
        assertFalse(s.contains("\"seal\""))
        assertFailsWith<IllegalArgumentException> {
            BackupFormat.encode(BackupPayload("2026-12-01", listOf(BackupWallet("x", 1, BackupKind.WORDS, words12.toCharArray(), 12, true, null, "ik10123456789abcdef", "2026-12-01"))))
        }
        // even a hand made file with both is read with the seal dropped
        val withBoth = s.replace("\"created\": \"2026-11-30\"", "\"seal\": \"ik10123456789abcdef\",\n      \"created\": \"2026-11-30\"")
        assertNull(decode(withBoth).wallets[0].seal)
    }

    @Test
    fun theRecordHasNoFieldForThe25thWord() {
        val s = sample.lowercase()
        assertFalse(s.contains("passphrase\": \""))
        assertFalse(s.contains("river"))
        assertTrue(Regex("\"has_passphrase\": (true|false)").findAll(s).count() == 2)
    }

    @Test
    fun roundTrip() {
        val p = decode(sample)
        assertEquals("2026-12-01", p.created)
        assertEquals(3, p.wallets.size)
        val a = p.wallets[0]
        assertEquals("Everyday", a.name)
        assertEquals(BackupKind.WORDS, a.kind)
        assertEquals(words12, String(a.words!!))
        assertEquals(12, a.wordCount)
        assertFalse(a.hasPassphrase)
        assertEquals(sealCode(words12), a.seal)
        assertTrue(p.wallets[1].hasPassphrase)
        assertNull(p.wallets[1].seal)
        assertEquals(BackupKind.WATCH, p.wallets[2].kind)
        assertEquals(xpub, p.wallets[2].xpub)
        assertEquals(3, p.wallets[2].coldLevel)
    }

    @Test
    fun maxContentRoundTrips() {
        // Regression for the parser node cap: a backup at the section limits (MAX_FROZEN frozen coins ~= 30000 JSON
        // nodes, plus MAX_TX_NOTES notes) must decode whole. The old flat 20_000 cap rejected it as BAD_JSON, which
        // blocked both export read-back and restore (the recovery words in the same file included). The cap is now
        // derived from the section limits, so any file the encoder can produce always decodes.
        val frozen = (0 until BackupFormat.MAX_FROZEN).map { BackupFrozenCoin("%064x".format(it), 0) }
        val notes = (0 until BackupFormat.MAX_TX_NOTES).map { BackupTxNote("%064x".format(it), "n$it") }
        val back = decode(json(BackupPayload("2026-12-01", listOf(wordsWallet()), txNotes = notes, frozenCoins = frozen)))
        assertEquals(BackupFormat.MAX_FROZEN, back.frozenCoins.size)
        assertEquals(BackupFormat.MAX_TX_NOTES, back.txNotes.size)
    }

    @Test
    fun wipeZeroesTheWords() {
        val p = decode(sample)
        val chars = p.wallets[0].words!!
        p.wipe()
        assertTrue(chars.all { it == '\u0000' })
    }

    @Test
    fun noToStringShowsAnything() {
        val p = decode(sample)
        assertFalse(p.toString().contains("abandon"))
        assertFalse(p.wallets[0].toString().contains("abandon"))
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val s = sample.replace("\"version\": 1,", "\"version\": 1,\n  \"future\": {\"a\": [1, 2, {\"b\": null}], \"c\": \"words\"},")
            .replace("\"has_passphrase\": false,", "\"has_passphrase\": false,\n      \"extra\": 1.5e3,")
        assertEquals(3, decode(s).wallets.size)
    }

    @Test
    fun aHigherMajorVersionIsRefusedWithItsOwnError() {
        assertEquals(FormatError.TOO_NEW, refused(sample.replace("\"version\": 1", "\"version\": 3")))
        assertEquals(FormatError.TOO_NEW, refused(sample.replace("\"version\": 1", "\"version\": 17")))
        assertEquals(FormatError.BAD_RECORD, refused(sample.replace("\"version\": 1", "\"version\": 0")))
        assertEquals(FormatError.BAD_RECORD, refused(sample.replace("\"version\": 1", "\"version\": \"1\"")))
        assertEquals(FormatError.BAD_RECORD, refused(sample.replace("\"version\": 1", "\"version\": 1.5")))
    }

    @Test
    fun notABackupRecord() {
        assertEquals(FormatError.NOT_BACKUP, refused("{}"))
        assertEquals(FormatError.NOT_BACKUP, refused("[]"))
        assertEquals(FormatError.NOT_BACKUP, refused(sample.replace("simplysats-backup", "something-else")))
    }

    @Test
    fun badJson() {
        for (s in listOf("", "{", "{\"a\":}", sample + "x", sample.dropLast(3), "{\"a\": 1, \"a\": 2}", "\u0000", "nul")) {
            assertEquals(FormatError.BAD_JSON, refused(s), s.take(20))
        }
        assertFailsWith<FormatException> { BackupFormat.decode(byteArrayOf(0x7b, 0xc3.toByte(), 0x28, 0x7d)) }
        assertFailsWith<FormatException> { BackupFormat.decode(ByteArray(0)) }
    }

    @Test
    fun aWordsRecordAtLevelThreeIsRefusedAndGoldLevelsStillDecode() {
        val crafted = sample.replaceFirst("\"cold_level\": 1", "\"cold_level\": 3")
        assertTrue(crafted != sample)
        assertEquals(FormatError.BAD_RECORD, refused(crafted))
        for (level in listOf(1, 2)) {
            val ok = json(BackupPayload("2026-12-01", listOf(wordsWallet(level = level))))
            assertEquals(level, decode(ok).wallets[0].coldLevel)
        }
        assertEquals(3, decode(sample).wallets[2].coldLevel)
    }

    @Test
    fun badRecords() {
        val bad = listOf(
            sample.replace("\"word_count\": 12", "\"word_count\": 24"),
            sample.replace("\"path\": \"m/44'/0'/0'\"", "\"path\": \"m/44'/145'/0'\""),
            sample.replace("\"kind\": \"watch\"", "\"kind\": \"magic\""),
            sample.replace("\"has_passphrase\": false", "\"has_passphrase\": \"no\""),
            sample.replace("\"cold_level\": 3", "\"cold_level\": 7"),
            sample.replace("\"abandon\", ", "\"Abandon\", "),
            sample.replace("\"abandon\", ", "\"\", "),
            sample.replace("\"seal\": \"ik1", "\"seal\": \"zz1"),
            sample.replace("\"name\": \"Everyday\"", "\"name\": \"\""),
            "{\"format\": \"simplysats-backup\", \"version\": 1, \"created\": \"x\", \"wallets\": 5}",
            "{\"format\": \"simplysats-backup\", \"version\": 1, \"wallets\": []}",
        )
        for (b in bad) assertEquals(FormatError.BAD_RECORD, refused(b), b.take(80))
    }

    @Test
    fun theWriterRefusesRecordsThatBreakTheFormat() {
        assertFailsWith<IllegalArgumentException> {
            BackupFormat.encode(BackupPayload("d", listOf(BackupWallet("n", 1, BackupKind.WORDS, "Abandon about".toCharArray(), 2, false, null, null, "d"))))
        }
        assertFailsWith<IllegalArgumentException> {
            BackupFormat.encode(BackupPayload("d", listOf(BackupWallet("n", 1, BackupKind.WORDS, null, 12, false, null, null, "d"))))
        }
        assertFailsWith<IllegalArgumentException> {
            BackupFormat.encode(BackupPayload("d", listOf(BackupWallet("n", 3, BackupKind.WATCH, null, 0, false, null, null, "d"))))
        }
    }

    @Test
    fun namesWithQuotesAndNonAsciiSurvive() {
        val n = "Mom's \"cold\" 錠 wallet\\"
        val p = decode(json(BackupPayload("2026-12-01", listOf(wordsWallet(n)))))
        assertEquals(n, p.wallets[0].name)
    }

    @Test
    fun aFileWithNoWalletsIsFine() {
        assertEquals(0, decode(json(BackupPayload("2026-12-01", emptyList()))).wallets.size)
    }

    // ── inspecting a record: seals, the passphrase rule, matches on the phone ──────────────────

    @Test
    fun theViewsShowSealsAndHideThe25thWordWalletsSeal() {
        val p = decode(sample)
        val v = BackupInspector.views(p, seals, emptyList())
        assertEquals(sealCode(words12), v[0].seal!!.code)
        assertEquals(SealState.SHOWN, v[0].sealState)
        assertNull(v[1].seal)
        assertEquals(SealState.HIDDEN_25TH, v[1].sealState)
        assertTrue(v[1].restorable)
        assertEquals(SealState.SHOWN, v[2].sealState)
        assertEquals(sealCode(words12), v[2].seal!!.code)
    }

    @Test
    fun aSealThatDoesNotMatchTheWordsIsFlaggedAndNotRestorable() {
        val other = sealCode("zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong")
        val s = sample.replaceFirst(sealCode(words12), other)
        val v = BackupInspector.views(decode(s), seals, emptyList())
        assertEquals(SealState.MISMATCH, v[0].sealState)
        assertFalse(v[0].restorable)
    }

    @Test
    fun wordsThatAreNotAValidPhraseAreFlagged() {
        val s = sample.replaceFirst("\"about\"", "\"abandon\"")
        val v = BackupInspector.views(decode(s), seals, emptyList())
        assertEquals(SealState.INVALID, v[0].sealState)
    }

    @Test
    fun aWalletOnThePhoneIsRecognisedBySeal() {
        val here = io.github.rexstarbsv.simplysats.core.model.WalletInfo(
            "id", "On my phone", io.github.rexstarbsv.simplysats.core.model.ColdLevel.ONE,
            seals.wallet(Keygen.account(words12, "").pubKey), false, true, 12, false,
        )
        val v = BackupInspector.views(decode(sample), seals, listOf(here))
        assertEquals("On my phone", v[0].onPhone)
        assertEquals("On my phone", v[2].onPhone)
        assertNull(v[1].onPhone)
    }

    @Test
    fun aWatchRecordWithABadXpubIsNotRestorable() {
        val bad = sample.replace(xpub, xpub.dropLast(4) + "AAAA")
        val v = BackupInspector.views(decode(bad), seals, emptyList())
        assertEquals(SealState.INVALID, v[2].sealState)
    }

    @Test
    fun theDateIsAUtcIsoDate() {
        assertEquals("2026-12-01", BackupFormat.isoDate(1_796_083_200_000L))
        assertEquals("1970-01-01", BackupFormat.isoDate(0))
        assertNotNull(Bip39Wordlist.words)
    }

    // ── the optional attachments field ──

    private fun pdf(tag: String) = "%PDF-1.4\n$tag\n%%EOF\n".toByteArray()
    private fun att(i: Int, name: String = "sheet.pdf", kind: AttachmentKind = AttachmentKind.STANDARD, data: ByteArray = pdf("x")) =
        BackupAttachment(i, name, "application/pdf", kind, data)

    @Test
    fun attachmentsAreWrittenAfterTheWalletsAndRoundTripByteForByte() {
        val p = BackupPayload("2026-12-01", listOf(wordsWallet(), watchWallet()), listOf(att(0, "a.pdf"), att(0, "b.pdf", AttachmentKind.WORDS, pdf("w")), att(1, "c.pdf")))
        val s = json(p)
        assertTrue(s.contains("\n  ],\n  \"attachments\": [\n    {\"wallet\": 0, \"name\": \"a.pdf\", \"type\": \"application/pdf\", \"kind\": \"standard\", \"data\": \"JVBERi0x"))
        assertTrue(s.endsWith("\n  ]\n}\n"))
        val back = decode(s)
        assertEquals(0, back.damagedAttachments)
        assertEquals(listOf(0 to AttachmentKind.STANDARD, 0 to AttachmentKind.WORDS, 1 to AttachmentKind.STANDARD), back.attachments.map { it.wallet to it.kind })
        assertTrue(back.attachments[1].data.contentEquals(pdf("w")))
        assertEquals(s, String(BackupFormat.encode(back), Charsets.UTF_8))
    }

    @Test
    fun noAttachmentsMeansNoFieldAndTheOlderBytesAreUnchanged() {
        assertFalse(sample.contains("attachments"))
        assertEquals(0, decode(sample).attachments.size)
        assertEquals(0, decode(sample).damagedAttachments)
    }

    @Test
    fun theEncoderRefusesAnAttachmentThatBreaksTheRules() {
        val w = listOf(wordsWallet(), watchWallet())
        for (bad in listOf(att(2), att(-1), att(0, "x/y.pdf"), att(0, "x\\y.pdf"), att(0, "x.txt"), att(0, "a\nb.pdf"), att(0, data = ByteArray(0)),
            att(1, "w.pdf", AttachmentKind.WORDS))) {
            assertFailsWith<IllegalArgumentException>(bad.name) { BackupFormat.encode(BackupPayload("d", w, listOf(bad))) }
        }
        assertFailsWith<IllegalArgumentException> {
            BackupFormat.encode(BackupPayload("d", w, listOf(BackupAttachment(0, "a.pdf", "text/plain", AttachmentKind.STANDARD, pdf("x")))))
        }
    }

    private fun withField(field: String): String = sample.replace("\n  ]\n}\n", "\n  ],\n  \"attachments\": $field\n}\n")

    @Test
    fun aReaderCountsWhatItCannotTakeAndNeverRefusesTheWallets() {
        val ok = "{\"wallet\": 0, \"name\": \"a.pdf\", \"type\": \"application/pdf\", \"kind\": \"standard\", \"data\": \"JVBERi0xCg==\"}"
        assertEquals(1, decode(withField("[$ok]")).attachments.size)
        val cases = listOf(
            "[${ok.replace("\"wallet\": 0", "\"wallet\": 9")}]",
            "[${ok.replace("\"wallet\": 0", "\"wallet\": -1")}]",
            "[${ok.replace("JVBERi0xCg==", "JVBERi0xCg=")}]",
            "[${ok.replace("JVBERi0xCg==", "JVBERi0x!g==")}]",
            "[${ok.replace("JVBERi0xCg==", "")}]",
            "[${ok.replace("a.pdf", "a/b.pdf")}]",
            "[${ok.replace("\"name\": \"a.pdf\", ", "")}]",
            "[42]",
            "{}",
            "\"x\"",
        )
        for (c in cases) {
            val p = decode(withField(c))
            assertEquals(3, p.wallets.size, c)
            assertEquals(0, p.attachments.size, c)
            assertEquals(1, p.damagedAttachments, c)
        }
        // a type or a kind from a newer writer is skipped quietly
        assertEquals(0, decode(withField("[${ok.replace("application/pdf", "image/png")}]")).damagedAttachments)
        assertEquals(0, decode(withField("[${ok.replace("standard", "poster")}]")).attachments.size)
        assertEquals(0, decode(withField("[${ok.replace("standard", "poster")}]")).damagedAttachments)
        // unknown extra fields inside an attachment are ignored
        assertEquals(1, decode(withField("[${ok.replace("}", ", \"note\": 1}")}]")).attachments.size)
    }

    @Test
    fun `VAULT16 a words sheet attached to a watch wallet is damaged, and one on a words wallet is taken`() {
        val ok = "{\"wallet\": 0, \"name\": \"a.pdf\", \"type\": \"application/pdf\", \"kind\": \"words\", \"data\": \"JVBERi0xCg==\"}"
        assertEquals(1, decode(withField("[$ok]")).attachments.size)
        val onWatch = decode(withField("[${ok.replace("\"wallet\": 0", "\"wallet\": 2")}]"))
        assertEquals(3, onWatch.wallets.size)
        assertEquals(0, onWatch.attachments.size)
        assertEquals(1, onWatch.damagedAttachments)
    }

    @Test
    fun wipeZeroesTheAttachmentBytes() {
        val p = decode(json(BackupPayload("2026-12-01", listOf(wordsWallet()), listOf(att(0, data = pdf("secret"))))))
        val data = p.attachments.single().data
        assertTrue(data.any { it != 0.toByte() })
        p.wipe()
        assertTrue(data.all { it == 0.toByte() })
    }
}
