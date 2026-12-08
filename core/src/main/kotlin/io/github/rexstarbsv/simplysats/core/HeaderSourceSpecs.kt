// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.net.URI
import java.net.URISyntaxException

/**
 * The extra header sources a phone asks besides its first, written as a list in one settings field
 * (spaces, commas or new lines between entries):
 *  - `https://host[/path]` (or `http://<onion>`): an Anvil node;
 *  - `electrum://host[:port]` (TLS, port 50002 unless given) or `electrum+tcp://<onion>[:port]` (50001): an
 *    ElectrumX-protocol server;
 *  - `junglebus://host` (or `junglebus+http://<onion>`): another JungleBus-shaped source.
 * Every address passes [Endpoint.parse], so the same rules apply as for any backend. Blank means the stock
 * sources of the network ([defaultsFor]); the word `none` means no extra source at all.
 */
object HeaderSourceSpecs {

    enum class Kind { JUNGLEBUS, ANVIL, ELECTRUM }

    data class Spec(val kind: Kind, val endpoint: Endpoint)

    /** What was read: the entries that parse, and each entry that did not (the text as written, never logged with its host). */
    data class Parsed(val specs: List<Spec>, val refused: List<String>, val overCap: List<String> = emptyList())

    const val NONE = "none"
    const val MAX_EXTRA = 4

    /**
     * The stock extra sources: mainnet only. An ElectrumX-protocol server (a different operator from
     * JungleBus's and from Anvil's) and a public Anvil node; with JungleBus three operators.
     */
    fun defaultsFor(network: String): String =
        if (network == "mainnet") "electrum://sv.electrumr.sv:50002 https://anvil.sendbsv.com" else ""

    /** [text] as the specs to use for [network]: blank is the stock list, `none` is empty. */
    fun effective(text: String, network: String, allowLoopback: Boolean = false): Parsed {
        val t = text.trim()
        return when {
            t.isEmpty() -> parse(defaultsFor(network), allowLoopback)
            t.equals(NONE, ignoreCase = true) -> Parsed(emptyList(), emptyList())
            else -> parse(t, allowLoopback)
        }
    }

    /** Read every entry of [text]; an entry that is refused is listed in [Parsed.refused], never thrown. */
    fun parse(text: String, allowLoopback: Boolean = false): Parsed {
        val specs = ArrayList<Spec>()
        val refused = ArrayList<String>()
        val overCap = ArrayList<String>()                              // valid, but past MAX_EXTRA: said as such, not as "not an address"
        for (token in text.split(Regex("[\\s,;]+")).filter { it.isNotEmpty() }) {
            if (token.equals(NONE, ignoreCase = true)) continue
            val spec = try { one(token, allowLoopback) } catch (e: Endpoint.EndpointError) { null }
            when {
                spec == null -> refused.add(token)
                specs.any { it == spec } -> {}
                specs.size >= MAX_EXTRA -> overCap.add(token)
                else -> specs.add(spec)
            }
        }
        return Parsed(specs, refused, overCap)
    }

    private fun one(token: String, allowLoopback: Boolean): Spec {
        val lower = token.lowercase()
        val (kind, rest) = when {
            lower.startsWith("electrum://") -> Kind.ELECTRUM to "https://" + token.substring(11)
            lower.startsWith("electrum+tcp://") -> Kind.ELECTRUM to "http://" + token.substring(15)
            lower.startsWith("junglebus://") -> Kind.JUNGLEBUS to "https://" + token.substring(12)
            lower.startsWith("junglebus+http://") -> Kind.JUNGLEBUS to "http://" + token.substring(17)
            else -> Kind.ANVIL to token
        }
        var url = rest
        if (kind == Kind.ELECTRUM) {
            val uri = try { URI(url) } catch (e: URISyntaxException) { throw Endpoint.EndpointError("not an address") }
            if (uri.port == -1 && uri.host != null) {
                if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) throw Endpoint.EndpointError("not an address")
                url = uri.scheme + "://" + uri.host + ":" + (if (uri.scheme == "https") 50002 else 50001) + (uri.rawPath ?: "")
            }
            val path = try { URI(url).rawPath } catch (e: URISyntaxException) { throw Endpoint.EndpointError("not an address") }
            if (!path.isNullOrEmpty() && path != "/") throw Endpoint.EndpointError("an ElectrumX address has no path")
        }
        return Spec(kind, Endpoint.parse(url, allowLoopback))
    }

    /** A feed for [spec] over [transport], role `headers`. */
    fun feed(transport: Transport, spec: Spec): HeaderFeed {
        val route = Route(spec.endpoint, own = false, role = "headers")
        return when (spec.kind) {
            Kind.JUNGLEBUS -> HeaderSource(transport) { route }
            Kind.ANVIL -> AnvilHeaderSource(transport) { route }
            Kind.ELECTRUM -> ElectrumHeaderSource(transport) { route }
        }
    }
}
