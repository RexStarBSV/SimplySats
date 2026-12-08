// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** The indexed consistency checks give the same answers as the plain scans they replaced, on seeded random input. */
class LookupIndexTest {
    private fun oldNotInHistory(history: List<HistoryEntry>, unspent: List<UnspentEntry>): Boolean {
        for (u in unspent) if (history.none { it.txid == u.txid && it.height == u.height }) return true
        return false
    }

    private fun oldNotPaid(deposits: List<DepositState>, unspent: List<UnspentEntry>): Boolean {
        for (u in unspent) {
            val paid = when (val d = deposits.first { it.txid == u.txid }) {
                is DepositState.Proven -> d.paid
                is DepositState.Reported -> d.paid
                else -> emptyList()
            }
            if (paid != null && paid.none { it.vout == u.vout && it.value == u.value }) return true
        }
        return false
    }

    private fun txid(i: Int) = "%064x".format(i)

    private fun run(f: () -> Boolean): Any = try { f() } catch (e: NoSuchElementException) { "missing" }

    @Test
    fun history_check_matches_the_scan() {
        val r = Random(20261204)
        repeat(3000) {
            val pool = 1 + r.nextInt(12)
            val history = List(r.nextInt(10)) { HistoryEntry(txid(r.nextInt(pool)), r.nextInt(4) - 1, null) }
            val unspent = List(r.nextInt(8)) { UnspentEntry(txid(r.nextInt(pool + 2)), r.nextInt(3), r.nextInt(4) - 1, 1L) }
            assertEquals(oldNotInHistory(history, unspent), unspentNotInHistory(history, unspent))
        }
    }

    @Test
    fun deposit_check_matches_the_scan() {
        val r = Random(7)
        repeat(3000) {
            val pool = 1 + r.nextInt(8)
            fun paid() = List(r.nextInt(3)) { PaidOutput(r.nextInt(3), r.nextInt(3).toLong()) }
            val deposits = List(r.nextInt(10)) {
                val id = txid(r.nextInt(pool))
                when (r.nextInt(5)) {
                    0 -> DepositState.Proven(id, 1, paid())
                    1 -> DepositState.Reported(id, ReportedWhy.UNCONFIRMED, paid())
                    2 -> DepositState.Reported(id, ReportedWhy.UNAVAILABLE, null)
                    3 -> DepositState.NotPaying(id)
                    else -> DepositState.BadSource(id)
                }
            }
            val unspent = List(r.nextInt(8)) { UnspentEntry(txid(r.nextInt(pool + 1)), r.nextInt(3), 1, r.nextInt(3).toLong()) }
            assertEquals(run { oldNotPaid(deposits, unspent) }, run { unspentNotPaid(deposits, unspent) })
        }
    }

    @Test
    fun a_full_size_history_is_checked_fast() {
        val history = List(10_000) { HistoryEntry(txid(it), 5, null) }
        val unspent = List(10_000) { UnspentEntry(txid(9_999 - it), 0, 5, 1L) }
        val start = System.nanoTime()
        assertEquals(false, unspentNotInHistory(history, unspent))
        assertEquals(true, (System.nanoTime() - start) / 1_000_000 < 1_000)
    }
}
