// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.HonestLine
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import kotlin.test.Test
import kotlin.test.assertEquals

class HonestLineTest {
    private val seal = Seal("wallet", "00".repeat(32))

    private fun wallet(level: ColdLevel, watchOnly: Boolean = false, signer: Boolean = false) =
        WalletInfo("w", "w", level, seal, watchOnly, true, 24, false, signer = signer)

    @Test
    fun everyLevelHasItsLine() {
        assertEquals(HonestLine.NOT_COLD, wallet(ColdLevel.ONE).honestLine)
        assertEquals(HonestLine.TYPE_WORDS, wallet(ColdLevel.TWO).honestLine)
        assertEquals(HonestLine.SIGNER, wallet(ColdLevel.THREE, watchOnly = true, signer = true).honestLine)
    }

    @Test
    fun aWalletAddedByXpubOnlyWatches() {
        assertEquals(HonestLine.WATCH_ONLY, wallet(ColdLevel.THREE, watchOnly = true).honestLine)
        assertEquals(HonestLine.WATCH_ONLY, wallet(ColdLevel.THREE).honestLine)
        assertEquals(HonestLine.WATCH_ONLY, wallet(ColdLevel.ONE, watchOnly = true).honestLine)
    }
}
