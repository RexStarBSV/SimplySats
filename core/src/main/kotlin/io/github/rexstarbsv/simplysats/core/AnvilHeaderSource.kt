// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.util.concurrent.atomic.AtomicLong

/**
 * Block headers from an Anvil node, over the same [Transport] (same egress policy, Tor route and
 * verified TLS) as every other header traffic:
 *  - `GET /headers/tip` -> `{"height": N, "hash": "..."}`
 *  - `GET /chaintracks/v2/headers.bin?height=N&count=M` -> M raw 80-byte headers, silently cut to the
 *    node's own tip and to 2,000, with `X-Start-Height` and `X-Header-Count` giving the range sent.
 * Both headers are checked against what was asked and against the body. A short answer is progress; an
 * empty one is a stall (the source is behind what it claimed), never taken as the chain's end. The node is
 * untrusted exactly as any source: its headers are only candidates for the [HeaderStore].
 */
class AnvilHeaderSource private constructor(
    private val transport: Transport, private val route: () -> Route, private val identity: String, private val read: AtomicLong,
) : HeaderFeed {

    constructor(transport: Transport, route: () -> Route) : this(transport, route, "", AtomicLong())

    override fun withIdentity(tag: String): HeaderFeed = AnvilHeaderSource(transport, route, tag, read)
    override val bytesRead: Long get() = read.get()

    override fun tipHeight(): Int {
        val reply = get("/headers/tip", 64 * 1024, EgressPolicy.TrafficKind.NON_LINKING, "application/json")
        val parsed = try { JsonReader.parse(reply.text(), 64 * 1024, 64) } catch (e: JsonReader.JsonError) {
            throw HeaderSource.HeaderSourceError("the Anvil node's tip is not JSON this wallet reads")
        }
        val height = (parsed as? Map<*, *>)?.get("height") as? Long
            ?: throw HeaderSource.HeaderSourceError("the Anvil node's tip names no height")
        if (height < 0 || height > Int.MAX_VALUE) throw HeaderSource.HeaderSourceError("the Anvil node's tip height is not one")
        return height.toInt()
    }

    override fun batchOn(start: Int, parentHash: ByteArray, limit: Int, kind: EgressPolicy.TrafficKind): List<BlockHeader> {
        require(limit in 1..HeaderSource.BATCH) { "a batch is 1 to ${HeaderSource.BATCH} headers" }
        require(parentHash.size == 32) { "a header's hash is 32 bytes" }
        val reply = get("/chaintracks/v2/headers.bin?height=$start&count=$limit", limit * 80 + 1024, kind, "application/octet-stream")
        val gotStart = reply.header("x-start-height")?.trim()?.toIntOrNull()
        val gotCount = reply.header("x-header-count")?.trim()?.toIntOrNull()
        if (gotStart == null || gotCount == null) throw HeaderSource.HeaderSourceError("the Anvil node's reply does not say which headers it holds")
        if (gotCount < 0 || gotCount > limit) throw HeaderSource.HeaderSourceError("the Anvil node sent more headers than were asked for")
        if (gotCount == 0) throw HeaderSource.HeaderSourceError("the Anvil node has no headers from $start (it is behind the tip it gave)")
        if (gotStart != start) throw HeaderSource.HeaderSourceError("the Anvil node sent a range that starts elsewhere than asked")
        if (reply.body.size != gotCount * 80) throw HeaderSource.HeaderSourceError("the Anvil node's body does not hold the count it names")
        return RawHeaders.link(reply.body, start, parentHash, limit)
    }

    private fun get(path: String, maxBody: Int, kind: EgressPolicy.TrafficKind, accept: String): Http.Response {
        val response = transport.send(kind, route(), "GET", path, mapOf("Accept" to accept), null, Http.Limits(maxBodyBytes = maxBody),
            identity = if (kind == EgressPolicy.TrafficKind.PROOF_HEADERS) identity else "")
        read.addAndGet(response.body.size.toLong())
        if (!response.ok) throw HeaderSource.HeaderSourceError("the Anvil node answered ${response.status}")
        return response
    }
}
