// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.PendingSpend
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `pend` rows saved before the hand-over marker had eight elements. */
class OldPendRowTest {
    private val txid = "ab".repeat(32)

    /** The saved plain text of the state with its first `pend` row cut to eight elements. */
    private fun eightElementFile(r: LedgerRig, keepTxid: Boolean, flag: Long = 0) {
        val sealed = r.files.read("scan/w1/state")!!
        val plain = (r.deviceSeal.open(DeviceSeal.scan("w1"), sealed) as DeviceSeal.Opened.Ok).payload
        val lines = String(plain, Charsets.UTF_8).split("\n", limit = 3)
        val body = JsonReader.parseObject(lines[2]).toMutableMap()
        val row = ((body["pend"] as List<*>).single() as List<*>).toMutableList()
        if (!keepTxid) row[1] = null
        row[7] = flag
        body["pend"] = listOf(row.take(8))
        val text = JsonWriter.write(body)
        val sha = Hex.encode(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))
        r.files.write("scan/w1/state", (lines[0] + "\n" + sha + "\n" + text).toByteArray(Charsets.UTF_8))
    }

    private fun withReservation(block: (LedgerRig, WalletLedger) -> Unit) = LedgerRig().use { r ->
        r.pay(0, 0, 25_000, mine = true)
        val l = r.ledger()
        l.refresh()
        val coin = l.snapshot().state.coins.single()
        l.reserve(listOf(coin.txid to coin.vout), null, 0, -1, 1)!!
        block(r, l)
    }

    @Test
    fun `an eight-element row with no txid never reached anyone, and is released on load`() = withReservation { r, _ ->
        eightElementFile(r, keepTxid = false)
        assertTrue(r.ledger().pending().isEmpty(), "a payment that was never signed is held on")
        val stored = (r.store.load("w1") as LedgerStore.Loaded.Ok).state
        assertTrue(stored.pending.isEmpty(), "the release was not saved")
    }

    @Test
    fun `an eight-element row with a txid may have reached someone, and stays held`() = withReservation { r, l ->
        l.attach(l.pending().single().id, txid)
        eightElementFile(r, keepTxid = true)
        val p = r.ledger().pending().single()
        assertTrue(p.handedOver)
        assertEquals(txid, p.txid)
    }

    @Test
    fun `an eight-element row flagged as may have gone out stays held`() = withReservation { r, _ ->
        eightElementFile(r, keepTxid = false, flag = 1)
        assertTrue(r.ledger().pending().single().mayHaveGoneOut)
    }

    @Test
    fun `a row marked handed over with no txid is not flagged by age`() = withReservation { r, l ->
        val p = l.pending().single()
        val odd = PendingSpend(p.id, null, p.spent, p.changeIndex, p.changeSats, p.delta, p.sentMillis, false, true)
        val state = (r.store.load("w1") as LedgerStore.Loaded.Ok).state
        r.store.save("w1", io.github.rexstarbsv.simplysats.core.ledger.LedgerState(
            knownReceive = state.knownReceive, knownChange = state.knownChange, cursor = state.cursor, seenReceive = state.seenReceive,
            usedChange = state.usedChange, coins = state.coins, txs = state.txs, completeMillis = state.completeMillis,
            viewedMillis = state.viewedMillis, secret = state.secret, pending = listOf(odd), reporters = state.reporters))
        val again = r.ledger()
        r.now += PendingSpend.MAX_AGE_MS + 1
        again.refresh()
        assertNull(again.pending().firstOrNull { it.mayHaveGoneOut }, "a hold with no txid was flagged and can never settle")
    }
}
