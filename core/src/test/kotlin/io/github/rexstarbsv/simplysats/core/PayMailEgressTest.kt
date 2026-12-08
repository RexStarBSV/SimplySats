// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.electrum.NetRecorder
import io.github.rexstarbsv.simplysats.core.electrum.PoolSocks
import io.github.rexstarbsv.simplysats.core.electrum.TorElectrumTransport
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import io.github.rexstarbsv.simplysats.core.paymail.HOST
import io.github.rexstarbsv.simplysats.core.paymail.HostResp
import io.github.rexstarbsv.simplysats.core.paymail.PayMailClient
import io.github.rexstarbsv.simplysats.core.paymail.PayMailProblem
import io.github.rexstarbsv.simplysats.core.paymail.PayMailRig
import io.github.rexstarbsv.simplysats.core.paymail.destinationBody
import io.github.rexstarbsv.simplysats.core.paymail.usualHost
import io.github.rexstarbsv.simplysats.core.send.AccountOpener
import io.github.rexstarbsv.simplysats.core.send.SelectionSecrets
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.net.Socket
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A whole PayMail payment over the real [Transport] and [TorElectrumTransport] against one recording proxy: a lookup pass, the
 * host's discovery and destination, the second operator's check, the hand-over to the host and the wallet's own broadcast. The
 * PayMail credential is shared with nothing else, the only connection is to the proxy, and the BEEF the host got folds to the
 * headers the wallet holds.
 */
class PayMailEgressTest {
    private val hosts = (0 until 3).map { Endpoint.onionFor(ByteArray(32) { i -> (i * 7 + it + 3).toByte() }) }
    private val seals = InkanSealProvider()
    private val payee = Address.scriptForP2pkhAddress(
        Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey, Address.P2PKH_TESTNET), Address.P2PKH_TESTNET)!!

    private fun relay(a: Socket, port: Int) {
        Socket("127.0.0.1", port).use { b ->
            val up = Thread { try { a.getInputStream().copyTo(b.getOutputStream()) } catch (e: Exception) { } finally { try { b.shutdownOutput() } catch (e: Exception) { } } }
            up.isDaemon = true
            up.start()
            try { b.getInputStream().copyTo(a.getOutputStream()) } catch (e: Exception) { }
            up.join(2_000)
        }
    }

    private fun setup(handler: (io.github.rexstarbsv.simplysats.core.paymail.HostReq) -> HostResp, block: (LedgerRig, PoolSocks, PayMailRig) -> Unit) {
        val chain = TestChain(Chain.REGTEST.startStore())
        LedgerRig(chain = chain, rig = ChainRig(chain, 3, hosts = hosts)).use { r ->
            r.pay(0, 0, 400_000, true); r.pay(0, 1, 300_000, true)
            PayMailRig(handler = handler).use { host ->
                PoolSocks(serve = { name, _, s -> if (name == HOST) relay(s, host.host.port) else r.rig.serveSocket(name, s) }).use { tor ->
                    block(r, tor, host)
                }
            }
        }
    }

    private fun spender(r: LedgerRig, electrum: TorElectrumTransport, transport: Transport, ledger: WalletLedger): WalletSpender {
        val info = WalletInfo("w1", "W", ColdLevel.ONE, seals.wallet(r.account.pubKey), false, true, 24, false)
        val accounts = object : AccountOpener {
            override fun <T> open(walletId: String, secret: String, passphrase: String, block: (Bip32) -> T) = VaultOutcome.Done(block(r.account))
        }
        val broadcaster = Broadcaster(electrum, r.rig.operators, Random(2))
        return WalletSpender({ info }, { ledger }, { r.xpub }, accounts, { tx, coins -> broadcaster.send(tx, coins) }, TestnetSeals,
            Address.P2PKH_TESTNET, SelectionSecrets(), payMail = PayMailClient(transport, Random(4)))
    }

    private val usual = usualHost { sats -> destinationBody(Hex.encode(payee) to sats) }

    @Test
    fun `the PayMail circuit shares a credential with no lookup, no check and no broadcast, and the BEEF folds to the held headers`() = setup(usual) { r, tor, host ->
        NetRecorder.during { rec ->
            val electrum = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
            val transport = Transport(tor = { tor.proxy }, trustManagers = LoopbackServer.trustingTestCert(), deadlineMs = 10_000, gate = NetworkGate.OPEN)
            val ledger = r.ledger("w1", { secret, version -> r.rig.engineOver(electrum, secret, version) })
            assertEquals(Notice.NONE, ledger.refresh().notice)
            val lookups = tor.credentials.size
            val s = spender(r, electrum, transport, ledger)

            val quote = assertIs<Prepared.Ready>(s.preparePayMail("w1", "alice@$HOST", 100_000, false)).quote
            val afterPrepare = tor.credentials.size
            assertEquals("alice@$HOST", quote.payMail)
            assertIs<SendResult.Sent>(s.send("w1", quote, "x", ""))

            val all = tor.credentials.map { it.second }
            val lookup = all.take(lookups)
            val payMail = all.filter { it.startsWith("paymail:") }
            val broadcast = all.filter { it.startsWith("broadcast:") }
            val others = all.filter { !it.startsWith("paymail:") }
            // discovery, destination and the hand-over: three requests on one circuit of the PayMail kind
            assertEquals(3, payMail.size, all.toString())
            assertEquals(1, payMail.toSet().size)
            assertTrue(payMail.first().matches(Regex("paymail:[0-9a-f]{16}")), payMail.first())
            assertTrue(afterPrepare > lookups, "the PayMail host and the second operator were asked")
            // two broadcast credentials, each its own, and every other credential is a lookup's (the pre-spend check included)
            assertEquals(2, broadcast.size)
            assertEquals(2, broadcast.toSet().size)
            assertTrue(others.all { it.startsWith("lookup:") || it.startsWith("broadcast:") }, others.toString())
            // nothing shares a credential with the PayMail circuit, and no broadcast shares one with a lookup
            assertTrue((payMail.toSet() intersect others.toSet()).isEmpty())
            assertTrue((broadcast.toSet() intersect lookup.toSet()).isEmpty())
            // the PayMail requests went to the PayMail host by name, and the last two connections, the broadcast, to two operators
            assertEquals(3, tor.targets.count { it.second == HOST })
            assertTrue(tor.targets.filter { it.second == HOST }.all { it.first == 3 && it.third == 443 })
            val lastTwo = tor.targets.takeLast(2).map { it.second }
            assertTrue(lastTwo.toSet().size == 2 && lastTwo.all { it in hosts }, lastTwo.toString())
            // the host was handed a BEEF that folds to our headers, then the wallet broadcast
            val post = host.seen.last { it.path.startsWith("/api/beef/") }
            val beef = Hex.decode(post.json["beef"] as String)
            val env = Beef.parse(beef)
            val subject = env.txs.last()
            assertEquals(null, subject.bumpIndex)
            assertEquals(2, r.rig.count(ChainRig.BROADCAST))
            assertTrue(env.txs.dropLast(1).isNotEmpty())
            for (p in env.txs.dropLast(1)) {
                val header = assertNotNull(r.chain.store.header(r.chain.placed.getValue(p.txid).height))
                assertTrue(Beef.verifyTxInclusion(env, p.txid, header))
            }
            assertContentEquals(Hex.decode(subject.txid), Hex.decode(txFromHex(Hex.encode(subject.rawTx)).txidHex()))
            assertEquals(emptyMap<String, Any?>(), post.json["metadata"])
            // the only connection from this side is to the proxy (the test's relay to the fake host is the other)
            assertEquals(setOf("127.0.0.1:${tor.server.port}"), rec.connects.toSet() - "127.0.0.1:${host.host.port}")
            assertTrue(rec.lookups.isEmpty(), "names looked up here: ${rec.lookups}")
        }
    }

    @Test
    fun `with Tor down nothing leaves the phone for a PayMail host, and the same wallet's lookups are blocked too`() = setup(usual) { r, tor, host ->
        val electrum = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
        val ledger = r.ledger("w1", { secret, version -> r.rig.engineOver(electrum, secret, version) })
        ledger.refresh()
        NetRecorder.during { rec ->
            val down = Transport(tor = { null }, trustManagers = LoopbackServer.trustingTestCert(), gate = NetworkGate.OPEN)
            val before = tor.credentials.size
            val s = spender(r, electrum, down, ledger)
            assertEquals(Prepared.PayMailRefused(PayMailProblem.NO_ROUTE), s.preparePayMail("w1", "alice@$HOST", 100_000, false))
            assertEquals(before, tor.credentials.size)
            assertTrue(host.seen.isEmpty())
            assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty(), "connects ${rec.connects} lookups ${rec.lookups}")
        }
    }
}
