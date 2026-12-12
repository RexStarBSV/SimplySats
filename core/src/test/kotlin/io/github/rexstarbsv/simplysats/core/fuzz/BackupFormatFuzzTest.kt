// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.GoldFiles
import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupKind
import io.github.rexstarbsv.simplysats.core.backup.BackupPayload
import io.github.rexstarbsv.simplysats.core.backup.FormatError
import io.github.rexstarbsv.simplysats.core.backup.FormatException
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Target 2: BackupFormat.decode on the record inside an opened backup file (UTF-8 JSON, depth 8, at most MAX_NODES values — sized to the largest valid record). */
class BackupFormatFuzzTest {
    private val dir = File(GoldFiles.dir(), "g9-backup/format")
    private val gold: List<String> = dir.listFiles()!!.sortedBy { it.name }.map { it.readText() }
    private val f1 = gold[0]

    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8)
    private fun refused(s: String): FormatError = assertFailsWith<FormatException> { BackupFormat.decode(bytes(s)) }.error

    private val extra: List<String> by lazy {
        val wallets = f1.substringAfter("\"wallets\": [").substringBeforeLast("]")
        val one = wallets.trim().trimEnd(']')
        listOf(
            f1.replace("\"cold_level\": 1", "\"cold_level\": 1, \"cold_level\": 2"),
            f1.replace("\"name\": \"Everyday\"", "\"name\": \"Every\\ud800day\""),
            f1.replace("\"name\": \"Everyday\"", "\"name\": \"" + "é".repeat(40) + "\""),
            f1.replace("\"created\": \"2026-12-01\"", "\"created\": \"2026-12-01\", \"x\": " + "[".repeat(8) + "]".repeat(8)),
            f1.replace("\"created\": \"2026-12-01\"", "\"created\": \"2026-12-01\", \"x\": " + "[".repeat(9) + "]".repeat(9)),
            f1.replace("\"created\": \"2026-12-01\"", "\"created\": \"2026-12-01\", \"x\": [" + "1,".repeat(BackupFormat.MAX_NODES) + "1]"),
            f1.replace("\"wallets\": [", "\"wallets\": [" + (one + ",").repeat(100)),
            f1.replace("\"version\": 1", "\"version\": 3"),
            f1.replace("\"version\": 1", "\"version\": 4294967297"),
            f1.replace("\"word_count\": 12", "\"word_count\": 4294967308"),
            f1.replace("\"name\": \"Everyday\"", "\"name\": \"" + "x".repeat(2_000_000) + "\""),
        )
    }

    private val corpus: List<ByteArray> by lazy { (gold + extra).map { bytes(it) } }

    private fun sameWallets(a: BackupPayload, b: BackupPayload): Boolean {
        if (a.created != b.created || a.wallets.size != b.wallets.size || a.attachments.size != b.attachments.size) return false
        for (i in a.wallets.indices) {
            val x = a.wallets[i]; val y = b.wallets[i]
            if (x.name != y.name || x.coldLevel != y.coldLevel || x.kind != y.kind || x.wordCount != y.wordCount || x.hasPassphrase != y.hasPassphrase ||
                x.xpub != y.xpub || x.seal != y.seal || x.created != y.created || x.paper != y.paper || x.paperBad != y.paperBad) return false
            if (!(x.words == null && y.words == null || x.words != null && y.words != null && x.words.contentEquals(y.words))) return false
        }
        for (i in a.attachments.indices) {
            val x = a.attachments[i]; val y = b.attachments[i]
            if (x.wallet != y.wallet || x.name != y.name || x.type != y.type || x.kind != y.kind || !x.data.contentEquals(y.data)) return false
        }
        return true
    }

    /** What the format promises of any payload it accepts. */
    private fun holds(p: BackupPayload) {
        assertTrue(p.wallets.size <= BackupFormat.MAX_WALLETS, "wallet count")
        assertTrue(p.attachments.size <= BackupFormat.MAX_ATTACHMENTS, "attachment count")
        for (w in p.wallets) {
            assertTrue(w.name.isNotEmpty() && w.name.length <= 100 && w.name.none { it.isISOControl() } && w.name == w.name.trim(), "name")
            assertTrue(w.coldLevel in 1..3, "level")
            assertTrue(w.created.length <= 40, "created")
            val seal = w.seal
            assertTrue(seal == null || BackupFormat.SEAL_CODE.matches(seal), "seal")
            if (w.kind == BackupKind.WORDS) {
                val words = String(w.words!!).split(' ')
                assertTrue(words.size == w.wordCount && w.wordCount in BackupFormat.WORD_COUNTS, "word count")
                assertTrue(words.all { it.length in 1..8 && it.all { c -> c in 'a'..'z' } }, "words")
                assertTrue(!(w.hasPassphrase && w.seal != null), "a 25th word wallet has no seal")
            } else {
                val xpub = w.xpub
                assertTrue(w.words == null && xpub != null && xpub.length in 100..120, "watch wallet")
            }
        }
        for (a in p.attachments) assertTrue(a.wallet in p.wallets.indices && a.type == BackupFormat.PDF_TYPE && a.data.isNotEmpty() && a.name.endsWith(".pdf"), "attachment")
    }

    @Test
    fun `mutated records are refused with a FormatException or accepted as a record that holds its own promises and survives a re-encode`() {
        val s = FuzzKit.campaign("backup-decode", corpus, maxLen = 400_000, mutate = { r, c, n ->
            if (r.nextInt(3) == 0) Mutator(r).mutate(c, n) else JsonMutator.mutate(r, c, n)
        }) { input, stats ->
            val p1 = try { BackupFormat.decode(input) } catch (e: FormatException) { stats.refused++; return@campaign }
            stats.accepted++
            try {
                holds(p1)
                val written = try { BackupFormat.encode(p1) } catch (e: IllegalArgumentException) {
                    if (p1.wallets.any { it.paperBad }) return@campaign
                    throw AssertionError("an accepted record the writer refuses: ${e.message}")
                }
                val p2 = BackupFormat.decode(written)
                if (!sameWallets(p1, p2)) {
                    throw AssertionError("decode, encode, decode changed the record")
                }
                assertContentEquals(written, BackupFormat.encode(p2))
                p2.wipe()
            } finally {
                p1.wipe()
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0)
    }

    @Test
    fun `the limits hold at their edges`() {
        assertEquals(FormatError.BAD_JSON, refused(extra[0]))
        assertEquals(FormatError.BAD_JSON, refused(extra[4]))
        assertEquals(FormatError.BAD_JSON, refused(extra[5]))
        assertEquals(FormatError.BAD_RECORD, refused(extra[6]))
        assertEquals(FormatError.TOO_NEW, refused(extra[7]))
        assertEquals(FormatError.BAD_RECORD, refused(extra[8]))
        assertEquals(FormatError.BAD_RECORD, refused(extra[9]))
        assertEquals(FormatError.BAD_RECORD, refused(extra[10]))
        BackupFormat.decode(bytes(extra[3])).wipe()
        assertEquals(FormatError.BAD_JSON, refused(""))
        assertEquals(FormatError.BAD_JSON, refused("﻿" + f1))
        assertEquals(FormatError.BAD_JSON, assertFailsWith<FormatException> { BackupFormat.decode(byteArrayOf(0xc0.toByte(), 0x80.toByte())) }.error)
        assertEquals(FormatError.BAD_JSON, assertFailsWith<FormatException> { BackupFormat.decode(f1.toByteArray() + byteArrayOf(0)) }.error)
    }

    @Test
    fun `the gold records decode and re-encode to a record that decodes to the same wallets`() {
        for (g in gold) {
            val p = BackupFormat.decode(bytes(g))
            val again = BackupFormat.decode(BackupFormat.encode(p))
            assertTrue(sameWallets(p, again))
            p.wipe(); again.wipe()
        }
    }

    @Test
    fun `F2 a lone surrogate in a text is refused as bad JSON`() {
        assertEquals(FormatError.BAD_JSON, refused(extra[1]))
        assertEquals(FormatError.BAD_JSON, refused(f1.replace("\"name\": \"Everyday\"", "\"name\": \"Every\\udc00day\"")))
        assertEquals(FormatError.BAD_JSON, refused(f1.replace("\"name\": \"Everyday\"", "\"name\": \"Every\\ud83dx\"")))
    }

    @Test
    fun `F2 a paired surrogate decodes and round trips`() {
        for (name in listOf("Every\\ud83d\\ude00day", "Every\ud83d\ude00day")) {
            val p = BackupFormat.decode(bytes(f1.replace("\"name\": \"Everyday\"", "\"name\": \"$name\"")))
            val again = BackupFormat.decode(BackupFormat.encode(p))
            assertEquals("Every\ud83d\ude00day", p.wallets[0].name)
            assertEquals(p.wallets[0].name, again.wallets[0].name)
        }
    }

    private val watchWithWordsSheet: String
        get() = gold[2].trimEnd().dropLast(1) +
            ", \"attachments\": [{\"wallet\": 0, \"name\": \"w.pdf\", \"type\": \"application/pdf\", \"kind\": \"words\", \"data\": \"AAAA\"}]}"

    @Test
    fun `F3 a words sheet attached to a watch wallet is counted as damaged`() {
        val p = BackupFormat.decode(bytes(watchWithWordsSheet))
        assertEquals(BackupKind.WATCH, p.wallets[0].kind)
        assertTrue(p.attachments.isEmpty() && p.damagedAttachments == 1)
        BackupFormat.encode(p)
    }
}
