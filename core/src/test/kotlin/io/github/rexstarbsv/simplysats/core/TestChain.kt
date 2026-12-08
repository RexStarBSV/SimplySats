// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * Blocks of the tests' own transactions: merkle trees built the network's way (an odd
 * level pairs its last node with itself), TSC paths read off them, and a regtest chain mined on the
 * store, so a proof the tests serve folds to a header the store really holds.
 */
fun sha256d(b: ByteArray): ByteArray {
    val md = MessageDigest.getInstance("SHA-256")
    return md.digest(md.digest(b))
}

/** Every level of the merkle tree over [leaves] (internal order), the leaves first, the root last. */
fun merkleLevels(leaves: List<ByteArray>): List<List<ByteArray>> {
    require(leaves.isNotEmpty())
    val out = mutableListOf(leaves)
    var level = leaves
    while (level.size > 1) {
        level = (level.indices step 2).map { i -> sha256d(level[i] + (level.getOrNull(i + 1) ?: level[i])) }
        out.add(level)
    }
    return out
}

/** The TSC nodes for the leaf at [index]: each sibling as display hex, `"*"` where it is the leaf's own duplicate. */
fun tscNodes(levels: List<List<ByteArray>>, index: Int): List<String> {
    var i = index
    return levels.dropLast(1).map { level ->
        val sibling = level.getOrNull(i xor 1)
        i = i shr 1
        if (sibling == null) "*" else Hex.encode(sibling.reversedArray())
    }
}

/** A TSC proof as an indexer serves it, in the shapes [JsonReader] gives. */
fun tscJson(txid: String, index: Int, nodes: List<String>, target: String, targetType: String? = null): Map<String, Any?> =
    linkedMapOf<String, Any?>("index" to index.toLong(), "txOrId" to txid, "target" to target, "nodes" to nodes)
        .also { if (targetType != null) it["targetType"] = targetType }

/** A transaction paying [outputs] (script, sats) from a made-up coin [tag] names. */
fun payment(tag: Int, outputs: List<Pair<ByteArray, Long>>): Tx =
    Tx(1, listOf(Tx.Input(sha256d(byteArrayOf(tag.toByte(), (tag shr 8).toByte(), 7)), 0, byteArrayOf(0x51), 0xffffffffL)),
        outputs.map { (script, sats) -> Tx.Output(sats, script) }, 0)

/** A transaction spending [coins] (txid, vout) to [outputs]. */
fun spending(coins: List<Pair<String, Int>>, outputs: List<Pair<ByteArray, Long>>): Tx =
    Tx(1, coins.map { (txid, vout) -> Tx.Input(Hex.decode(txid).reversedArray(), vout.toLong(), byteArrayOf(0x51), 0xffffffffL) },
        outputs.map { (script, sats) -> Tx.Output(sats, script) }, 0)

/** A regtest chain on [store]: each block a stand-in coinbase and the transactions given, mined at regtest's difficulty. */
class TestChain(val store: HeaderStore) {
    /** Where each mined transaction is: its height, its index in the block, and the block's tree. */
    class Placed(val height: Int, val index: Int, val levels: List<List<ByteArray>>, val header: BlockHeader)

    val placed = HashMap<String, Placed>()
    private var mined = 0

    /** Mine one block holding [txs] on the store's tip; returns its height. */
    fun mine(txs: List<Tx>): Int = fork(store.tipHeight + 1, listOf(txs))

    /**
     * Mine a branch of [blocks] whose first block is at [from], on the header held at `from - 1`, and
     * offer it whole (a branch is taken only with more work); returns the branch's last height.
     */
    fun fork(from: Int, blocks: List<List<Tx>>): Int {
        var prev = store.header(from - 1)!!
        val headers = ArrayList<BlockHeader>()
        val where = ArrayList<Pair<List<Tx>, List<List<ByteArray>>>>()
        for (txs in blocks) {
            val all = listOf(payment(60_000 + mined++, listOf(byteArrayOf(0x6a) to 0L))) + txs     // a stand-in coinbase
            val levels = merkleLevels(all.map { Hex.decode(it.txidHex()).reversedArray() })
            prev = mineHeader(prev, levels.last()[0])
            headers.add(prev)
            where.add(all to levels)
        }
        store.offer(from, headers)
        for ((n, pair) in where.withIndex()) {
            val (all, levels) = pair
            all.forEachIndexed { i, tx -> placed[tx.txidHex()] = Placed(from + n, i, levels, headers[n]) }
        }
        return from + blocks.size - 1
    }

    /** The TSC proof of a mined [txid], naming its block by hash. */
    fun proof(txid: String): Map<String, Any?> {
        val p = placed.getValue(txid)
        return tscJson(txid, p.index, tscNodes(p.levels, p.index), p.header.hashHex())
    }

    private fun mineHeader(prev: BlockHeader, root: ByteArray): BlockHeader {
        var nonce = 0L
        while (true) {
            val raw = ByteArrayOutputStream().apply {
                le(0x20000000); write(prev.hash()); write(root); le(prev.time + 1); le(0x207fffffL); le(nonce)
            }.toByteArray()
            val h = BlockHeader(raw)
            if (h.meetsProofOfWork()) return h
            nonce++
        }
    }

    private fun ByteArrayOutputStream.le(v: Long) { for (i in 0 until 4) write(((v ushr (8 * i)) and 0xff).toInt()) }
}

/**
 * An in-memory header feed serving [rows] (height to header), linked as a real source's reply is; [tamper] edits
 * a reply's raw headers before they are linked. [paths] records each request.
 */
class HeaderFeedFake(private val rows: (Int) -> BlockHeader?) : AutoCloseable {
    val paths: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())
    @Volatile var tamper: (MutableList<ByteArray>) -> Unit = {}
    private val served = java.util.concurrent.atomic.AtomicLong()
    /** The tip the fake claims; null is the highest height [rows] has. */
    @Volatile var tip: Int? = null
    val headers: HeaderFeed = object : HeaderFeed {
        override val bytesRead: Long get() = served.get()

        override fun tipHeight(): Int {
            paths.add("tip")
            return tip ?: (MAX_SCAN downTo 0).firstOrNull { rows(it) != null } ?: 0
        }

        override fun batchOn(start: Int, parentHash: ByteArray, limit: Int, kind: EgressPolicy.TrafficKind): List<BlockHeader> {
            paths.add("/v1/block_header/list/$start?limit=$limit")
            val raws = (start until start + limit).mapNotNull { rows(it)?.raw }.toMutableList()
            tamper(raws)
            served.addAndGet(raws.sumOf { it.size.toLong() })
            return RawHeaders.link(raws.fold(ByteArray(0)) { a, b -> a + b }, start, parentHash, limit)
        }
    }

    private companion object { const val MAX_SCAN = 1_100_000 }
    override fun close() {}
}


/** The proof a [tscJson] reply holds, built straight from its fields (the app reads proofs from a server's merkle branch, not from this shape). */
fun tscProof(json: Map<String, Any?>): Tsc.Proof {
    @Suppress("UNCHECKED_CAST")
    val nodes = (json["nodes"] as List<String>).map { if (it == "*") null else Hex.decode(it).reversedArray() }
    val type = when (json["targetType"]) {
        null, "hash" -> Tsc.TargetType.HASH
        "header" -> Tsc.TargetType.HEADER
        else -> Tsc.TargetType.MERKLE_ROOT
    }
    return Tsc.Proof(json["index"] as Long, nodes, (json["target"] as String).lowercase(), type)
}

/** The transaction a hex string holds. */
fun txFromHex(hex: String): Tx = Tx.parseExact(Hex.decode(hex))
