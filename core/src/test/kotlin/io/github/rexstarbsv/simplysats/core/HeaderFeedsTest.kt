// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The ElectrumX and Anvil header sources, and the settings list that names them. */
class HeaderFeedsTest {

    private val genesis = BlockHeader.fromHex(Checkpoints.REGTEST_GENESIS)
    private val now = 1_296_688_602L + 3_000_000L

    private fun ByteArrayOutputStream.le(v: Long) { for (i in 0 until 4) write(((v ushr (8 * i)) and 0xff).toInt()) }

    private fun chain(n: Int, tag: Int, bits: Long = 0x207fffffL, from: BlockHeader = genesis): List<BlockHeader> {
        val out = ArrayList<BlockHeader>()
        var prev = from
        repeat(n) { i ->
            var nonce = 0L
            while (true) {
                val raw = ByteArrayOutputStream().apply {
                    le(0x20000000); write(prev.hash()); write(ByteArray(32) { (tag + i + it).toByte() }); le(prev.time + 1); le(bits); le(nonce)
                }.toByteArray()
                val h = BlockHeader(raw)
                if (h.meetsProofOfWork()) { prev = h; break }
                nonce++
            }
            out.add(prev)
        }
        return out
    }

    // ── an ElectrumX-shaped server: one JSON value per line, on loopback ────────────────────────

    private inner class FakeElectrum(var served: () -> List<BlockHeader>) : AutoCloseable {
        var tipOverride: Int? = null
        var blank = false                       // answers count 0
        var shortHex = false                    // hex one byte short of the count it names
        var refuse = false
        var swap = false                        // answers the id-2 call first
        var versionError = false                // refuses server.version
        val calls = java.util.Collections.synchronizedList(ArrayList<String>())
        val server = LoopbackServer.plain { s ->
            val inp = s.getInputStream().bufferedReader()
            val out = s.getOutputStream()
            val first = inp.readLine(); val second = inp.readLine()
            calls.add(first); calls.add(second)
            val chain = served()
            val method = Regex("\"method\":\"([^\"]+)\"").find(second)!!.groupValues[1]
            val result = when (method) {
                "blockchain.headers.subscribe" ->
                    "{\"height\":${tipOverride ?: chain.size},\"hex\":\"${Hex.encode(chain.last().raw)}\"}"
                "blockchain.block.headers" -> {
                    val (start, count) = Regex("\\[(\\d+),(\\d+)\\]").find(second)!!.destructured
                    val from = start.toInt(); val upto = minOf(chain.size, from + minOf(count.toInt(), 2016) - 1)
                    val rows = if (blank) emptyList() else (from..upto).map { chain[it - 1] }
                    var hex = rows.joinToString("") { Hex.encode(it.raw) }
                    if (shortHex) hex = hex.dropLast(2)
                    "{\"count\":${rows.size},\"hex\":\"$hex\",\"max\":2016}"
                }
                else -> "null"
            }
            val reply = if (refuse) "{\"id\":2,\"error\":{\"code\":-32601,\"message\":\"nope\"}}" else "{\"id\":2,\"result\":$result}"
            val version = if (versionError) "{\"id\":1,\"error\":{\"code\":1,\"message\":\"no\"}}" else "{\"id\":1,\"result\":[\"ElectrumX 1.16\",\"1.4\"]}"
            out.write((if (swap) "$reply\n$version\n" else "$version\n$reply\n").toByteArray())
            out.flush()
        }
        fun feed() = ElectrumHeaderSource(Transport(tor = { null }, gate = NetworkGate.OPEN)) {
            Route(Endpoint.parse("http://127.0.0.1:${server.port}", allowLoopback = true), own = false, role = "headers")
        }
        override fun close() = server.close()
    }

    @Test
    fun `an ElectrumX source brings a store up over several batches, each header checked by the store`() {
        val served = chain(2_300, 1)
        FakeElectrum { served }.use { fake ->
            val store = Chain.REGTEST.startStore()
            val r = HeaderSync.catchUp(store, fake.feed(), now)
            assertEquals(2_300, r.tipHeight); assertTrue(r.changed)
            assertContentEquals(served.last().raw, store.tip.raw)
            assertTrue(fake.calls.any { "blockchain.headers.subscribe" in it })
            assertTrue(fake.calls.any { "\"params\":[1,2000]" in it }, fake.calls.toString())
            assertTrue(fake.calls.any { "\"params\":[2001,300]" in it }, fake.calls.toString())
        }
    }

    @Test
    fun `an ElectrumX source that answers nothing, a wrong length, or a refusal is an IOException and changes nothing`() {
        val served = chain(30, 1)
        FakeElectrum { served }.use { fake ->
            val store = Chain.REGTEST.startStore()
            fake.blank = true
            val stall = assertFailsWith<IOException> { HeaderSync.catchUp(store, fake.feed(), now) }
            assertTrue("behind" in stall.message!!, stall.message)
            fake.blank = false; fake.shortHex = true
            assertFailsWith<IOException> { HeaderSync.catchUp(store, fake.feed(), now) }
            fake.shortHex = false; fake.refuse = true
            assertFailsWith<IOException> { HeaderSync.catchUp(store, fake.feed(), now) }
            assertEquals(0, store.tipHeight)
        }
    }

    @Test
    fun `an ElectrumX source answering out of order is read by id, requests carry the 2-0 marker, a refused version call is refused`() {
        val served = chain(30, 1)
        FakeElectrum { served }.use { fake ->
            fake.swap = true
            val store = Chain.REGTEST.startStore()
            HeaderSync.catchUp(store, fake.feed(), now)
            assertEquals(30, store.tipHeight)
            assertTrue(fake.calls.all { "\"jsonrpc\":\"2.0\"" in it }, fake.calls.toString())
            fake.swap = false; fake.versionError = true
            assertFailsWith<IOException> { HeaderSync.catchUp(Chain.REGTEST.startStore(), fake.feed(), now) }
        }
    }

    @Test
    fun `an ElectrumX source claiming a tip past what time allows is refused`() {
        FakeElectrum { chain(5, 1) }.use { fake ->
            fake.tipOverride = 5_000_000
            assertFailsWith<IOException> { HeaderSync.catchUp(Chain.REGTEST.startStore(), fake.feed(), now) }
        }
    }

    // ── an Anvil-shaped node ───────────────────────────────────────────────────────────────────

    private inner class FakeAnvil(var served: () -> List<BlockHeader>) : AutoCloseable {
        var startOverride: Int? = null
        var countOverride: Int? = null
        var cap = Int.MAX_VALUE
        var status = 200
        val paths = java.util.Collections.synchronizedList(ArrayList<String>())
        val server = LoopbackServer.plain { s ->
            val (head, _) = readRequest(s.getInputStream())
            val path = head.substringAfter("GET ").substringBefore(" HTTP/1.1")
            paths.add(path)
            val chain = served()
            val out = s.getOutputStream()
            if (path == "/headers/tip") {
                val body = "{\"height\":${chain.size},\"hash\":\"x\"}".toByteArray()
                out.write("HTTP/1.1 $status X\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray() + body)
            } else {
                val start = path.substringAfter("height=").substringBefore("&").toInt()
                val count = path.substringAfter("count=").toInt()
                val upto = minOf(chain.size, start + minOf(count, cap, 2000) - 1)
                val rows = if (start > chain.size) emptyList() else (start..upto).map { chain[it - 1] }
                val body = rows.fold(ByteArray(0)) { a, h -> a + h.raw }
                out.write(("HTTP/1.1 $status X\r\nContent-Type: application/octet-stream\r\nX-Start-Height: ${startOverride ?: start}\r\n" +
                    "X-Header-Count: ${countOverride ?: rows.size}\r\nContent-Length: ${body.size}\r\n\r\n").toByteArray() + body)
            }
            out.flush()
        }
        fun feed() = AnvilHeaderSource(Transport(tor = { null }, gate = NetworkGate.OPEN)) {
            Route(Endpoint.parse("http://127.0.0.1:${server.port}", allowLoopback = true), own = false, role = "headers")
        }
        override fun close() = server.close()
    }

    @Test
    fun `an Anvil source brings a store up, asking the chaintracks bin range`() {
        val served = chain(2_300, 1)
        FakeAnvil { served }.use { fake ->
            val store = Chain.REGTEST.startStore()
            HeaderSync.catchUp(store, fake.feed(), now)
            assertEquals(2_300, store.tipHeight)
            assertContentEquals(served.last().raw, store.tip.raw)
            assertEquals(listOf("/headers/tip", "/chaintracks/v2/headers.bin?height=1&count=2000",
                "/chaintracks/v2/headers.bin?height=2001&count=300"), fake.paths.toList())
        }
    }

    @Test
    fun `an Anvil source's short pages are progress, an empty page is a stall, and a reply that disagrees with the ask is refused`() {
        val served = chain(40, 1)
        FakeAnvil { served }.use { fake ->
            fake.cap = 15
            val store = Chain.REGTEST.startStore()
            HeaderSync.catchUp(store, fake.feed(), now)
            assertEquals(40, store.tipHeight)
            // Stall: the node says it holds none of what it claimed.
            val behind = Chain.REGTEST.startStore()
            fake.countOverride = 0
            val e = assertFailsWith<IOException> { HeaderSync.catchUp(behind, fake.feed(), now) }
            assertTrue("behind" in e.message!!, e.message)
            fake.countOverride = null
            fake.startOverride = 7                              // the range it sent starts elsewhere than asked
            assertFailsWith<IOException> { HeaderSync.catchUp(behind, fake.feed(), now) }
            fake.startOverride = null; fake.countOverride = 99  // a count the body does not hold
            assertFailsWith<IOException> { HeaderSync.catchUp(behind, fake.feed(), now) }
            assertEquals(0, behind.tipHeight)
        }
    }

    @Test
    fun `lying sources among three, the honest chain is taken, every liar is named in failed`() {
        val good = chain(30, 1)
        val bad = good.take(9) + chain(30, 77).take(21)        // does not build on block 9
        FakeElectrum { bad }.use { liar -> FakeAnvil { good }.use { honest ->
            FakeAnvil { good }.use { down ->
                down.status = 503
                val store = Chain.REGTEST.startStore()
                val r = HeaderSync.catchUpAny(store, listOf(liar.feed(), honest.feed(), down.feed()), now)
                assertEquals(30, store.tipHeight)
                assertContentEquals(good.last().raw, store.tip.raw)
                assertEquals(listOf(0, 2), r.failed, r.failed.toString())   // the liar (0) and the 503 (2), not the honest one
            }
        } }
    }

    @Test
    fun `an ElectrumX or Anvil source serving a longer fork with less work cannot move the store off the heavier chain`() {
        // Blocks of two difficulties: the chain held is about 32 hashes a block, the longer fork about 2 (valid proof of work, less of it).
        val held = chain(40, 1, bits = 0x2007ffffL)
        val light = held.take(30) + chain(20, 300, from = held[29])
        for (kind in listOf("electrum", "anvil")) {
            val store = HeaderStore(0, listOf(genesis))
            fun feedOf(served: List<BlockHeader>): Pair<AutoCloseable, HeaderFeed> =
                if (kind == "electrum") FakeElectrum { served }.let { it to it.feed() } else FakeAnvil { served }.let { it to it.feed() }
            feedOf(held).let { (c, f) -> c.use { HeaderSync.catchUp(store, f, now) } }
            assertEquals(40, store.tipHeight, kind)
            val r = feedOf(light).let { (c, f) -> c.use { HeaderSync.catchUp(store, f, now) } }
            assertTrue(r.lighter, kind); assertTrue(!r.reorganized, kind); assertTrue(!r.changed, kind)
            assertContentEquals(held.last().raw, store.tip.raw, kind)
        }
    }

    // ── the settings list ─────────────────────────────────────────────────────────────────────

    @Test
    fun `the settings list names the three kinds, fills ports, and refuses what is not an address`() {
        val p = HeaderSourceSpecs.parse("electrum://sv.electrumr.sv https://anvil.sendbsv.com, junglebus://junglebus.example.org\n" +
            "electrum://sv.electrumr.sv:50002 http://clear.example.org ftp://x.y")
        assertEquals(listOf(HeaderSourceSpecs.Kind.ELECTRUM, HeaderSourceSpecs.Kind.ANVIL, HeaderSourceSpecs.Kind.JUNGLEBUS), p.specs.map { it.kind })
        assertEquals(50002, p.specs[0].endpoint.port)                 // the default port; the duplicate with it written is one entry
        assertEquals(listOf("http://clear.example.org", "ftp://x.y"), p.refused)
        assertEquals(emptyList(), HeaderSourceSpecs.parse("electrum://127.0.0.1:1").specs)   // no loopback outside a development build
    }

    @Test
    fun `blank means the stock list on mainnet, none means no extra source, and a cap of four holds`() {
        val stock = HeaderSourceSpecs.effective("", "mainnet")
        assertEquals(listOf(HeaderSourceSpecs.Kind.ELECTRUM, HeaderSourceSpecs.Kind.ANVIL), stock.specs.map { it.kind })
        assertEquals("sv.electrumr.sv", stock.specs[0].endpoint.host)
        assertEquals("anvil.sendbsv.com", stock.specs[1].endpoint.host)
        assertEquals(emptyList(), HeaderSourceSpecs.effective("", "testnet").specs)
        assertEquals(emptyList(), HeaderSourceSpecs.effective("none", "mainnet").specs)
        val five = HeaderSourceSpecs.parse((1..5).joinToString(" ") { "https://a$it.example.org" })
        assertEquals(4, five.specs.size); assertEquals(emptyList(), five.refused)
        assertEquals(listOf("https://a5.example.org"), five.overCap)      // a valid fifth address is over the cap, not "not an address"
        assertEquals(50002, HeaderSourceSpecs.parse("electrum://sv.example.org/").specs.single().endpoint.port)
        assertEquals(listOf("electrum://u@sv.example.org", "electrum://sv.example.org/x"), HeaderSourceSpecs.parse("electrum://u@sv.example.org electrum://sv.example.org/x").refused)
    }

    // ── older headers for a proof fall back to the other sources ───────────────────────────────

    private class StubFeed(val rows: (Int) -> BlockHeader?, val fail: Boolean = false) : HeaderFeed {
        var asked = 0
        override val bytesRead: Long get() = 0
        override fun tipHeight(): Int = throw IOException("not used")
        override fun batchOn(start: Int, parentHash: ByteArray, limit: Int, kind: EgressPolicy.TrafficKind): List<BlockHeader> {
            asked++
            if (fail) throw IOException("down")
            return (start until start + limit).mapNotNull(rows)
        }
    }

    @Test
    fun `an older segment the first source cannot give, or gives wrong, comes from the next source`() {
        val chain = OlderHeadersTest.mined(2_100)
        val ladder = listOf(0, 1000, 2000).map { chain[it].hash() }
        val other = OlderHeadersTest.mined(1_100, tag = 77, from = chain[1_000])
        val down = StubFeed({ null }, fail = true)
        val lying = StubFeed({ h -> if (h > 1_000) other.getOrNull(h - 1_001) else chain.getOrNull(h) })
        val honest = StubFeed(rows = { chain.getOrNull(it) })
        val older = OlderHeaders(ladder, HeaderStore(2_051, chain.subList(2_051, chain.size)))
        assertContentEquals(chain[1_500].raw, older.fetch(1_500, down, listOf(lying, honest))!!.raw)
        assertEquals(1, down.asked); assertEquals(1, lying.asked); assertEquals(1, honest.asked)
        // With no fallback the first failure is thrown, as before.
        assertFailsWith<IOException> { OlderHeaders(ladder, HeaderStore(2_051, chain.subList(2_051, chain.size))).fetch(1_500, down) }
    }
}
