// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Tx

/** What the header chain says about a merkle claim. The proof check implements it against our own headers. */
sealed interface ProofOutcome {
    /** The bytes hash to the txid and the branch folds to the root of the header we hold at that height. */
    data object Proven : ProofOutcome

    /** We hold no header at that height yet. The claim stays reported. */
    data object NoHeader : ProofOutcome

    /** The proof does not fold, the bytes are 64 long, or they do not hash to the txid. The source lied. */
    data object Invalid : ProofOutcome
}

interface MerkleProofChecker {
    fun check(rawTx: ByteArray, claim: MerkleClaim): ProofOutcome
}

class PaidOutput(val vout: Int, val value: Long)

enum class ReportedWhy { UNCONFIRMED, NO_HEADER, UNAVAILABLE }

/** Where one history line stands. Only [Proven] may count towards a balance. */
sealed interface DepositState {
    val txid: String

    class Proven(override val txid: String, val height: Int, val paid: List<PaidOutput>) : DepositState
    class Reported(override val txid: String, val why: ReportedWhy, val paid: List<PaidOutput>?) : DepositState

    /** The transaction does not pay the address. Either a spend or an invention; it is no deposit. */
    class NotPaying(override val txid: String) : DepositState

    /** The source sent bytes or a proof that cannot be true. */
    class BadSource(override val txid: String) : DepositState
}

object DepositCheck {
    fun check(client: ElectrumClient, entry: HistoryEntry, script: ByteArray, checker: MerkleProofChecker): DepositState {
        val txid = entry.txid
        val raw = try {
            client.transaction(txid)
        } catch (e: ServerRefused) {
            return DepositState.Reported(txid, ReportedWhy.UNAVAILABLE, null)
        } catch (e: ProtocolViolation) {
            return DepositState.BadSource(txid)
        }
        val paid = Tx.parseExact(raw).outputs.mapIndexedNotNull { i, o ->
            if (o.script.contentEquals(script)) PaidOutput(i, o.value) else null
        }
        if (paid.isEmpty()) return DepositState.NotPaying(txid)
        if (entry.height <= 0) return DepositState.Reported(txid, ReportedWhy.UNCONFIRMED, paid)
        val claim = try {
            client.merkle(txid, entry.height)
        } catch (e: ServerRefused) {
            return DepositState.Reported(txid, ReportedWhy.UNAVAILABLE, paid)
        } catch (e: ProtocolViolation) {
            return DepositState.BadSource(txid)
        }
        return when (checker.check(raw, claim)) {
            ProofOutcome.Proven -> DepositState.Proven(txid, entry.height, paid)
            ProofOutcome.NoHeader -> DepositState.Reported(txid, ReportedWhy.NO_HEADER, paid)
            ProofOutcome.Invalid -> DepositState.BadSource(txid)
        }
    }
}
