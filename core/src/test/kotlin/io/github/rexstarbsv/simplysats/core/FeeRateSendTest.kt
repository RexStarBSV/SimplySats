// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.FeeRate
import io.github.rexstarbsv.simplysats.core.model.MemoryFeeRateStore
import io.github.rexstarbsv.simplysats.core.send.PaperSignResult
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The fee rate reaches coin selection: a higher rate costs more and leaves less to send, through the real spender. */
class FeeRateSendTest {

    @Test
    fun `a higher fee rate costs more and leaves less to send`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val std = assertIs<Prepared.Ready>(r.spender.prepare("w1", r.outside, 100_000, FeeRate.STANDARD.perKb)).quote.fee
            val pri = assertIs<Prepared.Ready>(r.spender.prepare("w1", r.outside, 100_000, FeeRate.PRIORITY.perKb)).quote.fee
            val max = assertIs<Prepared.Ready>(r.spender.prepare("w1", r.outside, 100_000, FeeRate.MAXIMUM.perKb)).quote.fee
            assertTrue(pri > std, "priority ($pri) costs more than standard ($std)")
            assertTrue(max > pri, "maximum ($max) costs more than priority ($pri)")

            val maxStd = r.spender.maxSendable("w1", FeeRate.STANDARD.perKb)
            val maxPri = r.spender.maxSendable("w1", FeeRate.PRIORITY.perKb)
            assertTrue(maxPri < maxStd, "a higher rate leaves less to send ($maxPri < $maxStd)")
        }
    }

    @Test
    fun `the default rate matches STANDARD, so an unchanged app plans exactly as before`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val default = assertIs<Prepared.Ready>(r.spender.prepare("w1", r.outside, 100_000)).quote.fee
            val standard = assertIs<Prepared.Ready>(r.spender.prepare("w1", r.outside, 100_000, FeeRate.STANDARD.perKb)).quote.fee
            assertEquals(standard, default)
            assertEquals(TxBuilder.DEFAULT_FEE_PER_KB, FeeRate.STANDARD.perKb)
        }
    }

    @Test
    fun `re-planning a review at a higher rate keeps the same payment but costs more`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val std = assertIs<Prepared.Ready>(r.spender.prepare("w1", r.outside, 100_000, FeeRate.STANDARD.perKb)).quote
            val bumped = assertIs<Prepared.Ready>(r.spender.replan("w1", FeeRate.MAXIMUM.perKb)).quote
            // the payment itself is unchanged; only the fee (and so the change) moves
            assertEquals(std.outputs.map { it.sats }, bumped.outputs.map { it.sats })
            assertTrue(bumped.fee > std.fee, "the bumped fee (${bumped.fee}) is higher than standard (${std.fee})")
            // the bump matches planning fresh at that rate
            val fresh = assertIs<Prepared.Ready>(r.spender.prepare("w1", r.outside, 100_000, FeeRate.MAXIMUM.perKb)).quote
            assertEquals(fresh.fee, bumped.fee)
        }
    }

    @Test
    fun `re-planning a send-everything review at a higher rate shrinks the amount by the extra fee`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val std = assertIs<Prepared.Ready>(r.spender.prepare("w1", r.outside, null, FeeRate.STANDARD.perKb)).quote
            val bumped = assertIs<Prepared.Ready>(r.spender.replan("w1", FeeRate.MAXIMUM.perKb)).quote
            assertTrue(bumped.outputs[0].sats < std.outputs[0].sats, "a send-everything amount shrinks as the fee grows")
            assertTrue(bumped.fee > std.fee)
        }
    }

    @Test
    fun `a level 1 payment at a higher rate signs and broadcasts at exactly the reviewed fee`() {
        // Regression: the signer must plan at the rate the plan was frozen at, or a non-Standard payment is refused at signing.
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            val quote = assertIs<Prepared.Ready>(r.spender.prepare("w1", r.outside, 100_000, FeeRate.MAXIMUM.perKb)).quote
            assertTrue(quote.change != null, "a part-spend keeps change: the case that was refused")
            assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
            // the one funded coin is 1,000,000, so the signed transaction's outputs are the coins minus exactly the reviewed fee
            assertEquals(1_000_000L - quote.fee, r.sentTxs.last().outputs.sumOf { it.value })
        }
    }

    @Test
    fun `a level 2 paper payment at a higher rate signs at the reviewed rate`() {
        SendFlowRig(account = Keygen.account(PHRASE_12, ""), level = ColdLevel.TWO).use { r ->
            r.fund(0, 1_000_000)
            val quote = assertIs<Prepared.Ready>(r.spender.prepare("w1", r.outside, 100_000, FeeRate.MAXIMUM.perKb)).quote
            assertIs<PaperSignResult.Signed>(r.spender.sign("w1", quote, PHRASE_12.toCharArray(), "".toCharArray()))
        }
    }

    @Test
    fun `re-planning with no review waiting is stale and changes nothing`() {
        SendFlowRig().use { r ->
            r.fund(0, 1_000_000)
            assertIs<Prepared.Stale>(r.spender.replan("w1", FeeRate.MAXIMUM.perKb))
        }
    }

    @Test
    fun `the app-wide default fee is kept and read back`() {
        val store = MemoryFeeRateStore()
        val first = SettingsViewModel(TestEnv().services, feeRateStore = store)
        assertEquals(FeeRate.STANDARD, first.state.feeRate)
        first.setFeeRate(FeeRate.MAXIMUM)
        assertEquals(FeeRate.MAXIMUM, store.load())
        // a fresh view model over the same store starts at the kept choice
        val again = SettingsViewModel(TestEnv().services, feeRateStore = store)
        assertEquals(FeeRate.MAXIMUM, again.state.feeRate)
    }
}
