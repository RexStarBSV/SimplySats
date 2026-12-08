// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.NetRecorder
import io.github.rexstarbsv.simplysats.core.electrum.PoolSocks
import io.github.rexstarbsv.simplysats.core.electrum.TorElectrumTransport
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import java.io.ByteArrayOutputStream
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A whole scan pass and a whole restore, headers and all, over the real transports against a recording proxy: the only connection
 * the process makes is to the Tor SOCKS proxy, no name is looked up here, and with Tor down and the direct switch off nothing
 * connects at all.
 */
class ScanEgressTest {

    private val headerHost = Endpoint.onionFor(ByteArray(32) { 77 })
    private val hosts = (0 until 3).map { Endpoint.onionFor(ByteArray(32) { i -> (i * 5 + it + 1).toByte() }) }

    /** An ElectrumX header source over the chain's store: the tip, and runs of headers. */
    private fun serveHeaders(store: HeaderStore, s: Socket) {
        val inp = s.getInputStream()
        val out = s.getOutputStream()
        while (true) {
            val line = ByteArrayOutputStream()
            while (true) {
                val b = inp.read()
                if (b < 0) return
                if (b == '\n'.code) break
                line.write(b)
            }
            val text = line.toString(Charsets.UTF_8.name())
            val id = Regex("\"id\":(\\d+)").find(text)!!.groupValues[1]
            val result = when (Regex("\"method\":\"([^\"]+)\"").find(text)!!.groupValues[1]) {
                "server.version" -> "[\"x\",\"1.4\"]"
                "blockchain.headers.subscribe" -> "{\"height\":${store.tipHeight},\"hex\":\"${Hex.encode(store.tip.raw)}\"}"
                else -> {
                    val (start, count) = Regex("\\[(\\d+),(\\d+)\\]").find(text)!!.destructured
                    val rows = (start.toInt() until start.toInt() + count.toInt()).mapNotNull { store.header(it)?.raw }
                    "{\"count\":${rows.size},\"hex\":\"${Hex.encode(rows.fold(ByteArray(0)) { a, b -> a + b })}\",\"max\":2016}"
                }
            }
            out.write("{\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":$result}\n".toByteArray())
            out.flush()
        }
    }

    private fun feeds(transport: Transport): List<HeaderFeed> {
        val parsed = HeaderSourceSpecs.parse("electrum+tcp://$headerHost:50001")
        assertEquals(emptyList(), parsed.refused)
        return parsed.specs.map { HeaderSourceSpecs.feed(transport, it) }
    }

    private fun rigs(): Pair<LedgerRig, TestChain> {
        val chain = TestChain(Chain.REGTEST.startStore())
        val r = LedgerRig(chain = chain, rig = ChainRig(chain, 3, hosts = hosts), ownStore = true)
        repeat(3) { chain.mine(emptyList()) }
        r.pay(0, 0, 50_000, true); r.pay(0, 5, 6_000, true); r.pay(1, 2, 700, false)
        return r to chain
    }

    private fun proxy(r: LedgerRig) = PoolSocks(serve = { host, _, s -> if (host == headerHost) serveHeaders(r.chain.store, s) else r.rig.serveSocket(host, s) })

    @Test
    fun `a whole scan pass and a whole restore connect only to the SOCKS proxy`() {
        val (r, _) = rigs()
        r.use {
            proxy(r).use { tor ->
                NetRecorder.during { rec ->
                    val transport = Transport(tor = { tor.proxy }, gate = NetworkGate.OPEN)
                    val electrum = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
                    val service = HeaderService(Chain.REGTEST, r.files, { feeds(transport) }, { Chain.REGTEST.startStore() }, { null })
                    fun engine(): (ByteArray, Int) -> io.github.rexstarbsv.simplysats.core.electrum.LookupEngine = { secret, version -> r.rig.engineOver(electrum, secret, version) }
                    val pass = r.ledger("w1", engine(), service).refresh()
                    assertEquals(Notice.NONE, pass.notice)
                    assertEquals(56_000L, pass.proven)
                    assertEquals(700L, pass.reported)
                    val restored = r.ledger("w2", engine(), service).restore()
                    assertEquals(Notice.NONE, restored.notice)
                    assertEquals(56_000L, restored.proven)
                    assertTrue(rec.connects.isNotEmpty())
                    assertEquals(setOf("127.0.0.1:${tor.server.port}"), rec.connects.toSet(), "a connection to somewhere else")
                    assertTrue(rec.lookups.isEmpty(), "names looked up here: ${rec.lookups}")
                }
                // Every target was named to the proxy (an onion of the operators or of the header source), never looked up here.
                assertTrue(tor.targets.all { it.first == 3 && (it.second in hosts || it.second == headerHost) }, "${tor.targets}")
                assertTrue(tor.targets.any { it.second == headerHost } && hosts.all { h -> tor.targets.any { it.second == h } })
            }
        }
    }

    @Test
    fun `with Tor down and the switch off nothing connects, and the figures stay as they were`() {
        val (r, _) = rigs()
        r.use {
            // First a pass with the headers in memory and the operators over a proxy, so there is a figure to keep.
            proxy(r).use { tor ->
                val electrum = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
                val live = r.ledger("w1", { secret, version -> r.rig.engineOver(electrum, secret, version) })
                assertEquals(56_000L, live.refresh().proven)
                NetRecorder.during { rec ->
                    // Tor down: both transports are asked for a proxy and have none.
                    val downElectrum = TorElectrumTransport({ null }, gate = NetworkGate.OPEN)
                    val downTransport = Transport(tor = { null }, gate = NetworkGate.OPEN)
                    // Changed with the pins: no source to sync from, but the headers already held (a coin is proven only while its header is held).
                    val held = (r.service.start() as io.github.rexstarbsv.simplysats.core.ledger.HeaderStart.Ready).store
                    val noHeaders = HeaderService(Chain.REGTEST, MemoryFiles(), { feeds(downTransport) }, { held }, { null })
                    val a = r.ledger("w1", { secret, version -> r.rig.engineOver(downElectrum, secret, version) }, noHeaders).refresh()
                    assertEquals(Notice.NO_HEADERS, a.notice)
                    assertEquals(56_000L, a.proven)                           // the last figure stays
                    val b = r.ledger("w1", { secret, version -> r.rig.engineOver(downElectrum, secret, version) }).refresh()
                    assertEquals(Notice.NO_ROUTE, b.notice)
                    assertEquals(56_000L, b.proven)
                    val c = r.ledger("w5", { secret, version -> r.rig.engineOver(downElectrum, secret, version) }, noHeaders).restore()
                    assertEquals(Notice.NO_HEADERS, c.notice)
                    assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty(), "connects ${rec.connects} lookups ${rec.lookups}")
                }
            }
        }
    }
}
