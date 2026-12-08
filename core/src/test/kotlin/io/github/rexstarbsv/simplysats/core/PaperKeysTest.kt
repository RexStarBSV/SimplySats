// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.send.PaperKeys
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The array-only derivation gives exactly the wallet that [Keygen.account] gives, for every phrase and 25th word. */
class PaperKeysTest {
    private fun same(phrase: String, pass: String) {
        val a = PaperKeys.account(phrase.toCharArray(), pass.toCharArray())
        assertNotNull(a, phrase)
        val b = Keygen.account(phrase, pass)
        assertEquals(b.xpub(), a.xpub())
        assertEquals(b.xprv(), a.xprv())
    }

    @Test
    fun `the known phrases give the same account with and without a 25th word`() {
        for (p in listOf(PHRASE_12, PHRASE_24, PHRASE_12_B)) {
            same(p, "")
            same(p, "correct horse")
            same(p, " spaces inside and at the ends ")
        }
    }

    @Test
    fun `a 25th word that is not plain ASCII is normalised as BIP 39 says`() {
        same(PHRASE_12, "café über")
        same(PHRASE_12, "Ångström")
        same(PHRASE_12, "ＡＢＣ")
    }

    @Test
    fun `random phrases of every length`() {
        val rnd = SecureRandom()
        for (n in listOf(16, 20, 24, 28, 32)) repeat(5) {
            val phrase = Bip39.entropyToMnemonic(ByteArray(n).also { rnd.nextBytes(it) })
            same(phrase, if (it % 2 == 0) "" else "pw$it")
        }
    }

    @Test
    fun `invalid phrases give nothing`() {
        for (p in listOf("", "abandon", PHRASE_12.replace("about", "abandon"), "abandon ".repeat(12), PHRASE_12 + " abandon",
            PHRASE_12.replaceFirst("about", "åbout"), "abandon ".repeat(25).trim())) {
            assertNull(PaperKeys.account(p.toCharArray(), CharArray(0)), p)
        }
    }

    @Test
    fun `case and spacing are forgiven`() {
        val a = PaperKeys.account(("  " + PHRASE_12.uppercase().replace(" ", " \t ") + "\n").toCharArray(), CharArray(0))
        assertEquals(Keygen.account(PHRASE_12).xpub(), a!!.xpub())
    }
}
