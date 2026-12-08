// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.bridge

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.Checkpoints
import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.HeaderSync
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.LoopbackServer
import io.github.rexstarbsv.simplysats.core.FakeSocks
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.electrum.NetRecorder
import io.github.rexstarbsv.simplysats.core.electrum.PoolSocks
import io.github.rexstarbsv.simplysats.core.net.FileNetworkStore
import io.github.rexstarbsv.simplysats.core.net.MemoryNetworkStore
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import io.github.rexstarbsv.simplysats.core.net.NetworkSettings
import io.github.rexstarbsv.simplysats.core.MemoryFiles
import io.github.rexstarbsv.simplysats.core.vm.BridgeTest
import io.github.rexstarbsv.simplysats.core.vm.BridgeViewModel
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RelayBridgeTest {
    private val keys = io.github.rexstarbsv.simplysats.core.SoftKeys()


    private val onion = Endpoint.onionFor(ByteArray(32) { (it + 1).toByte() })
    private val txid = "ab".repeat(32)
    private val rawHex = "0100000000" + "00".repeat(3)
    private val genesis = BlockHeader.fromHex(Checkpoints.REGTEST_GENESIS)
    private val now = 1_296_688_602L + 3_000_000L

    private fun ByteArrayOutputStream.le(v: Long) { for (i in 0 until 4) write(((v ushr (8 * i)) and 0xff).toInt()) }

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

    private fun chain(n: Int, from: BlockHeader = genesis, tag: Int = 1): List<BlockHeader> {
        var prev = from
        return List(n) { i -> mine(prev, tag + i).also { prev = it } }
    }

    private fun <T> withBridge(bridge: FakeBridge, block: (RelayBridge, PoolSocks, Transport) -> T): T =
        PoolSocks(serve = { host, _, s -> if (host == onion) bridge.serve(s) else throw IOException("unknown host") }).use { tor ->
            val transport = Transport(tor = { tor.proxy }, gate = NetworkGate.OPEN)
            block(RelayBridge(transport, Endpoint.parse("http://$onion"), broadcastDeadlineMs = 700, readDeadlineMs = 700), tor, transport)
        }

    // ---- the address

    @Test
    fun `an address is https on a public host or an onion, and anything else is refused with its reason`() {
        fun ok(text: String) = assertIs<BridgeUrl.Result.Ok>(BridgeUrl.parse(text), text).endpoint
        assertEquals("https://bridge.example.org", ok("https://bridge.example.org").display())
        assertEquals("https://bridge.example.org:8443/relay", ok(" https://Bridge.Example.org:8443/relay/ ").display())
        assertTrue(ok("http://$onion").isOnion)
        assertTrue(ok("https://$onion:8333").isOnion)
        fun refused(text: String, why: BridgeUrl.Problem) =
            assertEquals(why, assertIs<BridgeUrl.Result.Refused>(BridgeUrl.parse(text), text).problem, text)
        refused("", BridgeUrl.Problem.EMPTY)
        refused("   ", BridgeUrl.Problem.EMPTY)
        refused("bridge.example.org", BridgeUrl.Problem.NO_SCHEME)
        refused("ftp://bridge.example.org", BridgeUrl.Problem.WRONG_SCHEME)
        refused("http://bridge.example.org", BridgeUrl.Problem.PLAIN_HTTP)
        refused("http://bridge.example.org:8332/api", BridgeUrl.Problem.PLAIN_HTTP)
        refused("http://127.0.0.1:8080", BridgeUrl.Problem.NOT_A_PUBLIC_HOST)
        refused("https://127.0.0.1", BridgeUrl.Problem.NOT_A_PUBLIC_HOST)
        refused("https://192.168.1.5", BridgeUrl.Problem.NOT_A_PUBLIC_HOST)
        refused("https://[::1]", BridgeUrl.Problem.NOT_A_PUBLIC_HOST)
        refused("https://localhost", BridgeUrl.Problem.NOT_A_PUBLIC_HOST)
        refused("https://printer.local", BridgeUrl.Problem.NOT_A_PUBLIC_HOST)
        refused("https://node.home.arpa", BridgeUrl.Problem.NOT_A_PUBLIC_HOST)
        refused("http://abcdefghijklmnop.onion", BridgeUrl.Problem.BAD_ONION)
        refused("http://" + "a".repeat(56) + ".onion", BridgeUrl.Problem.BAD_ONION)
        refused("https://user:pass@bridge.example.org", BridgeUrl.Problem.EXTRAS)
        refused("https://bridge.example.org/?a=1", BridgeUrl.Problem.EXTRAS)
        refused("https://bridge.example.org/#x", BridgeUrl.Problem.EXTRAS)
    }

    // ---- broadcast

    @Test
    fun `a transaction is posted as rawTx and a success naming our txid is taken`() {
        val bridge = FakeBridge(txid)
        withBridge(bridge) { b, tor, _ ->
            assertEquals(BridgeBroadcast.Accepted(3), b.broadcast(rawHex, txid))
            val post = bridge.posts().single()
            assertEquals("/api/broadcast", post.path)
            assertEquals("{\"rawTx\":\"$rawHex\"}", post.body)
            assertTrue(post.head.lowercase().contains("content-type: application/json"))
            assertEquals(listOf(Triple(3, onion, 80)), tor.targets.toList())
            // peers is optional, the txid is read without case
            bridge.broadcast = { FakeBridge.Answer.Reply(201, "{\"txid\":\"${txid.uppercase()}\"}") }
            assertEquals(BridgeBroadcast.Accepted(null), b.broadcast(rawHex, txid))
        }
    }

    @Test
    fun `a different txid is refused, and so is an answer that is not what a bridge sends`() {
        val bridge = FakeBridge(txid)
        withBridge(bridge) { b, _, _ ->
            bridge.broadcast = { FakeBridge.Answer.Reply(200, "{\"txid\":\"${"cd".repeat(32)}\"}") }
            assertEquals(BridgeBroadcast.Failed(BridgeWhy.TXID_MISMATCH, 200), b.broadcast(rawHex, txid))
            for (body in listOf("{}", "[]", "not json", "{\"txid\":5}", "{\"txid\":\"abc\"}", "{\"txid\":\"$txid\",\"peers\":-1}",
                "{\"txid\":\"$txid\",\"peers\":\"3\"}", "{\"txid\":\"$txid\",\"txid\":\"$txid\"}", "")) {
                bridge.broadcast = { FakeBridge.Answer.Reply(200, body) }
                val r = b.broadcast(rawHex, txid)
                assertTrue(r is BridgeBroadcast.Failed && r.why in setOf(BridgeWhy.BAD_ANSWER, BridgeWhy.TXID_MISMATCH), "$body: $r")
            }
        }
    }

    @Test
    fun `a 402 means the bridge charges, it is skipped, reported once and never paid`() {
        val bridge = FakeBridge(txid)
        bridge.broadcast = { FakeBridge.Answer.Reply(402, "{\"price\":5,\"pay\":\"somewhere\"}") }
        withBridge(bridge) { b, _, transport ->
            assertEquals(BridgeBroadcast.Charges, b.broadcast(rawHex, txid))
            assertEquals(1, bridge.seen.size, "only the broadcast was asked: nothing was paid or followed")
            val settings = NetworkSettings()
            settings.setBridge("http://$onion")
            val extra = settings.broadcastExtra(transport)
            assertEquals(BridgeBroadcast.Charges, extra.send(rawHex, txid))
            assertNull(extra.send(rawHex, txid), "the notice is shown once; after it the bridge is skipped")
            assertEquals(2, bridge.seen.size)
            settings.removeBridge()
            assertNull(extra.send(rawHex, txid))
        }
    }

    @Test
    fun `any other failure is an answer to report, never an exception`() {
        val bridge = FakeBridge(txid)
        withBridge(bridge) { b, _, _ ->
            for (status in listOf(400, 404, 500, 503, 301)) {
                bridge.broadcast = { FakeBridge.Answer.Reply(status, "{\"error\":\"no\"}") }
                assertEquals(BridgeBroadcast.Failed(BridgeWhy.REFUSED, status), b.broadcast(rawHex, txid))
            }
            bridge.broadcast = { FakeBridge.Answer.Drop }
            assertEquals(BridgeWhy.BAD_ANSWER, assertIs<BridgeBroadcast.Failed>(b.broadcast(rawHex, txid)).why)
            assertEquals(BridgeBroadcast.Failed(BridgeWhy.BAD_ANSWER), b.broadcast("zz", txid))
            assertEquals(BridgeBroadcast.Failed(BridgeWhy.BAD_ANSWER), b.broadcast(rawHex, "short"))
        }
    }

    @Test
    fun `a bridge that never answers is cut at the deadline`() {
        val bridge = FakeBridge(txid)
        bridge.broadcast = { FakeBridge.Answer.Hang }
        withBridge(bridge) { b, _, _ ->
            val began = System.nanoTime()
            assertEquals(BridgeBroadcast.Failed(BridgeWhy.TIMEOUT), b.broadcast(rawHex, txid))
            assertTrue((System.nanoTime() - began) / 1_000_000 in 500..3_000)
            // a bridge that does not accept the connection at all
            val dead = PoolSocks(serve = { _, _, s -> s.close() })
            dead.use {
                val t = Transport(tor = { dead.proxy }, gate = NetworkGate.OPEN)
                val r = RelayBridge(t, Endpoint.parse("http://$onion"), broadcastDeadlineMs = 700).broadcast(rawHex, txid)
                assertEquals(BridgeWhy.BAD_ANSWER, assertIs<BridgeBroadcast.Failed>(r).why)
            }
        }
    }

    @Test
    fun `a connect that times out before the request left is unreachable, a read timeout after it is a timeout`() {
        val slow = FakeSocks(connectDelayMs = 3_000)
        slow.server.use {
            val t = Transport(tor = { slow.proxy }, gate = NetworkGate.OPEN)
            val r = RelayBridge(t, Endpoint.parse("http://$onion"), broadcastDeadlineMs = 500).broadcast(rawHex, txid)
            assertEquals(BridgeWhy.UNREACHABLE, assertIs<BridgeBroadcast.Failed>(r).why, "the request never left")
        }
        val bridge = FakeBridge(txid)
        bridge.broadcast = { FakeBridge.Answer.Hang }
        withBridge(bridge) { b, _, _ -> assertEquals(BridgeBroadcast.Failed(BridgeWhy.TIMEOUT), b.broadcast(rawHex, txid)) }
    }

    // ---- egress

    @Test
    fun `with Tor down nothing leaves, an onion bridge needs Tor, and only the switch lets a public host go direct`() {
        val bridge = FakeBridge(txid)
        val clear = Endpoint.parse("https://bridge.test.invalid")
        NetRecorder.during { rec ->
            val noTor = Transport(tor = { null }, gate = NetworkGate.OPEN)
            assertEquals(BridgeBroadcast.Failed(BridgeWhy.NO_ROUTE), RelayBridge(noTor, clear).broadcast(rawHex, txid))
            assertEquals(BridgeBroadcast.Failed(BridgeWhy.NO_ROUTE), RelayBridge(noTor, Endpoint.parse("http://$onion")).broadcast(rawHex, txid))
            assertEquals(BridgeProbe.Failed(BridgeWhy.NO_ROUTE), RelayBridge(noTor, clear).probe())
            assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty(), "bytes left with Tor down: ${rec.connects} ${rec.lookups}")
            val switched = Transport(tor = { null }, allowances = { Transport.Allowances(clearnetLinking = true) }, gate = NetworkGate.OPEN)
            // the switch is for a public host: it is looked up directly (and the test refuses the lookup)
            assertEquals(BridgeWhy.UNREACHABLE, assertIs<BridgeBroadcast.Failed>(RelayBridge(switched, clear).broadcast(rawHex, txid)).why)
            assertEquals(listOf("bridge.test.invalid"), rec.lookups.toList())
            // an onion is still blocked with the switch on
            val before = rec.lookups.size
            assertEquals(BridgeBroadcast.Failed(BridgeWhy.NO_ROUTE), RelayBridge(switched, Endpoint.parse("http://$onion")).broadcast(rawHex, txid))
            assertEquals(before, rec.lookups.size)
            assertTrue(rec.connects.isEmpty())
        }
        assertTrue(bridge.seen.isEmpty())
    }

    @Test
    fun `a public https bridge is reached through Tor by name, with a verified certificate`() {
        val bridge = FakeBridge(txid)
        LoopbackServer.tls { s -> bridge.serve(s) }.use { tls ->
            val tor = FakeSocks(relayTo = tls.port)
            tor.server.use {
                val trusted = Transport(tor = { tor.proxy }, trustManagers = LoopbackServer.trustingTestCert(), gate = NetworkGate.OPEN)
                val ep = Endpoint.parse("https://tls.test.invalid")
                assertEquals(BridgeBroadcast.Accepted(3), RelayBridge(trusted, ep).broadcast(rawHex, txid))
                assertEquals(listOf(Triple(3, "tls.test.invalid", 443)), tor.targets.toList())
                assertEquals(setOf("bridge"), tor.credentials.map { it.second }.toSet())
                // the platform does not trust the test certificate: refused, and nothing was posted
                val posts = bridge.posts().size
                val untrusted = RelayBridge(Transport(tor = { tor.proxy }, gate = NetworkGate.OPEN), ep).broadcast(rawHex, txid)
                assertEquals(BridgeWhy.UNREACHABLE, assertIs<BridgeBroadcast.Failed>(untrusted).why)
                assertEquals(posts, bridge.posts().size)
            }
        }
    }

    // ---- headers

    private fun headerJsonCases(): List<Pair<String, (LinkedHashMap<String, Any?>) -> Unit>> = listOf(
        "a height that is text" to { f -> f["height"] = "5" },
        "a negative height" to { f -> f["height"] = -1L },
        "a version that is text" to { f -> f["version"] = "536870912" },
        "a timestamp as a date" to { f -> f["timestamp"] = "2026-01-01T00:00:00Z" },
        "a nonce above 32 bits" to { f -> f["nonce"] = 0x1_0000_0000L },
        "a negative nonce" to { f -> f["nonce"] = -5L },
        "bits as hex text" to { f -> f["bits"] = "%08x".format(f["bits"] as Long) },
        "bits that are not hex" to { f -> f["bits"] = "zzzzzzzz" },
        "a version above the signed 32-bit range" to { f -> f["version"] = 0x8000_0000L },
        "a height of zero" to { f -> f["height"] = 0L },
        "bits as a list" to { f -> f["bits"] = listOf(1L) },
        "a hash of the wrong length" to { f -> f["hash"] = "ab".repeat(31) },
        "a hash that is a number" to { f -> f["hash"] = 7L },
        "a merkle root that is not hex" to { f -> f["merkleRoot"] = "zz".repeat(32) },
        "a missing prevHash" to { f -> f.remove("prevHash") },
        "a missing nonce" to { f -> f.remove("nonce") },
        "a hash that is not this header's" to { f -> f["hash"] = "cd".repeat(32) },
        "a merkle root changed after the hash was made" to { f -> f["merkleRoot"] = "11".repeat(32) },
        "a nonce changed after the hash was made" to { f -> f["nonce"] = (f["nonce"] as Long) + 1 },
    )

    @Test
    fun `a header is refused unless every field has the type and the fields hash to the claimed hash`() {
        val h = chain(1).single()
        val bridge = FakeBridge()
        bridge.headers = listOf(h)
        val good = bridge.headerJson(1, h)
        val parsed = BridgeHeaders.parse(good)
        assertEquals(1, parsed.height)
        assertContentEquals(h.raw, parsed.header.raw)
        // upper-case hashes read just the same
        val alt = good.replace(h.hashHex(), h.hashHex().uppercase())
        assertContentEquals(h.raw, BridgeHeaders.parse(alt).header.raw)
        for ((name, edit) in headerJsonCases()) {
            bridge.tamper = { _, f -> edit(f) }
            assertFailsWith<IOException>(name) { BridgeHeaders.parse(bridge.headerJson(1, h)) }
        }
        for (text in listOf("", "[]", "null", "{", "{\"height\":1}", "12345",
            good.replace("\"version\":${h.version}", "\"version\":1.5"), good.replace("\"nonce\":${h.nonce}", "\"nonce\":1e3"))) {
            assertFailsWith<IOException>(text) { BridgeHeaders.parse(text) }
        }
        assertFailsWith<IOException> { BridgeHeaders.parse(good.replace("{", "{\"height\":2,")) }   // a repeated key
    }

    @Test
    fun `the exact shape the Sable bridge sends is read, tip and header, and rebuilt into the 80 bytes`() {
        val h = chain(1).single()
        val display = { b: ByteArray -> Hex.encode(b.reversedArray()) }
        // written by hand from the bridge's chain routes: fields in its order, hashes in display order, bits a number,
        // version a signed number; the tip answer adds validatedAt and peers
        val view = "\"height\":812345,\"hash\":\"${h.hashHex()}\",\"merkleRoot\":\"${display(h.merkleRoot)}\"," +
            "\"prevHash\":\"${display(h.prevHash)}\",\"timestamp\":${h.time},\"bits\":${h.bits},\"nonce\":${h.nonce}," +
            "\"version\":${h.version.toInt()}"
        for (text in listOf("{$view}", "{$view,\"validatedAt\":1780000000000,\"peers\":4}")) {
            val got = BridgeHeaders.parse(text)
            assertEquals(812345, got.height)
            assertContentEquals(h.raw, got.header.raw)
        }
        // bits as the compact number is the only form; the same header with hex text is refused
        assertFailsWith<IOException> { BridgeHeaders.parse("{$view}".replace("\"bits\":${h.bits}", "\"bits\":\"%08x\"".format(h.bits))) }
    }

    @Test
    fun `the header sync takes the chain from the bridge as a source, over the bridge credential only`() {
        val served = chain(300)
        val bridge = FakeBridge()
        bridge.headers = served
        withBridge(bridge) { b, tor, _ ->
            assertEquals(BridgeProbe.Headers(300), b.probe())
            val store = Chain.REGTEST.startStore()
            val feed = b.headerFeed()
            val r = HeaderSync.catchUpAny(store, listOf(feed), now)
            assertEquals(300, store.tipHeight)
            assertContentEquals(served.last().raw, store.tip.raw)
            assertTrue(r.result.changed && r.failed.isEmpty(), r.notes.toString())
            assertTrue(feed.bytesRead > 0)
            assertEquals(setOf("bridge"), tor.credentials.map { it.second }.toSet())
            assertEquals(setOf(onion), tor.targets.map { it.second }.toSet())
            // the next pass starts a few headers below the tip and finds nothing new
            val again = HeaderSync.catchUpAny(store, listOf(feed), now)
            assertFalse(again.result.changed)
        }
    }

    @Test
    fun `the bridge is one more source under the same rules, a chain with less work is ignored`() {
        val good = chain(60)
        val lighterFork = chain(49, from = good[9], tag = 500)           // valid, linked, built from block 10, ends at 59
        val bridge = FakeBridge()
        bridge.headers = good.take(10) + lighterFork
        withBridge(bridge) { b, _, _ ->
            val store = Chain.REGTEST.startStore()
            store.offer(1, good, now)
            assertEquals(60, store.tipHeight)
            val r = HeaderSync.catchUpAny(store, listOf(b.headerFeed()), now)
            assertEquals(60, store.tipHeight)
            assertContentEquals(good.last().raw, store.tip.raw)
            assertFalse(r.result.changed)
            assertTrue(r.result.lighter, "the lighter chain was left and said so: ${r.notes}")
        }
        // a heavier chain from the bridge is taken
        val heavier = good.take(30) + chain(50, from = good[29], tag = 900)
        bridge.headers = heavier
        withBridge(bridge) { b, _, _ ->
            val store = Chain.REGTEST.startStore()
            store.offer(1, good, now)
            val r = HeaderSync.catchUpAny(store, listOf(b.headerFeed()), now)
            assertEquals(80, store.tipHeight)
            assertContentEquals(heavier.last().raw, store.tip.raw)
            assertTrue(r.result.reorganized)
        }
    }

    @Test
    fun `a header that does not hash to its claimed hash is refused and moves nothing`() {
        val served = chain(30)
        val bridge = FakeBridge()
        bridge.headers = served
        bridge.tamper = { height, f -> if (height == 17) f["hash"] = "cd".repeat(32) }
        withBridge(bridge) { b, _, _ ->
            val store = Chain.REGTEST.startStore()
            val e = assertFailsWith<IOException> { HeaderSync.catchUpAny(store, listOf(b.headerFeed()), now) }
            assertTrue(e.message!!.contains("does not hash"), e.message)
            assertEquals(0, store.tipHeight, "nothing from a batch with a bad header is taken")
            // the tip itself lying is told at the probe
            bridge.tamper = { _, f -> f["hash"] = "cd".repeat(32) }
            assertEquals(BridgeWhy.BAD_ANSWER, assertIs<BridgeProbe.Failed>(b.probe()).why)
        }
    }

    @Test
    fun `a header without proof of work is refused by the store like any source's`() {
        val good = chain(10)
        val weak = mine(good.last(), 77, wantPow = false)
        val bridge = FakeBridge()
        bridge.headers = good + weak
        withBridge(bridge) { b, _, _ ->
            val store = Chain.REGTEST.startStore()
            val e = assertFailsWith<IOException> { HeaderSync.catchUpAny(store, listOf(b.headerFeed()), now) }
            assertTrue(e.message!!.contains("proof-of-work"), e.message)
            assertEquals(0, store.tipHeight)
        }
    }

    @Test
    fun `a bridge that answers 404 to the header endpoints is broadcast-only and Test says so`() {
        val bridge = FakeBridge(txid)
        bridge.serveHeaders = false
        withBridge(bridge) { b, _, _ ->
            assertEquals(BridgeProbe.BroadcastOnly, b.probe())
            assertEquals(BridgeBroadcast.Accepted(3), b.broadcast(rawHex, txid))
            val settings = NetworkSettings()
            settings.setBridge("http://$onion")
            assertTrue(settings.bridgeServesHeaders, "not known yet: asked")
            settings.noteProbe(settings.bridge!!, BridgeProbe.BroadcastOnly)
            assertFalse(settings.bridgeServesHeaders, "a broadcast-only bridge is not asked for headers")
            val feed = b.headerFeed()
            assertFailsWith<IOException> { feed.tipHeight() }
        }
        // the tip endpoint answers but the header by height does not
        val half = FakeBridge()
        half.headers = chain(5)
        half.heightNotFound = true
        withBridge(half) { b, _, _ -> assertEquals(BridgeProbe.BroadcastOnly, b.probe()) }
    }

    // ---- the setting

    @Test
    fun `the bridge is stored with the network settings, is off by default, and the switch is not stored`() {
        val files = MemoryFiles()
        val a = NetworkSettings(store = FileNetworkStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(keys)))
        assertNull(a.bridge)
        assertIs<BridgeUrl.Result.Refused>(a.setBridge("http://bridge.example.org"))
        assertNull(a.bridge)
        assertNull(files.read("settings/network"), "a refused address is not stored")
        assertIs<BridgeUrl.Result.Ok>(a.setBridge("https://bridge.example.org"))
        a.withoutTor = true
        assertEquals("https://bridge.example.org", NetworkSettings(store = FileNetworkStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(keys))).bridge?.display())
        assertFalse(NetworkSettings(store = FileNetworkStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(keys))).withoutTor)
        assertFalse(String(files.read("settings/network")!!).contains("withoutTor"))
        a.removeBridge()
        assertNull(NetworkSettings(store = FileNetworkStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(keys))).bridge)
        // a stored address that no longer passes the rules is dropped, and so is a damaged file
        files.write("settings/network", "{\"v\":1,\"bridge\":\"http://bridge.example.org\"}".toByteArray())
        assertNull(NetworkSettings(store = FileNetworkStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(keys))).bridge)
        files.write("settings/network", "{\"v\":2,\"bridge\":\"https://bridge.example.org\"}".toByteArray())
        assertNull(NetworkSettings(store = FileNetworkStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(keys))).bridge)
        files.write("settings/network", "garbage".toByteArray())
        assertNull(NetworkSettings(store = FileNetworkStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(keys))).bridge)
    }

    @Test
    fun `the settings screen state adds, tests and removes`() {
        val settings = NetworkSettings(store = MemoryNetworkStore())
        val asked = ArrayList<String>()
        val vm = BridgeViewModel(settings) { ep -> asked += ep.display(); BridgeProbe.Headers(42) }
        assertNull(vm.state.saved)
        vm.edit("http://bridge.example.org"); vm.add()
        assertEquals(BridgeUrl.Problem.PLAIN_HTTP, vm.state.problem)
        assertNull(settings.bridge)
        vm.test()
        assertEquals(BridgeUrl.Problem.PLAIN_HTTP, vm.state.problem)
        assertTrue(asked.isEmpty(), "nothing is asked of an address that is refused")
        vm.edit("https://bridge.example.org"); vm.test()
        assertEquals(BridgeTest.Done(BridgeProbe.Headers(42)), vm.state.test)
        assertNull(settings.bridge, "Test does not add")
        vm.add()
        assertEquals("https://bridge.example.org", vm.state.saved)
        vm.test()
        assertEquals(listOf("https://bridge.example.org", "https://bridge.example.org"), asked)
        assertEquals(BridgeProbe.Headers(42), settings.bridgeProbe)
        vm.remove()
        assertNull(vm.state.saved); assertNull(settings.bridge); assertNull(settings.bridgeProbe)
    }
}
