// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.ElectrumWords
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.ImportKeys
import io.github.rexstarbsv.simplysats.core.ImportKeys.PathKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Electrum and ElectrumSV words, read for the import. The vectors come from two places, named on each:
 *  - ELECTRUM: values published in Electrum's own test suite (test_wallet_vertical.py, test_mnemonic.py), reproduced here;
 *  - GENERATED: phrases fixed here, addresses made offline by running an independent implementation (the Python of a
 *    separate wallet, bitcoinx for BIP 32). Only addresses are stored.
 */
class ElectrumWordsTest {
    private fun std(words: String, pass: String = ""): List<List<String>> {
        val root = ElectrumWords.standardRoot(words, pass)
        return (0L..1L).map { c -> (0L..2L).map { i -> Address.p2pkh(root.child(c).child(i).pubKey, 0) } }
    }

    private fun old(hex: String): List<List<String>> {
        val w = ElectrumWords.OldWallet.fromHexSeed(hex)
        return (0..1).map { c -> (0..1).map { i -> Address.p2pkh(w.publicKey(c, i), 0) } }
    }

    // ELECTRUM test_electrum_seed_standard
    private val electrumStd = "cycle rocket west magnet parrot shuffle foot correct salt library feed song"

    // ELECTRUM test_electrum_seed_old
    private val electrumOld = "powerful random nobody notice nothing important anyway look away hidden message over"
    private val electrumOldHex = "acb740e454c3134901d7c8f16497cc1c"

    @Test
    fun `new style words match Electrum's published first addresses`() {
        val a = std(electrumStd)
        assertEquals("1NNkttn1YvVGdqBW4PR6zvc3Zx3H5owKRf", a[0][0])
        assertEquals("1KSezYMhAJMWqFbVFB2JshYg69UpmEXR4D", a[1][0])
        assertEquals(ElectrumWords.Kind.STANDARD, ElectrumWords.kindOf(electrumStd))
    }

    @Test
    fun `the BIP 32 seed with and without a seed extension matches Electrum's published bytes`() {
        // ELECTRUM test_mnemonic.py SEED_TEST_CASES, English, and English with a passphrase. This phrase is a segwit-version one: it is used here only for the PBKDF2 step, never read as a wallet.
        val words = "wild father tree among universe such mobile favorite target dynamic credit identify"
        assertEquals("aac2a6302e48577ab4b46f23dbae0774e2e62c796f797d0a1b5faeb528301e3064342dafb79069e7c4c6b8c38ae11d7a973bec0d4f70626f8cc5184a8d0b0756",
            Hex.encode(ElectrumWords.standardSeed(words, "")))
        assertEquals("4aa29f2aeb0127efb55138ab9e7be83b36750358751906f86c662b21a1ea1370f949e6d1a12fa56d3d93cadda93038c76ac8118597364e46f5156fde6183c82f",
            Hex.encode(ElectrumWords.standardSeed(words, "Did you ever hear the tragedy of Darth Plagueis the Wise?")))
        assertEquals("741b72fd15effece6bfe5a26a52184f66811bd2be363190e07a42cca442b1a5bb22b3ad0eb338197287e6d314866c7fba863ac65d3f156087a5052ebc7157fce",
            Hex.encode(ElectrumWords.standardSeed("foobar", "none")))
    }

    @Test
    fun `generated vectors for new style words, with and without a seed extension`() {
        val one = "future demand grief flush borrow ceiling tattoo curious chuckle crowd leg bundle"
        assertEquals(listOf(
            listOf("1PAmotDVRCQdCe32HNUXjfzstphaFbnts5", "1KpDRFL5F5mvCtF4bK8wfByEzq9FW1hjuB", "1ByQDTTyxcNwNmQNA6iFcPscMRNHZQ8s5s"),
            listOf("13RnTjeVWuDQi9odwedyGjFET8F4vDiR8Q", "14x2TyxBWhzya9WTuqLJdTEb6QzLQb7afr", "1KD1B2wdaCkVCfAVnqNHDfmMNJrPMBR77t")), std(one))
        assertEquals(listOf(
            listOf("1JQdWwYjCKAHqJ7HrS9Zjj7WpRZ1TtbWhX", "15kqNaMZ1QN5QsZ9KfZGSjYBpY3sAUXQf2", "12rSsiZ6YgNHC1Dq6z95Pujue2BG1pu3F3"),
            listOf("16G4S4LcX24nKy14MSUb5EBkLUBLp3NJF4", "18qutmA9D5jjtX6eFvRRpwkQk54dePrQf2", "19Fie3x5yJir5us92hG8zX44CreWa1boJA")), std(one, "Seed Extension 1"))
        val two = "pumpkin snap truth hero orange insane movie split drum rocket globe birth"
        assertEquals(listOf(
            listOf("1dkpPQnSGfREhqJDspGyKcKgWu7hsEpwN", "1GzgKPtVJuRhh7nXqhTNi3wXjJXjLufJt3", "17LJrdQDnXeBQQ9XhDPEMFEGWC4HBT29n1"),
            listOf("1NkXJF2yguKsbrKdtccNLuihZcRv4mWoPJ", "1PSsGZeTXBuzxmApMV7bUwi6ooQJXwSaBi", "1FfRfaVDAfTg2NbYgY9ucs5wnBm4rSDMiF")), std(two))
        assertEquals("1BJiEaCfJupaHFK3vc9qcVfhJe5guwT7gy", std(two, "Seed Extension 1")[0][0])
    }

    @Test
    fun `normalising words and extension the way Electrum does gives the same keys`() {
        val one = "future demand grief flush borrow ceiling tattoo curious chuckle crowd leg bundle"
        assertEquals(std(one), std("  FUTURE  demand grief\nflush borrow ceiling tattoo curious chuckle crowd leg bundle  "))
        assertEquals(std(one, "Seed Extension 1"), std(one, "seed  extension 1"))
    }

    @Test
    fun `old words match Electrum's published master key and addresses`() {
        assertEquals(electrumOldHex, ElectrumWords.oldSeedHex(electrumOld))
        val w = ElectrumWords.OldWallet.fromHexSeed(electrumOldHex)
        // ELECTRUM test_electrum_seed_old: the master public key, the first receiving and the first change address
        assertEquals("e9d4b7866dd1e91c862aebf62a49548c7dbf7bcc6e4b7b8c9da820c7737968df9c09d5a3e271dc814a29981f81b3faaf2737b551ef5dcc6189cf0f8252c442b3",
            Hex.encode(w.masterPublicKey))
        val a = old(electrumOldHex)
        assertEquals("1FJEEB8ihPMbzs2SkLmr37dHyRFzakqUmo", a[0][0])
        assertEquals("1KRW8pH6HFHZh889VDq6fEKvmrsmApwNfe", a[1][0])
        assertEquals(65, w.publicKey(0, 0).size)
    }

    @Test
    fun `generated vectors for old words`() {
        assertEquals(listOf(listOf("1LDkC1H438qSnJLHCYkQ3WTZQkSEwoYGHc", "12mENAcc8ZhZbR6hv7LGm3jV7PwbYeF8Xk"), listOf("1iiAbyBTh1J69UzD1JcrfW8JSVJ9ve9gT", "146wnqmsQNYCZ6AXRCqLkzZyGM1ZU6nr3F")),
            old("00000000000000000000000000000001"))
        assertEquals("like like like like like like like like like just just just".let { ElectrumWords.oldSeedHex(it) }, "00000000000000000000000000000001")
        val hex = "ffeeddccbbaa99887766554433221100"
        assertEquals(hex, ElectrumWords.oldSeedHex("honey needle natural yet tender bullet shatter good hundred frozen beauty rather"))
        assertEquals(listOf(listOf("1MhPvhNQC2gcpckRXLbVcDcdFyJjeWVadZ", "1Kwg3cabsKTW1hqBoVjnTWfVExMpLy3cdQ"), listOf("1JiZ4u2YJ75sBUE4aRD8qhTY6k7fFP3wB8", "19wxxwKM3eYjua19BT2NftgxWizZ1zESJF")), old(hex))
        // 24 words are a 64 digit seed
        val long = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val words24 = "pleasure patience practice maybe creep hang pleasure patience practice maybe creep hang pleasure patience practice maybe creep hang pleasure patience practice maybe creep hang"
        assertEquals(long, ElectrumWords.oldSeedHex(words24))
        assertEquals(listOf(listOf("1HyBfDTgYcnEzXtz2uJiHq678YYqt3qnUb", "1BENEREUjRfeGci4XxRajdxtN65BAsEi6L"), listOf("14EN5oSAyFXpSAHT2K9isBk66NW4uUZoXd", "1DzTWgmRR9cvQDhSYhvc3jWUc8r3c4RNy2")), old(long))
    }

    @Test
    fun `the old word list is the pinned 1626 words`() {
        assertEquals(1626, ElectrumWords.oldWords.size)
        assertEquals("like", ElectrumWords.oldWords.first())
        assertEquals("weary", ElectrumWords.oldWords.last())
    }

    @Test
    fun `a phrase that is not an old phrase is not read as one`() {
        assertNull(ElectrumWords.oldSeedHex(electrumStd))
        assertNull(ElectrumWords.oldSeedHex("like like like"))
        assertNull(ElectrumWords.oldSeedHex(""))
        assertNull(ElectrumWords.oldSeedHex("xyzzy"))
    }

    // ── through the import's reading ────────────────────────────────────────────────────────────

    @Test
    fun `Electrum words are read as Electrum words and scan the root's two chains`() {
        val rec = ImportKeys.parse(electrumStd)
        rec as ImportKeys.Recovery.Electrum
        assertNotNull(rec.read.standard)
        assertNull(rec.read.oldHex)
        val b = ImportKeys.branches(rec).single()
        assertEquals(PathKind.ELECTRUM, b.path)
        assertEquals(ImportKeys.Group.ELECTRUM, b.group)
        assertEquals("1NNkttn1YvVGdqBW4PR6zvc3Zx3H5owKRf", Address.p2pkh(b.node.child(0).child(0).pubKey, 0))
    }

    @Test
    fun `a seed extension is taken from the passphrase and from a recovery string`() {
        val one = "future demand grief flush borrow ceiling tattoo curious chuckle crowd leg bundle"
        val viaField = ImportKeys.branches(ImportKeys.parse(one, passphraseField = "Seed Extension 1")).single()
        val viaString = ImportKeys.branches(ImportKeys.parse("$one::Seed Extension 1")).single()
        assertEquals("1JQdWwYjCKAHqJ7HrS9Zjj7WpRZ1TtbWhX", Address.p2pkh(viaField.node.child(0).child(0).pubKey, 0))
        assertEquals(viaField.node.xpub(), viaString.node.xpub())
    }

    @Test
    fun `old words are read as old words and make uncompressed keys`() {
        val rec = ImportKeys.parse(electrumOld) as ImportKeys.Recovery.Electrum
        assertEquals(electrumOldHex, rec.read.oldHex)
        val b = ImportKeys.branches(rec).single()
        assertEquals(PathKind.ELECTRUM_OLD, b.path)
        assertEquals(ImportKeys.Group.ELECTRUM_OLD, b.group)
        assertEquals("1FJEEB8ihPMbzs2SkLmr37dHyRFzakqUmo", Address.p2pkh(b.oldWallet!!.publicKey(0, 0), 0))
        // the old seed typed as hex reads the same
        val hex = ImportKeys.parse(electrumOldHex) as ImportKeys.Recovery.Electrum
        assertEquals(electrumOldHex, hex.read.oldHex)
    }

    @Test
    fun `segwit and two-factor phrases are refused with their own reason`() {
        val segwit = "oil digital lazy scheme ritual lady repair shell worth annual flip napkin"
        val twoFactor = "symbol victory mirror road virus tooth before ecology carry ankle jazz river"
        assertEquals(ElectrumWords.Kind.SEGWIT, ElectrumWords.kindOf(segwit))
        assertEquals(ElectrumWords.Kind.TWO_FACTOR, ElectrumWords.kindOf(twoFactor))
        assertEquals(ImportKeys.Why.ELECTRUM_SEGWIT, assertFailsWith<ImportKeys.Refused> { ImportKeys.parse(segwit) }.why)
        assertEquals(ImportKeys.Why.ELECTRUM_TWO_FACTOR, assertFailsWith<ImportKeys.Refused> { ImportKeys.parse(twoFactor) }.why)
    }

    @Test
    fun `a phrase that is neither BIP 39 nor Electrum keeps the BIP 39 refusal`() {
        // one word wrong: no seed version, no checksum
        val wrong = "future demand grief flush borrow ceiling tattoo curious chuckle crowd leg abandon"
        assertEquals(ImportKeys.Why.CHECKSUM, assertFailsWith<ImportKeys.Refused> { ImportKeys.parse(wrong) }.why)
        assertEquals(ImportKeys.Why.UNKNOWN_WORD, assertFailsWith<ImportKeys.Refused> { ImportKeys.parse("not words at all here") }.why)
    }

    @Test
    fun `a phrase that is both BIP 39 and Electrum is read both ways`() {
        val both = "tobacco dance soap grab slim carpet quarter remove love swap blouse pond"
        val rec = ImportKeys.parse(both) as ImportKeys.Recovery.Words
        assertNotNull(rec.electrum?.standard)
        val groups = ImportKeys.branches(rec).map { it.group }.toSet()
        assertEquals(setOf(ImportKeys.Group.BIP39, ImportKeys.Group.ELECTRUM), groups)
        // generated: the Electrum reading's addresses
        assertEquals(listOf(
            listOf("1AdY1njrz5KndmzRFXNFZtktcrWGYCZEGv", "1DN8wdrj8UjmBNh9P5pFPisfQjSzbQy75m", "135FKZwVkD1U6tmZNyDz1vqfXGgZvDZCgy"),
            listOf("16oFcGVC4JnwumVrS7876cjqbLcfivgTnL", "131osBnn3TSDD8dWJhJm4qbjEz4XjufNHB", "14X4m8Uc3FQM1qzkz3wtKkXPNxun2Zy46h")), std(both))
        // a plain BIP 39 phrase (no Electrum version) has only the BIP 39 reading
        val plain = ImportKeys.parse("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about") as ImportKeys.Recovery.Words
        assertNull(plain.electrum)
    }
}
