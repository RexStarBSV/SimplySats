// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import io.github.rexstarbsv.simplysats.core.TxBuilder

/**
 * The network fee to pay, as a few plain choices rather than a number to type. [perKb] is satoshis per 1000 bytes, the rate
 * coin selection and the review use. STANDARD is the BSV relay rate (0.5 sat/byte), which almost always carries a payment;
 * the higher rates are here so a payment that is not relaying can be remade at a rate that will. The rate is never below
 * STANDARD, so a payment the network would not pass can never be built.
 */
enum class FeeRate(val perKb: Long) {
    STANDARD(TxBuilder.DEFAULT_FEE_PER_KB),
    PRIORITY(TxBuilder.DEFAULT_FEE_PER_KB * 2),
    MAXIMUM(TxBuilder.DEFAULT_FEE_PER_KB * 4);

    companion object {
        val DEFAULT = STANDARD

        /** The choice whose rate is [perKb], or [DEFAULT] for a rate that is not one of these (so an old or odd stored value is safe). */
        fun ofPerKb(perKb: Long): FeeRate = entries.firstOrNull { it.perKb == perKb } ?: DEFAULT
    }
}

/** Where the app-wide default fee choice is kept, so it survives a restart. The app keeps it in its preferences; a payment may override it for itself only. */
interface FeeRateStore {
    fun load(): FeeRate
    fun save(rate: FeeRate)
}

class MemoryFeeRateStore(var value: FeeRate = FeeRate.DEFAULT) : FeeRateStore {
    override fun load(): FeeRate = value
    override fun save(rate: FeeRate) { value = rate }
}
