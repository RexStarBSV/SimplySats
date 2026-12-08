// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.net

import io.github.rexstarbsv.simplysats.core.EgressPolicy
import io.github.rexstarbsv.simplysats.core.LoopbackServer
import io.github.rexstarbsv.simplysats.core.Route
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.electrum.Circuit
import io.github.rexstarbsv.simplysats.core.electrum.Endpoint
import io.github.rexstarbsv.simplysats.core.electrum.TorElectrumTransport
import io.github.rexstarbsv.simplysats.core.electrum.Traffic
import java.io.IOException
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import io.github.rexstarbsv.simplysats.core.Endpoint as WalletEndpoint

/**
 * A socket opened without Tor never outlives the mode it was opened in: a new request on it is refused once the app is
 * back on Tor or offline, the socket is closed at the change, and the server sees no second line.
 */
class ModeChangeSocketsTest {

    private val version = """{"jsonrpc":"2.0","id":1,"method":"server.version","params":["t","1.4"]}""".toByteArray()
    private val reply = """{"jsonrpc":"2.0","id":1,"result":["FakeX 1.0","1.4"]}"""

    private class Counting(val reply: String) {
        val lines = AtomicInteger()
        val closed = CountDownLatch(1)
        fun serve(s: Socket) {
            val inp = s.getInputStream()
            val out = s.getOutputStream()
            try {
                while (true) {
                    var any = false
                    while (true) {
                        val b = inp.read()
                        if (b < 0) return
                        if (b == '\n'.code) break
                        any = true
                    }
                    if (any) lines.incrementAndGet()
                    out.write((reply + "\n").toByteArray())
                    out.flush()
                }
            } catch (e: IOException) {
                // reset by the client
            } finally {
                closed.countDown()
            }
        }
    }

    private fun directNet(): NetworkSession = NetworkSession().also { it.goOnline(); it.setWithoutTor(true) }

    private fun electrum(net: NetworkSession) = TorElectrumTransport(tor = { net.torProxy { null } }, allowances = net::allowances,
        trustManagers = LoopbackServer.trustingTestCert(), gate = net)

    @Test
    fun `electrum, a direct connection is refused and closed after Back to Tor`() {
        val fake = Counting(reply)
        LoopbackServer.tls(fake::serve).use { srv ->
            val net = directNet()
            assertEquals(NetworkMode.ONLINE_DIRECT, net.mode)
            val conn = electrum(net).open(Endpoint("tls.test.invalid", srv.port), Circuit(Traffic.LOOKUP, "a".repeat(32)))
            assertEquals(reply, String(conn.exchange(version, 5_000, 10_000)))
            net.setWithoutTor(false)
            assertEquals(NetworkMode.ONLINE_TOR, net.mode)
            assertFailsWith<IOException> { conn.exchange(version, 5_000, 10_000) }
            assertTrue(fake.closed.await(5, TimeUnit.SECONDS), "the socket was cut at the change")
            assertEquals(1, fake.lines.get())
            conn.close()
        }
    }

    @Test
    fun `electrum, a direct connection is closed when the app goes offline`() {
        val fake = Counting(reply)
        LoopbackServer.tls(fake::serve).use { srv ->
            val net = directNet()
            val conn = electrum(net).open(Endpoint("tls.test.invalid", srv.port), Circuit(Traffic.LOOKUP, "b".repeat(32)))
            conn.exchange(version, 5_000, 10_000)
            net.goOffline()
            assertFailsWith<Offline> { conn.exchange(version, 5_000, 10_000) }
            assertTrue(fake.closed.await(5, TimeUnit.SECONDS))
            assertEquals(1, fake.lines.get())
            conn.close()
        }
    }

    @Test
    fun `electrum, no direct connection is opened in Tor mode, and the gate refuses it by itself`() {
        val net = NetworkSession().also { it.goOnline() }
        assertEquals(NetworkMode.ONLINE_TOR, net.mode)
        assertFailsWith<Transport.EgressBlocked> { net.checkDirect() }
        assertFailsWith<Transport.EgressBlocked> {
            electrum(net).open(Endpoint("tls.test.invalid", 50002), Circuit(Traffic.LOOKUP, "c".repeat(32)))
        }
        net.setWithoutTor(true)
        net.checkDirect()
    }

    @Test
    fun `lines, a direct conversation is cut when the mode changes and its next line is not sent`() {
        val fake = Counting(reply)
        LoopbackServer.tls(fake::serve).use { srv ->
            val net = directNet()
            val transport = Transport(tor = { net.torProxy { null } }, allowances = net::allowances,
                trustManagers = LoopbackServer.trustingTestCert(), gate = net)
            val route = Route(WalletEndpoint.parse("https://tls.test.invalid:${srv.port}"), false, "test")
            val result = runCatching {
                transport.converse(EgressPolicy.TrafficKind.ADDRESS_LINKING, route) { ch ->
                    ch.write("one")
                    ch.readLine(1_000)
                    net.setWithoutTor(false)
                    ch.write("two")
                }
            }
            assertTrue(result.exceptionOrNull() is IOException)
            assertTrue(fake.closed.await(5, TimeUnit.SECONDS))
            assertEquals(1, fake.lines.get())
        }
    }

    @Test
    fun `a request of one PayMail payment the user agreed to goes direct whatever the mode`() {
        val net = NetworkSession().also { it.goOnline() }
        net.checkDirect(consentedOnce = true)
        assertFailsWith<Transport.EgressBlocked> { net.checkDirect() }
    }

    @Test
    fun `a transport made without the session's gate refuses everything`() {
        assertFailsWith<Offline> { TorElectrumTransport(tor = { null }).open(Endpoint("a.example", 50002), Circuit(Traffic.LOOKUP, "d".repeat(32))) }
        val route = Route(WalletEndpoint.parse("https://example.org"), false, "test")
        assertFailsWith<Offline> { Transport(tor = { null }).send(EgressPolicy.TrafficKind.NON_LINKING, route, "GET", "/") }
    }
}
