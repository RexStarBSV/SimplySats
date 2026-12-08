// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.tools

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Checkpoints
import io.github.rexstarbsv.simplysats.core.Difficulty
import io.github.rexstarbsv.simplysats.core.HeaderStore
import io.github.rexstarbsv.simplysats.core.Hex
import java.io.File
import java.math.BigInteger

/**
 * SimplySats's own generator for the mainnet header pack and ladder. `gradle :core:writeHeaderPack -PrawHeaders=<file>`
 * runs it; the build never does (a test only reads what it wrote).
 *
 * Input: a raw file of consecutive 80-byte mainnet headers from the genesis block (height 0) upward, at least to the
 * checkpoint. The checkpoint height is the argument, or by default the last multiple of 1,000 at least 1,000 below the
 * file's last header. Every header up to the checkpoint is checked before anything is written:
 *  - the genesis block's hash;
 *  - linkage (each header's previous hash is the hash before it) and proof of work against its own bits;
 *  - time: later than the median of the eleven before it, and not more than two hours past the last header's time;
 *  - difficulty: below height 478,559 the original 2,016-block retarget; from 478,559 to the first block under
 *    the 144-block rule the same retarget plus the emergency adjustment (target up by a quarter when the last six
 *    blocks took over twelve hours by median time); from there [Difficulty.mainnetBits], the rule the app enforces.
 * It then writes, in the form [Checkpoints] reads:
 *  - `mainnet-<base>.bin`: the headers from `checkpoint - 147` to the checkpoint, 80 bytes each;
 *  - `mainnet-ladder.bin`: the hash (internal byte order, 32 bytes) of every 1,000th header from the genesis block
 *    to the last one below the pack's first header;
 *  - `mainnet-checkpoint.txt`: height, hash, header, total chain work and the pack and ladder digests, which the
 *    independent verifier (`tools/verify_header_pack.py`) and a test read.
 */
object HeaderPackTool {

    const val GENESIS_HASH = "000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f"
    const val PACK_HEADERS = Difficulty.WINDOW + 1
    const val EDA_START = 478_559
    private const val RETARGET = 2016
    private const val TIMESPAN = 14L * 24 * 3600
    private val POW_LIMIT = Difficulty.MAINNET_POW_LIMIT

    class Refused(message: String) : Exception(message)

    class Result(val checkpoint: Int, val baseHeight: Int, val pack: ByteArray, val ladder: ByteArray, val chainWork: BigInteger, val manifest: String)

    /** Reads [raw], checks every header up to [checkpoint] (default: see above) and returns what to ship. */
    fun build(raw: ByteArray, checkpoint: Int? = null): Result {
        if (raw.size % 80 != 0 || raw.isEmpty()) throw Refused("the file is not whole headers")
        val count = raw.size / 80
        val cp = checkpoint ?: ((count - 1 - 1000) / 1000 * 1000)
        if (cp < PACK_HEADERS || cp >= count) throw Refused("the checkpoint $cp is outside the file (${count - 1} is the last header)")
        val headers = ArrayList<BlockHeader>(cp + 1)
        for (i in 0..cp) headers.add(BlockHeader(raw.copyOfRange(80 * i, 80 * i + 80)))
        val lastTime = BlockHeader(raw.copyOfRange(80 * (count - 1), 80 * count)).time
        val cumulative = Array<BigInteger>(cp + 1) { BigInteger.ZERO }
        if (headers[0].hashHex() != GENESIS_HASH) throw Refused("height 0 is not the genesis block")
        if (!headers[0].prevHash.all { it == 0.toByte() }) throw Refused("the genesis header has a previous hash")
        cumulative[0] = headers[0].work()
        val view = object : HeaderStore.ChainView {
            override fun header(height: Int): BlockHeader? = headers.getOrNull(height)
            override fun workThrough(height: Int): BigInteger? = cumulative.getOrNull(height)
        }
        for (h in 1..cp) {
            val hd = headers[h]
            fun bad(why: String): Nothing = throw Refused("header $h: $why")
            if (!hd.prevHash.contentEquals(headers[h - 1].hash())) bad("does not link to the header before it")
            if (!hd.meetsProofOfWork()) bad("does not meet its proof of work")
            val times = (maxOf(0, h - 11) until h).map { headers[it].time }.sorted()
            if (hd.time <= times[times.size / 2]) bad("its time is not past the median of the eleven before it")
            if (hd.time > lastTime + 2 * 3600) bad("its time is more than two hours past the last header")
            val expected = expectedBits(h, view)
            if (hd.bits != expected) bad("its bits are %08x, the rule gives %08x".format(hd.bits, expected))
            cumulative[h] = cumulative[h - 1] + hd.work()
        }
        val base = cp - (PACK_HEADERS - 1)
        val pack = raw.copyOfRange(80 * base, 80 * (cp + 1))
        val rungs = (base - 1) / 1000
        val ladder = ByteArray(32 * (rungs + 1))
        for (r in 0..rungs) headers[r * 1000].hash().copyInto(ladder, 32 * r)
        val tip = headers[cp]
        val manifest = buildString {
            append("simplysats-header-pack-v1\n")
            append("network mainnet\n")
            append("height $cp\n")
            append("hash ${tip.hashHex()}\n")
            append("header ${Hex.encode(tip.raw)}\n")
            append("chainwork %064x\n".format(cumulative[cp]))
            append("pack-base $base\n")
            append("pack-headers $PACK_HEADERS\n")
            append("pack-sha256 ${sha(pack)}\n")
            append("ladder-entries ${rungs + 1}\n")
            append("ladder-sha256 ${sha(ladder)}\n")
        }
        return Result(cp, base, pack, ladder, cumulative[cp], manifest)
    }

    /** The bits the network's rule gives the header at [h]. */
    fun expectedBits(h: Int, view: HeaderStore.ChainView): Long {
        if (h - 1 >= DAA_PARENT) return Difficulty.mainnetBits(h, view) ?: throw Refused("header $h: the difficulty window is missing")
        if (h % RETARGET == 0) return retarget(h, view)
        if (h < EDA_START) return view.header(h - 1)!!.bits
        return eda(h, view)
    }

    /** The 144-block rule ([Difficulty]) governs every block whose parent is at or past this height. */
    const val DAA_PARENT = 504_031

    private fun retarget(h: Int, view: HeaderStore.ChainView): Long {
        val prev = view.header(h - 1)!!
        val first = view.header(h - RETARGET)!!
        val span = (prev.time - first.time).coerceIn(TIMESPAN / 4, TIMESPAN * 4)
        val target = (BlockHeader.decodeBits(prev.bits) * BigInteger.valueOf(span) / BigInteger.valueOf(TIMESPAN)).min(POW_LIMIT)
        return Difficulty.compact(target)
    }

    private fun mtp(height: Int, view: HeaderStore.ChainView): Long =
        (height - 10..height).map { view.header(it)!!.time }.sorted()[5]

    private fun eda(h: Int, view: HeaderStore.ChainView): Long {
        val prev = view.header(h - 1)!!
        val six = mtp(h - 1, view) - mtp(h - 1 - 6, view)
        if (six < 12 * 3600) return prev.bits
        val t = BlockHeader.decodeBits(prev.bits)
        return Difficulty.compact((t + t.shiftRight(2)).min(POW_LIMIT))
    }

    private fun sha(b: ByteArray): String = Hex.encode(java.security.MessageDigest.getInstance("SHA-256").digest(b))

    /** Args: raw headers file, output directory, optional checkpoint height. */
    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size in 2..3) { "usage: HeaderPackTool <raw headers file> <output directory> [checkpoint height]" }
        val r = try { build(File(args[0]).readBytes(), args.getOrNull(2)?.toInt()) } catch (e: Refused) {
            System.err.println("REFUSED: ${e.message}"); kotlin.system.exitProcess(2)
        }
        val out = File(args[1]).also { it.mkdirs() }
        File(out, "mainnet-${r.baseHeight}.bin").writeBytes(r.pack)
        File(out, "mainnet-ladder.bin").writeBytes(r.ladder)
        File(out, "mainnet-checkpoint.txt").writeText(r.manifest)
        print(r.manifest)
        check(Checkpoints.MAINNET_BASE_HEIGHT == r.baseHeight) { "Checkpoints.MAINNET_BASE_HEIGHT is ${Checkpoints.MAINNET_BASE_HEIGHT}, the pack starts at ${r.baseHeight}" }
    }
}
