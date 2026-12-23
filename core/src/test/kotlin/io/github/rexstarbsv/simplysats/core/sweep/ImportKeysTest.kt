// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Bip32
import io.github.rexstarbsv.simplysats.core.Bip39
import io.github.rexstarbsv.simplysats.core.Bip39Wordlist
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.ImportKeys.PathKind
import io.github.rexstarbsv.simplysats.core.JsonReader
import java.io.File
import java.security.MessageDigest
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** The import's reading rules (what an upstream wallet accepted) and the key sets it scans, under both derivations. */
class ImportKeysTest {
    private val words = "glimpse basket south private later black flush you rocket arm stool castle"

    private fun phrase(entropy: ByteArray): String {
        val cs = entropy.size * 8 / 32
        val sha = MessageDigest.getInstance("SHA-256").digest(entropy)
        val bits = entropy.joinToString("") { (it.toInt() and 0xff).toString(2).padStart(8, '0') } +
            sha.joinToString("") { (it.toInt() and 0xff).toString(2).padStart(8, '0') }.substring(0, cs)
        return bits.chunked(11).joinToString(" ") { Bip39Wordlist.wordAt(it.toInt(2)) }
    }

    private fun refusedWhy(input: String, path: String = "", pass: String = ""): ImportKeys.Why =
        assertFailsWith<ImportKeys.Refused> { ImportKeys.parse(input, path, pass) }.why

    private fun goldDir(): File {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            if (File(d, "gold/GOLD.md").isFile) return File(d, "gold")
            d = d.parentFile
        }
        fail("gold directory not found")
    }

    @Test
    fun `every word count from 12 to 48 in steps of 3 is read, with its own checksum`() {
        val random = Random(48)
        for (n in 12..48 step 3) {
            val entropy = ByteArray(n * 4 / 3).also { random.nextBytes(it) }
            val p = phrase(entropy)
            assertEquals(n, p.split(" ").size)
            val rec = ImportKeys.parse(p) as ImportKeys.Recovery.Words
            assertEquals(p, rec.words, "$n words")
            assertTrue(Bip39.isValidGeneralised(p.split(" ")), "$n words")
            // a changed last word fails the checksum (try until one does: a 4-bit checksum lets 1 in 16 through)
            val words = p.split(" ")
            val broken = (0 until 2048).map { Bip39Wordlist.wordAt(it) }.filter { it != words.last() }
                .firstOrNull { !Bip39.isValidGeneralised(words.dropLast(1) + it) } ?: fail("no failing word")
            assertEquals(ImportKeys.Why.CHECKSUM, refusedWhy((words.dropLast(1) + broken).joinToString(" ")))
        }
    }

    @Test
    fun `the generalised checksum is the standard one for 12 to 24 words, and counts that are no multiple of 3 are refused`() {
        val random = Random(7)
        for (bytes in listOf(16, 20, 24, 28, 32)) repeat(20) {
            val entropy = ByteArray(bytes).also { random.nextBytes(it) }
            val p = phrase(entropy)
            assertTrue(Bip39.isValidMnemonic(p) && Bip39.isValidGeneralised(p.split(" ")))
            assertEquals(Hex.encode(entropy), Hex.encode(Bip39.mnemonicToEntropy(p)))
            val swapped = p.split(" ").toMutableList().also { w -> w[0] = Bip39Wordlist.wordAt((Bip39Wordlist.indexOf(w[0]) + 1) % 2048) }
            assertEquals(Bip39.isValidMnemonic(swapped.joinToString(" ")), Bip39.isValidGeneralised(swapped))
        }
        for (n in listOf(1, 3, 9, 11, 13, 14, 16, 25, 47)) {
            assertEquals(ImportKeys.Why.WORD_COUNT, refusedWhy(List(n) { "abandon" }.joinToString(" ")), "$n words")
        }
        assertEquals(ImportKeys.Why.EMPTY, refusedWhy("  \n"))
    }

    @Test
    fun `four-letter prefixes are completed when unique, and the words are shown as they were read`() {
        val short = words.split(" ").joinToString(" ") { it.take(4) }
        val rec = ImportKeys.parse(short) as ImportKeys.Recovery.Words
        assertEquals(words, rec.words)
        assertTrue(rec.completed)
        assertFalse((ImportKeys.parse(words.uppercase().replace(" ", "  ")) as ImportKeys.Recovery.Words).completed)
        // a four-letter word that is itself a word is not completed into a longer one
        assertTrue(Bip39Wordlist.isWord("area") && Bip39Wordlist.words.any { it.startsWith("area") && it != "area" }.not())
        // every English word is the only one with its first four letters
        val prefixes = Bip39Wordlist.words.groupBy { it.take(4) }
        assertTrue(prefixes.values.all { it.size == 1 })
        // not a word and not a prefix of one: refused as an unknown word, never guessed
        assertEquals(ImportKeys.Why.UNKNOWN_WORD, refusedWhy(short.replaceFirst("glim", "zzzz")))
        assertEquals(ImportKeys.Why.UNKNOWN_WORD, refusedWhy(words.replaceFirst("glimpse", "glimps")))
    }

    @Test
    fun `words that are on no list, or mixed from two lists, are refused as unknown words`() {
        assertEquals(ImportKeys.Why.UNKNOWN_WORD, refusedWhy("ábaco ábaco ábaco ábaco ábaco ábaco ábaco ábaco ábaco ábaco ábaco glimpse"))
        assertEquals(ImportKeys.Why.UNKNOWN_WORD, refusedWhy("あいこくしん あいこくしん あいこくしん あいこくしん あいこくしん あいこくしん あいこくしん あいこくしん あいこくしん あいこくしん あいこくしん glimpse"))
        assertEquals(ImportKeys.Why.UNKNOWN_WORD, refusedWhy("qqqqqqq ".repeat(12)))
    }

    @Test
    fun `paths m alone, curly quotes, h, and indexes of 2^31 and more`() {
        fun steps(p: String) = ImportKeys.pathSteps(p)
        assertEquals(emptyList(), steps("m"))
        assertEquals(steps("m/44'/145'/0'"), steps("m/44’/145‘/0’".replace('’', '\'').replace('‘', '\'')))
        val curly = ImportKeys.parse("$words:m/44’/145’/0’:") as ImportKeys.Recovery.Words
        assertEquals("m/44'/145'/0'", curly.path)
        assertEquals(steps("m/0'"), steps("m/2147483648"))
        assertEquals(steps("m/0'"), steps("m/2147483648'"))
        assertEquals(steps("m/1'"), steps("m/2147483649"))
        assertEquals(listOf(0xFFFFFFFFL), steps("m/4294967295"))
        assertEquals(steps("m/44'"), steps("m/0044'"))
        for (p in listOf("m/4294967296", "m/4294967296'", "m/99999999999999999999")) {
            assertEquals(ImportKeys.Why.PATH_RANGE, assertFailsWith<ImportKeys.Refused> { steps(p) }.why, p)
        }
        for (p in listOf("m/44h/145h/0h", "44'/145'/0'", "m//1", "m/x", "m/1''", "m/-1", "n/1")) {
            assertEquals(ImportKeys.Why.BAD_PATH, assertFailsWith<ImportKeys.Refused> { steps(p) }.why, p)
        }
        assertEquals("m", (ImportKeys.parse("$words:m:") as ImportKeys.Recovery.Words).path)
        assertEquals("m/2147483648", (ImportKeys.parse("$words:m/2147483648:") as ImportKeys.Recovery.Words).path)
    }

    @Test
    fun `m slash 2147483648 and m slash 0 hardened are the same account under both derivations`() {
        val a = ImportKeys.parse("$words:m/2147483648:")
        val b = ImportKeys.parse("$words:m/0':")
        for (compliant in listOf(true, false)) assertEquals(ImportKeys.account(b, compliant).xpub(), ImportKeys.account(a, compliant).xpub())
    }

    @Test
    fun `the passphrase is kept exactly, one trailing line break goes, and a trimmed variant is scanned as well`() {
        fun pass(s: String) = (ImportKeys.parse(s) as ImportKeys.Recovery.Words).passphrase
        assertEquals(" two  spaces ", pass("$words:m/44'/145'/0':\" two  spaces \"".replace("\"", "")))
        assertEquals("pw", pass("$words:m/44'/145'/0':pw\n"))
        assertEquals("pw", pass("$words:m/44'/145'/0':pw\r\n"))
        assertEquals("pw\n", pass("$words:m/44'/145'/0':pw\n\n"))
        assertEquals("a:b:c", pass("$words:m/44'/145'/0':a:b:c"))
        assertEquals(" pw", pass("$words:m/44'/145'/0': pw"))
        val edge = ImportKeys.parse("$words:m/44'/145'/0': pw ") as ImportKeys.Recovery.Words
        assertEquals(" pw ", edge.passphrase)
        assertEquals("pw", edge.trimmedPassphrase)
        assertNull((ImportKeys.parse("$words:m/44'/145'/0':pw") as ImportKeys.Recovery.Words).trimmedPassphrase)
        assertNull((ImportKeys.parse("$words:m/44'/145'/0':a b") as ImportKeys.Recovery.Words).trimmedPassphrase)
        // words alone with the fields beside them
        val split = ImportKeys.parse(words, "m/44'/145'/1'", " pw ") as ImportKeys.Recovery.Words
        assertEquals("m/44'/145'/1'", split.path)
        assertEquals(" pw ", split.passphrase)
        assertEquals(ImportKeys.Why.TWICE, refusedWhy("$words:m/44'/145'/0':", path = "m/0'"))
        assertEquals(ImportKeys.Why.TWICE, refusedWhy("$words::", pass = "x"))
    }

    @Test
    fun `an account key is used as it is, and a public key is refused`() {
        val xprv = "xprv9xjNPQ1baEa7ckYe4mVnca8tPhp7nHZh3M5fT5EuvbQyb6UjmE7PQYF8KZDGEpxeS9tNpHx4GQQoG6eGDjb48aPPyMp557pwHL5KFTJ5uLZ"
        val rec = ImportKeys.parse(xprv) as ImportKeys.Recovery.AccountKey
        assertEquals(3, rec.node.depth)
        val branches = ImportKeys.branches(rec)
        assertEquals(listOf(PathKind.KEY, PathKind.HANDLE), branches.map { it.path })
        assertTrue(branches.all { it.standard && !it.trimmedPassphrase })
        assertEquals(rec.node.child(2).child(0).xpub(), branches[1].node.xpub())
        assertEquals(ImportKeys.Why.XPUB, refusedWhy("xpub6BiinuYVQc8QqEd7Ao2nyi5cwjecBkHYQa1GFTeXUvwxTtotJmRdxLZcApNDLHQ5fzbmmvXZ54oe9DDJLUbi7YCoFxo9CyNeB6zfB9YN5hB"))
        assertEquals(ImportKeys.Why.BAD_XPRV, refusedWhy(xprv.dropLast(1) + "a"))
        assertEquals(ImportKeys.Why.TWICE, refusedWhy(xprv, path = "m/0'"))
        // a master key (depth 0) is read, and the screen warns (view model test)
        val master = Bip32.fromSeed(ByteArray(32) { it.toByte() }).xprv()
        assertEquals(0, (ImportKeys.parse(master) as ImportKeys.Recovery.AccountKey).node.depth)
    }

    @Test
    fun `the key sets of every G3b import, under both derivations, the handle key and a custom path`() {
        val imports = JsonReader.parseObject(File(goldDir(), "g3-simplycash-import.json").readText())["imports"] as List<*>
        var differ = 0
        for (m in imports) {
            @Suppress("UNCHECKED_CAST") m as Map<String, Any?>
            val id = m["id"] as String
            val rec = ImportKeys.parse(m["recovery_string"] as String) as ImportKeys.Recovery.Words
            val std = (m["standard"] as Map<*, *>)["account_xpub"] as String
            val old = (m["noncompliant"] as Map<*, *>)["account_xpub"] as String
            val branches = ImportKeys.branches(rec)
            val customPath = rec.path != ImportKeys.DEFAULT_PATH
            fun xpubs(kind: PathKind, standard: Boolean) = branches.filter { it.path == kind && it.standard == standard && !it.trimmedPassphrase }.map { it.node.xpub() }
            if (!customPath) {
                assertEquals(listOf(std), xpubs(PathKind.DEFAULT, true), id)
                assertEquals(if (std != old) listOf(old) else emptyList(), xpubs(PathKind.DEFAULT, false), "$id: the old branch only where it differs")
            } else {
                assertEquals(0, xpubs(PathKind.DEFAULT, true).size, "$id: a typed path is the only one scanned")
                assertEquals(std, xpubs(PathKind.CUSTOM, true).single(), id)
                if (std != old) assertEquals(old, xpubs(PathKind.CUSTOM, false).single(), id)
            }
            // the handle key m/44'/145'/0'/2/0 under each derivation
            val seed = Bip39.seed(rec.words, rec.passphrase)
            val root = Bip32.fromSeed(seed)
            val handleSteps = ImportKeys.pathSteps("m/44'/145'/0'/2/0")
            val handles = branches.filter { it.path == PathKind.HANDLE }
            val oldHandle = ImportKeys.derive(root, handleSteps, false)
            // A typed path is the only one scanned, with its own handle key (<custom>/2/0); the default account's handle key is scanned with no path typed.
            val oldHandles = handles.filter { !it.standard }.map { Hex.encode(it.node.pubKey) }
            if (!customPath) {
                assertEquals(Hex.encode(ImportKeys.derive(root, handleSteps, true).pubKey), Hex.encode(handles.first { it.standard }.node.pubKey), id)
                if (Hex.encode(oldHandle.pubKey) != Hex.encode(handles.first { it.standard }.node.pubKey)) assertTrue(Hex.encode(oldHandle.pubKey) in oldHandles, "$id: the old handle key")
            }
            if (customPath) {
                for (standard in listOf(true, false)) {
                    val customHandle = Hex.encode(ImportKeys.account(rec, standard).child(2).child(0).pubKey)
                    val sameAsDefault = Hex.encode(ImportKeys.derive(root, handleSteps, standard).pubKey) == customHandle
                    val sameAsStandard = !standard && Hex.encode(ImportKeys.account(rec, true).child(2).child(0).pubKey) == customHandle
                    assertTrue(sameAsDefault || sameAsStandard || handles.any { it.standard == standard && Hex.encode(it.node.pubKey) == customHandle }, "$id: the custom path's handle key, standard=$standard")
                }
            }
            if (std != old) differ++
        }
        assertEquals(7, differ)
    }

    @Test
    fun `a passphrase with spaces at an end scans the trimmed wallet as well, labelled, never instead`() {
        val rec = ImportKeys.parse("$words:m/44'/145'/0': pw ")
        val branches = ImportKeys.branches(rec)
        val exact = branches.filter { !it.trimmedPassphrase }
        val trimmed = branches.filter { it.trimmedPassphrase }
        assertTrue(exact.isNotEmpty() && trimmed.isNotEmpty())
        assertEquals(exact.map { it.path to it.standard }, trimmed.map { it.path to it.standard })
        assertTrue(exact.first().node.xpub() != trimmed.first().node.xpub())
        assertEquals(" pw ", (rec as ImportKeys.Recovery.Words).passphrase)
        val plain = ImportKeys.branches(ImportKeys.parse("$words:m/44'/145'/0':pw"))
        assertTrue(plain.none { it.trimmedPassphrase })
    }

    @Test
    fun `a typed path is the only one scanned, and no path typed scans the three common ones`() {
        val branches = ImportKeys.branches(ImportKeys.parse("$words:m/44'/145'/5':"))
        assertEquals(setOf(PathKind.HANDLE, PathKind.CUSTOM), branches.map { it.path }.toSet())
        val all = ImportKeys.branches(ImportKeys.parse(words)).filter { it.standard }
        assertEquals(listOf("m/44'/145'/0'", "m/44'/145'/0'", "m/44'/0'/0'", "m/44'/236'/0'"), all.map { it.pathText })
        assertEquals(listOf(PathKind.DEFAULT, PathKind.HANDLE, PathKind.COMMON, PathKind.COMMON), all.map { it.path })
        assertEquals(setOf("m/44'/0'/0'"), ImportKeys.branches(ImportKeys.parse("$words:m/44'/0'/0':")).filter { it.standard }.map { it.pathText }.toSet())
        assertEquals(1, ImportKeys.branches(ImportKeys.parse(words)).map { it.label }.groupingBy { it }.eachCount().values.max())
        assertEquals(ImportKeys.account(ImportKeys.parse("$words:m/44'/145'/5':"), true).xpub(), branches.first { it.path == PathKind.CUSTOM && it.standard }.node.xpub())
        // m alone is the root key, and the default path as the custom one adds nothing
        assertTrue(ImportKeys.branches(ImportKeys.parse("$words:m:")).any { it.path == PathKind.CUSTOM })
        assertTrue(ImportKeys.branches(ImportKeys.parse(words)).none { it.path == PathKind.CUSTOM })
    }

    @Test
    fun `the old derivation drops the leading zero bytes of the parent key in a hardened step only`() {
        val k = java.math.BigInteger(1, ByteArray(32).also { it[31] = 0x55; it[30] = 0x37; it[29] = 0x8c.toByte() })
        val parent = Bip32(k, io.github.rexstarbsv.simplysats.core.Secp256k1.pubKey(k), ByteArray(32) { 9 }, 0, ByteArray(4), 0L)
        assertNotEquals(ImportKeys.child(parent, Bip32.HARDENED, true).xpub(), ImportKeys.child(parent, Bip32.HARDENED, false).xpub())
        assertEquals(ImportKeys.child(parent, 5, true).xpub(), ImportKeys.child(parent, 5, false).xpub())
        // a parent without a leading zero byte gives the same key either way
        val full = java.math.BigInteger(1, ByteArray(32) { (it + 1).toByte() })
        val p2 = Bip32(full, io.github.rexstarbsv.simplysats.core.Secp256k1.pubKey(full), ByteArray(32) { 9 }, 0, ByteArray(4), 0L)
        assertEquals(ImportKeys.child(p2, Bip32.HARDENED, true).xpub(), ImportKeys.child(p2, Bip32.HARDENED, false).xpub())
    }

    @Test
    fun `what the import holds never prints its words`() {
        val rec = ImportKeys.parse("$words:m/44'/145'/0':secret-pass")
        assertFalse(rec.toString().contains("glimpse") || rec.toString().contains("secret-pass"))
        val e = assertFailsWith<ImportKeys.Refused> { ImportKeys.parse("$words zzzz:m/44'/145'/0':secret-pass") }
        assertFalse((e.message ?: "").contains("glimpse") || (e.message ?: "").contains("secret-pass") || (e.message ?: "").contains("zzzz"))
        val bad = assertFailsWith<ImportKeys.Refused> { ImportKeys.parse("$words:m/zzz:secret-pass") }
        assertFalse((bad.message ?: "").contains("secret-pass") || (bad.message ?: "").contains("zzz"))
    }
}
