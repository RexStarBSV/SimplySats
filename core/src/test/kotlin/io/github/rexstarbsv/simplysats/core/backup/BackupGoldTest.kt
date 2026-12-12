// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.GoldFiles
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.print.PdfInspect
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** gold/g9-backup, on every build: every file opens, our writer still writes the same bytes, the ledger knows the set. */
class BackupGoldTest {
    private val dir = File(GoldFiles.dir(), "g9-backup")

    private fun sha(b: ByteArray) = Hex.encode(MessageDigest.getInstance("SHA-256").digest(b))

    @Test
    fun theSumsListEveryFileAndMatch() {
        val listed = File(dir, "SHA256SUMS").readLines().filter { it.isNotBlank() }.associate { it.substringAfter("  ") to it.substringBefore("  ") }
        val actual = dir.walkTopDown().filter { it.isFile && it.name != "SHA256SUMS" }.map { it.relativeTo(dir).path }.toSet()
        assertEquals(actual, listed.keys, "a file in gold/g9-backup is missing from SHA256SUMS, or listed and gone")
        for ((rel, h) in listed) assertEquals(h, sha(File(dir, rel).readBytes()), "gold/g9-backup/$rel changed")
        assertTrue(listed.keys.count { it.startsWith("age-reference/") && it.endsWith(".age") } == 7)
        assertTrue(listed.keys.count { it.startsWith("writer/") && it.endsWith(".age") } >= 5)
        assertTrue(listed.keys.count { it.startsWith("format/") } >= 4)
    }

    @Test
    fun theLedgerHasABackupFileRowAndTheHashOfTheSet() {
        val ledger = GoldFiles.text("FORMAT-LEDGER.md")
        assertTrue(Regex("\\| `backup file` \\| 2 \\| \\d{4}-\\d{2}-\\d{2} \\|").containsMatchIn(ledger), "no dated 'backup file v2' row")
        val line = ledger.lines().last { it.startsWith("| `g9-backup/SHA256SUMS` |") }
        assertTrue(line.contains(sha(File(dir, "SHA256SUMS").readBytes())), "g9-backup changed since its latest ledger line; a change needs a dated decision")
    }

    @Suppress("UNCHECKED_CAST")
    private val manifest = (JsonReader.parseObject(File(dir, "writer/writer.json").readText())["files"] as List<Map<String, Any?>>)

    @Test
    fun everyFileOfOurWriterOpensAndIsStillWrittenByteForByte() {
        assertEquals(8, manifest.size)
        for (e in manifest) {
            val name = e["file"] as String
            val file = File(dir, "writer/$name").readBytes()
            val plain = File(dir, "writer/" + e["plain"]).readBytes()
            val pass = (e["passphrase"] as String)
            assertContentEquals(Hex.decode(e["passphrase_utf8_hex"] as String), BackupPassword.bytes(pass), "$name: the passphrase is NFC")
            assertContentEquals(plain, Age.decrypt(file, BackupPassword.bytes(pass)), name)
            val logN = (e["log_n"] as Long).toInt()
            assertTrue(String(file, Charsets.ISO_8859_1).contains(" $logN\n"), name)
            val fx = Age.Fixed(Hex.decode(e["salt_hex"] as String), Hex.decode(e["file_key_hex"] as String), Hex.decode(e["nonce_hex"] as String))
            assertContentEquals(file, Age.encryptFixed(plain, BackupPassword.bytes(pass), logN, fx), "$name: the writer changed")
            assertEquals(AgeError.WRONG_PASSPHRASE, assertFailsWithAge { Age.decrypt(file, BackupPassword.bytes(pass + "x")) }, name)
        }
        assertTrue(manifest.any { (it["log_n"] as Long) == 18L }, "one file at the real work factor")
    }

    private fun assertFailsWithAge(block: () -> Unit): AgeError =
        kotlin.test.assertFailsWith<AgeException> { block() }.error

    @Test
    fun theRecordSamplesDecodeAndAreStillWrittenByteForByte() {
        val files = File(dir, "format").listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.name }
        assertEquals(listOf("f1-words.json", "f2-passphrase-no-seal.json", "f3-watch.json", "f4-all.json", "f5-attachments.json", "f6-passphrase-attachments.json", "f7-level2-shape.json", "f8-address-book.json", "f9-frozen-coins.json"), files.map { it.name })
        for (f in files) {
            val bytes = f.readBytes()
            val p = BackupFormat.decode(bytes)
            assertEquals("2026-12-01", p.created)
            assertContentEquals(bytes, BackupFormat.encode(p), "${f.name}: encode(decode(x)) must be x")
            p.wipe()
        }
        val pass = BackupFormat.decode(File(dir, "format/f2-passphrase-no-seal.json").readBytes())
        assertTrue(pass.wallets.single().hasPassphrase)
        assertFalse(File(dir, "format/f2-passphrase-no-seal.json").readText().contains("ik1"), "a 25th word wallet has no seal code")
        val all = BackupFormat.decode(File(dir, "format/f4-all.json").readBytes())
        assertEquals(listOf(BackupKind.WORDS, BackupKind.WATCH, BackupKind.WORDS, BackupKind.WATCH), all.wallets.map { it.kind })
        assertEquals(listOf(1, 2, 1, 3), all.wallets.map { it.coldLevel })
    }

    @Test
    fun theAttachmentsSampleCarriesRealPdfsAndAnOlderReaderStillReadsItsWallets() {
        val bytes = File(dir, "format/f5-attachments.json").readBytes()
        val p = BackupFormat.decode(bytes)
        assertEquals(0, p.damagedAttachments)
        assertEquals(listOf(0 to AttachmentKind.STANDARD, 0 to AttachmentKind.WORDS, 1 to AttachmentKind.STANDARD), p.attachments.map { it.wallet to it.kind })
        for (a in p.attachments) {
            assertTrue(String(a.data, 0, 5, Charsets.ISO_8859_1) == "%PDF-", a.name)
            assertTrue(String(a.data, Charsets.ISO_8859_1).trimEnd().endsWith("%%EOF"), a.name)
            assertEquals("application/pdf", a.type)
        }
        assertEquals(listOf(false, true), p.wallets.map { it.words == null })
        // the words sheet is in the record, which is why the file is encrypted
        assertTrue(PdfInspect(p.attachments[1].data).searchable.contains("(abandon) Tj"))
        assertFalse(PdfInspect(p.attachments[0].data).searchable.contains("(abandon) Tj"))
        // the encrypted sample holds the same record
        val w6 = manifest.first { it["file"] == "w6-attachments-n10.age" }
        assertContentEquals(bytes, Age.decrypt(File(dir, "writer/w6-attachments-n10.age").readBytes(), BackupPassword.bytes(w6["passphrase"] as String)))

        // an older v1 reader knows no attachments field: it reads the same wallets and ignores the rest
        val old = legacyReader(bytes)
        assertEquals(p.wallets.map { it.name }, old.map { it.first })
        assertEquals(p.wallets.map { it.kind.json }, old.map { it.second })
        assertEquals(p.wallets.map { it.words?.let { w -> String(w) } }, old.map { it.third })
        // and the same record without the field is what the older samples look like
        val without = File(dir, "format/f1-words.json").readText()
        assertFalse(without.contains("attachments"))
        p.wipe()
    }

    @Test
    fun theSampleOfA25thWordWalletHoldsItsWordsAndNoXpubAddressQrOrSeal() {
        val bytes = File(dir, "format/f6-passphrase-attachments.json").readBytes()
        val p = BackupFormat.decode(bytes)
        assertEquals(0, p.damagedAttachments)
        assertTrue(p.wallets.single().hasPassphrase)
        assertEquals(listOf(AttachmentKind.STANDARD, AttachmentKind.WORDS), p.attachments.map { it.kind })
        assertFalse(File(dir, "format/f6-passphrase-attachments.json").readText().contains("ik1"))
        for (a in p.attachments) {
            val pdf = PdfInspect(a.data)
            assertEquals(emptyList(), pdf.decodeAllQrs(), a.name)
            assertEquals(0, pdf.imageCount, a.name)
            assertTrue(pdf.allText().none { it.contains("ik1") || it.contains("xpub") }, a.name)
        }
        assertEquals(1, PdfInspect(p.attachments[0].data).pageCount)
        val w7 = manifest.first { it["file"] == "w7-passphrase-attachments-n10.age" }
        assertContentEquals(bytes, Age.decrypt(File(dir, "writer/w7-passphrase-attachments-n10.age").readBytes(), BackupPassword.bytes(w7["passphrase"] as String)))
        p.wipe()
    }

    @Test
    fun theLevelTwoSampleCarriesTheWordShapeAndOnlyThat() {
        val bytes = File(dir, "format/f7-level2-shape.json").readBytes()
        val text = String(bytes, Charsets.UTF_8)
        val p = BackupFormat.decode(bytes)
        assertEquals(listOf(PaperShape(12, false), PaperShape(24, true), null), p.wallets.map { it.paper })
        assertEquals(listOf(2, 2, 3), p.wallets.map { it.coldLevel })
        assertTrue(p.wallets.none { it.paperBad || it.words != null })
        assertEquals(2, Regex("\"word_count\"").findAll(text).count(), "the level 3 record carries no shape")
        assertEquals(2, Regex("\"has_passphrase\"").findAll(text).count())
        assertFalse(text.contains("river"), "the 25th word is not in the record")
        val w8 = manifest.first { it["file"] == "w8-level2-shape-n10.age" }
        assertContentEquals(bytes, Age.decrypt(File(dir, "writer/w8-level2-shape-n10.age").readBytes(), BackupPassword.bytes(w8["passphrase"] as String)))
        // a v1 reader that does not know the two fields reads the same wallets
        val old = legacyReader(bytes)
        assertEquals(p.wallets.map { it.name }, old.map { it.first })
        assertEquals(listOf("watch", "watch", "watch"), old.map { it.second })
        // the older samples have no shape and still read as they did
        for (n in listOf("f3-watch.json", "f4-all.json")) {
            val older = BackupFormat.decode(File(dir, "format/$n").readBytes())
            assertTrue(older.wallets.none { it.paper != null || it.paperBad }, n)
        }
        p.wipe()
    }

    @Test
    fun theAddressBookSampleIsV2AndReadsBackAndStaysCompatible() {
        val bytes = File(dir, "format/f8-address-book.json").readBytes()
        val text = String(bytes, Charsets.UTF_8)
        assertTrue(text.contains("\"version\": 2"), "a record with v2 data is version 2")
        val p = BackupFormat.decode(bytes)
        assertEquals(0, p.damagedPayees)
        assertEquals(0, p.damagedNotes)
        assertEquals(listOf("Alice", "Charlie", "Bob", "Dave"), p.addressBook.map { it.label })
        assertEquals(listOf("bubble gum", "books", null, null), p.addressBook.map { it.note })
        assertEquals(listOf("address", "address", "paymail", "paymail"), p.addressBook.map { it.kind })
        assertEquals(listOf("dinner split", "sold laptop"), p.txNotes.map { it.note })
        assertContentEquals(bytes, BackupFormat.encode(p), "f8: encode(decode(x)) must be x")
        p.wipe()

        // backward: this reader opens the older v1 samples with an empty book and notes
        for (n in listOf("f1-words.json", "f4-all.json", "f5-attachments.json")) {
            val b = File(dir, "format/$n").readBytes()
            assertTrue(String(b, Charsets.UTF_8).contains("\"version\": 1"), "$n is v1")
            val older = BackupFormat.decode(b)
            assertTrue(older.addressBook.isEmpty() && older.txNotes.isEmpty(), n)
            older.wipe()
        }

        // forward: an unknown top-level section and an unknown field inside an entry are ignored, the rest is restored, nothing damaged
        val withUnknown = text
            .replace("\"created\": \"2026-12-01\"", "\"created\": \"2026-12-01\", \"future_section\": [1, 2, 3]")
            .replace("\"label\": \"Alice\"", "\"label\": \"Alice\", \"future_field\": \"x\"")
        val q = BackupFormat.decode(withUnknown.toByteArray())
        assertEquals(listOf("Alice", "Charlie", "Bob", "Dave"), q.addressBook.map { it.label })
        assertEquals(0, q.damagedPayees)
        q.wipe()
    }

    @Test
    fun theFrozenCoinsSampleIsV2AndReadsBackAndStaysCompatible() {
        val bytes = File(dir, "format/f9-frozen-coins.json").readBytes()
        val text = String(bytes, Charsets.UTF_8)
        assertTrue(text.contains("\"version\": 2"), "a record with v2 data is version 2")
        val p = BackupFormat.decode(bytes)
        assertEquals(0, p.damagedFrozen)
        // written in canonical (txid, vout) order
        assertEquals(listOf("c".repeat(64) to 0, "c".repeat(64) to 1, "d".repeat(64) to 2), p.frozenCoins.map { it.txid to it.vout })
        assertTrue(p.addressBook.isEmpty() && p.txNotes.isEmpty(), "this fixture carries only frozen coins")
        assertContentEquals(bytes, BackupFormat.encode(p), "f9: encode(decode(x)) must be x")
        p.wipe()

        // backward: this reader opens the older v1 samples with no frozen coins
        for (n in listOf("f1-words.json", "f7-level2-shape.json")) {
            val older = BackupFormat.decode(File(dir, "format/$n").readBytes())
            assertTrue(older.frozenCoins.isEmpty(), n)
            older.wipe()
        }

        // forward: an unknown field inside a frozen entry is ignored, the rest is restored, nothing damaged
        val withUnknown = text.replace("\"vout\": 0", "\"vout\": 0, \"future_field\": \"x\"")
        val q = BackupFormat.decode(withUnknown.toByteArray())
        assertEquals(3, q.frozenCoins.size)
        assertEquals(0, q.damagedFrozen)
        q.wipe()
    }

    @Test
    fun theEncoderDropsABadV2EntryInsteadOfBlockingTheWalletBackup() {
        val words = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        val w = BackupWallet("Everyday", 1, BackupKind.WORDS, words.toCharArray(), 12, false, null, "ik120a2d9aea481c1e1", "2026-11-30")
        val good = BackupPayee("address", "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", "Alice", "bubble gum")
        val badKind = BackupPayee("other", "x", "y", null)
        val controlChar = BackupPayee("address", "1Abc\tdef", "Mallory", null)
        val overLong = BackupPayee("address", "1".repeat(200), "Big", null)
        val goodFrozen = BackupFrozenCoin("e".repeat(64), 3)
        val p = BackupPayload(
            "2026-12-01", listOf(w), addressBook = listOf(badKind, good, controlChar, overLong),
            txNotes = listOf(BackupTxNote("zz", "bad txid")),
            frozenCoins = listOf(BackupFrozenCoin("nothex", 0), BackupFrozenCoin("f".repeat(64), -1), goodFrozen),
        )
        val bytes = BackupFormat.encode(p) // must not throw: bad metadata never blocks the wallet backup
        val back = BackupFormat.decode(bytes)
        assertEquals(listOf("Alice"), back.addressBook.map { it.label }, "only the valid payee is written")
        assertTrue(back.txNotes.isEmpty(), "the bad-txid note is dropped")
        assertEquals(listOf("e".repeat(64) to 3), back.frozenCoins.map { it.txid to it.vout }, "only the valid frozen coin is written")
        assertEquals(0, back.damagedPayees)
        assertEquals(0, back.damagedNotes)
        assertEquals(0, back.damagedFrozen)
        assertContentEquals(bytes, BackupFormat.encode(back), "round-trips byte for byte")
        back.wipe()

        // when every v2 entry is invalid the file stays version 1, so an older app still reads it
        val allBad = BackupFormat.encode(BackupPayload("2026-12-01", listOf(w), addressBook = listOf(badKind, overLong)))
        assertTrue(String(allBad, Charsets.UTF_8).contains("\"version\": 1"))
        assertFalse(String(allBad, Charsets.UTF_8).contains("address_book"))
    }

    /** A v1 reader as it was before the attachments field: format, version and the wallets it knows, every other field ignored. */
    @Suppress("UNCHECKED_CAST")
    private fun legacyReader(bytes: ByteArray): List<Triple<String, String, String?>> {
        val root = JsonReader.parseObject(String(bytes, Charsets.UTF_8))
        assertEquals("simplysats-backup", root["format"])
        assertTrue((root["version"] as Long) <= 1L)
        return (root["wallets"] as List<Map<String, Any?>>).map {
            Triple(it["name"] as String, it["kind"] as String, (it["words"] as List<String>?)?.joinToString(" "))
        }
    }

    @Test
    fun theOfficialReferenceFilesAreInTheSet() {
        val sums = File(dir, "age-reference/SHA256SUMS").readLines().filter { it.isNotBlank() }
        for (l in sums) {
            val rel = l.substringAfter("  ").trim().removePrefix("*")
            assertEquals(l.substringBefore("  ").trim(), sha(File(dir, "age-reference/$rel").readBytes()), rel)
        }
    }
}
