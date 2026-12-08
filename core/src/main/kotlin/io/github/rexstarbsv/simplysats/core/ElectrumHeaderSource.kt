// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.ClientId
import java.util.concurrent.atomic.AtomicLong

/**
 * Block headers from an ElectrumX-protocol server, JSON-RPC one value per
 * line over the same [Transport] as every other header traffic (same egress policy and Tor route, TLS
 * verified with a fresh context per connection; a connection serves one call):
 *  - the tip height from `blockchain.headers.subscribe` (its `height`);
 *  - headers from `blockchain.block.headers(start, count)` -> `{count, hex, max}`, `hex` the 80-byte
 *    headers joined, `count` at most what was asked (and at most 2016).
 * Each call opens with `server.version`. Untrusted like any source: the headers are candidates the
 * [HeaderStore] judges; an empty answer is a stall, a refusal or a wrong count an error.
 */
class ElectrumHeaderSource private constructor(
    private val transport: Transport, private val route: () -> Route, private val identity: String, private val read: AtomicLong,
) : HeaderFeed {

    constructor(transport: Transport, route: () -> Route) : this(transport, route, "", AtomicLong())

    override fun withIdentity(tag: String): HeaderFeed = ElectrumHeaderSource(transport, route, tag, read)
    override val bytesRead: Long get() = read.get()

    override fun tipHeight(): Int {
        val result = call("blockchain.headers.subscribe", "[]", 64 * 1024, EgressPolicy.TrafficKind.NON_LINKING)
        val height = (result as? Map<*, *>)?.get("height") as? Long
            ?: throw HeaderSource.HeaderSourceError("the ElectrumX server's tip names no height")
        if (height < 0 || height > Int.MAX_VALUE) throw HeaderSource.HeaderSourceError("the ElectrumX server's tip height is not one")
        return height.toInt()
    }

    override fun batchOn(start: Int, parentHash: ByteArray, limit: Int, kind: EgressPolicy.TrafficKind): List<BlockHeader> {
        require(limit in 1..HeaderSource.BATCH) { "a batch is 1 to ${HeaderSource.BATCH} headers" }
        require(parentHash.size == 32) { "a header's hash is 32 bytes" }
        val result = call("blockchain.block.headers", "[$start,$limit]", limit * 160 + 4096, kind) as? Map<*, *>
            ?: throw HeaderSource.HeaderSourceError("the ElectrumX server's headers reply is not an object")
        val count = result["count"] as? Long ?: throw HeaderSource.HeaderSourceError("the ElectrumX server's headers reply names no count")
        val hex = result["hex"] as? String ?: throw HeaderSource.HeaderSourceError("the ElectrumX server's headers reply carries no hex")
        if (count < 0 || count > limit) throw HeaderSource.HeaderSourceError("the ElectrumX server sent more headers than were asked for")
        if (count == 0L) throw HeaderSource.HeaderSourceError("the ElectrumX server has no headers from $start (it is behind the tip it gave)")
        if (hex.length.toLong() != count * 160 || !HEX.matches(hex)) {
            throw HeaderSource.HeaderSourceError("the ElectrumX server's hex does not hold the count it names")
        }
        return RawHeaders.link(Hex.decode(hex.lowercase()), start, parentHash, limit)
    }

    /** One call: `server.version` then [method]; the method's result, or an IOException. */
    private fun call(method: String, params: String, maxLine: Int, kind: EgressPolicy.TrafficKind): Any? {
        val lines = transport.exchangeLines(kind, route(),
            listOf("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server.version\",\"params\":${ClientId.PARAMS}}",
                   "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"$method\",\"params\":$params}"),
            replies = 2, maxLineBytes = maxLine, identity = if (kind == EgressPolicy.TrafficKind.PROOF_HEADERS) identity else "")
        read.addAndGet(lines.sumOf { it.length }.toLong())
        // A server may answer pipelined calls in either order: read both lines, take the id-2 reply, and refuse an error on id 1.
        val parsed = lines.take(2).map { line ->
            try { JsonReader.parse(line, maxLine, 64) } catch (e: JsonReader.JsonError) {
                throw HeaderSource.HeaderSourceError("the ElectrumX server's reply is not JSON this wallet reads")
            } as? Map<*, *> ?: throw HeaderSource.HeaderSourceError("the ElectrumX server's reply is not an object")
        }
        parsed.firstOrNull { it["id"] == 1L }?.let {
            if (it["error"] != null) throw HeaderSource.HeaderSourceError("the ElectrumX server refused the version call")
        }
        val reply = parsed.firstOrNull { it["id"] == 2L }
            ?: throw HeaderSource.HeaderSourceError("the ElectrumX server's reply answers another call")
        if (reply["error"] != null) throw HeaderSource.HeaderSourceError("the ElectrumX server refused the call")
        return reply["result"]
    }

    private companion object {
        val HEX = Regex("^[0-9a-fA-F]*$")
    }
}
