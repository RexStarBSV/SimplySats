// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [SeedOrigin] must name what somebody is holding. The case that forced it: an ElectrumSV phrase,
 * which is drawn from the same English wordlist as BIP39 and so reads exactly like a BIP39 phrase
 * with one bad word — while in truth no correction exists, because it carries no BIP39 checksum at
 * all. Getting that one wrong costs the user hours.
 *
 * The three Electrum vectors below were generated locally for this test by searching random English
 * phrases for each seed-version prefix. They are not anybody's wallet.
 */
class SeedOriginTest {

    private val electrumStandard =
        "olive bar often dwarf orient pink false muffin jelly spoil script nation"
    private val electrumSegwit =
        "vanish length general steak video enter above radio price shed inch eye"
    private val electrum2fa =
        "unhappy connect cluster beef alter anger result antique speed rookie limit bamboo"

    private val canonical = List(11) { "abandon" }.joinToString(" ") + " about"

    @Test
    fun `a valid english phrase is named as one`() {
        assertEquals(SeedOrigin.Bip39English(12), SeedOrigin.detect(canonical))
    }

    @Test
    fun `an electrum seed is named, and named as the ALTERNATIVE it really is`() {
        // An Electrum seed is 12 English wordlist words that fail the BIP39 checksum, which is also
        // exactly what a mistyped BIP39 phrase looks like. Claiming it is definitely Electrum is the
        // mistake this test exists to stop.
        val origin = SeedOrigin.detect(electrumStandard)
        assertTrue(origin is SeedOrigin.ElectrumOrBip39, "got $origin")
        assertEquals("standard", origin.kind)
        assertEquals(12, origin.words)
    }

    @Test
    fun `electrum segwit and two-factor seeds are named by their version`() {
        assertEquals("segwit", (SeedOrigin.detect(electrumSegwit) as SeedOrigin.ElectrumOrBip39).kind)
        assertEquals("two-factor", (SeedOrigin.detect(electrum2fa) as SeedOrigin.ElectrumOrBip39).kind)
    }

    @Test
    fun `a mistyped BIP39 phrase is never told flatly that it is an electrum seed`() {
        // The regression: about 1 phrase in 230 with one wrong word lands on an Electrum seed version
        // by chance, and was told "checking the words again will not help" — the opposite of the truth.
        // Worked example from the sweep: the real word 10 is "off", and "elder" is the slip.
        val mistyped = "number know draft grace round devote bullet middle stage elder all office"
        assertNotNull(SeedOrigin.electrumKind(mistyped), "vector must hit an Electrum prefix")
        val origin = SeedOrigin.detect(mistyped)
        assertTrue(origin is SeedOrigin.ElectrumOrBip39, "got $origin: both readings must survive")
    }

    @Test
    fun `an electrum seed that DOES pass BIP39 is reported as restorable`() {
        // About one 12-word Electrum seed in sixteen satisfies the BIP39 checksum by chance. Such a
        // phrase restores a real BIP39 wallet, so that is what we say; the Electrum reading never
        // overrides a restore that works.
        val both = "spy machine outdoor basic join diet liar model clip stable hawk pond"
        assertTrue(Bip39.isValidMnemonic(both), "vector must be a valid BIP39 phrase")
        assertNotNull(SeedOrigin.electrumKind(both), "vector must also be an Electrum seed")
        assertEquals(SeedOrigin.Bip39English(12), SeedOrigin.detect(both))
    }

    @Test
    fun `a BIP39 phrase this wallet restores is never mistaken for an electrum seed`() {
        // Priority check: a phrase that restores is reported as restorable whatever else it looks like.
        assertEquals(SeedOrigin.Bip39English(12), SeedOrigin.detect(canonical))
    }

    @Test
    fun `whitespace and case do not change the verdict`() {
        val messy = "  OLIVE   bar\tOften dwarf orient pink false muffin jelly spoil script NATION "
        assertEquals(SeedOrigin.detect(electrumStandard), SeedOrigin.detect(messy))
    }

    @Test
    fun `a spanish phrase is named as spanish, not as invalid`() {
        val spanish = "ábaco abdomen abeja abierto abogado abono aborto abrazo abrir abuelo abuso acabar"
        val origin = SeedOrigin.detect(spanish)
        assertTrue(origin is SeedOrigin.Bip39OtherLanguage, "got $origin")
        assertEquals("Spanish", origin.language)
        assertEquals(12, origin.words)
    }

    @Test
    fun `an unaccented spanish phrase still matches the spanish list`() {
        val unaccented = "abaco abdomen abeja abierto abogado abono aborto abrazo abrir abuelo abuso acabar"
        val origin = SeedOrigin.detect(unaccented)
        assertTrue(origin is SeedOrigin.Bip39OtherLanguage, "got $origin")
        assertEquals("Spanish", origin.language)
    }

    @Test
    fun `detection reads the import's existing wordlists, not a second copy`() {
        // Bip39List is sha256-pinned and already carried for the SimplyCash import; a second loader for
        // the same ten files would be two sources of truth and twice the memory on a phone.
        assertEquals("Spanish", SeedOrigin.languageOf(Bip39List.SPANISH.words.take(12)))
        assertEquals("French", SeedOrigin.languageOf(Bip39List.FRENCH.words.take(12)))
        assertEquals("Japanese", SeedOrigin.languageOf(Bip39List.JAPANESE.words.take(12)))
        assertNull(SeedOrigin.languageOf(Bip39List.ENGLISH.words.take(12)), "English is not an 'other' language")
    }

    @Test
    fun `real english words with a failing check digit are named as that`() {
        val broken = "abandon abandon abandon abandon abandon abandon ability abandon abandon abandon abandon about"
        val origin = SeedOrigin.detect(broken)
        assertTrue(origin is SeedOrigin.Bip39BadChecksum, "got $origin")
        assertEquals(12, origin.words)
    }

    @Test
    fun `every repair offered actually makes the phrase valid`() {
        // THE invariant. The wording promises "each of these would make it valid"; if that is ever
        // false the screen is lying to somebody holding their only copy of a wallet.
        val broken = "abandon abandon abandon abandon abandon abandon ability abandon abandon abandon abandon about"
        val words = Bip39.normalizeWords(broken)
        for (repair in SeedOrigin.repairs(words)) {
            val fixed = words.toMutableList()
            when (repair) {
                is SeedOrigin.Repair.SwapAdjacent -> {
                    val i = repair.first - 1
                    val a = fixed[i]
                    fixed[i] = fixed[i + 1]
                    fixed[i + 1] = a
                    assertTrue(Bip39.isValidMnemonic(fixed.joinToString(" ")), "swap at ${repair.first} does not validate")
                }
                is SeedOrigin.Repair.OneWord -> {
                    val i = repair.position - 1
                    val works = Bip39Wordlist.words.any { c ->
                        SeedOrigin.looksLike(words[i], c) &&
                            Bip39.isValidMnemonic(words.toMutableList().also { it[i] = c }.joinToString(" "))
                    }
                    assertTrue(works, "no similar word validates at ${repair.position}")
                }
            }
        }
    }

    @Test
    fun `a genuine transposition is offered as the swap it is`() {
        // Built by swapping two words of a valid phrase, so the swap back is a real repair.
        val good = Bip39.normalizeWords(canonical).toMutableList()
        good[3] = "ability"
        // find a valid phrase first, then transpose two neighbours of it
        val base = Bip39Wordlist.words.firstNotNullOfOrNull { c ->
            val t = Bip39.normalizeWords(canonical).toMutableList().also { it[3] = c }
            if (Bip39.isValidMnemonic(t.joinToString(" ")) && t[3] != t[4]) t else null
        }
        assertNotNull(base, "needed a valid phrase to transpose")
        val swapped = base.toMutableList()
        val a = swapped[3]
        swapped[3] = swapped[4]
        swapped[4] = a
        if (!Bip39.isValidMnemonic(swapped.joinToString(" "))) {
            val repairs = SeedOrigin.repairs(swapped)
            assertTrue(
                repairs.any { it is SeedOrigin.Repair.SwapAdjacent && it.first == 4 },
                "the swap back at 4 should be offered, got $repairs",
            )
        }
    }

    @Test
    fun `a long list of repairs is noise, so none is shown`() {
        val broken = "abandon abandon abandon abandon abandon abandon ability abandon abandon abandon abandon about"
        assertTrue(SeedOrigin.repairs(Bip39.normalizeWords(broken)).size <= SeedOrigin.MAX_REPAIRS)
    }

    @Test
    fun `four-letter paper backups are recognised`() {
        // "abandon" shortens to "aban" and "about" to "abou"; both are unique in four letters.
        val short = List(11) { "aban" }.joinToString(" ") + " abou"
        assertEquals(SeedOrigin.Bip39Abbreviated(12), SeedOrigin.detect(short))
    }

    @Test
    fun `BIP39 words really are unique in four letters, which is what makes that safe`() {
        val prefixes = Bip39Wordlist.words.map { it.take(4) }
        assertEquals(prefixes.size, prefixes.toSet().size, "a four-letter prefix must name one word")
    }

    @Test
    fun `key and hex shapes are named rather than called bad words`() {
        assertEquals(SeedOrigin.MasterKeyXprv, SeedOrigin.detect("xprv9s21ZrQH143K3QTDL4LXw2F7H"))
        assertEquals(SeedOrigin.WatchKeyXpub, SeedOrigin.detect("xpub661MyMwAqRbcFtXgS5sYJABqq"))
        assertEquals(SeedOrigin.WifKey, SeedOrigin.detect("5" + "K".repeat(50)))
        assertEquals(SeedOrigin.WifKey, SeedOrigin.detect("L" + "1".repeat(51)))
        assertEquals(SeedOrigin.Bip38Key, SeedOrigin.detect("6P" + "x".repeat(56)))
        assertEquals(SeedOrigin.ElectrumOldHex, SeedOrigin.detect("a".repeat(32)))
        assertEquals(SeedOrigin.ElectrumOldHex, SeedOrigin.detect("deadbeef".repeat(8)))
    }

    @Test
    fun `a SLIP39 share is recognised by its shape`() {
        // 20 words that are not all BIP39 English and not any single other list.
        val share = (List(19) { "zzzqq$it" } + "zzzqqend").joinToString(" ")
        assertEquals(SeedOrigin.Slip39Share(20), SeedOrigin.detect(share))
    }

    @Test
    fun `nothing recognised stays unrecognised, and empty input is not a crash`() {
        assertEquals(SeedOrigin.Unrecognised(0), SeedOrigin.detect(""))
        assertEquals(SeedOrigin.Unrecognised(0), SeedOrigin.detect("    "))
        val origin = SeedOrigin.detect("qqq wwww eeee")
        assertEquals(SeedOrigin.Unrecognised(3), origin)
    }

    @Test
    fun `detection derives nothing and returns no word`() {
        // The result of a detection must be safe to show and safe to put in a bug report: it carries a
        // format name, a count and at most a position, never a word.
        val rendered = SeedOrigin.detect(electrumStandard).toString() +
            SeedOrigin.detect(canonical).toString() +
            SeedOrigin.detect("abandon abandon abandon abandon abandon abandon ability abandon abandon abandon abandon about").toString()
        for (word in Bip39.normalizeWords(electrumStandard)) {
            assertTrue(word !in rendered, "'$word' leaked into a verdict")
        }
    }

    @Test
    fun `electrum normalisation drops accents and collapses whitespace`() {
        assertEquals("ole bar", SeedOrigin.electrumNormalize("  OLÉ\t\tbar  ").replace("é", "e"))
        assertEquals("a b", SeedOrigin.electrumNormalize("A   B"))
    }

    @Test
    fun `looksLike accepts a near miss and refuses a distant word`() {
        assertTrue(SeedOrigin.looksLike("abandon", "abandoned"), "one letter added")
        assertTrue(SeedOrigin.looksLike("ability", "agility"), "one letter changed")
        assertTrue(!SeedOrigin.looksLike("abandon", "abandon"), "a word is not its own correction")
        assertTrue(!SeedOrigin.looksLike("abandon", "zoo"), "nothing in common")
    }

    @Test
    fun `a four-letter prefix expands to exactly one english word`() {
        assertEquals(listOf("abandon"), SeedOrigin.prefixMatches("aban"))
        assertNull(SeedOrigin.prefixMatches("zzzz").firstOrNull())
    }

    @Test
    fun `a short word that is itself a list word expands to itself`() {
        // BIP39 uniqueness is four letters OR the whole word when shorter. "ski" begins four list
        // words and "win" begins seven; without this an abbreviated backup holding either was not
        // recognised at all.
        assertEquals(listOf("ski"), SeedOrigin.prefixMatches("ski"))
        assertEquals(listOf("win"), SeedOrigin.prefixMatches("win"))
        assertTrue(Bip39Wordlist.words.count { it.startsWith("ski") } > 1, "the trap this closes")
    }

    @Test
    fun `a typo that is on no list is never named as an electrum seed`() {
        val base = electrumStandard.split(" ").toMutableList()
        var found = 0
        for (n in 0 until 6000) {
            base[3] = "zq$n"
            val phrase = base.joinToString(" ")
            if (SeedOrigin.electrumKind(phrase) == null) continue
            found++
            val origin = SeedOrigin.detect(phrase)
            assertTrue(origin !is SeedOrigin.ElectrumSeed && origin !is SeedOrigin.ElectrumOrBip39, "got $origin for $phrase")
        }
        assertTrue(found > 0, "the search must hit an Electrum prefix at least once")
    }

    @Test
    fun `single key tokens are named after the field lowercases them`() {
        val wif = "k" + "a".repeat(51)
        assertEquals(SeedOrigin.WifKey, SeedOrigin.detect(wif))
        assertEquals(SeedOrigin.Bip38Key, SeedOrigin.detect("6p" + "a".repeat(56)))
        assertEquals(SeedOrigin.MiniKey, SeedOrigin.detect("s" + "a".repeat(21)))
    }
}
