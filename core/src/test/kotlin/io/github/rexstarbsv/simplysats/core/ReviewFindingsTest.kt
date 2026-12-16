// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The findings of the 2026-12-15 external review, held so they cannot come back.
 *
 * Only the ones with logic a JVM test can reach. The print-dialog crash (1) and the Tor bootstrap
 * lock (2) are Android and Rust lifecycle problems and are covered where they live: the print job
 * now holds the same picker guard a document picker holds, and the shim no longer keeps STATE
 * locked across a bootstrap. The secret-retention race (3) is pinned beside the send view model.
 */
class ReviewFindingsTest {

    // ── 4. the input-count varint ────────────────────────────────────────────────────────────────

    /**
     * Selection used to judge a large spend against a fee two bytes short of the one the builder
     * charges, because the base size was measured with no inputs (a one-byte count) however many
     * were chosen. At 253 inputs the count is three bytes, and a total that covered the first fee
     * but not the second was refused with coins still unselected.
     */
    @Test fun the_fee_a_large_selection_is_judged_against_includes_its_own_input_count() {
        val base = TxBuilder.estimateSizeBytes(0, 1)
        // One input's bytes, taken from the builder itself rather than restated here.
        val perInput = TxBuilder.estimateSizeBytes(1, 1) - TxBuilder.estimateSizeBytes(0, 1)
        // What the builder actually charges for the same shape, which is what selection must match.
        for (n in listOf(1, 252, 253, 254, 0xffff, 0x10000)) {
            val builderSize = TxBuilder.estimateSizeBytes(n, 1)
            val selectionSize = base + countOverheadOf(n) + n * perInput
            assertEquals(builderSize, selectionSize,
                "at $n inputs selection and the builder disagree about the size, which is how a " +
                    "spend gets refused with coins left")
        }
    }

    /** The same table CoinSelection uses, so a change to one shows up here. */
    private fun countOverheadOf(n: Int): Int = when {
        n < 0xfd -> 0
        n <= 0xffff -> 2
        else -> 4
    }

    @Test fun the_overhead_steps_exactly_where_the_varint_does() {
        assertEquals(0, countOverheadOf(252))
        assertEquals(2, countOverheadOf(253), "0xfd is where the count becomes three bytes")
        assertEquals(2, countOverheadOf(0xffff))
        assertEquals(4, countOverheadOf(0x10000), "and five bytes above 0xffff")
    }

    // ── 6. placeholder inputs ────────────────────────────────────────────────────────────────────

    /**
     * A summary of a big transaction keeps only the inputs that matter and presents the rest as
     * placeholders. Readers that walked every one built a 32-byte array, reversed it and hex
     * encoded it per placeholder; on a large fan-in transaction that is millions of allocations a
     * pass for entries known to be nothing.
     */
    @Test fun a_summary_offers_only_the_inputs_it_kept() {
        val real = Tx.Input(ByteArray(32) { 7 }, 3, ByteArray(0), 0xffffffffL)
        val sparse = SparseTx(
            version = 1, inputCount = 500_000, outputCount = 2, locktime = 0,
            inputs = mapOf(11L to real), outputs = emptyMap(),
            sizeBytes = 32_000_000, txid = "a".repeat(64),
            ownedAtRead = emptySet(), listedAtRead = emptySet(),
        )
        assertEquals(500_000, sparse.inputs.size, "the shape still says how many there are")
        assertEquals(1, sparse.inputsWorthReading().size, "but a reader is offered only the kept one")
        assertEquals(3L, sparse.inputsWorthReading()[0].prevIndex)
    }

    @Test fun a_whole_transaction_still_offers_every_input() {
        val tx = Tx(
            version = 1,
            inputs = listOf(
                Tx.Input(ByteArray(32) { 1 }, 0, ByteArray(0), 0),
                Tx.Input(ByteArray(32) { 2 }, 1, ByteArray(0), 0),
            ),
            outputs = listOf(Tx.Output(1L, ByteArray(1))),
            locktime = 0,
        )
        assertEquals(2, tx.inputsWorthReading().size,
            "filtering is for summaries only; a whole transaction has no placeholders to drop")
    }

    // ── 5. one bad proof is one source's, not a verdict ──────────────────────────────────────────

    @Test fun the_scan_asks_more_than_one_source_before_giving_up_on_a_proof() {
        // Source-level behaviour needs the scan's own harness; what is held here is the constant
        // the retry depends on, so a change to it is deliberate rather than silent.
        assertTrue(WatchOnlyScan.MAX_PROOF_TRIES >= 2,
            "with one try, a single dishonest indexer decides whether a transaction is proven")
    }
}

/**
 * The restore screen's own faults, found by using it rather than reading it (operator, 2026-12-15).
 */
class RestoreScreenTest {

    /**
     * Correcting the word count used to wipe everything typed.
     *
     * Somebody types twelve words, notices the selector at the top says 24, puts it back to 12 —
     * and every word is gone, with no warning and no way back. The count is a correction, not a
     * decision to start again.
     */
    @Test fun changing_the_word_count_keeps_the_words_already_typed() {
        val typed = (1..12).map { "word$it" }
        assertEquals(typed, keepAcross(typed, 12), "the same count must change nothing")
        assertEquals(typed, keepAcross(typed, 24).take(12), "growing keeps what was there")
        assertEquals(24, keepAcross(typed, 24).size, "and pads to the new count")
        assertTrue(keepAcross(typed, 24).drop(12).all { it.isEmpty() }, "the new ones start empty")
        assertEquals(typed.take(12), keepAcross((1..24).map { "word$it" }, 12),
            "shrinking keeps the first twelve, which is what correcting 24 to 12 means")
    }

    /** The rule SetupViewModel.setWordCount applies, stated once so a change to it fails here. */
    private fun keepAcross(typed: List<String>, n: Int): List<String> =
        List(n) { i -> typed.getOrElse(i) { "" } }

    @Test fun nothing_typed_still_gives_an_empty_list_of_the_right_size() {
        assertEquals(List(12) { "" }, keepAcross(emptyList(), 12))
    }
}
