// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.Bip39
import io.github.rexstarbsv.simplysats.core.Bip39List
import io.github.rexstarbsv.simplysats.core.ImportKeys
import java.math.BigInteger
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Target 16: the import's reader of recovery words, over the ten BIP 39 lists. Texts made from real entropy in any of the
 * lists, written composed or decomposed, in full width, in capitals, with doubled and odd separators, cut to four letters,
 * mixed across lists, and followed by a path and a passphrase with spaces; and bytes mutated from them. A phrase read is
 * checked against an independent checksum and entropy fold written here. No input gives anything but a reading or
 * [ImportKeys.Refused], and one text never gives two seeds.
 */
class WordListsFuzzTest {
    private fun nfkd(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKD)

    // ── the reference: indexes to entropy, and the checksum, from the list's own order and nothing else ──

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)

    /** The entropy of [words] under [list], or null when a word is not on it or the checksum fails. */
    private fun entropyOf(list: Bip39List, words: List<String>): ByteArray? {
        if (words.size < 12 || words.size % 3 != 0) return null
        var bits = BigInteger.ZERO
        for (w in words) bits = bits.shiftLeft(11).or(BigInteger.valueOf((list.words.indexOf(w).takeIf { it >= 0 } ?: return null).toLong()))
        val total = words.size * 11
        val cs = total / 33
        val entBits = total - cs
        val ent = bits.shiftRight(cs)
        val raw = ent.toByteArray().let { if (it.size > entBits / 8) it.copyOfRange(it.size - entBits / 8, it.size) else ByteArray(entBits / 8 - it.size) + it }
        val sum = BigInteger(1, sha256(raw)).shiftRight(256 - cs)
        return if (bits.and(BigInteger.ONE.shiftLeft(cs).subtract(BigInteger.ONE)) == sum) raw else null
    }

    private fun wordsOf(list: Bip39List, entropy: ByteArray): List<String> {
        val cs = entropy.size * 8 / 32
        val all = BigInteger(1, entropy).shiftLeft(cs).or(BigInteger(1, sha256(entropy)).shiftRight(256 - cs))
        val n = (entropy.size * 8 + cs) / 11
        return List(n) { i -> list.words[all.shiftRight(11 * (n - 1 - i)).and(BigInteger.valueOf(2047)).toInt()] }
    }

    // ── what is typed ────────────────────────────────────────────────────────────────────────────

    private fun fullWidth(s: String) = buildString { for (c in s) append(if (c.code in 0x21..0x7e) (c.code + 0xfee0).toChar() else c) }

    private fun form(w: String, r: Random, fullWidthOk: Boolean): String = when (r.nextInt(6)) {
        0 -> Normalizer.normalize(w, Normalizer.Form.NFC)
        1 -> Normalizer.normalize(w, Normalizer.Form.NFKC)
        2 -> if (fullWidthOk && w.all { it.code in 0x21..0x7e }) fullWidth(w) else w
        3 -> w.uppercase()
        4 -> if (r.nextBoolean()) Normalizer.normalize(w, Normalizer.Form.NFC).uppercase() else w
        else -> w
    }

    private val separators = listOf(" ", " ", " ", "  ", "   ", "\t", " \t ", "\n", "\r\n", " \n ", "　", "　　")

    private fun join(words: List<String>, r: Random, odd: Boolean): String = buildString {
        if (odd && r.nextInt(3) == 0) append(separators[r.nextInt(separators.size)])
        words.forEachIndexed { i, w ->
            if (i > 0) append(if (odd) separators[r.nextInt(separators.size)] else " ")
            append(w)
        }
        if (odd && r.nextInt(3) == 0) append(separators[r.nextInt(separators.size)])
    }

    private val passphrases = listOf("", "TREZOR", " lead", "trail ", "two  spaces", "a b c d", "été", "été", "ＡＢ", "　", "x:y", "::", "  ")
    private val paths = listOf("", "m", "m/44'/145'/0'", "m/0", "m/2147483648", "m/0'/1/2'")

    private class Typed(val text: String, val list: Bip39List, val entropy: ByteArray, val pathField: String, val passphrase: String,
                        val faithful: Boolean, val cutToFour: Boolean, val mixed: Boolean)

    /** One typed phrase drawn from [r]: the words of a random entropy in one list, written one way or another. */
    private fun draw(r: Random): Typed {
        val list = Bip39List.entries[r.nextInt(Bip39List.entries.size)]
        val size = listOf(16, 20, 24, 28, 32, 32, 16, 16, 36, 40)[r.nextInt(10)]
        val entropy = ByteArray(size).also { r.nextBytes(it) }
        var words = wordsOf(list, entropy)
        val odd = r.nextInt(3) == 0
        var faithful = true
        var cut = false
        var mixed = false
        if (r.nextInt(6) == 0) {                                       // four letters of each word
            words = words.map { w -> val cps = w.codePoints().toArray(); if (cps.size > 4) String(cps, 0, 4) else w }
            cut = true; faithful = false
        }
        if (r.nextInt(8) == 0) {                                       // words of another list in the place of some
            val other = Bip39List.entries[r.nextInt(Bip39List.entries.size)]
            words = words.mapIndexed { i, w -> if (r.nextInt(4) == 0) other.words[r.nextInt(2048)] else w }
            mixed = true; faithful = false
        }
        val fw = r.nextInt(4) == 0
        val written = words.map { form(it, r, fw) }
        val text = join(written, r, odd)
        val pass = passphrases[r.nextInt(passphrases.size)]
        if (cut && list.completesPrefixes && !mixed) faithful = true
        return if (r.nextInt(3) == 0) Typed("$text:${paths[r.nextInt(paths.size)].ifEmpty { "m" }}:$pass", list, entropy, "", "", faithful, cut, mixed)
        else Typed(text, list, entropy, paths[r.nextInt(paths.size)], pass, faithful, cut, mixed)
    }

    private fun dropLineBreak(s: String) = when { s.endsWith("\r\n") -> s.dropLast(2); s.endsWith("\n") -> s.dropLast(1); else -> s }

    private fun check(t: Typed, stats: FuzzKit.Stats, expectReading: Boolean) {
        val useFields = !t.text.contains(':')
        val got = try {
            if (useFields) ImportKeys.parse(t.text, t.pathField, t.passphrase) else ImportKeys.parse(t.text)
        } catch (e: ImportKeys.Refused) {
            stats.refused++
            if (expectReading) throw AssertionError("faithful words in ${t.list} were refused: ${e.why}")
            return
        }
        stats.accepted++
        val w = got as? ImportKeys.Recovery.Words ?: throw AssertionError("words were read as a key")
        // every reading is words of a list that holds them all, and passes that list's checksum, by the fold written here
        val readings = listOf(ImportKeys.Reading(w.lists, w.words, w.completed)) + w.alsoReadAs
        assertEquals(w.list, w.lists.first(), "the first list is the first reading's first")
        assertEquals(readings.size, readings.map { it.words }.toSet().size, "two readings of one text")
        for (rd in readings) {
            assertTrue(rd.lists.isNotEmpty() && rd.lists.size == rd.lists.toSet().size, "a reading with no list or a list twice")
            val ws = rd.words.split(" ")
            assertEquals(rd.words, ws.joinToString(" "), "a reading with a separator that is not one space")
            for (l in rd.lists) {
                val ent = entropyOf(l, ws) ?: throw AssertionError("read under ${l.id} but its words or checksum do not hold there")
                assertEquals(ws, wordsOf(l, ent), "words do not re-encode to the entropy they decode to")
            }
        }
        if (readings.size > 1) assertTrue(w.alsoReadAs.isNotEmpty() && readings.all { it.lists.isNotEmpty() }, "an ambiguity without its lists")
        // the passphrase is kept exactly as typed, and the same typing is read the same way
        val expectedPass = if (useFields) dropLineBreak(t.passphrase) else dropLineBreak(t.text).split(":", limit = 3).getOrElse(2) { "" }
        assertEquals(expectedPass, w.passphrase, "the passphrase changed")
        val again = if (useFields) ImportKeys.parse(t.text, t.pathField, t.passphrase) else ImportKeys.parse(t.text)
        again as ImportKeys.Recovery.Words
        assertEquals(w.words, again.words); assertEquals(w.path, again.path); assertEquals(w.passphrase, again.passphrase)
        assertEquals(w.alsoReadAs.map { it.words }, again.alsoReadAs.map { it.words })
        if (expectReading) {
            val want = wordsOf(t.list, t.entropy)
            val hit = readings.firstOrNull { it.words == want.joinToString(" ") } ?: throw AssertionError("the words typed were not among the readings")
            assertTrue(t.list in hit.lists, "read, but not under the list they came from")
            assertContentEquals(t.entropy, entropyOf(t.list, hit.words.split(" ")), "the entropy read is not the entropy typed")
        }
    }

    private val corpus: List<ByteArray> = List(40) { ByteArray(8).also { b -> Random(it.toLong()).nextBytes(b) } }

    private fun seedOf(b: ByteArray): Long { var h = 7L; for (x in b) h = h * 1_000_003 + x; return h }

    @Test
    fun `typed words of any of the ten lists in any common form read back to the entropy they came from, or are refused with a typed reason`() {
        val s = FuzzKit.campaign("wordlists-typed", corpus, maxLen = 8, mutate = { r, _, _ -> ByteArray(8).also { r.nextBytes(it) } }) { input, stats ->
            val t = draw(Random(seedOf(input)))
            // a faithful rendering (no cut, no mixing) must read; accents stay as they are in these forms
            check(t, stats, expectReading = t.faithful)
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    @Test
    fun `words, composed or decomposed, in full width, capitals or other separators, give one seed`() {
        val s = FuzzKit.campaign("wordlists-one-seed", corpus, maxLen = 8, weight = 40, mutate = { r, _, _ -> ByteArray(8).also { r.nextBytes(it) } }) { input, stats ->
            val r = Random(seedOf(input))
            val list = Bip39List.entries[r.nextInt(Bip39List.entries.size)]
            val entropy = ByteArray(16).also { r.nextBytes(it) }
            val words = wordsOf(list, entropy)
            val a = ImportKeys.parse(join(words, r, false)) as ImportKeys.Recovery.Words
            val b = ImportKeys.parse(join(words.map { form(it, r, true) }, r, true), "", passphrases[r.nextInt(passphrases.size)]) as ImportKeys.Recovery.Words
            stats.accepted++
            // the same words typed two ways give the same text; the seed follows the text and the passphrase's NFKD form
            val ta = a.alsoReadAs.map { it.words } + a.words
            val tb = b.alsoReadAs.map { it.words } + b.words
            assertEquals(ta.toSet(), tb.toSet(), "the same words read as different texts")
            val pass = b.passphrase
            assertContentEquals(Bip39.seed(a.words, nfkd(pass)), Bip39.seed(b.words, pass), "the same text and passphrase gave two seeds")
            assertContentEquals(Bip39.seed(a.words, "xé"), Bip39.seed(a.words, "xé"), "a composed and a decomposed passphrase gave two seeds")
            assertFalse(Bip39.seed(a.words, "x").contentEquals(Bip39.seed(a.words, "x ")), "a trailing space in a passphrase was dropped")
        }
        assertTrue(s.accepted > 0, s.toString())
    }

    @Test
    fun `mutated bytes of typed phrases are read or refused with a typed reason, and every reading holds`() {
        val seeds = List(60) { i -> draw(Random(i.toLong() * 7919)).text.toByteArray(Charsets.UTF_8) }
        val s = FuzzKit.campaign("wordlists-bytes", seeds, maxLen = 1200) { input, stats ->
            val text = String(input, Charsets.UTF_8)
            val t = Typed(text, Bip39List.ENGLISH, ByteArray(16), "", "", faithful = false, cutToFour = false, mixed = true)
            check(t, stats, expectReading = false)
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }
}
