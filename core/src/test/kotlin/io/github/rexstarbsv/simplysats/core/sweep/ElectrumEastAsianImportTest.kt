// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.Bip39List
import io.github.rexstarbsv.simplysats.core.ElectrumWords
import io.github.rexstarbsv.simplysats.core.ImportKeys
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** Electrum joins East Asian words before hashing; the import must still see the separate words. */
class ElectrumEastAsianImportTest {
    private val lists = listOf(Bip39List.JAPANESE, Bip39List.CHINESE_SIMPLIFIED, Bip39List.CHINESE_TRADITIONAL, Bip39List.KOREAN)

    /** A phrase of 12 words of [list] that Electrum would call [kind]. */
    private fun phrase(list: Bip39List, kind: ElectrumWords.Kind): String {
        val r = Random(7)
        repeat(200_000) {
            val p = List(12) { list.words[r.nextInt(list.words.size)] }.joinToString(" ")
            // one phrase in sixteen also passes the BIP 39 check digit and is then read as that
            if (ElectrumWords.kindOf(p) == kind && (kind == ElectrumWords.Kind.STANDARD || runCatching { ImportKeys.parse(p) }.isFailure)) return p
        }
        error("none found for $list $kind")
    }

    @Test
    fun aStandardPhraseIsReadAsElectrum() {
        for (l in lists) {
            val p = phrase(l, ElectrumWords.Kind.STANDARD)
            assertNotNull("$l", ImportKeys.electrumRead(p)?.standard)
            val got = ImportKeys.parse(p)
            val read = (got as? ImportKeys.Recovery.Electrum)?.read ?: (got as? ImportKeys.Recovery.Words)?.electrum
            assertNotNull("$l parse", read?.standard)
            assertNotNull("$l wide spaces", ImportKeys.electrumRead(p.replace(' ', '\u3000'))?.standard)
        }
    }

    @Test
    fun segwitAndTwoFactorPhrasesAreRefusedByName() {
        val want = mapOf(ElectrumWords.Kind.SEGWIT to ImportKeys.Why.ELECTRUM_SEGWIT, ElectrumWords.Kind.TWO_FACTOR to ImportKeys.Why.ELECTRUM_TWO_FACTOR)
        for (l in lists) for ((kind, why) in want) {
            val got = try { ImportKeys.parse(phrase(l, kind)); null } catch (e: ImportKeys.Refused) { e.why }
            assertEquals("$l $kind", why, got)
        }
    }
}
