// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.IOException
import java.io.InputStream
import java.net.Socket

/**
 * The SOCKS5 client side (RFC 1928, RFC 1929) the wallet speaks to the bundled Tor's loopback proxy
 * (tor-shim). One rule is the reason this exists rather than a platform proxy setting: the target is
 * always sent BY NAME (address type 3), so Tor resolves it inside the network and this device never
 * looks the name up (socks5h). An onion address can only be reached that way anyway.
 *
 * The shim's listener serves loopback, which every app on a phone shares, so it serves only a client
 * that presents this start's secret as its RFC 1929 user name (tor-shim, `nativeSecret`); no other
 * method is offered. The RFC 1929 password names the isolation group (`purpose` or `purpose:identity`): the
 * shim shares one Tor client, so circuits, among connections of one group and never across groups, keeps at most
 * 16 groups alive (5 kept for keys with no identity, so 11 per-identity ones), and refuses a new group beyond that
 * with reply 0xE0 (a bounded circuit pool, not one circuit per connection). A group no stream holds is dropped
 * to make room, so only groups held open at once count against the limit.
 */
object Socks5 {

    /** [code] is the proxy's reply code (RFC 1928) when it gave one, else -1. */
    class SocksError(message: String, val code: Int = -1) : IOException(message)

    /**
     * Ask the proxy already connected on [socket] to open a stream to [host]:[port]. Returns once the
     * proxy has said the stream is open; throws [SocksError] with the proxy's reason otherwise.
     */
    fun connect(socket: Socket, host: String, port: Int, secret: String, isolation: String) {
        val name = host.toByteArray(Charsets.US_ASCII)
        if (name.isEmpty() || name.size > 255) throw SocksError("host name length not representable in SOCKS5")
        if (port !in 1..65535) throw SocksError("not a port")
        val out = socket.getOutputStream()
        val inp = socket.getInputStream()

        // Greeting: offer one method, user name and password, and present the secret.
        out.write(byteArrayOf(0x05, 0x01, 0x02))
        out.flush()
        val chosen = readFully(inp, 2)
        if (chosen[0].toInt() != 0x05) throw SocksError("not a SOCKS5 proxy")
        if (chosen[1].toInt() and 0xff != 0x02) throw SocksError("the proxy refused the wallet's credentials")
        val user = secret.toByteArray(Charsets.US_ASCII)
        if (user.isEmpty() || user.size > 255) throw SocksError("the proxy's credential is not usable")
        val auth = java.io.ByteArrayOutputStream()
        auth.write(0x01)
        auth.write(user.size); auth.write(user)
        // RFC 1929's password names the isolation class of the stream (Tor's own convention: streams with different
        // credentials never share a circuit). The shim reads it as the isolation group of a bounded pool: streams
        // with the same password may share circuits, different passwords never do.
        val pass = isolation.toByteArray(Charsets.US_ASCII)
        if (pass.isEmpty() || pass.size > 255) throw SocksError("the isolation credential is not usable")
        auth.write(pass.size); auth.write(pass)
        out.write(auth.toByteArray())
        out.flush()
        val verdict = readFully(inp, 2)
        if (verdict[0].toInt() != 0x01 || verdict[1].toInt() != 0x00) throw SocksError("the proxy refused the wallet's credentials")

        // CONNECT by name: VER, CMD=1, RSV, ATYP=3, LEN, NAME, PORT (big-endian).
        val req = java.io.ByteArrayOutputStream()
        req.write(byteArrayOf(0x05, 0x01, 0x00, 0x03))
        req.write(name.size); req.write(name)
        req.write(port ushr 8); req.write(port and 0xff)
        out.write(req.toByteArray())
        out.flush()

        val head = readFully(inp, 4)
        if (head[0].toInt() != 0x05) throw SocksError("malformed SOCKS5 reply")
        val rep = head[1].toInt() and 0xff
        if (rep != 0x00) throw SocksError(reason(rep), rep)
        // Skip the bound address the proxy reports; nothing here uses it.
        when (head[3].toInt() and 0xff) {
            0x01 -> readFully(inp, 4 + 2)
            0x04 -> readFully(inp, 16 + 2)
            0x03 -> readFully(inp, (readFully(inp, 1)[0].toInt() and 0xff) + 2)
            else -> throw SocksError("malformed SOCKS5 reply address")
        }
    }

    /** Whether a reply [code] says the far end or its exit refused the stream: connection refused, or the exit's policy does not allow it. */
    fun isRefusal(code: Int): Boolean = code == 0x02 || code == 0x05

    /** The proxy's reply code in words, Tor's onion-service codes included. */
    fun reason(code: Int): String = when (code) {
        0x01 -> "the Tor proxy reported a general failure"
        0x02 -> "the Tor proxy does not allow this connection"
        0x03 -> "the network is unreachable from Tor"
        0x04 -> "the host is unreachable from Tor"
        0x05 -> "the connection was refused"
        0x06 -> "the connection timed out inside Tor"
        0x07 -> "the Tor proxy does not support this command"
        0x08 -> "the Tor proxy does not support this address type"
        0xE0 -> "too many separate Tor isolation groups are in use; wait and try again"
        0xE1 -> "the Tor isolation key was refused"
        0xF0 -> "the onion service could not be found"
        0xF1 -> "the onion service descriptor is invalid"
        0xF2 -> "the onion service's introduction failed"
        0xF3 -> "the onion service's rendezvous failed"
        0xF4 -> "the onion service needs client authorization"
        0xF5 -> "the onion service refused the client authorization"
        0xF6 -> "the onion address is not valid"
        0xF7 -> "the onion service did not answer in time"
        else -> "the Tor proxy refused the connection (code $code)"
    }

    private fun readFully(inp: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = inp.read(buf, got, n - got)
            if (r < 0) throw SocksError("the proxy closed the connection")
            got += r
        }
        return buf
    }
}
