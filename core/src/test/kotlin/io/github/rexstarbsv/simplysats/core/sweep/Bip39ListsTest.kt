// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Bip32
import io.github.rexstarbsv.simplysats.core.Bip39
import io.github.rexstarbsv.simplysats.core.Bip39List
import io.github.rexstarbsv.simplysats.core.Bip39Wordlist
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.JsonReader
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** The ten official BIP 39 lists as the SimplyCash import reads them. */
class Bip39ListsTest {
    private fun resource(name: String) = Bip39ListsTest::class.java.getResourceAsStream(name)!!.readBytes()
    private fun why(input: String, pass: String = "") = assertFailsWith<ImportKeys.Refused> { ImportKeys.parse(input, "", pass) }.why

    @Test
    fun `each list file is the official one, 2048 distinct words, pinned by SHA-256`() {
        assertEquals(10, Bip39List.entries.size)
        for (l in Bip39List.entries) {
            val sum = Hex.encode(MessageDigest.getInstance("SHA-256").digest(resource("/bip39-${l.id}.txt")))
            assertEquals(l.sha256, sum, l.id)
            assertEquals(2048, l.words.size, l.id)
            assertEquals(2048, l.words.toSet().size, l.id)
            assertTrue(l.words.all { Normalizer.normalize(it, Normalizer.Form.NFKD) == it && it == it.trim() && !it.contains(' ') }, l.id)
        }
        assertEquals(Bip39Wordlist.words, Bip39List.ENGLISH.words)
    }

    @Test
    fun `four-letter completion is on only for lists unique by their first four letters, checked here by code`() {
        for (l in Bip39List.entries) {
            val unique = l.words.groupBy { it.take(4) }.values.all { it.size == 1 }
            assertEquals(l in setOf(Bip39List.ENGLISH, Bip39List.ITALIAN, Bip39List.PORTUGUESE, Bip39List.CZECH), l.completesPrefixes, l.id)
            if (l.completesPrefixes) assertTrue(unique, l.id)
        }
        assertEquals(setOf(Bip39List.FRENCH, Bip39List.SPANISH, Bip39List.JAPANESE, Bip39List.KOREAN), Bip39List.entries.filter { l -> l.words.groupBy { it.take(4) }.values.any { it.size > 1 } }.toSet())
        assertEquals(null, Bip39List.FRENCH.complete(Bip39List.FRENCH.words[5].take(4)))
    }

    @Test
    fun `official vectors of every language give the words, the checksum and the seed`() {
        val root = JsonReader.parseObject(String(resource("/bip39-vectors-languages.json"), Charsets.UTF_8))
        val pass = root["passphrase"] as String
        val lists = root["lists"] as Map<*, *>
        assertEquals(10, lists.size)
        var n = 0
        for ((id, rows) in lists) {
            val list = Bip39List.entries.single { it.id == id }
            for (row in rows as List<*>) {
                row as List<*>
                val entropy = Hex.decode(row[0] as String)
                val mnemonic = row[1] as String
                assertEquals(mnemonic, list.entropyToWords(entropy).joinToString(if (list == Bip39List.JAPANESE) "　" else " "), "$id words")
                assertTrue(list.checksumOk(Bip39.normalizeWords(mnemonic)), "$id checksum")
                assertEquals(row[2] as String, Hex.encode(Bip39.seed(mnemonic, pass)), "$id seed")
                assertEquals(row[3] as String, Bip32.fromSeed(Hex.decode(row[2] as String)).xprv(), "$id xprv")
                // the import reads it, and the seed of what it read is the vector's
                val rec = ImportKeys.parse(mnemonic, "", pass) as ImportKeys.Recovery.Words
                assertEquals(row[2] as String, Hex.encode(Bip39.seed(rec.words, pass)), "$id import seed")
                assertTrue(list in rec.lists, "$id read under ${rec.lists}")
                assertEquals(Bip39.normalizeWords(mnemonic).joinToString(" "), rec.words, "$id text")
                // the composed (NFC) form of the same words reads as the same text and seed
                val nfc = Normalizer.normalize(mnemonic, Normalizer.Form.NFC)
                val rec2 = ImportKeys.parse(nfc, "", pass) as ImportKeys.Recovery.Words
                assertEquals(rec.words, rec2.words, "$id NFC text")
                assertTrue(list in rec2.lists, "$id NFC list")
                assertEquals(row[2] as String, Hex.encode(Bip39.seed(rec2.words, pass)), "$id NFC seed")
                n++
            }
        }
        assertEquals(240, n)
    }

    @Test
    fun `Japanese vectors with a non-ASCII passphrase, ideographic spaces and composed forms`() {
        val rows = JsonReader.parse(String(resource("/bip39-vectors-japanese.json"), Charsets.UTF_8)) as List<*>
        assertEquals(24, rows.size)
        for (r in rows) {
            r as Map<*, *>
            val mnemonic = r["mnemonic"] as String
            val pass = r["passphrase"] as String
            assertTrue(mnemonic.contains('　'))
            assertEquals(r["seed"], Hex.encode(Bip39.seed(mnemonic, pass)))
            val rec = ImportKeys.parse(mnemonic, "", pass) as ImportKeys.Recovery.Words
            assertEquals(Bip39List.JAPANESE, rec.list)
            assertEquals(r["seed"], Hex.encode(Bip39.seed(rec.words, rec.passphrase)))
            // plain spaces and fully composed words read the same
            val composed = Normalizer.normalize(mnemonic.replace('　', ' '), Normalizer.Form.NFC)
            val rec2 = ImportKeys.parse(composed, "", pass) as ImportKeys.Recovery.Words
            assertEquals(rec.words, rec2.words)
            assertEquals(r["seed"], Hex.encode(Bip39.seed(rec2.words, pass)))
        }
    }

    @Test
    fun `random entropy gives words and the same entropy back for every list, and every word round-trips`() {
        val random = Random(39)
        for (l in Bip39List.entries) {
            for (bytes in listOf(16, 20, 24, 28, 32)) repeat(10) {
                val entropy = ByteArray(bytes).also { random.nextBytes(it) }
                val w = l.entropyToWords(entropy)
                assertEquals(bytes * 3 / 4, w.size)
                assertTrue(l.checksumOk(w), l.id)
                val bits = w.joinToString("") { l.indexOf(it)!!.toString(2).padStart(11, '0') }
                assertEquals(Hex.encode(entropy), Hex.encode(ByteArray(bytes) { bits.substring(it * 8, it * 8 + 8).toInt(2).toByte() }), l.id)
                val rec = ImportKeys.parse(w.joinToString(" ")) as ImportKeys.Recovery.Words
                assertEquals(w.joinToString(" "), (listOf(rec.words) + rec.alsoReadAs.map { it.words }).first { it == w.joinToString(" ") }, l.id)
            }
            for ((i, word) in l.words.withIndex()) assertEquals(i, l.indexOf(word), "${l.id} $word")
        }
    }

    @Test
    fun `a failing checksum is refused for every list`() {
        val random = Random(5)
        for (l in Bip39List.entries) {
            val w = l.entropyToWords(ByteArray(16).also { random.nextBytes(it) })
            val bad = (0 until 2048).map { l.words[it] }.first { x -> x != w.last() && !l.checksumOk(w.dropLast(1) + x) && Bip39List.entries.none { o -> o != l && o.isWord(x) && w.all(o::isWord) && o.checksumOk(w.dropLast(1) + x) } }
            assertEquals(ImportKeys.Why.CHECKSUM, why((w.dropLast(1) + bad).joinToString(" ")), l.id)
        }
    }

    @Test
    fun `words from two lists mixed are an unknown word, never guessed`() {
        val fr = Bip39List.FRENCH.entropyToWords(ByteArray(16)).toMutableList()
        fr[3] = "ábaco".let { Normalizer.normalize(it, Normalizer.Form.NFKD) }       // Spanish only
        assertTrue(!Bip39List.FRENCH.isWord(fr[3]))
        assertEquals(ImportKeys.Why.UNKNOWN_WORD, why(fr.joinToString(" ")))
    }

    @Test
    fun `a word on two lists does not choose silently, each list that fits is checked and a text two lists read alike is one reading`() {
        val en = Bip39List.ENGLISH; val fr = Bip39List.FRENCH
        val common = en.words.filter { fr.isWord(it) }
        assertTrue(common.size > 50)
        val random = Random(11)
        var onlyEn = 0; var onlyFr = 0; var both = 0
        repeat(4000) {
            val w = List(12) { common[random.nextInt(common.size)] }
            val e = en.checksumOk(w); val f = fr.checksumOk(w)
            if (e || f) {
                val rec = ImportKeys.parse(w.joinToString(" ")) as ImportKeys.Recovery.Words
                assertEquals(w.joinToString(" "), rec.words)
                assertTrue(rec.alsoReadAs.isEmpty())
                assertEquals(if (e) en else fr, rec.list)
                if (e && f) both++ else if (e) onlyEn++ else onlyFr++
            } else if (io.github.rexstarbsv.simplysats.core.SeedOrigin.electrumKind(w.joinToString(" ")) == null) {
                // a phrase that also carries an Electrum seed version is read as Electrum (or refused for its kind), not for its checksum
                assertEquals(ImportKeys.Why.CHECKSUM, why(w.joinToString(" ")))
            }
        }
        assertTrue(onlyEn > 0 && onlyFr > 0 && both > 0, "$onlyEn $onlyFr $both")
    }

    @Test
    fun `simplified and traditional Chinese overlap and either one passing is read`() {
        val s = Bip39List.CHINESE_SIMPLIFIED; val t = Bip39List.CHINESE_TRADITIONAL
        val common = s.words.filter { t.isWord(it) }
        assertTrue(common.size > 100)
        val random = Random(3)
        var seen = 0
        repeat(2000) {
            val w = List(12) { common[random.nextInt(common.size)] }
            if (s.checksumOk(w) || t.checksumOk(w)) {
                seen++
                val rec = ImportKeys.parse(w.joinToString("　")) as ImportKeys.Recovery.Words
                assertEquals(w.joinToString(" "), rec.words)
                assertEquals(if (s.checksumOk(w)) s else t, rec.list)
            }
        }
        assertTrue(seen > 20)
    }

    @Test
    fun `Chinese words need a space or an ideographic space between them, run together they are refused`() {
        val w = Bip39List.CHINESE_SIMPLIFIED.entropyToWords(ByteArray(16))
        assertEquals(w.joinToString(" "), (ImportKeys.parse(w.joinToString("　")) as ImportKeys.Recovery.Words).words)
        assertEquals(w.joinToString(" "), (ImportKeys.parse(w.joinToString(" ")) as ImportKeys.Recovery.Words).words)
        assertEquals(ImportKeys.Why.UNKNOWN_WORD, why(w.joinToString("")))
    }

    @Test
    fun `full-width Latin letters and composed accents are normalised before the lookup`() {
        val w = Bip39List.FRENCH.entropyToWords(ByteArray(16) { 7 })
        val composed = w.joinToString("　") { Normalizer.normalize(it, Normalizer.Form.NFC) }
        assertEquals(w.joinToString(" "), (ImportKeys.parse(composed) as ImportKeys.Recovery.Words).words)
        val en = Bip39List.ENGLISH.entropyToWords(ByteArray(16) { 9 }).joinToString(" ")
        val wide = en.map { if (it in 'a'..'z') (it.code + 0xFEE0).toChar() else it }.joinToString("")
        assertEquals(en, (ImportKeys.parse(wide) as ImportKeys.Recovery.Words).words)
    }

    @Test
    fun `prefixes complete on a list unique by them, say so, and a text that reads two ways is scanned both ways with labels`() {
        // Italian is unique by four letters: a phrase of its words cut to four letters is completed
        val it = Bip39List.ITALIAN
        val full = it.entropyToWords(ByteArray(16) { 21 })
        val rec = ImportKeys.parse(full.joinToString(" ") { w -> w.take(4) }) as ImportKeys.Recovery.Words
        assertEquals(full.joinToString(" "), rec.words)
        assertTrue(rec.completed)
        assertEquals(Bip39List.ITALIAN, rec.list)
        // French and Spanish do not complete at all
        val fr = Bip39List.FRENCH.entropyToWords(ByteArray(16) { 21 })
        assertEquals(ImportKeys.Why.UNKNOWN_WORD, why(fr.joinToString(" ") { w -> w.take(4) }))
        // four English words that are Italian prefixes: the text reads two ways when both checksums pass
        val en = Bip39List.ENGLISH
        val tokens = en.words.filter { it.length == 4 && Bip39List.ITALIAN.complete(it) != null && !Bip39List.ITALIAN.isWord(it) }
        assertTrue(tokens.size > 30)
        val random = Random(8)
        var checked = 0
        repeat(20000) {
            val t = List(12) { tokens[random.nextInt(tokens.size)] }
            val italian = t.map { Bip39List.ITALIAN.complete(it)!! }
            if (!en.checksumOk(t) || !Bip39List.ITALIAN.checksumOk(italian)) return@repeat
            val r = ImportKeys.parse(t.joinToString(" ")) as ImportKeys.Recovery.Words
            assertEquals(t.joinToString(" "), r.words)
            assertEquals(1, r.alsoReadAs.size)
            assertEquals(italian.joinToString(" "), r.alsoReadAs[0].words)
            assertEquals(listOf(Bip39List.ITALIAN), r.alsoReadAs[0].lists)
            val branches = ImportKeys.branches(r).filter { it.group == ImportKeys.Group.BIP39 }
            assertTrue(branches.all { b -> b.list != null }, "every row is labelled when the input reads two ways")
            assertTrue(branches.any { b -> b.list == Bip39List.ENGLISH } && branches.any { b -> b.list == Bip39List.ITALIAN })
            assertEquals(branches.size, branches.map { it.label }.toSet().size, "labels are distinct")
            assertNotEquals(branches.first { b -> b.list == Bip39List.ENGLISH }.node.xpub(), branches.first { b -> b.list == Bip39List.ITALIAN }.node.xpub())
            checked++
        }
        if (checked == 0) fail("no two-way reading found")
    }

    @Test
    fun `French and Spanish words typed without their accents are refused with the accent hint, never read`() {
        fun accented(l: Bip39List) = l.words.filter { w -> w.any { c -> c.code in 0x300..0x36f } }.take(12)
        fun bare(w: List<String>) = w.joinToString(" ") { Normalizer.normalize(it, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "") }
        for (l in listOf(Bip39List.FRENCH, Bip39List.SPANISH)) {
            val w = accented(l)
            assertEquals(12, w.size)
            assertEquals(ImportKeys.Why.ACCENTS, why(bare(w)), l.id)
            // with their accents they are list words: the refusal is then the checksum, not an unknown word
            assertTrue(why(w.joinToString(" ")) != ImportKeys.Why.ACCENTS, l.id)
        }
        // a word on no list at all keeps the plain refusal
        assertEquals(ImportKeys.Why.UNKNOWN_WORD, why("qqqqqqq ".repeat(12)))
    }

    @Test
    fun `English input reads and labels as before`() {
        val w = "glimpse basket south private later black flush you rocket arm stool castle"
        val rec = ImportKeys.parse(w) as ImportKeys.Recovery.Words
        assertEquals(Bip39List.ENGLISH, rec.list)
        assertTrue(rec.alsoReadAs.isEmpty())
        assertTrue(ImportKeys.branches(rec).filter { it.group == ImportKeys.Group.BIP39 }.all { it.list == null && !it.label.contains("english") })
    }
}
