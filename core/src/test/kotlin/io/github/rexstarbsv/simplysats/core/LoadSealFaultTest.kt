// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.ledger.LedgerNetwork
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.StateUnavailable
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.VaultKeys
import javax.crypto.SecretKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A Keystore that opens a saved state but fails to seal the one that replaces it. */
class LoadSealFaultTest {
    /** The inner keys, with every HMAC after the first [macsLeft] failing. */
    private class FlakyKeys(private val inner: VaultKeys, var macsLeft: Int = Int.MAX_VALUE) : VaultKeys {
        override fun get(alias: String): SecretKey? = inner.get(alias)
        override fun create(alias: String): SecretKey = inner.create(alias)
        override fun delete(alias: String) = inner.delete(alias)
        override fun has(alias: String) = inner.has(alias)
        override fun createMac(alias: String) = inner.createMac(alias)
        override fun mac(alias: String, data: ByteArray): ByteArray {
            if (macsLeft-- <= 0) throw IllegalStateException("busy")
            return inner.mac(alias, data)
        }
    }

    private fun heldNeverSent(r: LedgerRig) {
        r.pay(0, 0, 25_000, mine = true)
        val l = r.ledger()
        l.refresh()
        val coin = l.snapshot().state.coins.single()
        l.reserve(listOf(coin.txid to coin.vout), null, 0, -1, 1)!!
        l.attach(l.pending().single().id, "ab".repeat(32))
    }

    private fun ledgerOver(r: LedgerRig, keys: VaultKeys) =
        WalletLedger("w1", r.xpub, Chain.REGTEST, LedgerStore(r.files, DeviceSeal(keys)), r.service, r.engine(), { r.now })

    @Test
    fun `a seal failure while releasing on load is the state being unavailable, not a crash`() {
        LedgerRig().use { r ->
            heldNeverSent(r)
            val before = r.files.read("scan/w1/state")!!
            assertFailsWith<StateUnavailable> { ledgerOver(r, FlakyKeys(r.keys, macsLeft = 1)) }
            assertTrue(before.contentEquals(r.files.read("scan/w1/state")!!), "the file was replaced")
        }
    }

    @Test
    fun `the hub shows no balance and no crash while the Keystore cannot seal, and recovers after`() {
        LedgerRig().use { r ->
            heldNeverSent(r)
            var now = 0L
            val flaky = FlakyKeys(r.keys, macsLeft = 1)
            val seals = InkanSealProvider()
            val info = io.github.rexstarbsv.simplysats.core.model.WalletInfo("w1", "W", io.github.rexstarbsv.simplysats.core.model.ColdLevel.THREE, seals.wallet(r.account.pubKey), true, true, 0, false)
            val hub = LedgerHub({ listOf(info) }, { r.xpub }, seals, r.store, { now }) { _, _ -> ledgerOver(r, flaky) }
            val inner = object : io.github.rexstarbsv.simplysats.core.data.WalletNetwork {
                override fun balance(id: String) = Balance(13_581_678, 180_000)
                override fun route() = RouteState.TOR
                override fun retryRoute() {}
            }
            assertNull(LedgerNetwork(inner, hub).balance("w1"))
            assertNull(hub.ledger("w1"))
            flaky.macsLeft = Int.MAX_VALUE
            now += 10_000
            val l = hub.ledger("w1")!!
            assertTrue(l.pending().isEmpty(), "the unsent reservation was not released once the Keystore answered")
            assertEquals(25_000L, hub.balance("w1")!!.proven)
        }
    }

    @Test
    fun `a seal fault raised by a ledger being made is treated like an unavailable state`() {
        LedgerRig().use { r ->
            val seals = InkanSealProvider()
            val info = io.github.rexstarbsv.simplysats.core.model.WalletInfo("w1", "W", io.github.rexstarbsv.simplysats.core.model.ColdLevel.THREE, seals.wallet(r.account.pubKey), true, true, 0, false)
            var fault = true
            val hub = LedgerHub({ listOf(info) }, { r.xpub }, seals, r.store) { _, _ ->
                if (fault) throw DeviceSeal.SealFault(IllegalStateException("busy")) else r.ledger()
            }
            assertNull(hub.ledger("w1"))
            assertNull(hub.balance("w1"))
            assertNull(LedgerNetwork(object : io.github.rexstarbsv.simplysats.core.data.WalletNetwork {
                override fun balance(id: String) = Balance(1, 1)
                override fun route() = RouteState.TOR
                override fun retryRoute() {}
            }, hub).balance("w1"))
            fault = false
        }
    }
}
