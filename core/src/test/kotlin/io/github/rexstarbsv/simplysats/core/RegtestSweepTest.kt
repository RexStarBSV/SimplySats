// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.AddressBook
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.electrum.Circuit
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport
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
import io.github.rexstarbsv.simplysats.core.model.AddressEntry
import io.github.rexstarbsv.simplysats.core.model.ProofState
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.sweep.LedgerSweepNetwork
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import io.github.rexstarbsv.simplysats.core.vm.SweepViewModel
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Base64
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The paper key sweep against a real regtest node and an ElectrumX-protocol server in front of it, run by hand
 * (docs/reference/maintaining.md, "Regtest tests"). A WIF key is funded by the node, swept into a wallet's current receive address, a block is mined,
 * and a wallet restored from the same words finds the coin. Skipped, not failed, when the variables are absent.
 *
 *  - `SIMPLYSATS_REGTEST`: `host:port` of the ElectrumX-protocol endpoint (plain TCP, no TLS).
 *  - `SIMPLYSATS_REGTEST_RPC`: the node's JSON-RPC URL with credentials.
 */
@Category(RegtestNode::class)
class RegtestSweepTest {
    private val endpointVar: String? = System.getenv("SIMPLYSATS_REGTEST")
    private val rpcVar: String? = System.getenv("SIMPLYSATS_REGTEST_RPC")
    private val rig = RegtestRig()

    @Before
    fun onlyWithARegtestNode() {
        assumeTrue("set SIMPLYSATS_REGTEST (host:port of an ElectrumX endpoint on a regtest node) to run this", !endpointVar.isNullOrBlank())
        assumeTrue("set SIMPLYSATS_REGTEST_RPC (the node's JSON-RPC URL with credentials) to run this", !rpcVar.isNullOrBlank())
    }

    private fun rpc(method: String, vararg params: Any): Any? {
        val url = URL(rpcVar!!)
        val auth = url.userInfo?.let { "Basic " + Base64.getEncoder().encodeToString(it.toByteArray()) }
        val c = URL(url.protocol, url.host, url.port, url.file).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 10_000
        c.readTimeout = 60_000
        auth?.let { c.setRequestProperty("Authorization", it) }
        c.setRequestProperty("Content-Type", "application/json")
        val list = params.joinToString(",", "[", "]") { if (it is String) "\"$it\"" else it.toString() }
        c.outputStream.use { it.write("""{"jsonrpc":"1.0","id":"t","method":"$method","params":$list}""".toByteArray()) }
        val text = (if (c.responseCode in 200..299) c.inputStream else c.errorStream).use { it.readBytes().toString(Charsets.UTF_8) }
        val reply = JsonReader.parseObject(text)
        reply["error"]?.let { throw IOException("rpc $method: $it") }
        return reply["result"]
    }

    private val host get() = endpointVar!!.substringBeforeLast(':')
    private val port get() = endpointVar!!.substringAfterLast(':').toInt()

    private val direct = object : ElectrumTransport {
        override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection = line()
    }

    private fun line(): ElectrumConnection {
        val s = Socket()
        s.connect(InetSocketAddress(host, port), 10_000)
        val inp = s.getInputStream()
        return object : ElectrumConnection {
            override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
                s.soTimeout = timeoutMs.toInt()
                s.getOutputStream().write(request + byteArrayOf('\n'.code.toByte()))
                s.getOutputStream().flush()
                val out = ByteArrayOutputStream()
                while (true) {
                    val b = inp.read()
                    if (b < 0) throw IOException("the server closed the connection")
                    if (b == '\n'.code) return out.toByteArray()
                    out.write(b)
                    if (out.size() > maxResponseBytes) throw IOException("reply too long")
                }
            }

            override fun close() = s.close()
        }
    }

    private val headers = object : HeaderFeed {
        private var read = 0L
        override val bytesRead: Long get() = read

        private fun call(method: String, params: String): Map<*, *> = line().use { c ->
            c.exchange("""{"jsonrpc":"2.0","id":1,"method":"server.version","params":["simplysats-test","1.4"]}""".toByteArray(), 10_000, 100_000)
            val reply = c.exchange("""{"jsonrpc":"2.0","id":2,"method":"$method","params":$params}""".toByteArray(), 30_000, 8_000_000)
            read += reply.size
            JsonReader.parseObject(reply.toString(Charsets.UTF_8))["result"] as Map<*, *>
        }

        override fun tipHeight(): Int = (call("blockchain.headers.subscribe", "[]")["height"] as Long).toInt()

        override fun batchOn(start: Int, parentHash: ByteArray, limit: Int, kind: EgressPolicy.TrafficKind): List<BlockHeader> {
            val r = call("blockchain.block.headers", "[$start,$limit]")
            if ((r["count"] as Long) == 0L) throw IOException("no headers from $start")
            return RawHeaders.link(Hex.decode(r["hex"] as String), start, parentHash, limit)
        }
    }

    private fun waitFor(what: String, seconds: Int = 60, step: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < end) {
            if (step()) return
            Thread.sleep(500)
        }
        throw AssertionError("gave up waiting for: $what")
    }

    @Test
    fun `a funded WIF key is swept into the wallet and a wallet restored from its words finds the coin`() {
        val words = Keygen.newMnemonic(12)
        val account = Keygen.account(words)
        // two operators on the one endpoint: a restore and a sweep both need more than one
        val operators = listOf(Operator("regtest-a", listOf(Endpoint(host, port, false))), Operator("regtest-b", listOf(Endpoint(host, port, false))))
        val engine = { secret: ByteArray, version: Int ->
            LookupEngine(direct, Spreader(operators, secret), EngineConfig(jitterMinMs = 0, jitterMaxMs = 0, withUnspent = false),
                System::currentTimeMillis, { ms -> Thread.sleep(ms) }, java.security.SecureRandom(), null, version)
        }
        val files = MemoryFiles()
        val service = HeaderService(Chain.REGTEST, files, { listOf(headers) }, { Chain.REGTEST.startStore() }, { null })
        val wallet = WalletLedger("wallet", account.xpub(), Chain.REGTEST, LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), service, engine)

        if ((rpc("getbalance") as Number).toDouble() < 1.0) rig.mine(101)
        waitFor("the server to catch up with the node") { service.sync(System.currentTimeMillis() / 1000) is SyncOutcome.Synced }

        // fund a paper key (a compressed WIF on the test network) and mine it
        val key = BigInteger(1, java.security.MessageDigest.getInstance("SHA-256").digest(("sweep-regtest-" + System.nanoTime()).toByteArray()))
        val paperAddress = Address.p2pkh(Secp256k1.pubKey(key), Address.P2PKH_TESTNET)
        val wif = Base58.encodeCheck(byteArrayOf(0xEF.toByte()) + ByteArray(32).also { val b = key.toByteArray(); System.arraycopy(b, maxOf(0, b.size - 32), it, 32 - minOf(32, b.size), minOf(32, b.size)) } + byteArrayOf(1))
        rpc("sendtoaddress", paperAddress, 0.5)
        rig.mine(1)
        waitFor("the headers to follow") { service.sync(System.currentTimeMillis() / 1000) is SyncOutcome.Synced }

        // the sweep, through the view model, over the real endpoint
        val env = TestEnv(seeded = 1)
        val book = object : AddressBook by env.backend {
            override fun receiveAddress(walletId: String): AddressEntry {
                val index = wallet.snapshot().receive.index
                return AddressEntry(io.github.rexstarbsv.simplysats.core.model.Chain.RECEIVE, index.toInt(), wallet.address(0, index), ProofState.UNUSED, 0,
                    Seal("address", "ab".repeat(32)), false)
            }
        }
        val services = Services(env.backend, env.backend, env.backend, book, env.backend, env.backend, env.lock, env.services.words, env.seals,
            secrets = env.backend, clock = env.services.clock).also { it.sweepNet = LedgerSweepNetwork(Chain.REGTEST, service, engine) }
        val vm = SweepViewModel(services)
        vm.setKey(wif)
        vm.lookup()
        assertEquals(SweepPhase.REVIEW, vm.state.phase, "${vm.state.error}")
        assertEquals(50_000_000L, vm.state.provenSats)
        val receive = vm.state.receiveAddress
        vm.confirm()
        assertEquals(SweepPhase.DONE, vm.state.phase)
        rig.mine(1)

        // a wallet restored from the words on a fresh phone: the coin is there, at the address the sweep paid
        val fresh = MemoryFiles()
        val freshService = HeaderService(Chain.REGTEST, fresh, { listOf(headers) }, { Chain.REGTEST.startStore() }, { null })
        val restored = WalletLedger("restored", Keygen.account(words).xpub(), Chain.REGTEST, LedgerStore(fresh, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), freshService, engine)
        waitFor("the restored wallet to hold the coin") {
            val snap = restored.restore()
            snap.notice == Notice.NONE && snap.proven == vm.state.outputSats
        }
        val coin = restored.snapshot().state.coins.single { it.state == CoinState.PROVEN }
        assertEquals(receive, restored.address(coin.chain, coin.index))
        assertTrue(restored.snapshot().proven > 0)
    }
}
