// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.WatchOnly
import io.github.rexstarbsv.simplysats.core.print.Paper
import io.github.rexstarbsv.simplysats.core.print.SheetInput
import io.github.rexstarbsv.simplysats.core.JsonWriter
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import java.io.File
import java.security.MessageDigest

/**
 * Writes gold/g9-backup: JSON record samples, and age files made by SimplySats's own writer with a fixed salt, nonce and
 * file key (derived from the file's name, so the output never changes). `gradle :core:writeG9Gold` runs it. The build never
 * does: BackupGoldTest only reads the frozen files.
 */
object G9Gold {
    private const val WORDS_12 = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    private const val WORDS_12_B = "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong"
    private const val WORDS_24 = "legal winner thank year wave sausage worth useful legal winner thank year " +
        "wave sausage worth useful legal winner thank year wave sausage worth title"
    private val seals = InkanSealProvider()

    private fun code(words: String, pass: String = "") = seals.wallet(Keygen.account(words, pass).pubKey).code
    private fun xpubOf(words: String) = Keygen.account(words, "").xpub()

    private fun everyday() = BackupWallet("Everyday", 1, BackupKind.WORDS, WORDS_12.toCharArray(), 12, false, null, code(WORDS_12), "2026-11-30")
    private fun secret() = BackupWallet("Secret", 1, BackupKind.WORDS, WORDS_24.toCharArray(), 24, true, null, null, "2026-11-29")
    private fun signer() = BackupWallet("Signer", 3, BackupKind.WATCH, null, 0, false, xpubOf(WORDS_24), code(WORDS_24), "2026-11-28")
    private fun paper() = BackupWallet("Paper", 2, BackupKind.WATCH, null, 0, false, xpubOf(WORDS_12_B), code(WORDS_12_B), "2026-11-27")

    /** Level 2 records that carry the optional word shape: 12 words without a 25th word, and 24 words with one (never the word). */
    private fun paperShape12() = BackupWallet("Paper", 2, BackupKind.WATCH, null, 0, false, xpubOf(WORDS_12_B), code(WORDS_12_B), "2026-11-27", PaperShape(12, false))
    private fun paperShape24() = BackupWallet(
        "Zed", 2, BackupKind.WATCH, null, 0, false, Keygen.account(WORDS_24, "river").xpub(), null, "2026-11-26", PaperShape(24, true),
    )

    private fun record(vararg w: BackupWallet) = BackupFormat.encode(BackupPayload("2026-12-01", w.toList()))

    /** A v2 record: a wallet plus the format v2 address book and transaction notes. Written as version 2 only because that data is present. */
    private fun withAddressBook(): ByteArray {
        val book = listOf(
            BackupPayee("address", "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", "Alice", "bubble gum"),
            BackupPayee("paymail", "bob@example.com", "Bob", null),
            BackupPayee("address", "1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2", "Charlie", "books"),
            BackupPayee("paymail", "dave@example.com", "Dave", null),
        )
        val notes = listOf(
            BackupTxNote("a".repeat(64), "dinner split"),
            BackupTxNote("b".repeat(64), "sold laptop"),
        )
        return BackupFormat.encode(BackupPayload("2026-12-01", listOf(everyday()), addressBook = book, txNotes = notes))
    }

    /** A v2 record carrying the frozen coins section: coins kept out of spends, by their outpoint. Written as version 2 only because that data is present. */
    private fun withFrozenCoins(): ByteArray {
        val frozen = listOf(
            BackupFrozenCoin("c".repeat(64), 0),
            BackupFrozenCoin("d".repeat(64), 2),
            BackupFrozenCoin("c".repeat(64), 1),
        )
        return BackupFormat.encode(BackupPayload("2026-12-01", listOf(everyday()), frozenCoins = frozen))
    }

    private fun sheetOf(name: String, words: String?, count: Int, created: String, pass: String = ""): SheetInput {
        val account = Keygen.account(words ?: WORDS_24, pass)
        val xpub = account.xpub()
        val address = WatchOnly.receiveAddress(xpub, 0, Address.P2PKH_MAINNET)
        return SheetInput(name, count, pass.isNotEmpty(), created, xpub, address, seals.wallet(account.pubKey), seals.address(address))
    }

    /**
     * A wallet with a 25th word, its words sheet included: the file carries its words, so its attachments must hold no xpub,
     * no address, no QR and no seal. Its standard sheet is the empty front page only.
     */
    private fun withPassphraseAttachments(): ByteArray {
        val s = secret()
        val chosen = listOf(Collected("s", s, "", sheetOf("Secret", WORDS_24, 24, "2026-11-29", pass = "river")))
        val files = BackupSheets.attachments(chosen, includeWords = true, paper = Paper.A4, date = "2026-12-01")
        return BackupFormat.encode(BackupPayload("2026-12-01", listOf(s), files))
    }

    /** A words wallet with its standard sheet and its words sheet, and a watch wallet with its card: the "attachments" field of v1. */
    private fun withAttachments(): ByteArray {
        val e = everyday()
        val s = signer()
        val chosen = listOf(
            Collected("a", e, "", sheetOf("Everyday", WORDS_12, 12, "2026-11-30")),
            Collected("b", s, "", sheetOf("Signer", null, 0, "2026-11-28")),
        )
        val files = BackupSheets.attachments(chosen, includeWords = true, paper = Paper.A4, date = "2026-12-01")
        return BackupFormat.encode(BackupPayload("2026-12-01", listOf(e, s), files))
    }

    private fun sha(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
    private fun fixed(name: String) = Age.Fixed(sha("g9-$name-salt").copyOf(16), sha("g9-$name-key").copyOf(16), sha("g9-$name-nonce").copyOf(16))

    private class Entry(val file: String, val plainPath: String, val passphrase: String, val logN: Int)

    @JvmStatic
    fun main(args: Array<String>) {
        val dir = File(args[0])
        val format = File(dir, "format").also { it.mkdirs() }
        val writer = File(dir, "writer").also { it.mkdirs() }
        val samples = mapOf(
            "f1-words.json" to record(everyday()),
            "f2-passphrase-no-seal.json" to record(secret()),
            "f3-watch.json" to record(signer()),
            "f4-all.json" to record(everyday(), paper(), secret(), signer()),
            "f5-attachments.json" to withAttachments(),
            "f6-passphrase-attachments.json" to withPassphraseAttachments(),
            "f7-level2-shape.json" to record(paperShape12(), paperShape24(), signer()),
            "f8-address-book.json" to withAddressBook(),
            "f9-frozen-coins.json" to withFrozenCoins(),
        )
        for ((n, b) in samples) File(format, n).writeBytes(b)

        val entries = listOf(
            Entry("w1-words-n10.age", "w1-words-n10.json", "correct horse battery staple", 10),
            Entry("w2-passphrase-unicode-n10.age", "w2-passphrase-unicode-n10.json", "pässwörd ÄÖÜ 錠", 10),
            Entry("w3-watch-phrase-n10.age", "w3-watch-phrase-n10.json", "orbit lemon river seat tiger mouse", 10),
            Entry("w4-all-n18.age", "w4-all-n18.json", "correct horse battery staple", 18),
            Entry("w5-200k-n10.age", "../age-reference/plain-200k.bin", "correct horse battery staple", 10),
            Entry("w6-attachments-n10.age", "w6-attachments-n10.json", "correct horse battery staple", 10),
            Entry("w7-passphrase-attachments-n10.age", "w7-passphrase-attachments-n10.json", "correct horse battery staple", 10),
            Entry("w8-level2-shape-n10.age", "w8-level2-shape-n10.json", "correct horse battery staple", 10),
        )
        val plains = mapOf(
            "w1-words-n10.json" to samples.getValue("f1-words.json"),
            "w2-passphrase-unicode-n10.json" to samples.getValue("f2-passphrase-no-seal.json"),
            "w3-watch-phrase-n10.json" to samples.getValue("f3-watch.json"),
            "w4-all-n18.json" to samples.getValue("f4-all.json"),
            "w6-attachments-n10.json" to samples.getValue("f5-attachments.json"),
            "w7-passphrase-attachments-n10.json" to samples.getValue("f6-passphrase-attachments.json"),
            "w8-level2-shape-n10.json" to samples.getValue("f7-level2-shape.json"),
        )
        for ((n, b) in plains) File(writer, n).writeBytes(b)
        val manifest = entries.map { e ->
            val plain = plains[e.plainPath] ?: File(writer, e.plainPath).readBytes()
            val fx = fixed(e.file)
            val pass = BackupPassword.bytes(e.passphrase)
            File(writer, e.file).writeBytes(Age.encryptFixed(plain, pass, e.logN, fx))
            linkedMapOf<String, Any?>(
                "file" to e.file, "plain" to e.plainPath, "passphrase" to e.passphrase, "passphrase_utf8_hex" to Hex.encode(pass),
                "log_n" to e.logN, "salt_hex" to Hex.encode(fx.salt), "file_key_hex" to Hex.encode(fx.fileKey), "nonce_hex" to Hex.encode(fx.nonce),
            )
        }
        val header = linkedMapOf<String, Any?>(
            "set" to "G9 backup file: JSON record v1 and v2 samples (f8 carries the format v2 address book and notes) and age files written by SimplySats's own writer",
            "how_produced" to "gradle :core:writeG9Gold (BackupFormat.encode and Age.encryptFixed); salt, file key and nonce are the first 16 bytes of " +
                "SHA-256 of g9-<file name>-salt, -key and -nonce, so the files never change. The wallets are public test words: never fund them. " +
                "w6-attachments-n10 (and format/f5-attachments.json) carries the optional attachments field: PDF sheets written by PdfWriter, kept as frozen bytes (nothing regenerates them at build time). " +
                "w7-passphrase-attachments-n10 (and format/f6-passphrase-attachments.json) is a wallet with a 25th word: its sheets hold no xpub, address, QR or seal. " +
                "w8-level2-shape-n10 (and format/f7-level2-shape.json) carries level 2 watch records with the optional word_count and has_passphrase fields (the count and the boolean, never the 25th word).",
            "how_to_check" to "age -d -o out simplysats-file.age (type the passphrase) must give the plain file; the passphrase is NFC UTF-8.",
            "licence_of_source" to "Own work, MIT.",
        )
        File(writer, "writer.json").writeText(JsonWriter.write(linkedMapOf("header" to header, "files" to manifest)) + "\n")

        val sums = StringBuilder()
        for (rel in dir.walkTopDown().filter { it.isFile && it.name != "SHA256SUMS" }.map { it.relativeTo(dir).path }.sorted()) {
            sums.append(Hex.encode(MessageDigest.getInstance("SHA-256").digest(File(dir, rel).readBytes()))).append("  ").append(rel).append('\n')
        }
        File(dir, "SHA256SUMS").writeText(sums.toString())
        println("wrote ${samples.size} record samples, ${entries.size} age files, SHA256SUMS in $dir")
    }
}
