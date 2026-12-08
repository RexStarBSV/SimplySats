// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.NetRecorder
import io.github.rexstarbsv.simplysats.core.electrum.PoolSocks
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The header chain follows its three kinds of source over the bundled Tor's proxy, against fakes on a recording
 * proxy: every header is rebuilt and proof-of-work checked by the store, nothing is sent but to the proxy, and the
 * traffic rides the shared `headers` group.
 */
class HeaderOverTorTest {

    private val genesis = BlockHeader.fromHex(Checkpoints.REGTEST_GENESIS)
    private val now = 1_296_688_602L + 3_000_000L
    private val jungle = Endpoint.onionFor(ByteArray(32) { 1 })
    private val electrum = Endpoint.onionFor(ByteArray(32) { 2 })
    private val anvil = Endpoint.onionFor(ByteArray(32) { 3 })

    private fun mine(prev: BlockHeader, tag: Int, wantPow: Boolean = true): BlockHeader {
        var nonce = 0L
        while (true) {
            val raw = ByteArrayOutputStream().apply {
                le(0x20000000); write(prev.hash()); write(ByteArray(32) { (tag + it).toByte() }); le(prev.time + 1); le(0x207fffffL); le(nonce)
            }.toByteArray()
            val h = BlockHeader(raw)
            if (h.meetsProofOfWork() == wantPow) return h
            nonce++
        }
    }

    private fun ByteArrayOutputStream.le(v: Long) { for (i in 0 until 4) write(((v ushr (8 * i)) and 0xff).toInt()) }

    private fun chain(n: Int, tag: Int = 1): List<BlockHeader> {
        var prev = genesis
        return List(n) { i -> mine(prev, tag + i).also { prev = it } }
    }

    private fun http(s: Socket, body: ByteArray, extra: String = "") {
        s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n$extra\r\n".toByteArray() + body)
        s.getOutputStream().flush()
    }

    private fun entry(height: Int, h: BlockHeader) =
        "{\"hash\":\"${h.hashHex()}\",\"height\":$height,\"version\":${h.version},\"merkleroot\":\"${Hex.encode(h.merkleRoot.reversedArray())}\"," +
            "\"time\":${h.time},\"bits\":\"%08x\",\"nonce\":${h.nonce}}".format(h.bits)

    private fun serveJungle(served: List<BlockHeader>, s: Socket) {
        val (head, _) = readRequest(s.getInputStream())
        val path = head.substringAfter("GET ").substringBefore(" HTTP/1.1")
        val body = when {
            path == "/v1/block_header/tip" -> "{\"height\":${served.size},\"hash\":\"x\"}"
            path.startsWith("/v1/block_header/list/") -> {
                val start = path.substringAfter("/list/").substringBefore("?").toInt()
                val limit = path.substringAfter("limit=").toInt()
                (start..minOf(served.size, start + limit - 1)).joinToString(",", "[", "]") { entry(it, served[it - 1]) }
            }
            else -> "{}"
        }
        http(s, body.toByteArray())
    }

    private fun serveAnvil(served: List<BlockHeader>, s: Socket) {
        val (head, _) = readRequest(s.getInputStream())
        val path = head.substringAfter("GET ").substringBefore(" HTTP/1.1")
        if (path == "/headers/tip") return http(s, "{\"height\":${served.size},\"hash\":\"x\"}".toByteArray())
        val start = path.substringAfter("height=").substringBefore("&").toInt()
        val count = path.substringAfter("count=").toInt()
        val rows = (start..minOf(served.size, start + count - 1)).map { served[it - 1].raw }
        http(s, rows.fold(ByteArray(0)) { a, b -> a + b }, "X-Start-Height: $start\r\nX-Header-Count: ${rows.size}\r\n")
    }

    private fun serveElectrum(served: List<BlockHeader>, s: Socket) {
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
                "blockchain.headers.subscribe" -> "{\"height\":${served.size},\"hex\":\"${Hex.encode(served.last().raw)}\"}"
                else -> {
                    val (start, count) = Regex("\\[(\\d+),(\\d+)\\]").find(text)!!.destructured
                    val rows = (start.toInt()..minOf(served.size, start.toInt() + count.toInt() - 1)).map { served[it - 1].raw }
                    "{\"count\":${rows.size},\"hex\":\"${Hex.encode(rows.fold(ByteArray(0)) { a, b -> a + b })}\",\"max\":2016}"
                }
            }
            out.write("{\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":$result}\n".toByteArray())
            out.flush()
        }
    }

    private fun proxy(jungleChain: List<BlockHeader>, electrumChain: List<BlockHeader>, anvilChain: List<BlockHeader>) =
        PoolSocks(serve = { host, _, s ->
            when (host) {
                jungle -> serveJungle(jungleChain, s)
                electrum -> serveElectrum(electrumChain, s)
                anvil -> serveAnvil(anvilChain, s)
                else -> throw IOException("unknown host")
            }
        })

    private val specs = "junglebus+http://$jungle electrum+tcp://$electrum:50001 http://$anvil"

    private fun feeds(transport: Transport): List<HeaderFeed> {
        val parsed = HeaderSourceSpecs.parse(specs)
        assertEquals(emptyList(), parsed.refused)
        return parsed.specs.map { HeaderSourceSpecs.feed(transport, it) }
    }

    @Test
    fun `the chain follows all three kinds of source over the proxy, and nothing goes anywhere else`() {
        val served = chain(2_300)
        proxy(served, served, served).use { tor ->
            val store = Chain.REGTEST.startStore()
            NetRecorder.during { rec ->
                val transport = Transport(tor = { tor.proxy }, gate = NetworkGate.OPEN)
                val sources = feeds(transport)
                val r = HeaderSync.catchUpAny(store, sources, now)
                assertEquals(2_300, store.tipHeight)
                assertContentEquals(served.last().raw, store.tip.raw)
                assertEquals(0, r.winner)
                assertTrue(r.result.changed && r.failed.isEmpty(), r.notes.toString())
                // the others ask again and find nothing new
                assertTrue(sources.all { it.bytesRead > 0 })
                assertEquals(setOf("127.0.0.1:${tor.server.port}"), rec.connects.toSet())
                assertTrue(rec.lookups.isEmpty())
            }
            assertTrue(tor.targets.all { it.first == 3 && it.second in setOf(jungle, electrum, anvil) })
            assertEquals(setOf(jungle, electrum, anvil), tor.targets.map { it.second }.toSet())
            assertEquals(setOf("headers"), tor.credentials.map { it.second }.toSet())
            assertEquals(setOf(FakeSocks.SECRET), tor.credentials.map { it.first }.toSet())
            tor.server.assertServed()
        }
    }

    @Test
    fun `a header that fails its proof-of-work is refused whatever source sends it, and the others still carry the chain`() {
        val good = chain(40)
        val weak = mine(good[19], 99, wantPow = false)
        assertFalse(weak.meetsProofOfWork())
        // a longer chain that holds one header without the work: linked and hash-true, only the proof-of-work is wrong
        val bad = ArrayList(good.take(20)).also { l ->
            l += weak
            var prev = weak
            repeat(30) { i -> prev = mine(prev, 200 + i); l += prev }
        }
        for (which in 0..2) {
            val chains = List(3) { if (it == which) bad else good }
            proxy(chains[0], chains[1], chains[2]).use { tor ->
                val store = Chain.REGTEST.startStore()
                val r = HeaderSync.catchUpAny(store, feeds(Transport(tor = { tor.proxy }, gate = NetworkGate.OPEN)), now)
                assertEquals(40, store.tipHeight, "source $which")
                assertContentEquals(good.last().raw, store.tip.raw)
                assertEquals(listOf(which), r.failed.filter { it == which }, "source $which was not refused: ${r.notes}")
            }
        }
        // alone, the bad source moves nothing and says why
        proxy(bad, bad, bad).use { tor ->
            val store = Chain.REGTEST.startStore()
            val e = assertFailsWith<IOException> { HeaderSync.catchUpAny(store, feeds(Transport(tor = { tor.proxy }, gate = NetworkGate.OPEN)), now) }
            assertTrue(e.message!!.contains("proof-of-work"), e.message)
            assertEquals(0, store.tipHeight)
        }
    }

    @Test
    fun `with Tor down no header source is asked, and by default nothing goes direct`() {
        val served = chain(5)
        proxy(served, served, served).use { tor ->
            NetRecorder.during { rec ->
                val store = Chain.REGTEST.startStore()
                val e = assertFailsWith<IOException> { HeaderSync.catchUpAny(store, feeds(Transport(tor = { null }, gate = NetworkGate.OPEN)), now) }
                assertTrue(e is Transport.EgressBlocked)
                assertEquals(0, store.tipHeight)
                assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty())
            }
            assertEquals(0, tor.server.connections.get())
        }
    }
}
