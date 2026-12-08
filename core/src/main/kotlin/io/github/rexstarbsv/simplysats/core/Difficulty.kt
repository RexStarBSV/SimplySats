// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.math.BigInteger

/**
 * The difficulty each header must carry, as [HeaderStore.BitsRule]s, so a header source
 * cannot hand the wallet a chain of its own made at an easier difficulty than the network's: with one
 * source and no rule, proof-of-work and most-work alone would accept such a chain whenever nothing
 * competes with it. A phone that trusts one header source needs it.
 *
 * MAINNET: the rule BSV runs since height 504,031 (the November 2017 upgrade it keeps): the work done
 * over the last 144 blocks, between the median-timestamped of the three blocks at each end of the
 * window, scaled to one block per 600 seconds, the timespan held within [72, 288] x 600 s, and the
 * target capped at the network's limit. Pinned against real mainnet headers in the tests: every
 * header there carries exactly the bits this computes.
 *
 * REGTEST: no retargeting, every header carries the limit's bits (0x207fffff).
 *
 * TESTNET: no rule here. Its extra rule (the limit's bits after 20 minutes without a block) could not
 * be pinned against real testnet headers, and a rule that might be wrong would refuse the real chain;
 * testnet keeps the checkpoint and most-work, and says so.
 */
object Difficulty {

    /** Mainnet's proof-of-work limit: 2^224 - 1 (bits 0x1d00ffff). */
    val MAINNET_POW_LIMIT: BigInteger = BigInteger.ONE.shiftLeft(224) - BigInteger.ONE

    /** The headers the mainnet rule reads before the one it checks. */
    const val WINDOW = 147

    private const val SPACING = 600L
    private val TWO_256: BigInteger = BigInteger.ONE.shiftLeft(256)

    /** The mainnet rule. */
    val mainnet: HeaderStore.BitsRule = HeaderStore.BitsRule { height, header, chain ->
        val expected = mainnetBits(height, chain)
            ?: return@BitsRule "the $WINDOW headers before it are not held, so its difficulty cannot be checked"
        if (header.bits == expected) null
        else "its difficulty bits are %08x, and the network's rule gives %08x".format(header.bits, expected)
    }

    /** The regtest rule: no retargeting. */
    val regtest: HeaderStore.BitsRule = HeaderStore.BitsRule { _, header, _ ->
        if (header.bits == 0x207fffffL) null else "its difficulty bits are %08x, and regtest's are 207fffff".format(header.bits)
    }

    /** The bits mainnet's rule gives the header at [height], or null without the window before it. */
    fun mainnetBits(height: Int, chain: HeaderStore.ChainView): Long? {
        val prev = height - 1
        val last = suitable(prev, chain) ?: return null
        val first = suitable(prev - 144, chain) ?: return null
        // The work of the blocks after `first` through `last`, from the cumulative sums the chain keeps.
        var work = (chain.workThrough(last.first) ?: return null) - (chain.workThrough(first.first) ?: return null)
        work *= BigInteger.valueOf(SPACING)
        var span = last.second.time - first.second.time
        span = span.coerceIn(72 * SPACING, 288 * SPACING)
        work /= BigInteger.valueOf(span)
        if (work.signum() <= 0) return null
        val target = (TWO_256 - work) / work
        return compact(target.min(MAINNET_POW_LIMIT))
    }

    /** Of the headers at [height], `height-1` and `height-2`, the one with the median timestamp. */
    private fun suitable(height: Int, chain: HeaderStore.ChainView): Pair<Int, BlockHeader>? {
        val b = arrayOf(
            (height - 2) to (chain.header(height - 2) ?: return null),
            (height - 1) to (chain.header(height - 1) ?: return null),
            height to (chain.header(height) ?: return null),
        )
        // The sorting network the node uses, so equal timestamps resolve the same way.
        if (b[0].second.time > b[2].second.time) b[0] = b[2].also { b[2] = b[0] }
        if (b[0].second.time > b[1].second.time) b[0] = b[1].also { b[1] = b[0] }
        if (b[1].second.time > b[2].second.time) b[1] = b[2].also { b[2] = b[1] }
        return b[1]
    }

    /** A target in the compact `bits` form, as the node encodes it. */
    fun compact(target: BigInteger): Long {
        require(target.signum() >= 0) { "a target is not negative" }
        var size = (target.bitLength() + 7) / 8
        var mantissa = if (size <= 3) target.shiftLeft(8 * (3 - size)).toLong() else target.shiftRight(8 * (size - 3)).toLong()
        if (mantissa and 0x00800000L != 0L) {
            mantissa = mantissa ushr 8
            size++
        }
        return mantissa or (size.toLong() shl 24)
    }
}
