// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import kotlin.test.Test
import kotlin.test.assertEquals

/** Closing the app cancels a pass under way: it ends incomplete and asks for no transaction or proof after it. */
class ClosingTest {

    @Test
    fun `a pass cancelled through the hub ends incomplete and asks nothing more`() = LedgerRig().use { r ->
        for (i in 0L until 12) r.pay(0, i, 10_000, true)
        val seals = InkanSealProvider()
        val info = WalletInfo("w1", "Test", ColdLevel.THREE, seals.wallet(r.account.pubKey), true, true, 0, false)
        val ledger = r.ledger()
        val hub = LedgerHub({ listOf(info) }, { r.xpub }, seals, r.store) { _, _ -> ledger }
        hub.ledger("w1")
        var cancelledAt = -1
        r.rig.lie = { m, _, _ ->
            if (m == ChainRig.HISTORY && cancelledAt < 0) { cancelledAt = r.rig.requests.size; hub.cancelAll() }
            null as Reply?
        }
        val snap = ledger.refresh()
        assertEquals(Notice.INCOMPLETE, snap.notice)
        assertEquals(0, r.rig.requests.drop(cancelledAt).count { it.method == ChainRig.TX || it.method == ChainRig.MERKLE }, "asked after closing")
    }
}
