// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.JsonWriter
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.ZoneOffset

enum class BackupKind(val json: String) {
    WORDS("words"), WATCH("watch");

    companion object {
        fun of(s: String): BackupKind? = entries.firstOrNull { it.json == s }
    }
}

/** What a paper spend asks of a level 2 wallet: the word count and whether a 25th word is used. Never the words or the word. */
data class PaperShape(val wordCount: Int, val uses25thWord: Boolean)

/**
 * One wallet in the backup record (docs/backup-format.md). [words] are the BIP 39 words separated by single spaces, in an array
 * that [wipe] zeroes. The 25th word has no field anywhere.
 */
class BackupWallet(
    val name: String,
    val coldLevel: Int,
    val kind: BackupKind,
    val words: CharArray?,
    val wordCount: Int,
    val hasPassphrase: Boolean,
    val xpub: String?,
    /** The wallet seal short code. Never present for a wallet with a 25th word. */
    val seal: String?,
    val created: String,
    /** A level 2 watch record: the word shape the file carries, or null for a file that has none. */
    val paper: PaperShape? = null,
    /** A level 2 watch record whose word shape fields are there but not valid: this wallet is refused, the others are not. */
    val paperBad: Boolean = false,
) {
    fun wipe() { words?.fill('\u0000') }
    override fun toString(): String = "BackupWallet(hidden)"
}

enum class AttachmentKind(val json: String) {
    STANDARD("standard"), WORDS("words");

    companion object {
        fun of(s: String): AttachmentKind? = entries.firstOrNull { it.json == s }
    }
}

/** A file carried in the record, for the wallet at index [wallet] of the list. A [WORDS] attachment is as secret as the words. */
class BackupAttachment(val wallet: Int, val name: String, val type: String, val kind: AttachmentKind, val data: ByteArray) {
    fun wipe() { data.fill(0) }
    override fun toString(): String = "BackupAttachment($name, ${data.size} bytes)"
}

/** A saved payee (address book), format v2. Not a secret; the age file still protects it. [note] is optional. */
class BackupPayee(val kind: String, val value: String, val label: String, val note: String?) {
    override fun toString(): String = "BackupPayee(hidden)"
}

/** A note on one transaction (format v2), by its [txid] (64 lower-case hex). Not a secret. */
class BackupTxNote(val txid: String, val note: String) {
    override fun toString(): String = "BackupTxNote(hidden)"
}

/** A frozen coin (format v2): a UTXO kept out of spends, by its outpoint ([txid] 64 lower-case hex, [vout] >= 0). Not a secret. */
class BackupFrozenCoin(val txid: String, val vout: Int) {
    override fun toString(): String = "BackupFrozenCoin(hidden)"
}

/**
 * [attachments] are the optional files of format v1. [addressBook], [txNotes] and [frozenCoins] are the optional user data of
 * format v2. [damagedAttachments]/[damagedPayees]/[damagedNotes]/[damagedFrozen] count entries a reader could not take (bad
 * field, over a limit); each is 0 for every file the app writes. The encoder writes version 2 only when there is v2 data, so
 * a backup with none stays readable by an older app.
 */
class BackupPayload(
    val created: String,
    val wallets: List<BackupWallet>,
    val attachments: List<BackupAttachment> = emptyList(),
    val damagedAttachments: Int = 0,
    val addressBook: List<BackupPayee> = emptyList(),
    val txNotes: List<BackupTxNote> = emptyList(),
    val damagedPayees: Int = 0,
    val damagedNotes: Int = 0,
    val frozenCoins: List<BackupFrozenCoin> = emptyList(),
    val damagedFrozen: Int = 0,
) {
    fun wipe() {
        wallets.forEach { it.wipe() }
        attachments.forEach { it.wipe() }
    }
    override fun toString(): String = "BackupPayload(hidden)"
}

enum class FormatError { NOT_BACKUP, TOO_NEW, BAD_JSON, BAD_RECORD }

class FormatException(val error: FormatError) : Exception(error.name)

object BackupFormat {
    const val NAME = "simplysats-backup"
    /** The base version: a file with no v2 data is still written as v1, so an older app can read it. */
    const val VERSION = 1
    /** The highest version this reader understands. The writer emits it only when there is v2 data (address book or notes). */
    const val MAX_VERSION = 2
    const val PATH = "m/44'/0'/0'"
    const val MAX_WALLETS = io.github.rexstarbsv.simplysats.core.vault.WalletLimit.MAX
    private const val MAX_NAME = 100
    const val MAX_ATTACHMENTS = 2 * MAX_WALLETS
    const val MAX_FILE_NAME = 150
    const val PDF_TYPE = "application/pdf"
    const val MAX_PAYEES = 2000
    const val MAX_TX_NOTES = 10000
    const val MAX_FROZEN = 20000
    // JSON node cap for the tolerant decoder. A flat 20_000 was below the maximum v2 document, so a valid large
    // backup (many frozen coins / notes / payees) failed to decode as a whole and defeated the tolerant reader,
    // blocking both export read-back and restore (including the recovery words in the same file). Derive it from the
    // section limits: a frozen or note object is 3 nodes, a payee object up to 5, plus a 20_000 base that covers the
    // wallets and the envelope. The encoder caps every section with take(MAX_*), so a file the app produces always
    // stays under this; a document larger than this is not something the app writes, so rejecting it is acceptable.
    internal const val MAX_NODES = 20_000 + MAX_FROZEN * 3 + MAX_TX_NOTES * 3 + MAX_PAYEES * 5
    const val MAX_LABEL = 100
    const val MAX_PAYEE_VALUE = 120
    const val MAX_NOTE = 500
    val PAYEE_KINDS = setOf("address", "paymail")
    private val TXID = Regex("[0-9a-f]{64}")

    fun isoDate(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().toString()

    /** The record as UTF-8 JSON. The caller wipes the result. Throws [IllegalArgumentException] for a record that breaks the format. */
    fun encode(p: BackupPayload): ByteArray {
        require(p.wallets.size <= MAX_WALLETS) { "too many wallets for one file" }
        val out = Sink()
        try {
            // Keep only entries a reader will accept, so invalid metadata can never block the wallet backup, sorted on a fully
            // ordered key so distinct entries never tie and the same data always writes the same bytes.
            val book = payeesForFile(p.addressBook)
            val notes = notesForFile(p.txNotes)
            val frozen = frozenForFile(p.frozenCoins)
            // v2 only when there is v2 data, so a backup with none stays readable by an older app (which refuses a newer one).
            val version = if (book.isNotEmpty() || notes.isNotEmpty() || frozen.isNotEmpty()) MAX_VERSION else VERSION
            out.str("{\n  \"format\": ").str(JsonWriter.write(NAME))
            out.str(",\n  \"version\": ").str(version.toString())
            out.str(",\n  \"created\": ").str(JsonWriter.write(p.created))
            out.str(",\n  \"wallets\": [")
            p.wallets.forEachIndexed { i, w ->
                out.str(if (i == 0) "\n    {\n" else ",\n    {\n")
                out.str("      \"name\": ").str(JsonWriter.write(w.name))
                out.str(",\n      \"cold_level\": ").str(w.coldLevel.toString())
                out.str(",\n      \"kind\": ").str(JsonWriter.write(w.kind.json))
                when (w.kind) {
                    BackupKind.WORDS -> {
                        val words = requireNotNull(w.words) { "words missing" }
                        require(w.xpub == null) { "a words record has no xpub" }
                        out.str(",\n      \"words\": [")
                        var count = 0
                        var start = 0
                        for (j in 0..words.size) {
                            if (j == words.size || words[j] == ' ') {
                                require(j > start) { "empty word" }
                                if (count > 0) out.str(", ")
                                out.str("\"")
                                for (k in start until j) {
                                    require(words[k] in 'a'..'z') { "bad word" }
                                    out.ch(words[k])
                                }
                                out.str("\"")
                                count++
                                start = j + 1
                            }
                        }
                        require(count == w.wordCount && count in WORD_COUNTS) { "word count" }
                        out.str("],\n      \"word_count\": ").str(count.toString())
                        out.str(",\n      \"path\": ").str(JsonWriter.write(PATH))
                        out.str(",\n      \"has_passphrase\": ").str(w.hasPassphrase.toString())
                    }
                    BackupKind.WATCH -> {
                        require(w.words == null) { "a watch record has no words" }
                        out.str(",\n      \"xpub\": ").str(JsonWriter.write(requireNotNull(w.xpub) { "xpub missing" }))
                        require(!w.paperBad) { "a bad word shape is never written" }
                        if (w.paper != null) {
                            require(w.coldLevel == 2 && w.paper.wordCount in WORD_COUNTS) { "word shape" }
                            out.str(",\n      \"word_count\": ").str(w.paper.wordCount.toString())
                            out.str(",\n      \"has_passphrase\": ").str(w.paper.uses25thWord.toString())
                        }
                    }
                }
                require(!(w.hasPassphrase && w.seal != null)) { "a 25th word wallet carries no seal code" }
                if (w.seal != null) out.str(",\n      \"seal\": ").str(JsonWriter.write(w.seal))
                out.str(",\n      \"created\": ").str(JsonWriter.write(w.created))
                out.str("\n    }")
            }
            out.str(if (p.wallets.isEmpty()) "]" else "\n  ]")
            if (p.attachments.isNotEmpty()) {
                require(p.attachments.size <= MAX_ATTACHMENTS) { "too many attachments" }
                out.str(",\n  \"attachments\": [")
                p.attachments.forEachIndexed { i, a ->
                    require(a.wallet in p.wallets.indices) { "attachment wallet" }
                    require(a.type == PDF_TYPE && validFileName(a.name) && a.data.isNotEmpty()) { "attachment" }
                    require(a.kind != AttachmentKind.WORDS || p.wallets[a.wallet].kind == BackupKind.WORDS) { "a watch wallet has no words sheet" }
                    out.str(if (i == 0) "\n    {" else ",\n    {")
                    out.str("\"wallet\": ").str(a.wallet.toString())
                    out.str(", \"name\": ").str(JsonWriter.write(a.name))
                    out.str(", \"type\": ").str(JsonWriter.write(a.type))
                    out.str(", \"kind\": ").str(JsonWriter.write(a.kind.json))
                    out.str(", \"data\": \"").base64(a.data).str("\"}")
                }
                out.str("\n  ]")
            }
            if (book.isNotEmpty()) {
                out.str(",\n  \"address_book\": [")
                book.forEachIndexed { i, e ->
                    out.str(if (i == 0) "\n    {" else ",\n    {")
                    out.str("\"kind\": ").str(JsonWriter.write(e.kind))
                    out.str(", \"value\": ").str(JsonWriter.write(e.value))
                    out.str(", \"label\": ").str(JsonWriter.write(e.label))
                    if (e.note != null) out.str(", \"note\": ").str(JsonWriter.write(e.note))
                    out.str("}")
                }
                out.str("\n  ]")
            }
            if (notes.isNotEmpty()) {
                out.str(",\n  \"tx_notes\": [")
                notes.forEachIndexed { i, e ->
                    out.str(if (i == 0) "\n    {" else ",\n    {")
                    out.str("\"txid\": ").str(JsonWriter.write(e.txid))
                    out.str(", \"note\": ").str(JsonWriter.write(e.note))
                    out.str("}")
                }
                out.str("\n  ]")
            }
            if (frozen.isNotEmpty()) {
                out.str(",\n  \"frozen_coins\": [")
                frozen.forEachIndexed { i, e ->
                    out.str(if (i == 0) "\n    {" else ",\n    {")
                    out.str("\"txid\": ").str(JsonWriter.write(e.txid))
                    out.str(", \"vout\": ").str(e.vout.toString())
                    out.str("}")
                }
                out.str("\n  ]")
            }
            out.str("\n}\n")
            return out.take()
        } finally {
            out.wipe()
        }
    }

    /** Reads the record. [bytes] are not changed (the caller wipes them). Throws [FormatException]. */
    fun decode(bytes: ByteArray): BackupPayload {
        val chars = try {
            val buf = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
            val a = CharArray(buf.remaining())
            buf.get(a)
            if (buf.hasArray()) buf.array().fill('\u0000')
            a
        } catch (e: java.nio.charset.CharacterCodingException) {
            throw FormatException(FormatError.BAD_JSON)
        }
        var tree: Node? = null
        try {
            tree = Parser(chars).parseDocument()
            return fromTree(tree)
        } finally {
            chars.fill('\u0000')
            tree?.wipe()
        }
    }

    val WORD_COUNTS = setOf(12, 15, 18, 21, 24)

    private fun fromTree(root: Node): BackupPayload {
        val top = root as? Node.Obj ?: throw FormatException(FormatError.NOT_BACKUP)
        if (top.text("format") != NAME) throw FormatException(FormatError.NOT_BACKUP)
        val version = top.int("version") ?: throw FormatException(FormatError.BAD_RECORD)
        if (version > MAX_VERSION) throw FormatException(FormatError.TOO_NEW)
        if (version < 1) throw FormatException(FormatError.BAD_RECORD)
        val created = top.text("created") ?: throw FormatException(FormatError.BAD_RECORD)
        val list = (top.m["wallets"] as? Node.Arr)?.l ?: throw FormatException(FormatError.BAD_RECORD)
        if (list.size > MAX_WALLETS) throw FormatException(FormatError.BAD_RECORD)
        val made = ArrayList<BackupWallet>()
        try {
            for (n in list) made.add(wallet(n as? Node.Obj ?: throw FormatException(FormatError.BAD_RECORD)))
        } catch (e: FormatException) {
            made.forEach { it.wipe() }
            throw e
        }
        val (attachments, damaged) = attachments(top.m["attachments"], made.map { it.kind })
        val (book, dpayees) = payees(top.m["address_book"])
        val (notes, dnotes) = txNotes(top.m["tx_notes"])
        val (frozen, dfrozen) = frozenCoins(top.m["frozen_coins"])
        return BackupPayload(created, made, attachments, damaged, book, notes, dpayees, dnotes, frozen, dfrozen)
    }

    private fun hasControl(s: String) = s.any { it.isISOControl() }

    /** The encoder writes only entries the decoder will take back, so a bad book entry never blocks the wallet backup or drops silently on restore. */
    private fun validPayee(e: BackupPayee) = e.kind in PAYEE_KINDS && e.value.isNotEmpty() && e.value.length <= MAX_PAYEE_VALUE &&
        e.label.length <= MAX_LABEL && (e.note?.length ?: 0) <= MAX_NOTE &&
        !hasControl(e.value) && !hasControl(e.label) && (e.note == null || !hasControl(e.note))

    private fun validNote(e: BackupTxNote) = TXID.matches(e.txid) && e.note.isNotEmpty() && e.note.length <= MAX_NOTE && !hasControl(e.note)

    private fun validFrozen(e: BackupFrozenCoin) = TXID.matches(e.txid) && e.vout >= 0

    // The exact entries a backup file holds, in the file's canonical order: invalid entries dropped, deduped, and capped at
    // the section limit. encode() writes these and BackupFreshness hashes these, so the freshness marker can never claim a
    // file holds data the file in fact truncated or dropped.
    fun payeesForFile(book: List<BackupPayee>): List<BackupPayee> =
        book.filter { validPayee(it) }.sortedWith(compareBy({ it.value }, { it.label }, { it.kind }, { it.note == null }, { it.note ?: "" })).take(MAX_PAYEES)

    fun notesForFile(notes: List<BackupTxNote>): List<BackupTxNote> =
        notes.filter { validNote(it) }.sortedWith(compareBy({ it.txid }, { it.note })).take(MAX_TX_NOTES)

    fun frozenForFile(frozen: List<BackupFrozenCoin>): List<BackupFrozenCoin> =
        frozen.filter { validFrozen(it) }.distinctBy { it.txid to it.vout }.sortedWith(compareBy({ it.txid }, { it.vout })).take(MAX_FROZEN)

    /** Address book (v2). Like [attachments]: an entry this reader cannot take is counted, never an error, so the wallets stay readable. */
    private fun payees(node: Node?): Pair<List<BackupPayee>, Int> {
        if (node == null) return emptyList<BackupPayee>() to 0
        val list = (node as? Node.Arr)?.l ?: return emptyList<BackupPayee>() to 1
        val got = ArrayList<BackupPayee>()
        var damaged = 0
        for ((i, n) in list.withIndex()) {
            if (i >= MAX_PAYEES) { damaged++; continue }
            val o = n as? Node.Obj
            if (o == null) { damaged++; continue }
            val kind = o.text("kind")
            // a kind this reader does not know is a newer writer's entry: skipped, not damaged
            if (kind != null && kind !in PAYEE_KINDS) continue
            val value = o.text("value")
            val label = o.text("label")
            val note = o.m["note"]?.let { (it as? Node.Str)?.string() }
            if (kind == null || value == null || label == null ||
                value.isEmpty() || value.length > MAX_PAYEE_VALUE || label.length > MAX_LABEL ||
                (note != null && note.length > MAX_NOTE) ||
                hasControl(value) || hasControl(label) || (note != null && hasControl(note))
            ) { damaged++; continue }
            got += BackupPayee(kind, value, label, note)
        }
        return got to damaged
    }

    /** Transaction notes (v2), same tolerant rules as [payees]. */
    private fun txNotes(node: Node?): Pair<List<BackupTxNote>, Int> {
        if (node == null) return emptyList<BackupTxNote>() to 0
        val list = (node as? Node.Arr)?.l ?: return emptyList<BackupTxNote>() to 1
        val got = ArrayList<BackupTxNote>()
        var damaged = 0
        for ((i, n) in list.withIndex()) {
            if (i >= MAX_TX_NOTES) { damaged++; continue }
            val o = n as? Node.Obj
            if (o == null) { damaged++; continue }
            val txid = o.text("txid")
            val note = o.text("note")
            if (txid == null || note == null || !TXID.matches(txid) || note.isEmpty() || note.length > MAX_NOTE || hasControl(note)) {
                damaged++
                continue
            }
            got += BackupTxNote(txid, note)
        }
        return got to damaged
    }

    /** Frozen coins (v2), same tolerant rules as [payees]: a bad outpoint is counted, never an error. */
    private fun frozenCoins(node: Node?): Pair<List<BackupFrozenCoin>, Int> {
        if (node == null) return emptyList<BackupFrozenCoin>() to 0
        val list = (node as? Node.Arr)?.l ?: return emptyList<BackupFrozenCoin>() to 1
        val got = ArrayList<BackupFrozenCoin>()
        var damaged = 0
        for ((i, n) in list.withIndex()) {
            if (i >= MAX_FROZEN) { damaged++; continue }
            val o = n as? Node.Obj
            if (o == null) { damaged++; continue }
            val txid = o.text("txid")
            val vout = o.int("vout")
            if (txid == null || vout == null || !TXID.matches(txid) || vout < 0) { damaged++; continue }
            got += BackupFrozenCoin(txid, vout)
        }
        return got to damaged
    }

    /** What an older reader skips. Entries that cannot be taken are counted, never an error: the wallets stay readable. */
    private fun attachments(node: Node?, kinds: List<BackupKind>): Pair<List<BackupAttachment>, Int> {
        if (node == null) return emptyList<BackupAttachment>() to 0
        val list = (node as? Node.Arr)?.l ?: return emptyList<BackupAttachment>() to 1
        val got = ArrayList<BackupAttachment>()
        var damaged = 0
        for ((i, n) in list.withIndex()) {
            if (i >= MAX_ATTACHMENTS) { damaged++; continue }
            val o = n as? Node.Obj
            if (o == null) { damaged++; continue }
            val type = o.text("type")
            val kindText = o.text("kind")
            // a type or a kind this reader does not know is a newer writer's file: skipped, not damaged
            if (type != null && type != PDF_TYPE) continue
            if (kindText != null && AttachmentKind.of(kindText) == null) continue
            val kind = kindText?.let { AttachmentKind.of(it) }
            val index = o.int("wallet")
            val name = o.text("name")
            val data = (o.m["data"] as? Node.Str)?.c?.let { decodeBase64(it) }
            if (index == null || index !in kinds.indices || type == null || kind == null || name == null ||
                !validFileName(name) || data == null || data.isEmpty() ||
                (kind == AttachmentKind.WORDS && kinds[index] == BackupKind.WATCH)
            ) {
                damaged++
                continue
            }
            got += BackupAttachment(index, name, type, kind, data)
        }
        return got to damaged
    }

    private fun validFileName(s: String) = s.length in 5..MAX_FILE_NAME && s.none { it.isISOControl() || it == '/' || it == '\\' } && s.endsWith(".pdf")

    /** Strict standard Base64 with padding, straight from the characters so no String of a secret is made. Null when it is not. */
    private fun decodeBase64(c: CharArray): ByteArray? {
        if (c.size % 4 != 0) return null
        val pad = c.takeLastWhile { it == '=' }.size
        if (pad > 2) return null
        val out = ByteArray(c.size / 4 * 3 - pad)
        var o = 0
        var i = 0
        while (i < c.size) {
            var v = 0
            for (j in 0 until 4) {
                val ch = c[i + j]
                val d = when {
                    ch == '=' -> if (i + j >= c.size - pad) 0 else { out.fill(0); return null }
                    ch in 'A'..'Z' -> ch - 'A'
                    ch in 'a'..'z' -> ch - 'a' + 26
                    ch in '0'..'9' -> ch - '0' + 52
                    ch == '+' -> 62
                    ch == '/' -> 63
                    else -> { out.fill(0); return null }
                }
                v = (v shl 6) or d
            }
            // the bits that fall outside the decoded bytes must be zero, so each file has one canonical text
            if (i + 4 == c.size && ((pad == 1 && (v and 0xFF) != 0) || (pad == 2 && (v and 0xFFFF) != 0))) { out.fill(0); return null }
            if (o < out.size) out[o++] = (v shr 16).toByte()
            if (o < out.size) out[o++] = (v shr 8).toByte()
            if (o < out.size) out[o++] = v.toByte()
            i += 4
        }
        return out
    }

    private fun wallet(o: Node.Obj): BackupWallet {
        fun bad(): Nothing = throw FormatException(FormatError.BAD_RECORD)
        val name = o.text("name")?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_NAME && it.none { c -> c.isISOControl() } } ?: bad()
        val level = o.int("cold_level")?.takeIf { it in 1..3 } ?: bad()
        val kind = BackupKind.of(o.text("kind") ?: bad()) ?: bad()
        val created = o.text("created")?.takeIf { it.length <= 40 } ?: bad()
        val seal = o.m["seal"]?.let { (it as? Node.Str)?.string() ?: bad() }
        if (seal != null && !SEAL_CODE.matches(seal)) bad()
        return when (kind) {
            BackupKind.WORDS -> {
                if (level == 3) bad()
                val arr = (o.m["words"] as? Node.Arr)?.l ?: bad()
                val count = arr.size
                if (count !in WORD_COUNTS || o.int("word_count") != count) bad()
                if (o.text("path") != PATH) bad()
                val has = (o.m["has_passphrase"] as? Node.Bool)?.v ?: bad()
                val joined = CharArray(arr.sumOf { ((it as? Node.Str)?.c?.size ?: bad()) + 1 } - 1)
                var p = 0
                for ((i, n) in arr.withIndex()) {
                    val c = (n as Node.Str).c
                    if (c.isEmpty() || c.size > 8 || c.any { ch -> ch !in 'a'..'z' }) { joined.fill('\u0000'); bad() }
                    if (i > 0) joined[p++] = ' '
                    c.copyInto(joined, p)
                    p += c.size
                }
                BackupWallet(name, level, kind, joined, count, has, null, if (has) null else seal, created)
            }
            BackupKind.WATCH -> {
                val xpub = o.text("xpub")?.takeIf { it.length in 100..120 } ?: bad()
                // a level 2 record may say how a paper spend types its words: both fields or neither, and a wrong one refuses this wallet only
                val count = o.m["word_count"]
                val bit = o.m["has_passphrase"]
                var paper: PaperShape? = null
                var bad = false
                if (level == 2 && (count != null || bit != null)) {
                    val n = o.int("word_count")
                    val b = (bit as? Node.Bool)?.v
                    if (n != null && n in WORD_COUNTS && b != null) paper = PaperShape(n, b) else bad = true
                }
                BackupWallet(name, level, kind, null, 0, false, xpub, seal, created, paper, bad)
            }
        }
    }

    val SEAL_CODE = Regex("ik1[0-9a-f]{16}")

    private sealed interface Node {
        fun wipe()

        class Obj(val m: LinkedHashMap<String, Node>) : Node {
            override fun wipe() { m.values.forEach { it.wipe() } }
            fun text(k: String): String? = (m[k] as? Str)?.string()
            fun int(k: String): Int? = (m[k] as? Num)?.raw?.takeIf { r -> r.length <= 9 && r.all { it in '0'..'9' || it == '-' } }?.toIntOrNull()
        }

        class Arr(val l: List<Node>) : Node {
            override fun wipe() { l.forEach { it.wipe() } }
        }

        class Str(val c: CharArray) : Node {
            override fun wipe() { c.fill('\u0000') }
            fun string(): String = String(c)
        }

        class Num(val raw: String) : Node {
            override fun wipe() = Unit
        }

        class Bool(val v: Boolean) : Node {
            override fun wipe() = Unit
        }

        data object Null : Node {
            override fun wipe() = Unit
        }
    }

    private class Parser(private val s: CharArray) {
        private var pos = 0
        private var values = 0

        fun parseDocument(): Node {
            val v = value(0)
            ws()
            if (pos != s.size) fail()
            return v
        }

        private fun fail(): Nothing = throw FormatException(FormatError.BAD_JSON)

        private fun ws() {
            while (pos < s.size && (s[pos] == ' ' || s[pos] == '\n' || s[pos] == '\r' || s[pos] == '\t')) pos++
        }

        private fun value(depth: Int): Node {
            if (depth > 8 || ++values > MAX_NODES) fail()
            ws()
            if (pos >= s.size) fail()
            return when (s[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> Node.Str(str())
                't' -> lit("true", Node.Bool(true))
                'f' -> lit("false", Node.Bool(false))
                'n' -> lit("null", Node.Null)
                else -> num()
            }
        }

        private fun lit(word: String, n: Node): Node {
            if (pos + word.length > s.size) fail()
            for (i in word.indices) if (s[pos + i] != word[i]) fail()
            pos += word.length
            return n
        }

        private fun num(): Node {
            val start = pos
            if (pos < s.size && s[pos] == '-') pos++
            val digits = pos
            while (pos < s.size && s[pos] in '0'..'9') pos++
            if (pos == digits || (s[digits] == '0' && pos - digits > 1)) fail()
            if (pos < s.size && s[pos] == '.') {
                pos++
                val f = pos
                while (pos < s.size && s[pos] in '0'..'9') pos++
                if (pos == f) fail()
            }
            if (pos < s.size && (s[pos] == 'e' || s[pos] == 'E')) {
                pos++
                if (pos < s.size && (s[pos] == '+' || s[pos] == '-')) pos++
                val f = pos
                while (pos < s.size && s[pos] in '0'..'9') pos++
                if (pos == f) fail()
            }
            return Node.Num(String(s, start, pos - start))
        }

        private fun obj(depth: Int): Node {
            pos++
            val m = LinkedHashMap<String, Node>()
            try {
                ws()
                if (pos < s.size && s[pos] == '}') { pos++; return Node.Obj(m) }
                while (true) {
                    ws()
                    if (pos >= s.size || s[pos] != '"') fail()
                    val kc = str()
                    val key = String(kc)
                    kc.fill('\u0000')
                    ws()
                    if (pos >= s.size || s[pos] != ':') fail()
                    pos++
                    if (m.containsKey(key)) fail()
                    m[key] = value(depth + 1)
                    ws()
                    if (pos >= s.size) fail()
                    if (s[pos] == ',') { pos++; continue }
                    if (s[pos] == '}') { pos++; return Node.Obj(m) }
                    fail()
                }
            } catch (e: FormatException) {
                m.values.forEach { it.wipe() }
                throw e
            }
        }

        private fun arr(depth: Int): Node {
            pos++
            val l = ArrayList<Node>()
            try {
                ws()
                if (pos < s.size && s[pos] == ']') { pos++; return Node.Arr(l) }
                while (true) {
                    l.add(value(depth + 1))
                    ws()
                    if (pos >= s.size) fail()
                    if (s[pos] == ',') { pos++; continue }
                    if (s[pos] == ']') { pos++; return Node.Arr(l) }
                    fail()
                }
            } catch (e: FormatException) {
                l.forEach { it.wipe() }
                throw e
            }
        }

        private fun unpairedSurrogate(c: CharArray, n: Int): Boolean {
            var i = 0
            while (i < n) {
                if (Character.isHighSurrogate(c[i])) {
                    if (i + 1 >= n || !Character.isLowSurrogate(c[i + 1])) return true
                    i++
                } else if (Character.isLowSurrogate(c[i])) return true
                i++
            }
            return false
        }

        private fun str(): CharArray {
            pos++
            var out = CharArray(32)
            var n = 0
            fun put(c: Char) {
                if (n == out.size) { val bigger = out.copyOf(n * 2); out.fill('\u0000'); out = bigger }
                out[n++] = c
            }
            while (true) {
                if (pos >= s.size) { out.fill('\u0000'); fail() }
                val c = s[pos++]
                when {
                    c == '"' -> {
                        if (unpairedSurrogate(out, n)) { out.fill('\u0000'); fail() }
                        val r = out.copyOf(n); out.fill('\u0000'); return r
                    }
                    c < ' ' -> { out.fill('\u0000'); fail() }
                    c == '\\' -> {
                        if (pos >= s.size) { out.fill('\u0000'); fail() }
                        when (val e = s[pos++]) {
                            '"', '\\', '/' -> put(e)
                            'b' -> put('\b')
                            'f' -> put('\u000c')
                            'n' -> put('\n')
                            'r' -> put('\r')
                            't' -> put('\t')
                            'u' -> {
                                if (pos + 4 > s.size) { out.fill('\u0000'); fail() }
                                var v = 0
                                for (i in 0 until 4) {
                                    val d = Character.digit(s[pos + i], 16)
                                    if (d < 0) { out.fill('\u0000'); fail() }
                                    v = v * 16 + d
                                }
                                pos += 4
                                put(v.toChar())
                            }
                            else -> { out.fill('\u0000'); fail() }
                        }
                    }
                    else -> put(c)
                }
            }
        }
    }

    private class Sink {
        private var b = ByteArray(1024)
        private var n = 0

        private fun room(extra: Int) {
            if (n + extra > b.size) {
                val bigger = b.copyOf(maxOf(b.size * 2, n + extra))
                b.fill(0)
                b = bigger
            }
        }

        fun ch(c: Char): Sink {
            require(c.code < 0x80)
            room(1)
            b[n++] = c.code.toByte()
            return this
        }

        fun str(s: String): Sink {
            val e = s.toByteArray(Charsets.UTF_8)
            room(e.size)
            e.copyInto(b, n)
            n += e.size
            e.fill(0)
            return this
        }

        /** Standard Base64 with padding, written byte by byte: no String of the data is ever made. */
        fun base64(d: ByteArray): Sink {
            val a = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            room((d.size + 2) / 3 * 4)
            var i = 0
            while (i < d.size) {
                val v = ((d[i].toInt() and 0xff) shl 16) or
                    ((if (i + 1 < d.size) d[i + 1].toInt() and 0xff else 0) shl 8) or
                    (if (i + 2 < d.size) d[i + 2].toInt() and 0xff else 0)
                b[n++] = a[(v shr 18) and 63].code.toByte()
                b[n++] = a[(v shr 12) and 63].code.toByte()
                b[n++] = if (i + 1 < d.size) a[(v shr 6) and 63].code.toByte() else '='.code.toByte()
                b[n++] = if (i + 2 < d.size) a[v and 63].code.toByte() else '='.code.toByte()
                i += 3
            }
            return this
        }

        fun take(): ByteArray = b.copyOf(n)
        fun wipe() { b.fill(0); n = 0 }
    }
}
