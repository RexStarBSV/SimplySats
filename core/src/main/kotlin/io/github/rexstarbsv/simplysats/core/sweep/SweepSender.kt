// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.PreBroadcast

/**
 * The last steps of a sweep: sign the reviewed coins to the wallet's address, run the final check on the signed bytes,
 * and send. The signed bytes are kept, so a lost answer is answered by sending the same bytes again (after asking
 * whether a source has the transaction already). [wipe] drops the keys and the signed bytes.
 */
class SweepSender(
    private val session: SweepSession,
    inputs: List<SweepBuilder.Input>,
    private val destScript: ByteArray,
) {
    private var inputs: MutableList<SweepBuilder.Input>? = inputs.toMutableList()

    /** The reviewed numbers. Throws [SweepBuilder.TooSmall]. */
    val estimate: SweepBuilder.Estimate = SweepBuilder.estimate(inputs)

    private var signed: SweepBuilder.Signed? = null

    sealed interface Result {
        data class Sent(val txid: String) : Result
        data class NotSeen(val txid: String) : Result
        data object Rejected : Result
        data object CheckFailed : Result
        data object NoRoute : Result
    }

    fun send(): Result {
        val s = signed ?: try {
            val list = inputs ?: return Result.CheckFailed
            SweepBuilder.sign(list, destScript, estimate).also { signed = it }
        } catch (e: PreBroadcast.Refused) {
            return Result.CheckFailed
        } catch (e: IllegalStateException) {
            return Result.CheckFailed
        } catch (e: IllegalArgumentException) {
            return Result.CheckFailed
        }
        return push(s)
    }

    /** Sends the same signed bytes again; a source that has the transaction already ends it. */
    fun retry(): Result {
        val s = signed ?: return send()
        if (try { session.seen(s.txid) } catch (e: SweepUnavailable) { return Result.NoRoute }) return Result.Sent(s.txid)
        return push(s)
    }

    private fun push(s: SweepBuilder.Signed): Result = try {
        when (session.broadcast(s.raw, s.txid)) {
            BroadcastOutcome.Accepted -> Result.Sent(s.txid)
            BroadcastOutcome.Rejected -> if (session.seen(s.txid)) Result.Sent(s.txid) else Result.Rejected
            BroadcastOutcome.Lost -> Result.NotSeen(s.txid)
        }
    } catch (e: SweepUnavailable) {
        Result.NoRoute
    }

    fun wipe() {
        inputs?.clear()
        inputs = null
        signed = null
    }
}
