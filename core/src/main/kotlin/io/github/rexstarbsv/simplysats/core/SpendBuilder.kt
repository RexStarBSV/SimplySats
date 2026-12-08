// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * Assemble and sign a P2PKH spend. Pure: the account PRIVATE node is injected (the app derives it from
 * the seed after its unlock), so the whole build/sign path is testable offline and rides the
 * bitcoinx-pinned primitives in [TxBuilder] / [Bip143] / [Secp256k1].
 *
 * [TxBuilder.selectCoins] applies the ordinal guard and the fee/change/dust rules. Each selected coin is
 * signed with the key derived at its OWN (chain, index), whose pubkey matches the coin's P2PKH script:
 * the same account/chain/index path as the watch-only derivation ([Keygen.signingKey]).
 */
object SpendBuilder {

    /** A spendable coin together with the derivation path needed to sign it. */
    data class SpendableCoin(val utxo: TxBuilder.Utxo, val chain: Long, val index: Long, val height: Int = 0)

    /** The signed, broadcastable spend plus the per-input coins for an Extended Format broadcast. */
    data class Plan(
        val signedTx: Tx,
        val coins: List<ExtendedFormat.Coin>,
        val feeSats: Long,
        val changeSats: Long,
        val inputCount: Int,
    )

    /**
     * Build + sign a spend of [amountSats] to [destScript], funded by [spendable], with change (if any)
     * to the change address at [changeIndex] on this account (derived here, never taken from the caller). [account] is the PRIVATE account node whose xpub produced the coins' scripts.
     * Throws [TxBuilder.InsufficientFunds] or [IllegalArgumentException] on a spend that cannot be built.
     */
    fun buildSignedSpend(
        account: Bip32,
        spendable: List<SpendableCoin>,
        amountSats: Long,
        destScript: ByteArray,
        changeIndex: Long,
        feePerKb: Long = TxBuilder.DEFAULT_FEE_PER_KB,
        walletSecret: ByteArray = ByteArray(0),
        dustThresholdSats: Long = 0,
    ): Plan {
        val byOutpoint = checkedCoins(account, spendable, amountSats)
        val extra = TxBuilder.extraOutputBytes(destScript)
        val selection = TxBuilder.selectCoins(spendable.map { it.utxo }, amountSats, feePerKb, dustThresholdSats,
            walletSecret = walletSecret, extraBytes = extra)
        return sign(account, byOutpoint, selection, listOf(TxBuilder.Output(destScript, amountSats)), changeIndex, extra)
    }

    /** What [payments] (the first counted as one P2PKH output, the others on top) take beyond P2PKH outputs. */
    fun extraBytesOf(payments: List<TxBuilder.Output>): Int =
        TxBuilder.extraOutputBytes(payments.first().scriptPubKey, payments.drop(1).map { it.scriptPubKey })

    /**
     * Sign exactly [coins], all of them and no other: the coins the user reviewed. No selection runs, so no wallet
     * secret can change which coins are signed; the fee and change follow the same rule as the selection
     * ([fixedSelection]). The payment outputs go in the order given, then the change. The fee follows the real
     * size of the outputs ([extraBytesOf]).
     */
    fun buildSignedFromPayments(
        account: Bip32,
        coins: List<SpendableCoin>,
        payments: List<TxBuilder.Output>,
        changeIndex: Long,
        feePerKb: Long = TxBuilder.DEFAULT_FEE_PER_KB,
        dustThresholdSats: Long = 0,
    ): Plan {
        require(payments.isNotEmpty()) { "a payment needs an output" }
        val amountSats = payments.sumOf { it.valueSats }
        val byOutpoint = checkedCoins(account, coins, amountSats)
        val extra = extraBytesOf(payments)
        val selection = fixedSelection(coins.map { it.utxo }, amountSats, feePerKb, dustThresholdSats, extra)
        return sign(account, byOutpoint, selection, payments, changeIndex, extra)
    }

    /**
     * The fee and change of spending exactly [coins] for [amountSats]: one change output of the exact remainder, or none
     * when the remainder would be at or below [dustThresholdSats] (or 1 satoshi), when it all goes to the fee.
     * Throws [TxBuilder.InsufficientFunds] when the coins do not cover the amount and the fee.
     */
    fun fixedSelection(coins: List<TxBuilder.Utxo>, amountSats: Long, feePerKb: Long, dustThresholdSats: Long, extraBytes: Int): TxBuilder.Selection {
        val total = coins.sumOf { it.valueSats }
        val withChange = TxBuilder.feeFor(coins.size, 2, feePerKb, extraBytes)
        val change = total - amountSats - withChange
        if (change > maxOf(dustThresholdSats, 1L)) return TxBuilder.Selection(coins, withChange, change)
        if (total < amountSats + TxBuilder.feeFor(coins.size, 1, feePerKb, extraBytes)) {
            throw TxBuilder.InsufficientFunds("not enough coins: have $total sats, need $amountSats plus fee")
        }
        return TxBuilder.Selection(coins, total - amountSats, 0)
    }

    private fun checkedCoins(account: Bip32, spendable: List<SpendableCoin>, amountSats: Long): Map<Pair<String, Long>, SpendableCoin> {
        require(amountSats in 1..ExtendedFormat.MAX_SATS) { "amount must be greater than zero and not more than all the coins there are" }
        val byOutpoint = spendable.associateBy { it.utxo.txidHex to it.utxo.vout }
        require(byOutpoint.size == spendable.size) { "a coin is listed twice" }
        for (c in spendable) {
            require(c.utxo.scriptPubKey.contentEquals(TxBuilder.p2pkhScript(Keygen.key(account, c.chain, c.index).pubKey))) {
                "a coin does not belong to the key at its path"
            }
        }
        return byOutpoint
    }

    private fun sign(
        account: Bip32, byOutpoint: Map<Pair<String, Long>, SpendableCoin>, selection: TxBuilder.Selection,
        payments: List<TxBuilder.Output>, changeIndex: Long, extra: Int,
    ): Plan {
        val changeScript = changeScriptOf(account, changeIndex)
        checkFee(selection, extra)
        // The payments first, then the change.
        val outputs = buildList {
            addAll(payments)
            if (selection.changeSats > 0L) add(TxBuilder.Output(changeScript, selection.changeSats))
        }
        val unsigned = TxBuilder.buildUnsigned(selection.utxos, outputs)
        val keys = selection.utxos.map { u ->
            val sc = byOutpoint[u.txidHex to u.vout]
                ?: error("selected a coin that is not in the spendable set")
            Keygen.signingKey(account, sc.chain, sc.index)
        }
        val signed = TxBuilder.signP2pkh(unsigned, selection.utxos, keys)
        val coins = selection.utxos.map { ExtendedFormat.Coin(it.valueSats, it.scriptPubKey) }
        return Plan(signed, coins, selection.feeSats, selection.changeSats, selection.utxos.size)
    }

    /** The script of the change key at [index] below [account] (public or private): the only change address a spend may use. */
    fun changeScriptOf(account: Bip32, index: Long): ByteArray =
        TxBuilder.p2pkhScript(Keygen.key(account, Keygen.CHANGE, index).pubKey)

    /** The fee caps ([FeePolicy]) on a selection, before anything is signed: told before the passphrase;
     *  [PreBroadcast] checks the signed transaction again. Throws [FeePolicy.FeeRefused]. */
    private fun checkFee(selection: TxBuilder.Selection, extraBytes: Int = 0) =
        FeePolicy.checkFee(selection.feeSats,
            TxBuilder.estimateSizeBytes(selection.utxos.size, if (selection.changeSats > 0L) 2 else 1, extraBytes))

    /** What a spend will cost, worked out WITHOUT any key, so it can be shown before the seed is unsealed. */
    data class Estimate(
        val feeSats: Long,
        val changeSats: Long,
        val inputCount: Int,
        /** The coins it selects, as (txid, vout): checked again right before signing. */
        val selected: List<Pair<String, Long>>,
    )

    /**
     * The fee, change and input count [buildSignedSpend] will produce for the same [spendable], [amountSats],
     * [feePerKb] and [walletSecret] (the same deterministic coin selection, BRC-221). Throws [TxBuilder.InsufficientFunds] when the
     * spend cannot be funded.
     */
    fun estimate(
        spendable: List<SpendableCoin>,
        amountSats: Long,
        feePerKb: Long = TxBuilder.DEFAULT_FEE_PER_KB,
        walletSecret: ByteArray = ByteArray(0),
        destScript: ByteArray? = null,
        dustThresholdSats: Long = 0,
        /** Other payment outputs besides [destScript]'s, which only add to the size. */
        alsoScripts: List<ByteArray> = emptyList(),
    ): Estimate {
        require(amountSats in 1..ExtendedFormat.MAX_SATS) { "amount must be greater than zero and not more than all the coins there are" }
        val extra = destScript?.let { TxBuilder.extraOutputBytes(it, alsoScripts) } ?: 0
        val selection = TxBuilder.selectCoins(spendable.map { it.utxo }, amountSats, feePerKb, dustThresholdSats,
            walletSecret = walletSecret, extraBytes = extra)
        checkFee(selection, extra)
        return Estimate(selection.feeSats, selection.changeSats, selection.utxos.size,
            selection.utxos.map { it.txidHex to it.vout })
    }

    /**
     * Everything [spendable] holds, minus the fee of one payment and no change: the most that can be sent to
     * [destScript] (zero or less when the coins do not even pay their own fee).
     */
    fun maxAmount(spendable: List<SpendableCoin>, destScript: ByteArray? = null, feePerKb: Long = TxBuilder.DEFAULT_FEE_PER_KB): Long =
        spendable.sumOf { it.utxo.valueSats } -
            TxBuilder.feeFor(spendable.size, 1, feePerKb, destScript?.let { TxBuilder.extraOutputBytes(it) } ?: 0)

    /**
     * Refuse a signed [plan] unless it pays EXACTLY what the user reviewed: the outputs are exactly [payments], in this
     * order, and then the change if any, which goes to the script of the change key at [changeIndex] below the account;
     * the fee is the [reviewedFeeSats] shown before signing; inputs balance outputs plus fee; every input
     * has its coin. Throws [IllegalStateException] on any difference, so nothing else is broadcast.
     */
    fun verifyPlanPayments(
        account: Bip32, plan: Plan, payments: List<TxBuilder.Output>, changeIndex: Long, reviewedFeeSats: Long,
        reviewedInputs: Set<Pair<String, Long>>? = null,
        /** The change shown in the review: the signed change must be this, not only agree with the signed plan itself. */
        reviewedChangeSats: Long? = null,
        /** The value of every reviewed coin, by outpoint: each signed input's coin must have exactly that value. */
        reviewedCoinValues: Map<Pair<String, Long>, Long>? = null,
    ) {
        val changeScript = changeScriptOf(account, changeIndex)
        if (reviewedInputs != null) {
            val spent = plan.signedTx.inputs.map { Hex.encode(it.prevHash.reversedArray()) to it.prevIndex }
            check(spent.size == reviewedInputs.size && spent.toSet() == reviewedInputs) { "the signed transaction spends other coins than the ones reviewed" }
        }
        if (reviewedCoinValues != null) {
            check(plan.coins.size == plan.signedTx.inputs.size) { "an input has no coin" }
            for ((i, input) in plan.signedTx.inputs.withIndex()) {
                val want = reviewedCoinValues[Hex.encode(input.prevHash.reversedArray()) to input.prevIndex]
                check(want != null && want == plan.coins[i].valueSats) { "a coin has another value than the one reviewed" }
            }
        }
        if (reviewedChangeSats != null) check(plan.changeSats == reviewedChangeSats) { "the change differs from the one reviewed" }
        val all = plan.signedTx.outputs
        check(payments.isNotEmpty() && all.size >= payments.size) { "the signed payment does not pay the reviewed amount and address" }
        for ((i, p) in payments.withIndex()) {
            check(all[i].value == p.valueSats && all[i].script.contentEquals(p.scriptPubKey)) {
                "the signed payment does not pay the reviewed amount and address"
            }
        }
        val extraOuts = all.drop(payments.size)
        check(extraOuts.size <= 1) { "the payment has an unexpected number of outputs" }
        if (extraOuts.size == 1) {
            check(extraOuts[0].script.contentEquals(changeScript) && extraOuts[0].value == plan.changeSats && plan.changeSats > 0L) {
                "the change does not return to this wallet"
            }
        } else {
            check(plan.changeSats == 0L) { "the change output is missing" }
        }
        check(plan.feeSats == reviewedFeeSats) { "the network fee differs from the one reviewed" }
        check(plan.signedTx.inputs.size == plan.coins.size && plan.inputCount == plan.coins.size) {
            "an input has no coin"
        }
        check(plan.coins.sumOf { it.valueSats } == all.sumOf { it.value } + plan.feeSats) {
            "inputs and outputs do not balance"
        }
    }
}
