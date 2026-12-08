// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.send

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.electrum.FailReason
import io.github.rexstarbsv.simplysats.core.electrum.LookupEngine
import io.github.rexstarbsv.simplysats.core.electrum.NotEnoughOperators
import io.github.rexstarbsv.simplysats.core.electrum.Purpose
import io.github.rexstarbsv.simplysats.core.electrum.ServerTip
import io.github.rexstarbsv.simplysats.core.electrum.UnspentAnswer

/**
 * A coin about to be spent, with the address it sits at (the second operator is chosen by that address).
 * [height] is the block the coin was proven in (its pinned header's height): the second operator must report the same one.
 * [reportedBy] are the operators that reported the coin in the pass that found it: never asked to confirm it. Empty when
 * that is not known (a state file from before it was kept): that coin is not checked, it is "cannot check now".
 */
class CheckCoin(val txid: String, val vout: Int, val sats: Long, val address: String, val height: Int? = null, val reportedBy: Set<String> = emptySet()) {
    override fun toString(): String = "CheckCoin(vout=$vout)"
}

/** What the second-operator check found. */
sealed interface SpendCheckResult {
    data object Clear : SpendCheckResult

    /** A second operator did not list these coins as unspent with their value: spent, or unknown to it. Never a warning. */
    class Refused(val coins: Set<Pair<String, Int>>) : SpendCheckResult

    /** No second operator answered for every coin (none set, none reachable, no route, a pass cut short). */
    data object CannotCheck : SpendCheckResult

    /**
     * Only with the minimum of sources at 1: no second source could be reached for some coin, so it was asked of one
     * source only. The spend goes ahead only with the user's tick, given for that spend alone.
     */
    data object OneSourceOnly : SpendCheckResult
}

/** The tip of the header chain this wallet holds, and the headers under it: what a second operator's tip is held against. */
class HeldTip(val height: Int, val headerAt: (Int) -> BlockHeader?)

/** Blocks an operator's tip may lag ours by: one block can be found between our sync and the check. */
const val TIP_SLACK = 1

/**
 * True when [t] is no more than [TIP_SLACK] below the held tip, and, at a height the held chain has, is the same header.
 * A tip above ours is accepted unverified (we are the ones behind). It only catches lag: an operator that reports a fresh
 * tip while serving an old list is not caught, and a spend that is only in the mempool does not move the tip. No money
 * is at risk either way, a double spend fails at broadcast.
 */
internal fun freshEnough(held: HeldTip): (ServerTip) -> Boolean = { t ->
    t.height >= held.height - TIP_SLACK &&
        (t.height > held.height || held.headerAt(t.height)?.raw?.contentEquals(t.header) == true)
}

/** [held] null (no header chain to hold the operator's tip against) is [SpendCheckResult.CannotCheck]. */
fun interface SpendCheck {
    fun check(engine: LookupEngine, coins: List<CheckCoin>, held: HeldTip?): SpendCheckResult
}

/** For each address, every operator that reported a coin at it: the second operator is never one of them. */
internal fun avoiding(coins: List<CheckCoin>): (String) -> Set<String> {
    val byAddress = coins.groupBy { it.address }.mapValues { (_, l) -> l.flatMap { it.reportedBy }.toSet() }
    return { byAddress[it].orEmpty() }
}

/** What a second operator said about one coin. */
enum class CoinVerdict { STILL_UNSPENT, SPENT, UNKNOWN }

/**
 * Asks the second ranked operator of each coin's address (never the one that reports it) whether the coins are
 * listed unspent with the same value (and the same height when one is given). Null when no second operator could
 * be asked at all (fewer than two operators, no route, no coins).
 */
internal fun askSecondOperator(engine: LookupEngine, coins: List<CheckCoin>, purpose: Purpose, held: HeldTip?): Map<Pair<String, Int>, CoinVerdict>? {
    if (coins.isEmpty() || held == null) return null
    val known = coins.filter { it.reportedBy.isNotEmpty() }
    if (known.isEmpty()) return null
    val pass = engine.newPass()
    try {
        val report = try {
            pass.unspent(known.map { it.address }, purpose, avoid = avoiding(known), tipCheck = freshEnough(held))
        } catch (e: NotEnoughOperators) {
            return null
        }
        val deferred = report.deferred.map { it.address }.toSet()
        val out = LinkedHashMap<Pair<String, Int>, CoinVerdict>()
        for (c in coins) {
            val listed = report.answers[c.address].orEmpty().filterIsInstance<UnspentAnswer.Listed>()
            out[c.txid to c.vout] = when {
                c.reportedBy.isEmpty() -> CoinVerdict.UNKNOWN
                c.address in deferred || listed.isEmpty() -> CoinVerdict.UNKNOWN
                listed.none { l -> l.coins.any { it.txid == c.txid && it.vout == c.vout && it.value == c.sats && (c.height == null || it.height == c.height) } } -> CoinVerdict.SPENT
                else -> CoinVerdict.STILL_UNSPENT
            }
        }
        return out
    } finally {
        pass.close()
    }
}

/**
 * Spec 7.2: before signing is offered, every coin about to be spent is asked of an operator other than the one that
 * reported it, through the spreader's [Purpose.PRE_SPEND] (the second ranked operator of each coin's address, on a
 * circuit of its own). Each coin must be listed unspent with the same value. A coin the second operator does not list
 * is refused, whatever the first said; a coin nobody could be asked about is "cannot check now".
 *
 * With [run]'s allowOne (the minimum of sources is 1) a coin the second ranked operator did not answer for is asked of
 * the next ranked one, and so on; only when no operator but the first could be reached is it
 * [SpendCheckResult.OneSourceOnly], and a route that is blocked (offline, no Tor) is never that.
 */
object SecondOperatorCheck : SpendCheck {
    override fun check(engine: LookupEngine, coins: List<CheckCoin>, held: HeldTip?): SpendCheckResult = run(engine, coins, allowOne = false, held = held)

    fun run(engine: LookupEngine, coins: List<CheckCoin>, allowOne: Boolean, held: HeldTip?): SpendCheckResult {
        if (held == null || coins.isEmpty() || coins.any { it.reportedBy.isEmpty() }) return SpendCheckResult.CannotCheck
        val pass = engine.newPass()
        try {
            val last = if (allowOne) engine.spreader.operators.size - 1 else 1
            val open = ArrayList(coins)
            val spent = LinkedHashSet<Pair<String, Int>>()
            var blocked = false
            var rank = 1
            while (open.isNotEmpty() && rank <= last) {
                val report = try {
                    pass.unspent(open.map { it.address }.distinct(), Purpose.PRE_SPEND, rank, avoiding(open), freshEnough(held))
                } catch (e: NotEnoughOperators) {
                    break
                }
                val deferred = report.deferred.map { it.address }.toSet()
                for (list in report.answers.values) {
                    if (list.any { it is UnspentAnswer.Failed && it.reason == FailReason.BLOCKED }) blocked = true
                }
                for (c in open.toList()) {
                    val listed = report.answers[c.address].orEmpty().filterIsInstance<UnspentAnswer.Listed>()
                    if (c.address in deferred || listed.isEmpty()) continue
                    open.remove(c)
                    if (listed.none { l -> l.coins.any { it.txid == c.txid && it.vout == c.vout && it.value == c.sats && (c.height == null || it.height == c.height) } }) {
                        spent += c.txid to c.vout
                    }
                }
                rank++
            }
            return when {
                spent.isNotEmpty() -> SpendCheckResult.Refused(spent)
                open.isEmpty() -> SpendCheckResult.Clear
                allowOne && !blocked -> SpendCheckResult.OneSourceOnly
                else -> SpendCheckResult.CannotCheck
            }
        } finally {
            pass.close()
        }
    }
}

/** The check the app uses: the rule of the saved minimum of sources, read at every spend. */
class MinSourcesCheck(private val minSources: () -> Int) : SpendCheck {
    override fun check(engine: LookupEngine, coins: List<CheckCoin>, held: HeldTip?): SpendCheckResult =
        SecondOperatorCheck.run(engine, coins, allowOne = minSources() == 1, held = held)
}

/** The manual "check with a second source" over a whole wallet's coins ([Purpose.SECOND_SOURCE]): a verdict for each coin, or null when it cannot be done. */
object SecondSourceCheck {
    fun check(engine: LookupEngine, coins: List<CheckCoin>, held: HeldTip?): Map<Pair<String, Int>, CoinVerdict>? =
        askSecondOperator(engine, coins, Purpose.SECOND_SOURCE, held)
}
