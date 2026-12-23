// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.WalletRepository
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The figures of the wallets Home does not show are read after Home is up: one at a time, off the calling thread, and stopped by a lock. */
class HomeFiguresTest {
    private class Counting(val inner: WalletRepository) : WalletRepository by inner {
        val loaded: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        val reads = AtomicInteger()
        val batches = AtomicInteger()
        @Volatile var throwFor: String? = null
        @Volatile var gate: CountDownLatch? = null
        @Volatile var inRead: CountDownLatch? = null
        val readOn = java.util.concurrent.CopyOnWriteArrayList<String>()

        override fun balanceLoaded(id: String) = id in loaded
        override fun <T> batched(block: () -> T): T { batches.incrementAndGet(); return block() }
        override fun balance(id: String): Balance? {
            reads.incrementAndGet(); readOn += Thread.currentThread().name
            if (id == throwFor) throw IllegalStateException("cannot be read")
            inRead?.countDown()
            gate?.await(5, TimeUnit.SECONDS)
            loaded += id
            return Balance(5_000L + id.hashCode().mod(1000), 5_000L)
        }
    }

    private fun env(seeded: Int): Triple<TestEnv, Counting, HomeViewModel> {
        val e = TestEnv(seeded = seeded)
        val repo = Counting(e.backend)
        val services = Services(repo, e.backend, e.backend, e.backend, e.backend, e.backend, e.lock, SampleWordList(), e.seals, secrets = e.backend) { e.now }
        return Triple(e, repo, HomeViewModel(services, SettingsViewModel(services)))
    }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000L
        while (!ok()) { check(System.nanoTime() < end) { "timed out: $what" }; Thread.sleep(5) }
    }

    @Test
    fun theOtherWalletsAreReadOnceInOneBatchAndOffTheCallingThread() {
        val (e, repo, home) = env(6)
        val ids = repo.wallets().map { it.id }
        assertEquals(6, ids.size)
        repo.loaded += repo.currentId()!!
        repo.reads.set(0); repo.readOn.clear()
        assertFalse(home.walletLoaded(ids.first { it != repo.currentId() }))
        home.loadFigures()
        waitFor("all loaded") { ids.all { home.walletLoaded(it) } }
        assertEquals(5, repo.reads.get())
        assertEquals(1, repo.batches.get())
        assertTrue(repo.readOn.none { it == Thread.currentThread().name }, "never on the calling thread")
        assertTrue(home.state.figuresTick >= 5)
    }

    @Test
    fun aLockStopsTheReadingAfterTheOneInProgress() {
        val (e, repo, home) = env(6)
        val ids = repo.wallets().map { it.id }
        repo.loaded += repo.currentId()!!
        repo.reads.set(0); repo.readOn.clear()
        repo.gate = CountDownLatch(1)
        repo.inRead = CountDownLatch(1)
        home.loadFigures()
        assertTrue(repo.inRead!!.await(5, TimeUnit.SECONDS))
        home.stopFigures()
        repo.gate!!.countDown()
        Thread.sleep(300)
        assertEquals(1, repo.reads.get(), "nothing more is started after the stop")
        assertEquals(2, ids.count { home.walletLoaded(it) })
    }

    @Test
    fun theListNeverOpensAWalletAndNoRowClaimsAFigureBeforeItIsRead() {
        val (e, repo, home) = env(6)
        val ids = repo.wallets().map { it.id }
        repo.reads.set(0); repo.readOn.clear()
        var asked: List<Long?> = emptyList()
        val ui = Thread({
            asked = ids.filter { it != repo.currentId() }.map { home.walletProven(it) }
            ids.forEach { home.walletLoaded(it); home.fiatWallet(it, java.util.Locale.US) }
        }, "ui")
        ui.start(); ui.join()
        assertEquals(0, repo.reads.get(), "the list reads only what is in the state")
        assertTrue(asked.all { it == null }, "an unread wallet shows no figure, not 0")
        home.loadFigures(all = true)
        waitFor("all loaded") { ids.all { home.walletLoaded(it) } }
        val ui2 = Thread({
            for (id in ids.filter { it != repo.currentId() }) assertTrue((home.walletProven(id) ?: 0L) >= 5_000L, "the read figure is shown, not 0")
        }, "ui")
        ui2.start(); ui2.join()
        assertEquals(0, repo.readOn.count { it == "ui" }, "no other wallet is read on the drawing thread")
    }

    @Test
    fun aReadThatThrowsLeavesItsRowUnavailableAndTheLoopGoesOn() {
        val (e, repo, home) = env(5)
        val ids = repo.wallets().map { it.id }
        val bad = ids.first { it != repo.currentId() }
        repo.throwFor = bad
        home.loadFigures(all = true)
        waitFor("all loaded") { ids.all { home.walletLoaded(it) } }
        assertNull(home.walletProven(bad), "that row says unavailable")
        assertTrue(ids.filter { it != bad && it != repo.currentId() }.all { (home.walletProven(it) ?: 0L) >= 5_000L })
    }
}
