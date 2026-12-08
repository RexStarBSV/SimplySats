// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.scale

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.EgressPolicy
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.HeaderFeed
import io.github.rexstarbsv.simplysats.core.HeaderSource
import io.github.rexstarbsv.simplysats.core.Json
import io.github.rexstarbsv.simplysats.core.RawHeaders
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumClient
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection

/**
 * An honest in-process ElectrumX connection over a [VirtualChain]: `blockchain.transaction.get_merkle`,
 * `blockchain.block.headers` and `blockchain.headers.subscribe`, and a [custom] hook for anything else (a reply body, or null).
 * It counts requests by method and reply bytes.
 */
class ScaleOperator(private val chain: VirtualChain) : ElectrumConnection {
    val requests = HashMap<String, Int>()
    var replyBytes = 0L
    var lastReplyBytes = 0
    /** Bends the branch before it is sent. */
    var branchTamper: (MutableList<ByteArray>) -> Unit = {}
    var custom: (method: String, params: List<*>) -> String? = { _, _ -> null }
    /** Block positions to serve for a txid (hex, display order). */
    val where = HashMap<String, Pair<Int, Long>>()

    fun asked(method: String) = requests[method] ?: 0

    override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
        val msg = Json.parse(request) as Map<*, *>
        val id = msg["id"] as Long
        val method = msg["method"] as String
        val params = msg["params"] as List<*>
        requests[method] = asked(method) + 1
        val result = custom(method, params) ?: when (method) {
            "blockchain.headers.subscribe" -> {
                val tip = chain.header(chain.tipHeight)
                """{"height":${chain.tipHeight},"hex":"${Hex.encode(tip.raw)}"}"""
            }
            "blockchain.block.headers" -> {
                val start = (params[0] as Long).toInt()
                val count = minOf((params[1] as Long).toInt(), chain.tipHeight - start + 1)
                val hex = StringBuilder()
                for (h in start until start + count) hex.append(Hex.encode(chain.header(h).raw))
                """{"count":$count,"hex":"$hex","max":2016}"""
            }
            "blockchain.transaction.get_merkle" -> {
                val txid = params[0] as String
                val height = (params[1] as Long).toInt()
                val (h, pos) = where[txid] ?: error("no such transaction")
                check(h == height)
                val tree = chain.tree(height)!!
                val branch = tree.branch(pos).toMutableList()
                branchTamper(branch)
                val shown = branch.joinToString(",") { "\"" + Hex.encode(it.reversedArray()) + "\"" }
                """{"block_height":$height,"merkle":[$shown],"pos":$pos}"""
            }
            else -> error("method not served: $method")
        }
        val reply = """{"jsonrpc":"2.0","id":$id,"result":$result}""".toByteArray()
        lastReplyBytes = reply.size
        replyBytes += reply.size
        return reply
    }

    override fun close() {}
}

/** A [HeaderFeed] that reads a [ScaleOperator] through the app's own [ElectrumClient]. */
class ScaleHeaderFeed(private val operator: ScaleOperator) : HeaderFeed {
    private val client = ElectrumClient(operator)
    override val bytesRead: Long get() = operator.replyBytes
    override fun tipHeight(): Int = client.tip().height
    override fun batchOn(start: Int, parentHash: ByteArray, limit: Int, kind: EgressPolicy.TrafficKind): List<BlockHeader> =
        RawHeaders.link(client.blockHeaders(start, limit), start, parentHash, limit)
}
