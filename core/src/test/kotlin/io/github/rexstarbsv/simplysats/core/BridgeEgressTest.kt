// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast
import io.github.rexstarbsv.simplysats.core.bridge.FakeBridge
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
import io.github.rexstarbsv.simplysats.core.net.NetworkSettings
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
 * A whole spend with a relay bridge set, over the real transports against a recording proxy: the bridge's requests
 * ride a credential of their own (`bridge`), which no lookup, pre-spend check or operator broadcast ever used, the two
 * operators are still sent the transaction, and the only connection is to the proxy.
 */
class BridgeEgressTest {

    private val hosts = (0 until 3).map { Endpoint.onionFor(ByteArray(32) { i -> (i * 7 + it + 3).toByte() }) }
    private val bridgeHost = Endpoint.onionFor(ByteArray(32) { (200 - it).toByte() })
    private val outside = Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey, Address.P2PKH_TESTNET)
    private val seals = InkanSealProvider()

    @Test
    fun `a bridge never shares a circuit with a lookup, a check or an operator broadcast`() {
        val chain = TestChain(Chain.REGTEST.startStore())
        LedgerRig(chain = chain, rig = ChainRig(chain, 3, hosts = hosts)).use { r ->
            r.pay(0, 0, 400_000, true); r.pay(0, 1, 300_000, true)
            val bridge = FakeBridge()
            PoolSocks(serve = { host, _, s -> if (host == bridgeHost) bridge.serve(s) else r.rig.serveSocket(host, s) }).use { tor ->
                NetRecorder.during { rec ->
                    val electrum = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
                    val transport = Transport(tor = { tor.proxy }, gate = NetworkGate.OPEN)
                    val settings = NetworkSettings()
                    settings.setBridge("http://$bridgeHost")
                    val ledger = r.ledger("w1", { secret, version -> r.rig.engineOver(electrum, secret, version) })
                    assertEquals(Notice.NONE, ledger.refresh().notice)
                    val lookups = tor.credentials.size

                    val info = WalletInfo("w1", "W", ColdLevel.ONE, seals.wallet(r.account.pubKey), false, true, 24, false)
                    val accounts = object : AccountOpener {
                        override fun <T> open(walletId: String, secret: String, passphrase: String, block: (Bip32) -> T) = VaultOutcome.Done(block(r.account))
                    }
                    val broadcaster = Broadcaster(electrum, r.rig.operators, Random(2)).also { it.extra = settings.broadcastExtra(transport) }
                    var signed: Tx? = null
                    val s = WalletSpender({ info }, { ledger }, { r.xpub }, accounts, { tx, coins -> signed = tx; broadcaster.send(tx, coins) },
                        TestnetSeals, Address.P2PKH_TESTNET, SelectionSecrets())
                    val quote = assertIs<Prepared.Ready>(s.prepare("w1", outside, 100_000)).quote
                    val preSpend = tor.credentials.size
                    // The bridge got its txid from the signed transaction only after signing, so it names it then.
                    bridge.broadcast = { body ->
                        val id = signed!!.txidHex()
                        FakeBridge.Answer.Reply(200, "{\"txid\":\"$id\",\"peers\":5}")
                    }
                    val sent = assertIs<SendResult.Sent>(s.send("w1", quote, "x", ""))
                    assertEquals(BridgeBroadcast.Accepted(5), sent.bridge)

                    val all = tor.credentials.map { it.second }
                    val operatorCreds = all.drop(preSpend).filter { it != "bridge" }
                    val bridgeCreds = all.filter { it == "bridge" }
                    assertEquals(bridge.seen.size, bridgeCreds.size, "one connection to the bridge for each request it saw")
                    assertEquals(1, bridge.posts().size)
                    assertEquals(signed!!.toHex(), Json.parse(bridge.posts().single().body).let { (it as Map<*, *>)["rawTx"] })
                    assertEquals(2, operatorCreds.size, "the two operators were still sent it")
                    assertTrue(operatorCreds.all { it.startsWith("broadcast:") })
                    val others = all.filter { it != "bridge" }
                    assertTrue(others.none { it.startsWith("bridge") }, "an operator or lookup connection used the bridge credential")
                    assertTrue(all.take(preSpend).none { it == "bridge" }, "a lookup or a check used the bridge credential")
                    assertEquals(setOf("127.0.0.1:${tor.server.port}"), rec.connects.toSet())
                    assertTrue(rec.lookups.isEmpty(), "names looked up here: ${rec.lookups}")
                    assertTrue(tor.targets.any { it.second == bridgeHost && it.first == 3 }, "the bridge was named to the proxy")
                }
            }
        }
    }

    @Test
    fun `no credential of any other kind can be the bridge's, and the bridge has its own purpose`() {
        for (k in EgressPolicy.TrafficKind.values()) {
            val key = TorGroups.forKind(k, "0123456789abcdef")
            assertEquals(k == EgressPolicy.TrafficKind.BRIDGE, key.substringBefore(':') == "bridge", "$k -> $key")
        }
        assertEquals("bridge", TorGroups.forKind(EgressPolicy.TrafficKind.BRIDGE))
        assertEquals("bridge:0123456789abcdef", TorGroups.forKind(EgressPolicy.TrafficKind.BRIDGE, "0123456789abcdef"))
        assertTrue("bridge" in TorGroups.PURPOSES)
        val lookupKey = TorGroups.circuitKey("LOOKUP", "a".repeat(32))
        assertTrue(lookupKey != "bridge" && !lookupKey.startsWith("bridge"))
    }
}
