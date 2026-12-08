// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.bridge

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.EgressPolicy
import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.HeaderFeed
import io.github.rexstarbsv.simplysats.core.HeaderSource
import io.github.rexstarbsv.simplysats.core.Http
import io.github.rexstarbsv.simplysats.core.Json
import io.github.rexstarbsv.simplysats.core.Route
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.net.Offline
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/** Why a request to the bridge did not give an answer that was used. */
enum class BridgeWhy { OFFLINE, NO_ROUTE, UNREACHABLE, TIMEOUT, REFUSED, TXID_MISMATCH, BAD_ANSWER }

/** What the bridge did with a transaction it was handed. It is an extra route: none of this changes what a send is. */
sealed interface BridgeBroadcast {
    /** The bridge took it and named our transaction id; [peers] is what it said about its peers, if it did. */
    data class Accepted(val peers: Long?) : BridgeBroadcast

    /** HTTP 402: this bridge charges for broadcasts. Skipped; SimplySats never pays a bridge. */
    data object Charges : BridgeBroadcast

    data class Failed(val why: BridgeWhy, val status: Int? = null) : BridgeBroadcast
}

/** What Test found out. */
sealed interface BridgeProbe {
    /** Both header endpoints answered with a header that hashes to its claim: [height] is the tip it gave. */
    data class Headers(val height: Int) : BridgeProbe

    /** The header endpoints answered 404: the bridge relays transactions and serves no headers. */
    data object BroadcastOnly : BridgeProbe

    data class Failed(val why: BridgeWhy, val status: Int? = null, val detail: String? = null) : BridgeProbe
}

/** An extra place a signed transaction is handed to, besides the ElectrumX operators. Null: none is set. */
fun interface BroadcastExtra {
    fun send(rawHex: String, txid: String): BridgeBroadcast?
}

/**
 * The user's own relay bridge, over [Transport] as [EgressPolicy.TrafficKind.BRIDGE] traffic: a Tor credential of its
 * own, the same egress rules as everything else. The bridge is untrusted: a transaction id is only believed when it is
 * ours, a header only when its fields hash to the hash it claims.
 *  - `POST /api/broadcast` with `{"rawTx":"<hex>"}`; success is JSON with `txid` and optionally `peers`;
 *  - `GET /api/v1/chain/tip/longest` and `GET /chain/header/{height}` for headers.
 */
class RelayBridge(
    private val transport: Transport,
    val endpoint: Endpoint,
    private val broadcastDeadlineMs: Long = 60_000,
    private val readDeadlineMs: Long = 45_000,
) {
    private val route = Route(endpoint, own = true, role = "bridge")

    fun broadcast(rawHex: String, txid: String): BridgeBroadcast {
        if (!HEX.matches(rawHex) || !TXID.matches(txid)) return BridgeBroadcast.Failed(BridgeWhy.BAD_ANSWER)
        val response = try {
            transport.send(EgressPolicy.TrafficKind.BRIDGE, route, "POST", "/api/broadcast",
                mapOf("Accept" to "application/json", "Content-Type" to "application/json"),
                "{\"rawTx\":\"$rawHex\"}".toByteArray(Charsets.UTF_8), Http.Limits(maxBodyBytes = 64 * 1024),
                exchangeDeadlineMs = broadcastDeadlineMs)
        } catch (e: IOException) {
            return BridgeBroadcast.Failed(whyOf(e))
        }
        if (response.status == 402) return BridgeBroadcast.Charges
        if (response.status !in 200..299) return BridgeBroadcast.Failed(BridgeWhy.REFUSED, response.status)
        val map = try {
            Json.parse(response.text()) as? Map<*, *>
        } catch (e: Json.JsonException) {
            null
        } ?: return BridgeBroadcast.Failed(BridgeWhy.BAD_ANSWER, response.status)
        val theirs = map["txid"] as? String ?: return BridgeBroadcast.Failed(BridgeWhy.BAD_ANSWER, response.status)
        if (!TXID.matches(theirs) || theirs.lowercase() != txid.lowercase()) return BridgeBroadcast.Failed(BridgeWhy.TXID_MISMATCH, response.status)
        val peers = when (val p = map["peers"]) {
            null -> null
            is Long -> if (p >= 0) p else return BridgeBroadcast.Failed(BridgeWhy.BAD_ANSWER, response.status)
            else -> return BridgeBroadcast.Failed(BridgeWhy.BAD_ANSWER, response.status)
        }
        return BridgeBroadcast.Accepted(peers)
    }

    /** Probe the two header endpoints. Used by Test and at each online start. */
    fun probe(): BridgeProbe {
        val tip = try {
            get(TIP_PATH)
        } catch (e: IOException) {
            return BridgeProbe.Failed(whyOf(e))
        }
        if (tip.status == 404) return BridgeProbe.BroadcastOnly
        if (tip.status !in 200..299) return BridgeProbe.Failed(BridgeWhy.REFUSED, tip.status)
        val tipHeader = try { BridgeHeaders.parse(tip.text()) } catch (e: IOException) {
            return BridgeProbe.Failed(BridgeWhy.BAD_ANSWER, tip.status, e.message)
        }
        val at = try {
            get(headerPath(tipHeader.height))
        } catch (e: IOException) {
            return BridgeProbe.Failed(whyOf(e))
        }
        if (at.status == 404) return BridgeProbe.BroadcastOnly
        if (at.status !in 200..299) return BridgeProbe.Failed(BridgeWhy.REFUSED, at.status)
        val atHeader = try { BridgeHeaders.parse(at.text()) } catch (e: IOException) {
            return BridgeProbe.Failed(BridgeWhy.BAD_ANSWER, at.status, e.message)
        }
        if (atHeader.height != tipHeader.height || atHeader.header.hashHex() != tipHeader.header.hashHex()) {
            return BridgeProbe.Failed(BridgeWhy.BAD_ANSWER, at.status, "the tip and the header at its height differ")
        }
        return BridgeProbe.Headers(tipHeader.height)
    }

    /** The bridge as one more header source. Every header is rebuilt and hash-checked here; the header store judges the rest. */
    fun headerFeed(): HeaderFeed = Feed("", AtomicLong())

    private fun get(path: String, identity: String = ""): Http.Response =
        transport.send(EgressPolicy.TrafficKind.BRIDGE, route, "GET", path, mapOf("Accept" to "application/json"), null,
            Http.Limits(maxBodyBytes = 16 * 1024), identity = identity, exchangeDeadlineMs = readDeadlineMs)

    private fun whyOf(e: IOException): BridgeWhy = when {
        e is Offline -> BridgeWhy.OFFLINE
        e is Transport.EgressBlocked -> BridgeWhy.NO_ROUTE
        e is Transport.Unreachable -> BridgeWhy.UNREACHABLE
        e.message.orEmpty().endsWith("it took too long") -> BridgeWhy.TIMEOUT
        e is Http.HttpError || e is Transport.ExchangeFailed -> BridgeWhy.BAD_ANSWER
        else -> BridgeWhy.UNREACHABLE
    }

    private inner class Feed(private val identity: String, private val read: AtomicLong) : HeaderFeed {
        override val bytesRead: Long get() = read.get()

        override fun withIdentity(tag: String): HeaderFeed = Feed(tag, read)

        override fun tipHeight(): Int {
            val r = fetch(TIP_PATH)
            if (r.status !in 200..299) throw HeaderSource.HeaderSourceError("the bridge answered ${r.status}")
            return BridgeHeaders.parse(r.text()).height
        }

        override fun batchOn(start: Int, parentHash: ByteArray, limit: Int, kind: EgressPolicy.TrafficKind): List<BlockHeader> {
            require(limit in 1..HeaderSource.BATCH) { "a batch is 1 to ${HeaderSource.BATCH} headers" }
            require(parentHash.size == 32) { "a header's hash is 32 bytes" }
            val out = ArrayList<BlockHeader>()
            var prev = parentHash
            for (i in 0 until minOf(limit, BATCH)) {
                val h = start + i
                val r = fetch(headerPath(h), if (kind == EgressPolicy.TrafficKind.PROOF_HEADERS) identity else "")
                if (r.status == 404) {
                    if (i == 0) throw HeaderSource.HeaderSourceError("the bridge has no header at $h (it is behind the tip it gave)")
                    break
                }
                if (r.status !in 200..299) throw HeaderSource.HeaderSourceError("the bridge answered ${r.status}")
                val got = BridgeHeaders.parse(r.text())
                if (got.height != h) throw HeaderSource.HeaderSourceError("the bridge sent a header for another height than asked")
                if (!got.header.prevHash.contentEquals(prev)) {
                    if (i == 0) throw HeaderSource.ParentMismatch("the bridge's header $h is built on another block than the one held at ${h - 1}")
                    throw HeaderSource.HeaderSourceError("header $h is not built on the one before it")
                }
                out.add(got.header)
                prev = got.header.hash()
            }
            return out
        }

        private fun fetch(path: String, identity: String = ""): Http.Response {
            val r = get(path, identity)
            read.addAndGet(r.body.size.toLong())
            return r
        }
    }

    companion object {
        const val TIP_PATH = "/api/v1/chain/tip/longest"
        fun headerPath(height: Int) = "/chain/header/$height"

        /** Headers one batch asks of a bridge, one request each. */
        const val BATCH = 200

        private val HEX = Regex("^([0-9a-fA-F]{2})+$")
        private val TXID = Regex("^[0-9a-fA-F]{64}$")
    }
}
