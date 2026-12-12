// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.backup.BackupFrozenCoin
import io.github.rexstarbsv.simplysats.core.data.CoinRow
import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.LedgerView
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.model.FrozenCoins
import io.github.rexstarbsv.simplysats.core.model.FrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.MemoryFrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.vm.CoinsViewModel
import io.github.rexstarbsv.simplysats.core.vm.FrozenCoinsViewModel
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val TXA = "aa".repeat(32)
private val TXB = "bb".repeat(32)

/** A ledger that only answers [coins]; the coins screen asks nothing else of it. */
private class FakeLedger(private val rows: List<CoinRow>) : LedgerView {
    override fun status(walletId: String) = LedgerStatus(Notice.NONE, null, false)
    override fun refresh(walletId: String) {}
    override fun restore(walletId: String) {}
    override fun coins(walletId: String): List<CoinRow> = rows
}

/** A frozen set that never reads cleanly: every load is Unreadable and every save throws. */
private class UnreadableFrozenStore : FrozenCoinsStore {
    override fun load(walletId: String): FrozenCoins = FrozenCoins.Unreadable
    override fun save(walletId: String, coins: List<BackupFrozenCoin>) { throw IllegalStateException("unreadable") }
}

class CoinsViewModelTest {
    private fun env(rows: List<CoinRow>, store: FrozenCoinsStore): Triple<CoinsViewModel, String, FrozenCoinsStore> {
        val base = TestEnv(seeded = 1)
        val services = base.services.withLedger(FakeLedger(rows))
        val id = base.backend.currentId()!!
        val vm = CoinsViewModel(services, SettingsViewModel(services), FrozenCoinsViewModel(store))
        return Triple(vm, id, store)
    }

    @Test
    fun lists_every_coin_and_marks_the_frozen_one() {
        val store = MemoryFrozenCoinsStore()
        val rows = listOf(
            CoinRow(TXB, 0, 50_000, CoinState.PROVEN, held = false, immature = false),
            CoinRow(TXA, 1, 100_000, CoinState.PROVEN, held = false, immature = false),
        )
        val base = TestEnv(seeded = 1)
        val id = base.backend.currentId()!!
        store.save(id, listOf(BackupFrozenCoin(TXA, 1)))
        val services = base.services.withLedger(FakeLedger(rows))
        val vm = CoinsViewModel(services, SettingsViewModel(services), FrozenCoinsViewModel(store))

        val st = vm.state
        assertEquals(2, st.coins.size)
        assertFalse(st.unavailable)
        assertFalse(st.frozenUnread)
        // the frozen coin is listed first, and only it is frozen
        assertEquals(TXA to 1, st.coins[0].txid to st.coins[0].vout)
        assertTrue(st.coins[0].frozen)
        assertFalse(st.coins[1].frozen)
        assertEquals(100_000, st.frozenSats)
    }

    @Test
    fun freeze_then_unfreeze_writes_through_and_the_spend_side_sees_it() {
        val (vm, id, store) = env(
            listOf(CoinRow(TXB, 0, 50_000, CoinState.PROVEN, held = false, immature = false)),
            MemoryFrozenCoinsStore(),
        )
        val line = vm.state.coins.single()
        assertFalse(line.frozen)

        assertTrue(vm.freeze(line))
        assertTrue(vm.state.coins.single().frozen)
        assertEquals(50_000, vm.state.frozenSats)
        // the store the spend side reads now holds the outpoint
        assertEquals(listOf(TXB to 0), (store.load(id) as FrozenCoins.Known).coins.map { it.txid to it.vout })

        assertTrue(vm.unfreeze(vm.state.coins.single()))
        assertFalse(vm.state.coins.single().frozen)
        assertEquals(0, vm.state.frozenSats)
        assertTrue((store.load(id) as FrozenCoins.Known).coins.isEmpty())
    }

    @Test
    fun an_unreadable_frozen_set_fails_closed_and_changes_nothing() {
        val (vm, _, _) = env(
            listOf(CoinRow(TXB, 0, 50_000, CoinState.PROVEN, held = false, immature = false)),
            UnreadableFrozenStore(),
        )
        assertTrue(vm.state.frozenUnread)
        // nothing is shown as frozen while the set cannot be trusted
        assertFalse(vm.state.coins.single().frozen)
        assertEquals(0, vm.state.frozenSats)
        // a freeze is refused and writes nothing (the store would throw)
        assertFalse(vm.freeze(vm.state.coins.single()))
        assertTrue(vm.state.frozenUnread)
    }

    @Test
    fun an_ordinal_coin_is_listed_and_marked_so_the_screen_shows_it_view_only() {
        val (vm, _, _) = env(
            listOf(
                CoinRow(TXA, 0, 100_000, CoinState.PROVEN, held = false, immature = false, ordinal = false),
                CoinRow(TXB, 0, 1, CoinState.PROVEN, held = false, immature = false, ordinal = true),
            ),
            MemoryFrozenCoinsStore(),
        )
        assertEquals(2, vm.state.coins.size)
        val ord = vm.state.coins.single { it.ordinal }
        assertEquals(TXB to 0, ord.txid to ord.vout)
        // it is never shown as a user-frozen coin (the wallet keeps it out on its own), so it is not in the frozen total
        assertFalse(ord.frozen)
        assertEquals(0, vm.state.frozenSats)
    }

    @Test
    fun held_and_immature_coins_are_listed_too() {
        val (vm, _, _) = env(
            listOf(
                CoinRow(TXA, 0, 10_000, CoinState.PROVEN, held = true, immature = false),
                CoinRow(TXB, 0, 20_000, CoinState.IMMATURE, held = false, immature = true),
            ),
            MemoryFrozenCoinsStore(),
        )
        assertEquals(2, vm.state.coins.size)
        assertTrue(vm.state.coins.any { it.held })
        assertTrue(vm.state.coins.any { it.immature })
    }
}
