// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.electrum.NetRecorder
import io.github.rexstarbsv.simplysats.core.electrum.PoolSocks
import io.github.rexstarbsv.simplysats.core.electrum.TorElectrumTransport
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import io.github.rexstarbsv.simplysats.core.send.AccountOpener
import io.github.rexstarbsv.simplysats.core.send.SelectionSecrets
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A whole spend (the second-operator check and the broadcast) over the real [TorElectrumTransport] against a recording
 * proxy, after a whole lookup pass: the broadcast rides credentials of its own, two operators on two circuits, never a
 * credential a lookup or a pre-spend check used; the only connection is to the proxy; and with Tor down nothing connects.
 */
class SendEgressTest {

    private val hosts = (0 until 3).map { Endpoint.onionFor(ByteArray(32) { i -> (i * 7 + it + 3).toByte() }) }
    private val outside = Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey, Address.P2PKH_TESTNET)
    private val seals = InkanSealProvider()

    private fun setup(block: (LedgerRig, PoolSocks) -> Unit) {
        val chain = TestChain(Chain.REGTEST.startStore())
        LedgerRig(chain = chain, rig = ChainRig(chain, 3, hosts = hosts)).use { r ->
            r.pay(0, 0, 400_000, true); r.pay(0, 1, 300_000, true)
            PoolSocks(serve = { host, _, s -> r.rig.serveSocket(host, s) }).use { tor -> block(r, tor) }
        }
    }

    private fun spender(r: LedgerRig, transport: TorElectrumTransport, ledger: io.github.rexstarbsv.simplysats.core.ledger.WalletLedger): WalletSpender {
        val info = WalletInfo("w1", "W", ColdLevel.ONE, seals.wallet(r.account.pubKey), false, true, 24, false)
        val accounts = object : AccountOpener {
            override fun <T> open(walletId: String, secret: String, passphrase: String, block: (Bip32) -> T) = VaultOutcome.Done(block(r.account))
        }
        val broadcaster = Broadcaster(transport, r.rig.operators, Random(2))
        return WalletSpender({ info }, { ledger }, { r.xpub }, accounts, { tx, coins -> broadcaster.send(tx, coins) }, TestnetSeals, Address.P2PKH_TESTNET, SelectionSecrets())
    }

    @Test
    fun `the broadcast rides credentials of its own, two operators, and only the proxy is connected to`() = setup { r, tor ->
        NetRecorder.during { rec ->
            val electrum = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
            val ledger = r.ledger("w1", { secret, version -> r.rig.engineOver(electrum, secret, version) })
            assertEquals(Notice.NONE, ledger.refresh().notice)
            val lookups = tor.credentials.size
            val s = spender(r, electrum, ledger)
            val quote = assertIs<Prepared.Ready>(s.prepare("w1", outside, 100_000)).quote
            val preSpend = tor.credentials.size
            assertTrue(preSpend > lookups, "the second operator was asked")
            assertIs<SendResult.Sent>(s.send("w1", quote, "x", ""))

            val all = tor.credentials.map { it.second }
            val lookup = all.take(lookups).toSet()
            val check = all.subList(lookups, preSpend).toSet()
            val broadcast = all.drop(preSpend)
            assertEquals(2, broadcast.size, "one connection to each of two operators")
            assertEquals(2, broadcast.toSet().size, "each on a credential of its own")
            assertTrue(broadcast.all { it.matches(Regex("broadcast:[0-9a-f]{16}")) }, "$broadcast")
            assertTrue(lookup.all { it.startsWith("lookup:") } && check.all { it.startsWith("lookup:") })
            assertTrue(broadcast.none { it in lookup || it in check }, "a broadcast credential was used by a lookup")
            assertTrue((lookup intersect check).isEmpty(), "the pre-spend check shared a credential with a lookup")
            val targets = tor.targets.drop(preSpend).map { it.second }
            assertEquals(2, targets.toSet().size, "two different operators")
            assertTrue(targets.all { it in hosts })
            assertEquals(setOf("127.0.0.1:${tor.server.port}"), rec.connects.toSet())
            assertTrue(rec.lookups.isEmpty(), "names looked up here: ${rec.lookups}")
        }
    }

    @Test
    fun `with Tor down nothing is sent, nothing connects, and nothing may be out`() = setup { r, tor ->
        val electrum = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
        val ledger = r.ledger("w1", { secret, version -> r.rig.engineOver(electrum, secret, version) })
        ledger.refresh()
        val s = spender(r, electrum, ledger)
        val quote = assertIs<Prepared.Ready>(s.prepare("w1", outside, 100_000)).quote
        NetRecorder.during { rec ->
            val down = TorElectrumTransport({ null }, gate = NetworkGate.OPEN)
            // the same wallet's saved state, read by a ledger whose engine has no route
            val downLedger = r.ledger("w1", { secret, version -> r.rig.engineOver(down, secret, version) })
            val blocked = spender(r, down, downLedger)
            assertEquals(Prepared.CannotCheck, blocked.prepare("w1", outside, 100_000))
            val b = Broadcaster(down, r.rig.operators, Random(2))
            val signed = SpendBuilder.buildSignedFromPayments(r.account,
                SpendSource.spendableCoins(ledger.snapshot().state.coins, r.xpub).take(1),
                listOf(TxBuilder.Output(Address.scriptForP2pkhAddress(outside, Address.P2PKH_TESTNET)!!, 100_000)), 0)
            val e = org.junit.Assert.assertThrows(Broadcaster.NotSent::class.java) { b.send(signed.signedTx, signed.coins) }
            assertTrue(!e.mayHaveGoneOut)
            assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty(), "connects ${rec.connects} lookups ${rec.lookups}")
        }
        assertEquals(1, quote.outputs.size)
    }
}
