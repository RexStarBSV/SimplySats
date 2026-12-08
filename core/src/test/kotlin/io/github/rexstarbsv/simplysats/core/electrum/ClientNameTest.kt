// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.ElectrumHeaderSource
import io.github.rexstarbsv.simplysats.core.LoopbackServer
import io.github.rexstarbsv.simplysats.core.Route
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import io.github.rexstarbsv.simplysats.core.Endpoint as WalletEndpoint

/** No connection names this app: every `server.version` carries the common Electrum client string. */
class ClientNameTest {

    @Test
    fun `the lookup client sends the common client string and never the app's name`() {
        val sent = ArrayList<String>()
        val conn = object : ElectrumConnection {
            override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
                sent += String(request)
                return """{"jsonrpc":"2.0","id":1,"result":["FakeX 1.0","1.4"]}""".toByteArray()
            }
            override fun close() {}
        }
        ElectrumClient(conn).serverVersion()
        assertEquals(1, sent.size)
        assertTrue(sent[0].contains("\"params\":[\"electrum/4.5.8\",\"1.4\"]"), sent[0])
        assertTrue(!sent[0].contains("simplysats", ignoreCase = true))
    }

    @Test
    fun `the header source sends the same string`() {
        val lines = Collections.synchronizedList(ArrayList<String>())
        LoopbackServer.tls { s ->
            val inp = s.getInputStream()
            val out = s.getOutputStream()
            repeat(2) {
                val line = StringBuilder()
                while (true) { val b = inp.read(); if (b < 0 || b == '\n'.code) break; line.append(b.toChar()) }
                lines += line.toString()
            }
            out.write("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":[\"x\",\"1.4\"]}\n{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"height\":5,\"hex\":\"\"}}\n".toByteArray())
            out.flush()
        }.use { srv ->
            val transport = Transport(tor = { null }, allowances = { Transport.Allowances(clearnetHeaders = true) },
                trustManagers = LoopbackServer.trustingTestCert(), gate = NetworkGate.OPEN)
            val route = Route(WalletEndpoint.parse("https://tls.test.invalid:${srv.port}"), false, "headers")
            assertEquals(5, ElectrumHeaderSource(transport) { route }.tipHeight())
        }
        assertEquals(2, lines.size)
        assertTrue(lines[0].contains("\"params\":[\"electrum/4.5.8\",\"1.4\"]"), lines[0])
        assertTrue(lines.none { it.contains("simplysats", ignoreCase = true) })
    }
}
