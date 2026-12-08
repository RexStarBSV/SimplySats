// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.Bip39
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A wallet restored from 15, 18 or 21 words can be printed too. */
class PrintOddWordCountsTest {
    @Test
    fun `every BIP 39 length makes a sheet and its words page`() {
        val base = PrintFixtures.wallets().first()
        for (n in listOf(12, 15, 18, 21, 24)) {
            val words = Bip39.entropyToMnemonic(ByteArray(n * 11 * 32 / 33 / 8) { (it + n).toByte() }).split(' ')
            assertEquals(n, words.size)
            val w = SampleWallet("w$n", words, "")
            val doc = PrintSheets.standard(w.input(), Paper.A4)
            assertTrue(doc.pages.isNotEmpty(), "$n words")
            val printed = PrintSheets.printed(w.input(), w.secret(), Paper.A4)
            assertTrue(printed.items.isNotEmpty())
        }
        assertEquals(base.words.size, base.input().wordCount)
    }

    @Test
    fun `other counts are still refused`() {
        val w = PrintFixtures.wallets().first()
        assertFailsWith<IllegalArgumentException> {
            SheetInput("x", 13, false, null, w.xpub, w.address, w.walletSeal, w.addressSeal)
        }
    }
}
