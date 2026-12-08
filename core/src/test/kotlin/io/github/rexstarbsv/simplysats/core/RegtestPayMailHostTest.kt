// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.electrum.Endpoint
import io.github.rexstarbsv.simplysats.core.electrum.EngineConfig
import io.github.rexstarbsv.simplysats.core.electrum.LookupEngine
import io.github.rexstarbsv.simplysats.core.electrum.Operator
import io.github.rexstarbsv.simplysats.core.electrum.Spreader
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.ledger.SyncOutcome
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import io.github.rexstarbsv.simplysats.core.paymail.PayMailClient
import io.github.rexstarbsv.simplysats.core.paymail.PayMailName
import io.github.rexstarbsv.simplysats.core.paymail.PayMailProblem
import io.github.rexstarbsv.simplysats.core.paymail.PayMailTemplate
import io.github.rexstarbsv.simplysats.core.send.AccountOpener
import io.github.rexstarbsv.simplysats.core.send.SelectionSecrets
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import java.io.File
import java.math.BigDecimal
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * SimplySats's real PayMail path paying a PayMail handle on a second PayMail host on regtest, against a real regtest node, ElectrumX, and a
 * server (a small driver around the server's offering, receiver and HTTP classes, kept outside this repository) wired to the same node.
 * Opt-in: skipped unless `SIMPLYSATS_PAYMAIL_HOST=1`, and the regtest node as in [RegtestRig]. Environment:
 *  - `PAYMAIL_HOST_HANDLE`   the handle to pay, `PAYMAIL_HOST_LOG` the driver's request log (JSON lines), `PAYMAIL_HOST_EVIDENCE` a file this test appends to;
 *  - `PAYMAIL_HOST_HTTP_PORT` (https-* scenarios) the loopback port of the server's plain http: a TLS terminator with the test
 *    certificate (as a reverse proxy would be) and a fake SOCKS relay map the domain `tls.test.invalid` to it;
 *  - `PAYMAIL_HOST_TOR_SOCKS` (onion-* scenarios) a real Tor client's SOCKS port, `PAYMAIL_HOST_TRUST_PEM` (onion-tls) the certificate the
 *    onion's TLS terminator presents, `PAYMAIL_HOST_SATS` the amount (default 25000).
 * Scenario by test method: https-p2p, https-basic, onion-plain (plain http behind the hidden service, paid in full), onion-tls. Each method is skipped unless `PAYMAIL_HOST_SCENARIO` names it.
 */
@Category(RegtestNode::class)
class RegtestPayMailHostTest {
    private val node = RegtestRig()
    private fun env(key: String): String? = System.getenv(key)
    private val sats = (env("PAYMAIL_HOST_SATS") ?: "25000").toLong()
    private val evidence get() = File(env("PAYMAIL_HOST_EVIDENCE") ?: "/dev/null")

    private fun say(s: String) { println("EVIDENCE $s"); evidence.appendText(s + "\n") }

    private fun gate(scenario: String) {
        assumeTrue("set SIMPLYSATS_PAYMAIL_HOST=1 to run this", env("SIMPLYSATS_PAYMAIL_HOST") == "1")
        assumeTrue("set SIMPLYSATS_REGTEST and SIMPLYSATS_REGTEST_RPC", node.configured)
        assumeTrue("PAYMAIL_HOST_SCENARIO is not $scenario", env("PAYMAIL_HOST_SCENARIO") == scenario)
    }

    private val operators get() = listOf("a", "b").map { Operator("regtest-$it", listOf(Endpoint(node.host, node.port, false))) }

    private fun logLines(): List<Map<String, Any?>> = File(env("PAYMAIL_HOST_LOG")!!).readLines().filter { it.isNotBlank() }.map { JsonReader.parseObject(it) }
    private fun requests() = logLines().filter { it["ev"] == "request" }

    private class Wallet(val spender: WalletSpender, val ledger: WalletLedger, val sentTx: ArrayList<Tx>)

    /** A fresh regtest wallet funded with three coins, proven by the app's own headers, and a spender whose PayMail host is [host]. */
    private fun fundedWallet(host: PayMailClient): Wallet {
        val words = Keygen.newMnemonic(12)
        val account = Keygen.account(words)
        val files = MemoryFiles()
        val service = HeaderService(Chain.REGTEST, files, { listOf(node.headers) }, { Chain.REGTEST.startStore() }, { null })
        val engine: (ByteArray, Int) -> LookupEngine = { secret, version ->
            LookupEngine(node.direct, Spreader(operators, secret), EngineConfig(jitterMinMs = 0, jitterMaxMs = 0, withUnspent = false),
                System::currentTimeMillis, { Thread.sleep(it) }, java.security.SecureRandom(), null, version)
        }
        val ledger = WalletLedger("regtest", account.xpub(), Chain.REGTEST, LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), service, engine)
        if ((node.rpc("getbalance") as Number).toDouble() < 2.0) node.mine(101)
        node.waitFor("the server to catch up with the node") { service.sync(System.currentTimeMillis() / 1000) is SyncOutcome.Synced }
        for (i in 0..2) node.rpc("sendtoaddress", Address.p2pkh(account.child(0).child(i.toLong()).pubKey, Address.P2PKH_TESTNET), 0.3)
        node.mine(1)
        node.waitFor("the deposits to be proven") { ledger.refresh().also { assertEquals(Notice.NONE, it.notice) }.proven == 90_000_000L }
        val info = WalletInfo("regtest", "Regtest", ColdLevel.ONE, TestnetSeals.wallet(account.pubKey), false, true, 12, false)
        val opener = object : AccountOpener {
            override fun <T> open(walletId: String, secret: String, passphrase: String, block: (Bip32) -> T) = VaultOutcome.Done(block(account))
        }
        val broadcaster = Broadcaster(node.direct, operators)
        val sent = ArrayList<Tx>()
        val spender = WalletSpender(
            { info }, { ledger }, { account.xpub() }, opener,
            { tx, coins -> broadcaster.send(tx, coins).also { sent += tx } }, TestnetSeals, Address.P2PKH_TESTNET, SelectionSecrets(),
            payMail = host,
        )
        return Wallet(spender, ledger, sent)
    }

    /** The payment itself, and the checks every scenario shares. [p2p]: the host was told the transaction. Returns the txid. */
    private fun pay(w: Wallet, handle: String, p2p: Boolean): String {
        val before = w.ledger.refresh().proven
        val prepared = w.spender.preparePayMail("regtest", handle, sats, false)
        say("prepared: ${prepared::class.simpleName}" + (prepared as? Prepared.PayMailRefused)?.let { " problem=${it.problem}" }.orEmpty())
        val quote = assertIs<Prepared.Ready>(prepared).quote
        say("quote: outputs=${quote.outputs.size} fee=${quote.fee} hostNotTold=${quote.hostNotTold} payMail=${quote.payMail != null}")
        if (quote.hostNotTold) say("send without the tick: ${w.spender.send("regtest", quote, "pin", "")}")
        val result = w.spender.send("regtest", quote.copy(hostNotToldTicked = quote.hostNotTold), "pin", "")
        say("send result: $result")
        val txid = w.sentTx.last().txidHex()
        // A P2P host whose own node took the transaction first makes the wallet's own broadcast answer "already known": the host
        // named this very transaction, so the payment is Sent (not held) even though no operator's node judged it.
        if (p2p) assertIs<SendResult.Sent>(result, "a host-accepted payment shows as sent")
        if (result is SendResult.Sent) {
            assertEquals(txid, result.txid)
            say("txid=$txid hostConfirmed=${result.hostConfirmed} judged=${result.judged}")
        } else {
            say("txid=$txid; the send did not report Sent (see above); continuing to check what really happened")
            assertTrue(result is SendResult.MayHaveGoneOut && "already knew" in result.reason, "unexpected send result: $result")
        }
        // the node has it: in its mempool, paying the host's script exactly
        val pool = (node.rpc("getrawmempool") as List<*>).map { it as String }
        assertTrue(txid in pool, "txid is in the node's mempool")
        val raw = node.rpc("getrawtransaction", txid, 1) as Map<*, *>
        val vouts = (raw["vout"] as List<*>).map { it as Map<*, *> }
        val paid = vouts.filter { v -> BigDecimal(v["value"].toString()).movePointRight(8).longValueExact() == sats }
        assertEquals(1, paid.size, "one output of exactly $sats")
        val script = ((paid[0]["scriptPubKey"] as Map<*, *>)["hex"] as String)
        say("paid output: vout=${paid[0]["n"]} script=$script")
        if (p2p) {
            val rs = requests()
            val dest = rs.first { (it["url"] as String).contains("p2p-payment-destination") }
            assertEquals("{\"satoshis\":$sats}", dest["requestBody"], "the P2P destination request body")
            assertTrue(((dest["responseBody"] as String)).contains(script), "the host's destination script is the one paid")
        } else {
            val dest = rs().first { (it["url"] as String).contains("/bsvalias/address/") }
            assertTrue((dest["responseBody"] as String).contains(script), "the host's basic output is the script paid")
        }
        node.mine(1)
        val after = w.ledger.refresh()
        node.waitFor("the payment to be proven") { w.ledger.refresh().state.txs.any { it.txid == txid && it.state == CoinState.PROVEN } }
        val confirmations = (node.rpc("getrawtransaction", txid, 1) as Map<*, *>)["confirmations"]
        say("confirmations after mining: $confirmations; node mempool no longer holds it: ${txid !in (node.rpc("getrawmempool") as List<*>)}")
        val finalBal = w.ledger.refresh().proven
        say("wallet proven balance: before=$before after=$finalBal paid=$sats fee=${quote.fee} (expected ${before - sats - quote.fee})")
        assertEquals(before - sats - quote.fee, finalBal, "balance agrees: before - paid - fee")
        assertTrue(after.notice == Notice.NONE)
        return txid
    }

    private fun rs() = requests()

    private fun p2pSideChecks(txid: String) {
        val l = logLines()
        val calls = requests().map { "${it["method"]} ${it["url"]} -> ${it["status"]}" }
        say("host saw: $calls")
        assertTrue(calls.any { it.startsWith("GET /.well-known/bsvalias -> 200") }, "discovery")
        assertTrue(calls.any { it.startsWith("POST /bsvalias/p2p-payment-destination/") }, "P2P destination asked")
        val recv = requests().filter { (it["url"] as String).contains("/bsvalias/beef/") || (it["url"] as String).contains("/bsvalias/receive-transaction/") }
        assertTrue(recv.isNotEmpty() && recv.any { it["status"] == 200L }, "the receiver took the transaction")
        say("receive route used: ${recv.map { (it["url"] as String).substringBefore("/alice") + " status=" + it["status"] + " request-keys=" + JsonReader.parseObject(it["requestBody"] as String).keys }}")
        val accepted = l.first { it["ev"] == "node-accepted" }
        assertEquals(txid, accepted["txid"], "the receiver's own node accepted this txid")
        val receipt = l.firstOrNull { it["ev"] == "receipt-note-owner-reads" }
        say("receipt note read by the handle owner: ${receipt}")
        assertEquals(txid, receipt?.get("txid"), "the receiving side shows the payment (receipt note to the owner)")
    }

    private fun relay(a: Socket, port: Int) {
        Socket("127.0.0.1", port).use { b ->
            val up = Thread { try { a.getInputStream().copyTo(b.getOutputStream()) } catch (e: Exception) {} finally { try { b.shutdownOutput() } catch (e: Exception) {} } }
            up.isDaemon = true; up.start()
            try { b.getInputStream().copyTo(a.getOutputStream()) } catch (e: Exception) {}
            up.join(2000)
        }
    }

    /** The app's Transport and PayMailClient over a TLS terminator (test certificate) and a fake SOCKS relay to the second host's http port. */
    private fun httpsClient(): Triple<PayMailClient, FakeSocks, LoopbackServer> {
        val httpPort = env("PAYMAIL_HOST_HTTP_PORT")!!.toInt()
        val terminator = LoopbackServer.tls { s -> relay(s, httpPort) }
        val socks = FakeSocks(relayTo = terminator.port)
        val transport = Transport(tor = { socks.proxy }, trustManagers = LoopbackServer.trustingTestCert(),
            connectTimeoutMs = 5_000, readTimeoutMs = 30_000, deadlineMs = 60_000, gate = NetworkGate.OPEN)
        return Triple(PayMailClient(transport, addressVersion = Address.P2PKH_TESTNET), socks, terminator)
    }

    @Test
    fun `https-p2p, pay a handle by P2P over the app's transport`() {
        gate("https-p2p")
        val (client, socks, terminator) = httpsClient()
        try {
            val handle = env("PAYMAIL_HOST_HANDLE")!!
            val txid = pay(fundedWallet(client), handle, p2p = true)
            say("socks targets (atyp,host,port): ${socks.targets.toList()}; credentials presented: ${socks.credentials.size} (distinct: ${socks.credentials.map { it.second }.toSet().size})")
            assertTrue(socks.targets.all { it.second == handle.substringAfter('@') && it.third == 443 })
            p2pSideChecks(txid)
        } finally { socks.server.close(); terminator.close() }
    }

    @Test
    fun `https-basic, pay a handle served without a receiver through the basic destination`() {
        gate("https-basic")
        val (client, socks, terminator) = httpsClient()
        try {
            val handle = env("PAYMAIL_HOST_HANDLE")!!
            pay(fundedWallet(client), handle, p2p = false)
            val rs = requests()
            say("host saw: ${rs.map { "${it["method"]} ${it["url"]} body=${it["requestBody"]} -> ${it["status"]}" }}")
            val dest = rs.first { (it["url"] as String).contains("/bsvalias/address/") && it["method"] == "POST" }
            val body = JsonReader.parseObject(dest["requestBody"] as String)
            assertEquals(setOf("senderHandle", "dt"), body.keys)
            assertEquals(PayMailClient.BASIC_SENDER_HANDLE, body["senderHandle"])
            assertTrue(rs.none { (it["url"] as String).contains("receive-transaction") || (it["url"] as String).contains("/beef/") }, "a basic host is told nothing of the transaction")
        } finally { socks.server.close(); terminator.close() }
    }

    private fun torTransport(trust: Array<javax.net.ssl.TrustManager>?): Transport {
        val socks = env("PAYMAIL_HOST_TOR_SOCKS")!!.toInt()
        return Transport(tor = { TorProxy(socks, "interop") }, trustManagers = trust,
            connectTimeoutMs = 60_000, readTimeoutMs = 120_000, deadlineMs = 240_000, gate = NetworkGate.OPEN)
    }

    @Test
    fun `onion-plain, an onion host that serves plain http behind its hidden service`() {
        gate("onion-plain")
        val handle = env("PAYMAIL_HOST_HANDLE")!!
        val onion = handle.substringAfter('@')
        say("PayMailName.parse accepts the onion handle: ${PayMailName.parse(handle) != null}")
        assertTrue(PayMailName.parse(handle) != null)
        val name = PayMailName.parse(handle)!!
        assertTrue(name.isOnion)
        val http = PayMailTemplate.expand("http://$onion/bsvalias/p2p-payment-destination/{alias}@{domain.tld}", name)
        say("template check on an http onion template (what such a host advertises): $http")
        assertEquals(false, http.tls)
        val client = PayMailClient(torTransport(null), addressVersion = Address.P2PKH_TESTNET, requestMs = 120_000, totalMs = 240_000)
        val txid = pay(fundedWallet(client), handle, p2p = true)
        p2pSideChecks(txid)
    }

    @Test
    fun `onion-tls, the same payment to a handle on an onion whose hidden service ends in TLS`() {
        gate("onion-tls")
        val handle = env("PAYMAIL_HOST_HANDLE")!!
        val cert = File(env("PAYMAIL_HOST_TRUST_PEM")!!).inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null); setCertificateEntry("onion", cert) }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }.trustManagers
        val client = PayMailClient(torTransport(trust), addressVersion = Address.P2PKH_TESTNET, requestMs = 120_000, totalMs = 300_000)
        val txid = pay(fundedWallet(client), handle, p2p = true)
        p2pSideChecks(txid)
    }

    @Test
    fun `onion-direct, an onion PayMail host asked in direct mode makes no connection`() {
        gate("onion-direct")
        val handle = env("PAYMAIL_HOST_HANDLE")!!
        val socks = FakeSocks()
        try {
            val transport = Transport(tor = { socks.proxy }, connectTimeoutMs = 5_000, readTimeoutMs = 10_000, deadlineMs = 20_000, gate = NetworkGate.OPEN)
            val client = PayMailClient(transport, addressVersion = Address.P2PKH_TESTNET)
            val failure = runCatching { client.offer(PayMailName.parse(handle)!!, sats, direct = true) }.exceptionOrNull()
            say("direct-mode offer to an onion host: $failure problem=${(failure as? io.github.rexstarbsv.simplysats.core.paymail.PayMailFailure)?.problem}; socks credentials seen=${socks.credentials.size} targets=${socks.targets.toList()}")
            assertEquals(PayMailProblem.ONION_NEEDS_TOR, (failure as io.github.rexstarbsv.simplysats.core.paymail.PayMailFailure).problem)
            assertEquals(0, socks.credentials.size, "no connection reached the proxy")
            assertEquals(0, requests().size, "the host saw nothing")
        } finally { socks.server.close() }
    }
}
