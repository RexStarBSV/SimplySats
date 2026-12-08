// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.FakeSocks
import io.github.rexstarbsv.simplysats.core.LoopbackServer
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PinningTest {

    private val version = """{"jsonrpc":"2.0","id":1,"method":"server.version","params":["t","1.4"]}""".toByteArray()
    private val honest = FakeServer(World().seal())
    private fun token(c: Char) = c.toString().repeat(32)
    private val rightPin: String by lazy {
        val ks = KeyStore.getInstance("PKCS12")
        LoopbackServer::class.java.getResourceAsStream("/tls/test-server.p12")!!.use { ks.load(it, "testpass".toCharArray()) }
        PinnedTrust.pinOf(ks.getCertificate(ks.aliases().toList().first()) as X509Certificate)
    }
    private val wrongPin = "00".repeat(32)

    private fun reach(transport: (FakeSocks) -> TorElectrumTransport, endpoint: Endpoint, c: Char) =
        LoopbackServer.tls { s -> serveElectrum(honest, s) }.use { tls ->
            val tor = FakeSocks(relayTo = tls.port)
            tor.server.use { transport(tor).open(endpoint, Circuit(Traffic.LOOKUP, token(c))).use { it.exchange(version, 5_000, 10_000) } }
        }

    @Test
    fun `a pinned endpoint with the right key is accepted, with no chain check and whatever the name`() {
        // The platform's own trust does not know the test certificate, and the name is not the certificate's.
        val reply = reach({ TorElectrumTransport({ it.proxy }, gate = NetworkGate.OPEN) }, Endpoint("not-the-certificate-name.test.invalid", 50002, pins = listOf(rightPin)), 'a')
        assertTrue(String(reply).contains("FakeX"))
    }

    @Test
    fun `one right pin among several is enough, in either case`() {
        val reply = reach({ TorElectrumTransport({ it.proxy }, gate = NetworkGate.OPEN) },
            Endpoint("pinned.test.invalid", 50002, pins = listOf(wrongPin, rightPin.uppercase())), 'b')
        assertTrue(String(reply).contains("FakeX"))
    }

    @Test
    fun `a wrong key is refused with its own error, even when the chain and the name are valid`() {
        LoopbackServer.tls { s -> serveElectrum(honest, s) }.use { tls ->
            val tor = FakeSocks(relayTo = tls.port)
            tor.server.use {
                val valid = TorElectrumTransport({ tor.proxy }, trustManagers = LoopbackServer.trustingTestCert(), gate = NetworkGate.OPEN)
                // Unpinned, this very connection is accepted: the chain and the name are good.
                valid.open(Endpoint("tls.test.invalid", 50002), Circuit(Traffic.LOOKUP, token('c'))).use { it.exchange(version, 5_000, 10_000) }
                val e = assertFailsWith<Transport.PinMismatch> {
                    valid.open(Endpoint("tls.test.invalid", 50002, pins = listOf(wrongPin)), Circuit(Traffic.LOOKUP, token('d')))
                }
                assertEquals("could not reach lookup: its certificate does not match the pinned key", e.message)
                assertEquals(0, valid.liveCircuits)
            }
        }
    }

    @Test
    fun `an endpoint without pins is unchanged, self-signed refused and a trusted chain accepted`() {
        LoopbackServer.tls { s -> serveElectrum(honest, s) }.use { tls ->
            val tor = FakeSocks(relayTo = tls.port)
            tor.server.use {
                val untrusted = assertFailsWith<Transport.Unreachable> {
                    TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN).open(Endpoint("tls.test.invalid", 50002), Circuit(Traffic.LOOKUP, token('e')))
                }
                assertFalse(untrusted is Transport.PinMismatch)
                assertEquals("could not reach lookup: its certificate could not be verified", untrusted.message)
                val trusted = TorElectrumTransport({ tor.proxy }, trustManagers = LoopbackServer.trustingTestCert(), gate = NetworkGate.OPEN)
                trusted.open(Endpoint("tls.test.invalid", 50002), Circuit(Traffic.LOOKUP, token('f'))).use {
                    assertTrue(String(it.exchange(version, 5_000, 10_000)).contains("FakeX"))
                }
                val wrongName = assertFailsWith<Transport.Unreachable> {
                    trusted.open(Endpoint("other.test.invalid", 50002), Circuit(Traffic.LOOKUP, token('g')))
                }
                assertEquals("could not reach lookup: its certificate could not be verified", wrongName.message)
            }
        }
    }

    @Test
    fun `a pin mismatch counts as a bad source in a lookup and the operator is flagged`() {
        val rig = Rig(World().seal(), operatorCount = 3)
        val bad = rig.operators[1]
        val net = object : ElectrumTransport {
            override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection =
                if (endpoint.host == "op1.invalid") throw Transport.PinMismatch("lookup") else rig.net.open(endpoint, circuit)
        }
        val engine = LookupEngine(net, rig.spreader, EngineConfig(), { rig.clock.ms }, { rig.clock.ms += it }, Random(12), null)
        val addr = rig.addressFor(1)
        val r = engine.lookup(listOf(addr), Purpose.ROUTINE)
        assertEquals(setOf(bad.id), r.flagged)
        val a = r.answers.getValue(addr).single()
        assertIs<OperatorAnswer.Failed>(a)
        assertEquals(FailReason.PIN_MISMATCH, a.reason)
    }

    @Test
    fun `a mismatch on one endpoint is not hidden by a later endpoint that is only unreachable`() {
        val a = Endpoint("a.invalid", 50002, pins = listOf(rightPin))
        val b = Endpoint("b.invalid", 50002)
        val op = Operator("x", listOf(a, b))
        val net = object : ElectrumTransport {
            override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection =
                if (endpoint == a) throw Transport.PinMismatch("lookup") else throw java.io.IOException("down")
        }
        val clock = FakeClock()
        val engine = LookupEngine(net, Spreader(listOf(op, Operator("y", listOf(Endpoint("y.invalid", 50002)))), Sample.SECRET, SpreadConfig(), Random(1)),
            EngineConfig(), { clock.ms }, { clock.ms += it }, Random(2), null)
        val addr = Sample.receive(40).first { engine.spreader.primary(it).id == "x" }
        assertTrue("x" in engine.lookup(listOf(addr), Purpose.ROUTINE).flagged)
    }

    @Test
    fun `the api-sv hosts are endpoints of the satoshi-io operator, carry the measured pins, and nothing else is pinned`() {
        assertTrue(BuiltInOperators.mainnet.none { it.id == "api-sv" }, "api.sv is not an independent operator")
        val op = BuiltInOperators.mainnet.single { it.id == "satoshi-io" }
        assertEquals(
            mapOf(
                "electrum.api.sv" to listOf("70ded2ee13d587e7a371d02a85c56451987155db3f312cb827c1b09f93f2d77b"),
                "neptune.api.sv" to listOf("397ab30438dc76e05a493ae909256cf83739fa7dfa0541e26797170c39ae025e"),
            ),
            op.endpoints.filter { it.pins.isNotEmpty() }.associate { it.host to it.pins },
        )
        assertTrue(op.endpoints.all { it.port == 50002 && it.tls })
        assertEquals(setOf("sv.satoshi.io", "sv2.satoshi.io", "sv3.satoshi.io", "sv.electrumr.sv", "sv2.electrumr.sv"), op.endpoints.filter { it.pins.isEmpty() }.map { it.host }.toSet())
        assertTrue(BuiltInOperators.mainnet.filter { it.id != "satoshi-io" }.all { o -> o.endpoints.all { it.pins.isEmpty() } })
    }

    @Test
    fun `endpoint pins are checked, lower-cased, and need TLS`() {
        assertEquals(listOf(rightPin), Endpoint("a.test.invalid", 50002, pins = listOf(rightPin.uppercase(), rightPin)).pins)
        assertFailsWith<IllegalArgumentException> { Endpoint("a.test.invalid", 50002, pins = listOf("abcd")) }
        assertFailsWith<IllegalArgumentException> { Endpoint("a.test.invalid", 50002, pins = listOf("zz".repeat(32))) }
        assertFailsWith<IllegalArgumentException> { Endpoint("a.test.invalid", 50001, tls = false, pins = listOf(rightPin)) }
        assertTrue(Endpoint("a.test.invalid", 50002).pins.isEmpty())
    }

    @Test
    fun `a user server takes an optional pin, never learns one by itself`() {
        fun ok(address: String, pin: String = "") = assertIs<UserServer.Result.Ok>(UserServer.parse(address, pin)).endpoint
        val plain = ok("electrum.example.org")
        assertEquals(50002, plain.port); assertTrue(plain.tls && plain.pins.isEmpty())
        val pinned = ok("ssl://electrum.example.org:50004", "SHA256:" + rightPin.chunked(2).joinToString(":").uppercase())
        assertEquals(listOf(rightPin), pinned.pins); assertEquals(50004, pinned.port)
        assertEquals(listOf(rightPin), ok("electrum.example.org", " $rightPin ").pins)
        val onion = io.github.rexstarbsv.simplysats.core.Endpoint.onionFor(ByteArray(32) { (it + 3).toByte() })
        val o = ok("tcp://$onion")
        assertTrue(!o.tls && o.port == 50001 && o.onion)
        fun problem(address: String, pin: String = "") = assertIs<UserServer.Result.Refused>(UserServer.parse(address, pin)).problem
        assertEquals(UserServer.Problem.BAD_PIN, problem("electrum.example.org", "abcd"))
        assertEquals(UserServer.Problem.BAD_PIN, problem("electrum.example.org", "zz".repeat(32)))
        assertEquals(UserServer.Problem.PIN_NEEDS_TLS, problem("tcp://$onion", rightPin))
        assertEquals(UserServer.Problem.PLAIN_TCP_NEEDS_ONION, problem("tcp://electrum.example.org"))
        assertEquals(UserServer.Problem.NOT_AN_ADDRESS, problem("https://electrum.example.org"))
        assertEquals(UserServer.Problem.NOT_AN_ADDRESS, problem("127.0.0.1"))
        assertEquals(UserServer.Problem.NOT_AN_ADDRESS, problem("localhost:50002"))
        assertEquals(UserServer.Problem.NOT_AN_ADDRESS, problem("ssl://electrum.example.org/path"))
        assertNotNull(PinnedTrust.parsePin(rightPin))
        assertEquals(null, PinnedTrust.parsePin("sha256/" + "ab".repeat(31)))
    }
}
