// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager

/** The server's certificate key is not one of the pins. */
class PinMismatchException : CertificateException("the certificate's key is not a pinned one")

/**
 * Trust for an endpoint that carries pins: the connection is accepted only when the SHA-256 of the presented
 * certificate's SubjectPublicKeyInfo (its DER public key) equals one of [pins] (lower-case hex). No chain, validity
 * or host name check is made; the key is the identity. An extended trust manager, so the platform adds none either.
 */
class PinnedTrust(pins: List<String>) : X509ExtendedTrustManager() {
    private val wanted: List<ByteArray> = pins.map { hex(it) }

    init {
        require(wanted.isNotEmpty() && wanted.all { it.size == 32 }) { "a pinned endpoint needs 32-byte pins" }
    }

    private fun check(chain: Array<X509Certificate>?) {
        val leaf = chain?.firstOrNull() ?: throw PinMismatchException()
        val sum = MessageDigest.getInstance("SHA-256").digest(leaf.publicKey.encoded)
        var ok = false
        for (w in wanted) if (MessageDigest.isEqual(sum, w)) ok = true
        if (!ok) throw PinMismatchException()
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?, socket: Socket?) = check(chain)
    override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?, engine: SSLEngine?) = check(chain)
    override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) = check(chain)
    override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?, socket: Socket?) =
        throw CertificateException("no client certificates")
    override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?, engine: SSLEngine?) =
        throw CertificateException("no client certificates")
    override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) =
        throw CertificateException("no client certificates")
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    companion object {
        private val PIN = Regex("^[0-9a-f]{64}$")

        private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

        /** The pin of [cert]: SHA-256 of its SubjectPublicKeyInfo, lower-case hex. */
        fun pinOf(cert: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded).joinToString("") { "%02x".format(it.toInt() and 0xff) }

        /**
         * A pin as a user pastes it: 64 hex characters, in either case, optionally with colons or spaces between
         * bytes and an optional `sha256:` or `sha256/` prefix. Null when it is anything else.
         */
        fun parsePin(text: String): String? {
            var t = text.trim().lowercase()
            for (prefix in listOf("sha256:", "sha256/")) if (t.startsWith(prefix)) { t = t.removePrefix(prefix); break }
            t = t.replace(":", "").replace(" ", "")
            return t.takeIf { PIN.matches(it) }
        }
    }
}
