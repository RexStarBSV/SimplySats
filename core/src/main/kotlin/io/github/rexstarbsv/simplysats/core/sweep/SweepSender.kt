// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.PreBroadcast
import io.github.rexstarbsv.simplysats.core.ledger.ReceiveGuard

/**
 * The last steps of a sweep: sign each reviewed transaction to its own receive address, run the final check on the
 * signed bytes, and send. A sweep is one transaction or, in Keep apart mode, one per old address; each transaction is
 * independent: one that went is never sent again, one that did not is reported and can be retried alone. The signed
 * bytes are kept, so a lost answer is answered by sending the same bytes again (after asking whether a source has the
 * transaction already). [wipe] drops the keys and the signed bytes.
 *
 * Restore safety: the destinations are receive indices [destIndices] in address order, and the transactions are sent in that order.
 * A transaction is not attempted while its address would lie more than [ReceiveGuard.LIMIT] past the nearest used address below it
 * ([usedBefore], or a destination of this batch already sent): an earlier failure is then retried first, so a restore from the words,
 * which looks that far past the last used address, never finds a run of unused ones before a coin.
 */
class SweepSender(
    private val session: SweepSession,
    plan: SweepBuilder.Plan,
    private val destScripts: List<ByteArray>,
    private val destIndices: List<Long> = emptyList(),
    private val usedBefore: Set<Long> = emptySet(),
) {
    init {
        require(plan.parts.size == destScripts.size && destScripts.isNotEmpty()) { "one destination for each transaction" }
        require(destIndices.isEmpty() || (destIndices.size == destScripts.size && destIndices == destIndices.sorted())) { "destinations in address order" }
    }

    private class Slot(var inputs: MutableList<SweepBuilder.Input>?, val estimate: SweepBuilder.Estimate, val dest: ByteArray, val index: Long?) {
        /** The old coins this transaction takes (`txid:vout`), kept after the keys are wiped: a proven transaction taking them ends any hold on its destination. */
        val spends: List<String> = inputs?.map { "${it.utxo.txidHex}:${it.utxo.vout}" } ?: emptyList()
        var signed: SweepBuilder.Signed? = null
        var sent = false
        var sentTxid: String? = null

        /** Set once the signed bytes were handed to the network with an answer that leaves it possibly out (accepted, lost) or a source holds it: never unset. */
        var handed: String? = null
    }

    private val slots: List<Slot> = plan.parts.mapIndexed { i, p -> Slot(p.inputs.toMutableList(), p.estimate, destScripts[i], destIndices.getOrNull(i)) }

    /** The id of the transaction at [place] when it may be on the network (it was accepted, its answer was lost, or a source has it), else null. */
    fun handedTxid(place: Int): String? = slots.getOrNull(place)?.handed

    /** The old coins (`txid:vout`) the transaction at [place] takes. */
    fun spendsOf(place: Int): List<String> = slots[place].spends

    sealed interface Result {
        data class Sent(val txid: String) : Result
        data class NotSeen(val txid: String) : Result
        data object Rejected : Result
        data object CheckFailed : Result
        data object NoRoute : Result

        /** Not tried: an earlier transaction is not out, and this one would leave 20 unused addresses in a row before it. Send again sends it after them. */
        data object Waiting : Result
    }

    /** Sends every transaction not sent yet, each on its own; the result of each, in order. A [Result.Sent] one is never sent again. */
    fun sendAll(): List<Result> = slots.map { sendOne(it, retry = false) }

    /** Sends the same signed bytes again; a source that has a transaction already ends it. Those that went are left alone. */
    fun retryAll(): List<Result> = slots.map { sendOne(it, retry = true) }

    /**
     * For each transaction of the batch, whether sending again could still get it out, given the last [results]: false when it was refused or
     * failed its final check (that does not change), or when it would lie more than [ReceiveGuard.LIMIT] past the nearest used address even
     * with every transaction that could still go sent first. Send again is offered only while one of them is true.
     */
    fun canStillSend(results: List<Result>): List<Boolean> {
        val sendable = BooleanArray(slots.size)
        for ((n, slot) in slots.withIndex()) {
            val r = results.getOrNull(n)
            val failed = r == Result.Rejected || r == Result.CheckFailed
            val i = slot.index
            val prev = if (i == null) -1L else maxOf(usedBefore.filter { it < i }.maxOrNull() ?: -1L, slots.withIndex().filter { (m, o) -> m < n && sendable[m] && o.index != null }.maxOfOrNull { it.value.index!! } ?: -1L)
            sendable[n] = !failed && (i == null || i - prev <= ReceiveGuard.LIMIT)
        }
        return sendable.toList()
    }

    private fun sendOne(slot: Slot, retry: Boolean): Result {
        val have = slot.signed
        slot.sentTxid?.let { if (slot.sent) return Result.Sent(it) }
        if (!reachable(slot)) return Result.Waiting
        val s = have ?: try {
            val list = slot.inputs ?: return Result.CheckFailed
            SweepBuilder.sign(list, slot.dest, slot.estimate).also { slot.signed = it }
        } catch (e: PreBroadcast.Refused) {
            return Result.CheckFailed
        } catch (e: IllegalStateException) {
            return Result.CheckFailed
        } catch (e: IllegalArgumentException) {
            return Result.CheckFailed
        }
        if (retry && have != null) {
            if (try { session.seen(s.txid) } catch (e: SweepUnavailable) { return Result.NoRoute }) return Result.Sent(s.txid).also { slot.sent = true; slot.sentTxid = s.txid; slot.handed = s.txid }
        }
        return push(slot, s)
    }

    /** Whether a restore from the words reaches this destination from the used address nearest below it. */
    private fun reachable(slot: Slot): Boolean {
        val i = slot.index ?: return true
        val prev = maxOf(usedBefore.filter { it < i }.maxOrNull() ?: -1L, slots.filter { it.sent && (it.index ?: Long.MAX_VALUE) < i }.maxOfOrNull { it.index!! } ?: -1L)
        return i - prev <= ReceiveGuard.LIMIT
    }

    private fun push(slot: Slot, s: SweepBuilder.Signed): Result = try {
        when (session.broadcast(s.raw, s.txid)) {
            BroadcastOutcome.Accepted -> Result.Sent(s.txid).also { slot.sent = true; slot.sentTxid = s.txid; slot.handed = s.txid }
            BroadcastOutcome.Rejected -> if (session.seen(s.txid)) Result.Sent(s.txid).also { slot.sent = true; slot.sentTxid = s.txid; slot.handed = s.txid } else Result.Rejected
            BroadcastOutcome.Lost -> Result.NotSeen(s.txid).also { slot.handed = s.txid }
        }
    } catch (e: SweepUnavailable) {
        Result.NoRoute
    }

    fun wipe() {
        for (slot in slots) {
            slot.inputs?.clear()
            slot.inputs = null
            slot.signed = null
        }
    }
}
