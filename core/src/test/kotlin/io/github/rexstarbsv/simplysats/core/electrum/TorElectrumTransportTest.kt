// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.FakeSocks
import io.github.rexstarbsv.simplysats.core.LookupRecorder
import io.github.rexstarbsv.simplysats.core.LoopbackServer
import io.github.rexstarbsv.simplysats.core.TorGroups
import io.github.rexstarbsv.simplysats.core.TorProxy
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Random
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import io.github.rexstarbsv.simplysats.core.Endpoint as WalletEndpoint

class TorElectrumTransportTest {

    private fun onion(i: Int) = WalletEndpoint.onionFor(ByteArray(32) { (i * 7 + 1 + it).toByte() })
    private val version = """{"jsonrpc":"2.0","id":1,"method":"server.version","params":["t","1.4"]}""".toByteArray()
    private val honest = FakeServer(World().seal())
    private fun token(c: Char) = c.toString().repeat(32)
    private fun echo() = { _: String, _: Int, s: java.net.Socket -> serveElectrum(honest, s) }

    @Test
    fun `a line goes through Tor by name, on the circuit's own credential, and the name is never looked up here`() {
        PoolSocks(serve = echo()).use { tor ->
            val t = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
            val ep = Endpoint(onion(1), 50001, tls = false)
            LookupRecorder.during { rec ->
                t.open(ep, Circuit(Traffic.LOOKUP, token('a'))).use { conn ->
                    assertTrue(String(conn.exchange(version, 5_000, 10_000)).contains("FakeX"))
                }
                assertTrue(rec.lookups.isEmpty(), "looked up: ${rec.lookups}")
            }
            assertEquals(listOf(Triple(3, onion(1), 50001)), tor.targets.toList())
            assertEquals(listOf(FakeSocks.SECRET to TorGroups.circuitKey("LOOKUP", token('a'))), tor.credentials.toList())
            assertEquals(0, t.liveCircuits)
        }
    }

    @Test
    fun `every token is a circuit of its own, and a kind never shares one with another`() {
        val a = TorGroups.circuitKey("LOOKUP", token('a'))
        assertEquals(a, TorGroups.circuitKey("LOOKUP", token('a')))
        assertNotEquals(a, TorGroups.circuitKey("LOOKUP", token('b')))
        assertNotEquals(a, TorGroups.circuitKey("RESTORE", token('a')))
        assertTrue(Regex("lookup:[0-9a-f]{16}").matches(a))
        assertTrue(!a.contains(token('a')))
        assertFailsWith<IllegalArgumentException> { TorGroups.circuitKey("LOOKUP", "short") }
        PoolSocks(serve = echo()).use { tor ->
            val t = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
            val ep = Endpoint(onion(2), 50001, tls = false)
            for (c in listOf(Circuit(Traffic.LOOKUP, token('a')), Circuit(Traffic.LOOKUP, token('a')),
                             Circuit(Traffic.LOOKUP, token('b')), Circuit(Traffic.RESTORE, token('a')))) {
                t.open(ep, c).use { it.exchange(version, 5_000, 10_000) }
            }
            val keys = tor.credentials.map { it.second }
            assertEquals(3, keys.toSet().size)
            assertEquals(keys[0], keys[1])
        }
    }

    @Test
    fun `TLS to a clearnet server is verified, the certificate and the name`() {
        LoopbackServer.tls { s -> serveElectrum(honest, s) }.use { tls ->
            val tor = FakeSocks(relayTo = tls.port)
            tor.server.use {
                val trusted = TorElectrumTransport({ tor.proxy }, trustManagers = LoopbackServer.trustingTestCert(), gate = NetworkGate.OPEN)
                trusted.open(Endpoint("tls.test.invalid", 50002), Circuit(Traffic.LOOKUP, token('c'))).use { conn ->
                    assertTrue(String(conn.exchange(version, 5_000, 10_000)).contains("FakeX"))
                }
                assertEquals(listOf(Triple(3, "tls.test.invalid", 50002)), tor.targets.toList())
                val wrongName = assertFailsWith<Transport.Unreachable> {
                    trusted.open(Endpoint("other.test.invalid", 50002), Circuit(Traffic.LOOKUP, token('d')))
                }
                assertEquals("could not reach lookup: its certificate could not be verified", wrongName.message)
                val untrusted = assertFailsWith<Transport.Unreachable> {
                    TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN).open(Endpoint("tls.test.invalid", 50002), Circuit(Traffic.LOOKUP, token('e')))
                }
                assertEquals("could not reach lookup: its certificate could not be verified", untrusted.message)
                assertEquals(0, trusted.liveCircuits)
            }
        }
    }

    @Test
    fun `only host names are connected to, never a local name or an address`() {
        val t = TorElectrumTransport({ null }, gate = NetworkGate.OPEN)
        NetRecorder.during { rec ->
            for (host in listOf("127.0.0.1", "192.168.1.5", "localhost", "printer.local", "0x7f.1", "10.0.0.1")) {
                val e = assertFailsWith<Transport.Unreachable>(host) { t.open(Endpoint(host, 50002), Circuit(Traffic.LOOKUP, token('f'))) }
                assertEquals("could not reach lookup: the server's address is not one this wallet connects to", e.message)
            }
            assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty())
        }
    }

    @Test
    fun `with Tor down nothing leaves, and only the switch lets a connection go direct`() {
        val clear = Endpoint("electrum.test.invalid", 50002)
        val c = Circuit(Traffic.LOOKUP, token('g'))
        NetRecorder.during { rec ->
            assertFailsWith<Transport.EgressBlocked> { TorElectrumTransport({ null }, gate = NetworkGate.OPEN).open(clear, c) }
            assertFailsWith<Transport.EgressBlocked> { TorElectrumTransport({ null }, gate = NetworkGate.OPEN).open(Endpoint(onion(3), 50001, false), c) }
            assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty(), "bytes left with the switch off: ${rec.connects} ${rec.lookups}")
            val switched = TorElectrumTransport({ null }, allowances = { Transport.Allowances(clearnetLinking = true) }, gate = NetworkGate.OPEN)
            assertFailsWith<Transport.Unreachable> { switched.open(clear, c) }
            assertEquals(listOf("electrum.test.invalid"), rec.lookups.toList())
            assertEquals(0, switched.liveCircuits)
        }
    }

    @Test
    fun `an exchange is cut at its timeout, even when the server drips`() {
        PoolSocks(serve = { _, _, s ->
            val inp = s.getInputStream()
            while (inp.read() != '\n'.code) Unit
            val out = s.getOutputStream()
            try { while (true) { out.write('x'.code); out.flush(); Thread.sleep(100) } } catch (e: IOException) { }
        }).use { tor ->
            val t = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
            t.open(Endpoint(onion(4), 50001, false), Circuit(Traffic.LOOKUP, token('h'))).use { conn ->
                val began = System.nanoTime()
                assertFailsWith<SocketTimeoutException> { conn.exchange(version, 600, 1_000_000) }
                val took = (System.nanoTime() - began) / 1_000_000
                assertTrue(took in 500..2_500, "took $took ms")
                assertFailsWith<IOException> { conn.exchange(version, 600, 1_000) }
            }
        }
        PoolSocks(serve = { _, _, s -> s.getInputStream().read(); Thread.sleep(3_000) }).use { tor ->
            val t = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
            t.open(Endpoint(onion(4), 50001, false), Circuit(Traffic.LOOKUP, token('i'))).use { conn ->
                assertFailsWith<SocketTimeoutException> { conn.exchange(version, 300, 1_000) }
            }
        }
    }

    @Test
    fun `a reply line is held to the byte cap, and a request is one line`() {
        var reply = ByteArray(0)
        PoolSocks(serve = { _, _, s ->
            val inp = s.getInputStream()
            var open = true
            while (open) {
                var b = inp.read()
                while (b >= 0 && b != '\n'.code) b = inp.read()
                if (b < 0) open = false else { s.getOutputStream().write(reply); s.getOutputStream().flush() }
            }
        }).use { tor ->
            val t = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
            t.open(Endpoint(onion(5), 50001, false), Circuit(Traffic.LOOKUP, token('j'))).use { conn ->
                reply = ByteArray(1000) { 'a'.code.toByte() } + byteArrayOf('\n'.code.toByte())
                assertEquals(1000, conn.exchange(version, 5_000, 1000).size)
                reply = ByteArray(1001) { 'a'.code.toByte() } + byteArrayOf('\n'.code.toByte())
                assertFailsWith<LimitExceeded> { conn.exchange(version, 5_000, 1000) }
            }
            t.open(Endpoint(onion(5), 50001, false), Circuit(Traffic.LOOKUP, token('k'))).use { conn ->
                reply = ByteArray(50_000) { 'a'.code.toByte() }
                assertFailsWith<LimitExceeded> { conn.exchange(version, 5_000, 1000) }
            }
            t.open(Endpoint(onion(5), 50001, false), Circuit(Traffic.LOOKUP, token('l'))).use { conn ->
                assertFailsWith<IOException> { conn.exchange("a\nb".toByteArray(), 5_000, 1000) }
            }
            assertEquals(0, t.liveCircuits)
        }
    }

    @Test
    fun `the proxy's answer is not a refusal to hide - a refused or dead proxy is Unreachable, and frees its slot`() {
        FakeSocks(reply = 0x05).server.use { server ->
            val t = TorElectrumTransport({ TorProxy(server.port, FakeSocks.SECRET) }, gate = NetworkGate.OPEN)
            val e = assertFailsWith<Transport.Unreachable> { t.open(Endpoint(onion(6), 50001, false), Circuit(Traffic.LOOKUP, token('m'))) }
            assertEquals(0x05, e.socksCode)
            assertEquals(0, t.liveCircuits)
        }
        val dead = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val t = TorElectrumTransport({ TorProxy(dead, FakeSocks.SECRET) }, gate = NetworkGate.OPEN)
        assertFailsWith<Transport.Unreachable> { t.open(Endpoint(onion(6), 50001, false), Circuit(Traffic.LOOKUP, token('n'))) }
        assertEquals(0, t.liveCircuits)
    }

    @Test
    fun `closing a connection through Tor resets the loopback socket, so the shim ends the stream at once`() {
        val outcome = java.util.concurrent.atomic.AtomicReference<String>()
        val ended = java.util.concurrent.CountDownLatch(1)
        PoolSocks(serve = { _, _, s ->
            outcome.set(try { if (s.getInputStream().read() < 0) "fin" else "data" } catch (e: java.net.SocketException) { "reset" })
            ended.countDown()
        }).use { tor ->
            val t = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
            t.open(Endpoint(onion(8), 50001, tls = false), Circuit(Traffic.LOOKUP, token('r'))).close()
            assertTrue(ended.await(5, TimeUnit.SECONDS), "the shim side never saw the close")
            assertEquals("reset", outcome.get())
            assertEquals(0, t.liveCircuits)
        }
    }

    // The lookup engine can plan more circuit tokens in one pass than the shim has per-identity groups (11).

    private class Net(operators: Int, perBucket: Int, leaseLagMs: Long = 0) {
        val hosts = List(operators) { onion(it + 10) }
        val world = World().also { w -> Sample.receive(6).forEachIndexed { i, a -> w.pay(a, 1_000L + i, 100 + i) } }.seal()
        val servers = hosts.associateWith { FakeServer(world) }
        val tor = PoolSocks(leaseLagMs = leaseLagMs, serve = { host, _, s -> serveElectrum(servers.getValue(host), s) })
        val ops = hosts.mapIndexed { i, h -> Operator("op$i", listOf(Endpoint(h, 50001, false))) }
        val spreader = Spreader(ops, Sample.SECRET, SpreadConfig(maxBuckets = 4, minGapMs = 0, maxGapMs = 0), Random(5))
        val addresses = Sample.receive(60) + Sample.change(60)

        private fun onion(i: Int) = WalletEndpoint.onionFor(ByteArray(32) { (i * 7 + 1 + it).toByte() })

        fun engine(t: ElectrumTransport) =
            LookupEngine(t, spreader, EngineConfig(jitterMinMs = 0, jitterMaxMs = 0), { 0L }, { }, Random(9))
    }

    @Test
    fun `a pass with more circuits than the shim has groups neither fails nor shares a circuit`() {
        val net = Net(operators = 6, perBucket = 2)
        net.tor.use { tor ->
            val t = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
            val report = net.engine(t).lookup(net.addresses, Purpose.ROUTINE)
            val circuits = tor.credentials.size
            assertTrue(circuits >= 20, "only $circuits circuits")
            assertTrue(circuits > 11, "the pass must need more circuits than the shim's 11 per-identity groups")
            assertTrue(report.complete, "the pass is incomplete")
            assertEquals(0, tor.refusals.get())
            assertEquals(circuits, tor.credentials.map { it.second }.toSet().size, "two connections shared a circuit")
            assertTrue(tor.created.get() > 11)
            assertEquals(0, t.liveCircuits)
            for (a in net.addresses) assertEquals(1, report.answers.getValue(a).size)
            tor.server.assertServed()
        }
    }

    @Test
    fun `the live-circuit limit stays below the shim's per-identity groups`() {
        val pool = java.io.File("../tor-shim/src/pool.rs").readText()
        fun const(name: String) = Regex("pub const $name: usize = (\\d+);").find(pool)!!.groupValues[1].toInt()
        val perIdentity = const("MAX_GROUPS") - const("RESERVED_SHARED")
        assertEquals(11, perIdentity)
        assertTrue(TorElectrumTransport.MAX_LIVE_CIRCUITS < perIdentity)
    }

    @Test
    fun `callers past the live-circuit limit wait for a free one and are never refused`() {
        PoolSocks(serve = echo()).use { tor ->
            val t = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
            val pool = Executors.newFixedThreadPool(16)
            val failures = java.util.Collections.synchronizedList(ArrayList<Throwable>())
            val tasks = (0 until 16).map { i ->
                pool.submit {
                    try {
                        t.open(Endpoint(onion(7), 50001, false), Circuit(Traffic.LOOKUP, token('A' + i))).use { c ->
                            c.exchange(version, 45_000, 45_000)
                            Thread.sleep(150)
                        }
                    } catch (e: Throwable) { failures += e }
                }
            }
            tasks.forEach { it.get(60, TimeUnit.SECONDS) }
            pool.shutdown()
            assertEquals(emptyList(), failures.toList())
            assertTrue(tor.maxBusy <= TorElectrumTransport.MAX_LIVE_CIRCUITS + 1, "busy ${tor.maxBusy}") // the test server notices a close a moment after the client frees its slot
            assertEquals(0, tor.refusals.get())
            assertEquals(16, tor.credentials.map { it.second }.toSet().size)
            assertEquals(0, t.liveCircuits)
        }
    }

    @Test
    fun `a group the shim still holds after its stream ended is waited out with the same token`() {
        val net = Net(operators = 1, perBucket = 1, leaseLagMs = 400)
        net.tor.use { tor ->
            val t = TorElectrumTransport({ tor.proxy }, poolFullPauseMs = 200, poolFullRetries = 6, gate = NetworkGate.OPEN)
            val ep = net.ops[0].endpoints[0]
            val first = (0 until 10).map { t.open(ep, Circuit(Traffic.LOOKUP, token('a' + it))) }
            first.forEach { it.exchange(version, 5_000, 10_000); it.close() }
            for (i in 0 until 4) {
                t.open(ep, Circuit(Traffic.LOOKUP, token('p' + i))).use { it.exchange(version, 5_000, 10_000) }
            }
            assertTrue(tor.refusals.get() >= 1, "the shim never refused, so the retry was not exercised")
            val keys = tor.credentials.map { it.second }
            assertTrue(keys.size > keys.toSet().size, "the refused token was asked again")
            assertEquals(14, keys.toSet().size)
        }
    }

    // Spec 7: no byte leaves the device except through the SOCKS proxy, unless the user switched Tor off in Network settings.

    @Test
    fun `a whole pass sends nothing but to the SOCKS proxy`() {
        val net = Net(operators = 3, perBucket = 4)
        net.tor.use { tor ->
            NetRecorder.during { rec ->
                val t = TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN)
                val report = net.engine(t).lookup(net.addresses.take(40), Purpose.ROUTINE)
                assertTrue(report.complete)
                assertTrue(rec.connects.isNotEmpty())
                assertEquals(setOf("127.0.0.1:${tor.server.port}"), rec.connects.toSet())
                assertTrue(rec.lookups.isEmpty(), "names looked up here: ${rec.lookups}")
            }
            assertTrue(tor.targets.all { it.first == 3 && it.second in net.hosts })
        }
    }

    @Test
    fun `with Tor down and the switch off a pass sends nothing at all, and reports itself incomplete`() {
        val net = Net(operators = 3, perBucket = 4)
        net.tor.use { tor ->
            NetRecorder.during { rec ->
                val t = TorElectrumTransport({ null }, gate = NetworkGate.OPEN)
                val report = net.engine(t).lookup(net.addresses.take(40), Purpose.ROUTINE)
                assertTrue(!report.complete)
                assertTrue(report.answers.values.flatten().all { it is OperatorAnswer.Failed })
                assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty())
            }
            assertEquals(0, tor.server.connections.get())
        }
    }
}
