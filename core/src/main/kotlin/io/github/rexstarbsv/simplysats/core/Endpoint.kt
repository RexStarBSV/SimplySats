// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import org.bouncycastle.crypto.digests.SHA3Digest
import java.net.URI
import java.net.URISyntaxException

/**
 * Where a backend is. The only way to make one is
 * [parse], so every Endpoint the transport is handed has passed these rules; nothing else can build
 * one around them:
 *  - `https://<host name>[:port][/path]` for a clearnet host, whose certificate is always verified;
 *    a DNS name of two labels or more, never an address literal, a one-label name (`localhost`,
 *    `ip6-localhost`, `router`) or a name kept for this machine or a local network (`.localhost`,
 *    `.local`, `.localdomain`, `.home.arpa`, `.internal`, `.lan`): a certificate names a host, and
 *    those would reach the phone itself or its own network;
 *  - `http://<v3 onion>[:port][/path]`: an onion address authenticates the service it names (a full
 *    v3 address: its version byte and checksum are checked), so it needs no certificate, and Tor
 *    carries the traffic end to end; https to an onion is allowed too;
 *  - `http://127.0.0.1:<port>[/path]` only when [parse] is told a development build allows it (the
 *    regtest rig reaches its node through `adb reverse`).
 * Never: plain http to a clearnet host, a user name or password, a query or a fragment, a host that is
 * not plain ASCII (a look-alike letter from another alphabet), an old v2 onion, a trailing dot.
 *
 * [toString] never shows the host or the path (the user's own node, an address in a path): a log
 * line cannot carry them by accident. [display] does, for the settings screen.
 */
class Endpoint private constructor(val tls: Boolean, val host: String, val port: Int, val basePath: String) {

    val isOnion: Boolean get() = host.endsWith(".onion")
    val isLoopback: Boolean get() = host == LOOPBACK

    /** The `Host` header: the name, and the port when it is not the scheme's own. */
    val hostHeader: String get() = if (port == (if (tls) 443 else 80)) host else "$host:$port"

    /** `basePath` + [path]; [path] begins with `/`. */
    fun pathFor(path: String): String {
        require(path.startsWith("/")) { "a request path begins with /" }
        return basePath + path
    }

    /** The address as the user wrote it, for the settings screen only. */
    fun display(): String = "${if (tls) "https" else "http"}://$hostHeader$basePath"

    override fun toString(): String = when {
        isOnion -> "Endpoint(onion)"
        isLoopback -> "Endpoint(loopback)"
        else -> "Endpoint(clearnet)"
    }

    override fun equals(other: Any?): Boolean =
        other is Endpoint && tls == other.tls && host == other.host && port == other.port && basePath == other.basePath

    override fun hashCode(): Int = ((tls.hashCode() * 31 + host.hashCode()) * 31 + port) * 31 + basePath.hashCode()

    class EndpointError(message: String) : IllegalArgumentException(message)

    companion object {
        const val LOOPBACK = "127.0.0.1"
        private val ONION_SHAPE = Regex("^[a-z2-7]{56}\\.onion$")
        private val HOST_NAME = Regex("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*$")
        /** What a resolver reads as an IPv4 address (decimal, hex or octal parts, 1 to 4 of them), or
         *  any IPv6 form (it holds a colon). */
        private val ADDRESS_LITERAL = Regex("^((0x[0-9a-f]+|[0-9]+)\\.){0,3}(0x[0-9a-f]+|[0-9]+)$|:")
        private const val BASE32 = "abcdefghijklmnopqrstuvwxyz234567"
        /** Names kept for this machine or a local network (RFC 6761, 6762, 8375; ICANN's `.internal`;
         *  the hosts file's `localhost.localdomain`; home routers' `.lan`). */
        private val LOCAL_SUFFIXES = listOf(".localhost", ".local", ".localdomain", ".home.arpa", ".internal", ".lan")

        /** Read [url], or throw [EndpointError] saying why it is refused. */
        fun parse(url: String, allowLoopback: Boolean = false): Endpoint {
            val text = url.trim()
            if (text.isEmpty() || text.length > 2048 || text.any { it.code <= 0x20 || it.code >= 0x7f }) {
                throw EndpointError("the address is missing, too long, or not plain ASCII")
            }
            val uri = try { URI(text) } catch (e: URISyntaxException) {
                throw EndpointError("not an address")
            } catch (e: NumberFormatException) {
                throw EndpointError("not an address")
            }
            val scheme = uri.scheme?.lowercase() ?: throw EndpointError("the address has no scheme")
            if (scheme != "https" && scheme != "http") throw EndpointError("only https (or http to an onion) is used")
            if (uri.rawUserInfo != null) throw EndpointError("the address carries a user name or password")
            if (uri.rawQuery != null || uri.rawFragment != null) throw EndpointError("the address carries a query or a fragment")
            val host = (uri.host ?: throw EndpointError("the address names no host")).lowercase()
            val tls = scheme == "https"
            when {
                host.endsWith(".onion") -> if (!isV3Onion(host)) throw EndpointError("not a v3 onion address")
                host == LOOPBACK -> if (!allowLoopback) throw EndpointError("this machine is reachable only in a development build")
                !tls -> throw EndpointError("plain http is used only to an onion address; a clearnet host needs https")
                ADDRESS_LITERAL.containsMatchIn(host) -> throw EndpointError("a clearnet backend is named by its host name, not an address")
                '.' !in host || LOCAL_SUFFIXES.any { host.endsWith(it) } -> throw EndpointError("not a host on the network")
                !HOST_NAME.matches(host) -> throw EndpointError("not a host name")
            }
            val port = if (uri.port == -1) (if (tls) 443 else 80) else uri.port
            if (port !in 1..65535) throw EndpointError("not a port")
            val path = (uri.rawPath ?: "").trimEnd('/')
            if (path.isNotEmpty() && !path.startsWith("/")) throw EndpointError("not a path")
            if (path.split('/').any { it == "." || it == ".." }) throw EndpointError("not a plain path")
            return Endpoint(tls, host, port, path)
        }

        /** A v3 onion address: 56 base32 letters for public key (32) | checksum (2) | version (1), the
         *  version 3 and the checksum SHA3-256(".onion checksum" | public key | version)[0..2]. */
        fun isV3Onion(host: String): Boolean {
            if (!ONION_SHAPE.matches(host)) return false
            val bytes = base32(host.removeSuffix(".onion")) ?: return false
            if (bytes.size != 35 || bytes[34].toInt() != 3) return false
            val d = SHA3Digest(256)
            val prefix = ".onion checksum".toByteArray(Charsets.US_ASCII)
            d.update(prefix, 0, prefix.size)
            d.update(bytes, 0, 32)
            d.update(bytes[34])
            val sum = ByteArray(32).also { d.doFinal(it, 0) }
            return sum[0] == bytes[32] && sum[1] == bytes[33]
        }

        private fun base32(text: String): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            var buffer = 0
            var bits = 0
            for (c in text) {
                val v = BASE32.indexOf(c)
                if (v < 0) return null
                buffer = (buffer shl 5) or v
                bits += 5
                if (bits >= 8) {
                    bits -= 8
                    out.write((buffer ushr bits) and 0xff)
                }
            }
            return out.toByteArray()
        }

        /** A v3 onion host for [publicKey] (32 bytes): for tests and fixtures. */
        fun onionFor(publicKey: ByteArray): String {
            require(publicKey.size == 32) { "an onion key is 32 bytes" }
            val d = SHA3Digest(256)
            val prefix = ".onion checksum".toByteArray(Charsets.US_ASCII)
            d.update(prefix, 0, prefix.size)
            d.update(publicKey, 0, 32)
            d.update(3.toByte())
            val sum = ByteArray(32).also { d.doFinal(it, 0) }
            val bytes = publicKey + byteArrayOf(sum[0], sum[1], 3)
            val sb = StringBuilder()
            var buffer = 0
            var bits = 0
            for (b in bytes) {
                buffer = (buffer shl 8) or (b.toInt() and 0xff)
                bits += 8
                while (bits >= 5) {
                    bits -= 5
                    sb.append(BASE32[(buffer ushr bits) and 31])
                }
            }
            return sb.toString() + ".onion"
        }
    }
}
