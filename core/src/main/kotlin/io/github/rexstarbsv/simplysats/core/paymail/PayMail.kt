// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Json
import io.github.rexstarbsv.simplysats.core.PreBroadcast
import io.github.rexstarbsv.simplysats.core.TxBuilder
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException

/** BSV Alias capability identifiers of the three the wallet uses (BRC-28 and BRC-70). */
object PayMailCaps {
    const val P2P_DESTINATION = "2a40af698840"
    const val P2P_RECEIVE_TX = "5f1323cddf31"
    const val P2P_RECEIVE_BEEF = "5c55a7fdb7bb"

    /** The basic payment destination (bsvalias address resolution): used only when the host lists no [P2P_DESTINATION]. */
    const val BASIC_DESTINATION = "paymentDestination"
}

/** Why a PayMail payment was not offered. The screens say each one in words of their own. */
enum class PayMailProblem {
    BAD_NAME,

    /** The domain does not give its PayMail host at its own address and needs a DNS lookup, which is made only through Tor, and Tor is off or the payment is to go direct. */
    DNS_NEEDS_TOR,

    /** The DNS lookup for the domain's PayMail host gave no usable answer. */
    DNS_LOOKUP_FAILED,

    /** The DNS answer named a host that is not the domain or under it, a port other than 443, no service, or a name that is not a plain host name. */
    DNS_TARGET_REFUSED,

    /** The host did not answer like a PayMail host. */
    NOT_PAYMAIL,

    /** The host lists neither a P2P payment destination nor a basic one, so there is nothing to ask it. */
    NO_P2P_DESTINATION,

    /** The host lists no way to hand it the transaction, so it could not tell the payee. */
    NO_RECEIVE_ROUTE,
    BAD_TEMPLATE,
    BAD_REDIRECT,
    TOO_MANY_REDIRECTS,
    TOO_BIG,
    TOO_SLOW,
    UNREACHABLE,

    /** The host said no to the request for a destination. */
    HOST_DECLINED,
    BAD_ANSWER,
    WRONG_SUM,
    DUST_OUTPUT,

    /** A basic host's answer was not one plain address payment: another script, data, several outputs, an amount of its own, or a bad address. */
    NOT_PLAIN_ADDRESS,
    TOO_MANY_OUTPUTS,
    NEEDS_AMOUNT,
    NO_ROUTE,

    /** A private Tor address (onion) host is reached only through Tor; with Tor off, or a request that would go direct, it is not asked at all. */
    ONION_NEEDS_TOR,

    /** An onion host did not answer: the connection was refused, it timed out, or Tor could not find the onion service. */
    ONION_NOT_ANSWERING,
}

/** A PayMail step that failed, with the reason. The message is fixed words: it never carries what the host sent. */
class PayMailFailure(val problem: PayMailProblem, val requestSent: Boolean = false, val refused: Boolean = false) : IOException("the PayMail host: $problem")

/** The host refused to be reached over Tor (connection refused, or a block page). The caller may offer the direct route for one payment. */
class PayMailTorRefused : IOException("the PayMail host does not accept Tor")

/**
 * Where a request to the host goes: the host (the PayMail domain or a subdomain of it) and the path with its query.
 * [tls] is false only for a plain http target on a v3 onion (port 80), which Tor carries end to end.
 */
data class HostUrl(val host: String, val path: String, val tls: Boolean = true)

/** A PayMail address, split. The text is the claim: nothing here says who the host's outputs belong to. */
class PayMailName private constructor(val alias: String, val domain: String) {
    val text: String get() = "$alias@$domain"

    /** The domain is a v3 onion address: the host is reached only through Tor, and may serve plain http behind its hidden service. */
    val isOnion: Boolean get() = Endpoint.isV3Onion(domain)

    override fun toString(): String = "PayMailName(hidden)"

    companion object {
        fun parse(handle: String): PayMailName? {
            val at = handle.indexOf('@')
            if (at <= 0 || at != handle.lastIndexOf('@')) return null
            val alias = handle.substring(0, at).lowercase()
            val domain = handle.substring(at + 1).lowercase()
            if (alias.length > 64 || !alias.all { it.isLetterOrDigit() && it.code < 0x80 || it in "._-+" }) return null
            if (domain.isEmpty() || !domain.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }) return null
            try { Endpoint.parse("https://$domain") } catch (e: Endpoint.EndpointError) { return null }
            return PayMailName(alias, domain)
        }
    }
}

/** Capability templates: what may be substituted into them and where the result may point. */
object PayMailTemplate {
    private const val MAX_TEMPLATE = 2048

    /** [text] percent-encoded as one URL part: only unreserved characters stay. */
    fun encode(text: String): String {
        val sb = StringBuilder()
        for (b in text.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            if (c < 0x80 && (c.toChar().isLetterOrDigit() || c.toChar() in "-._~")) sb.append(c.toChar())
            else sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
        return sb.toString()
    }

    /**
     * The target of [template] for [name], or a [PayMailFailure] of [PayMailProblem.BAD_TEMPLATE]. It must be https,
     * carry no user name, fragment or port other than 443, and name the PayMail domain or a subdomain of it. No
     * `{...}` may be left after `{alias}` and `{domain.tld}` are filled in. [scope] is the host the target must be on or under:
     * the PayMail domain, or the host its DNS record named. For a v3 onion domain it may also be http
     * (port 80 only), and the host must be exactly the onion; a clearnet host is never http.
     */
    fun expand(template: String, name: PayMailName, scope: String = name.domain): HostUrl {
        if (template.isEmpty() || template.length > MAX_TEMPLATE || template.any { it.code <= 0x20 || it.code >= 0x7f }) bad()
        val url = template.replace("{alias}", encode(name.alias)).replace("{domain.tld}", encode(name.domain))
        if ('{' in url || '}' in url) bad()
        return checked(url, scope)
    }

    /** [url] as a target for the PayMail domain [domain] ([expand]'s rules), or a bad-template failure. */
    fun checked(url: String, domain: String): HostUrl {
        val uri = try { URI(url) } catch (e: URISyntaxException) { bad() } catch (e: NumberFormatException) { bad() }
        val onion = Endpoint.isV3Onion(domain)
        val tls = when (uri.scheme?.lowercase()) {
            "https" -> true
            "http" -> if (onion) false else bad()
            else -> bad()
        }
        if (uri.rawUserInfo != null || uri.rawFragment != null) bad()
        val host = uri.host?.lowercase() ?: bad()
        if (onion) {
            if (host != domain) bad()
        } else if (host != domain && !host.endsWith(".$domain")) bad()
        if (uri.port != -1 && uri.port != (if (tls) 443 else 80)) bad()
        try { Endpoint.parse("${if (tls) "https" else "http"}://$host") } catch (e: Endpoint.EndpointError) { bad() }
        val path = (uri.rawPath ?: "").ifEmpty { "/" }
        if (!path.startsWith("/")) bad()
        return HostUrl(host, if (uri.rawQuery != null) path + "?" + uri.rawQuery else path, tls)
    }

    private fun bad(): Nothing = throw PayMailFailure(PayMailProblem.BAD_TEMPLATE)
}

/** One output the host asked to be paid. */
class HostOutput(val script: ByteArray, val sats: Long) {
    /** A plain pay-to-address lock; anything else is shown as "not an address". */
    val isAddress: Boolean get() = PreBroadcast.isP2pkh(script)

    override fun toString(): String = "HostOutput(sats=$sats)"
}

/** What a host offered for one payment of [sats]: where its outputs are, and how to hand the transaction back. */
class PayMailOffer(
    val name: PayMailName,
    val sats: Long,
    val outputs: List<HostOutput>,
    val reference: String,
    val receiveTx: HostUrl?,
    val receiveBeef: HostUrl?,
    /** The Tor credential tag of this payment's requests: every request of one payment rides one circuit of its own. */
    val circuit: String,
    /** The user agreed that this payment's requests to the host go without Tor. */
    val direct: Boolean,
    /** A basic host: it gave one plain address and is told nothing of the payment. [receiveTx] and [receiveBeef] are null. */
    val basic: Boolean = false,
    /** The host this offer came from when the domain published it only in a DNS SRV record, else null. */
    val viaDns: String? = null,
) {
    override fun toString(): String = "PayMailOffer(outputs=${outputs.size})"
}

/** What the host said to the transaction handed to it. */
sealed interface HostAnswer {
    /** The host took it. [txid] is the transaction id its answer named (lower case), or null when it named none. */
    data class Accepted(val txid: String? = null) : HostAnswer

    /** The host said no and nothing was broadcast by anyone: the host's own words, cut to one printable line. */
    data class Rejected(val said: String) : HostAnswer

    /** No usable answer. [mayHold]: the request reached the host, so it may have the transaction. */
    data class Lost(val mayHold: Boolean) : HostAnswer
}

/** What [io.github.rexstarbsv.simplysats.core.send.WalletSpender] asks of a PayMail host. */
interface PayMailHost {
    /** Discovery, then the P2P destination for [sats]. Throws [PayMailFailure] or [PayMailTorRefused]. */
    fun offer(name: PayMailName, sats: Long, direct: Boolean): PayMailOffer

    /** Hands the signed transaction to the host: the BEEF route when [beefHex] is given and the host lists one, else the raw route. */
    fun submit(offer: PayMailOffer, txid: String, rawHex: String, beefHex: String?): HostAnswer

    companion object {
        /** The outputs of a P2P destination answer, checked: 1 to 10, none below dust, adding up to exactly [sats]. */
        fun checkOutputs(raw: Any?, sats: Long): List<HostOutput> {
            val list = raw as? List<*> ?: throw PayMailFailure(PayMailProblem.BAD_ANSWER)
            if (list.isEmpty()) throw PayMailFailure(PayMailProblem.BAD_ANSWER)
            if (list.size > MAX_OUTPUTS) throw PayMailFailure(PayMailProblem.TOO_MANY_OUTPUTS)
            val outs = list.map { o ->
                val m = o as? Map<*, *> ?: throw PayMailFailure(PayMailProblem.BAD_ANSWER)
                val hex = m["script"] as? String ?: throw PayMailFailure(PayMailProblem.BAD_ANSWER)
                val value = m["satoshis"] as? Long ?: throw PayMailFailure(PayMailProblem.BAD_ANSWER)
                val script = try { Hex.decode(hex) } catch (e: Exception) { throw PayMailFailure(PayMailProblem.BAD_ANSWER) }
                if (script.isEmpty() || script.size > MAX_SCRIPT) throw PayMailFailure(PayMailProblem.BAD_ANSWER)
                HostOutput(script, value)
            }
            if (outs.any { it.sats < TxBuilder.DUST_SATS }) throw PayMailFailure(PayMailProblem.DUST_OUTPUT)
            var sum = 0L
            for (o in outs) {
                sum += o.sats
                if (sum > MAX_SATS) throw PayMailFailure(PayMailProblem.WRONG_SUM)
            }
            if (sum != sats) throw PayMailFailure(PayMailProblem.WRONG_SUM)
            return outs
        }

        /**
         * The answer of a basic destination request, checked: exactly one output, a plain P2PKH script of 25 bytes (given as
         * hex, or as a Base58Check P2PKH address of [addressVersion] from which the script is built here), and no amount, no
         * list of outputs and no other payment fields of the host's own. Anything else is refused and nothing is paid.
         */
        fun checkBasicAnswer(obj: Map<*, *>, sats: Long, addressVersion: Int = Address.P2PKH_MAINNET): List<HostOutput> {
            if (BASIC_FORBIDDEN.any { it in obj }) throw PayMailFailure(PayMailProblem.NOT_PLAIN_ADDRESS)
            val text = (obj["output"] ?: throw PayMailFailure(PayMailProblem.BAD_ANSWER)) as? String
                ?: throw PayMailFailure(PayMailProblem.NOT_PLAIN_ADDRESS)
            val looksHex = text.isNotEmpty() && text.length % 2 == 0 && text.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            val script = if (looksHex) {
                Hex.decode(text).takeIf { PreBroadcast.isP2pkh(it) }
            } else {
                Address.scriptForP2pkhAddress(text, addressVersion)
            } ?: throw PayMailFailure(PayMailProblem.NOT_PLAIN_ADDRESS)
            return listOf(HostOutput(script, sats))
        }

        private val BASIC_FORBIDDEN = listOf("amount", "satoshis", "sats", "value", "outputs", "script")

        /** A reference is opaque to the wallet: one printable line, not empty, not long. */
        fun checkReference(raw: Any?): String {
            val s = raw as? String ?: throw PayMailFailure(PayMailProblem.BAD_ANSWER)
            if (s.isEmpty() || s.length > MAX_REFERENCE || s.any { it.isISOControl() || it.isWhitespace() && it != ' ' }) {
                throw PayMailFailure(PayMailProblem.BAD_ANSWER)
            }
            return s
        }

        const val MAX_OUTPUTS = 10
        const val MAX_SCRIPT = 1_000
        const val MAX_REFERENCE = 256
        private const val MAX_SATS = 21_000_000L * 100_000_000L

        internal fun parseObject(body: ByteArray): Map<*, *> =
            try { Json.parse(body) as? Map<*, *> } catch (e: Json.JsonException) { null } ?: throw PayMailFailure(PayMailProblem.NOT_PAYMAIL)
    }
}
