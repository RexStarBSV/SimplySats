// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.WalletRepository
import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.ledger.LoadGuardViolation
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vault.VaultWallets
import io.github.rexstarbsv.simplysats.core.vm.OwnWallets
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.data.UnreadableKind
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the second re-check found: the Send page, the erase and a sync, a wrong PIN, the lost-lock verdict and what counts as a wallet. */
class ManyWalletsReviewTest {
    private val pin = "4829150731"

    private fun info(r: LedgerRig, id: String) = WalletInfo(id, id, ColdLevel.ONE, TestnetSeals.wallet(r.account.pubKey), true, true, 24, false)

    private fun <T> onThread(name: String, block: () -> T): Result<T> {
        var out: Result<T>? = null
        Thread({ out = runCatching(block) }, name).also { it.start(); it.join() }
        return out!!
    }

    /** The Send page's own-wallet list is asked off the drawing thread; the debug guard is never swallowed on the way. */
    @Test fun theSendPageListIsReadOffTheDrawingThreadAndTheGuardIsNotSwallowed() {
        LedgerRig().use { r ->
            for (id in listOf("w1", "w2", "w3")) { if (id == "w1") r.pay(0, 0, 25_000, mine = true); r.ledger(id).refresh() }
            val list = listOf("w1", "w2", "w3").map { info(r, it) }
            val hub = LedgerHub({ list }, { r.xpub }, TestnetSeals, r.store) { id, _ -> r.ledger(id) }
            hub.ledger("w1")
            hub.loadGuard = { id -> if (Thread.currentThread().name == "ui" && id != "w1") throw LoadGuardViolation("main thread") }
            val rig = VaultRig(); val fx = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { list }
            val repo = object : WalletRepository by rig.wallets { override fun wallets() = list; override fun currentId(): String? = "w1" }
            val s = Services(repo, rig.wallets, rig.wallets, hub, hub, fx, rig.lock, Bip39WordList(), rig.seals) { rig.now }.withLedger(hub)
            // asked where the screen draws, the guard is not hidden behind "never scanned, 0 sats, no address"
            assertFailsWith<LoadGuardViolation> { onThread("ui") { OwnWallets.destinations(s, "w1") }.getOrThrow() }
            // asked on a worker, the real figures come back
            val d = onThread("worker") { OwnWallets.destinations(s, "w1") }.getOrThrow()
            assertEquals(listOf("w2", "w3"), d.map { it.id })
            assertTrue(d.all { it.address != null })
        }
    }

    /** A sync of the wallet is under way when it is erased: nothing is written for it afterwards. */
    @Test fun aSyncUnderWayWhenTheWalletIsErasedWritesNothingBack() {
        for (restore in listOf(false, true)) LedgerRig().use { r ->
            r.pay(0, 0, 25_000, mine = true)
            val entered = CountDownLatch(1); val go = CountDownLatch(1)
            val real = r.engine()
            val hub = LedgerHub({ listOf(info(r, "w1")) }, { r.xpub }, TestnetSeals, r.store) { id, _ ->
                r.ledger(id, engine = { s, v -> entered.countDown(); go.await(20, TimeUnit.SECONDS); real(s, v) })
            }
            val l = hub.ledger("w1")!!
            val t = Thread { runCatching { if (restore) l.restore() else l.refresh() } }.also { it.start() }
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            hub.forget("w1"); r.files.deleteTree("scan/w1")           // what the erase does
            go.countDown(); t.join()
            assertNull(r.files.read("scan/w1/state"), "the pass ended after the erase and wrote nothing (restore=$restore)")
            hub.prune(emptySet())                                       // the last wallet: nothing is left to bring it back
            assertNull(r.files.read("scan/w1/state"))
        }
    }

    /** While an erase is under way the wallet reads unreadable, never 0, and a refused erase gives it back. */
    @Test fun aForgottenWalletReadsUnreadableNeverZeroAndComesBack() {
        LedgerRig().use { r ->
            r.pay(0, 0, 25_000, mine = true); r.ledger().refresh()
            val hub = LedgerHub({ listOf(info(r, "w1")) }, { r.xpub }, TestnetSeals, r.store) { id, _ -> r.ledger(id) }
            assertEquals(25_000L, hub.balance("w1")?.proven)
            hub.forget("w1")
            assertNull(hub.balance("w1"), "unreadable while the erase is under way")
            hub.unforget("w1")
            assertEquals(25_000L, hub.balance("w1")?.proven)
        }
    }

    /** A wrong PIN does not cancel anything: what depends on the wallet stops only once the secret is accepted. */
    @Test fun aWrongPinNeverReachesTheForget() {
        val r = VaultRig(34); r.vault.setLock(LockKind.PIN, pin)
        val id = r.vault.newId()
        assertIs<VaultOutcome.Done<*>>(r.vault.addWithSeed(id, NewWords.generate(12, null), "", "W", pin))
        var calls = 0
        assertTrue(r.vault.erase(id, "0000000000") { calls++ } !is VaultOutcome.Done<*>)
        assertEquals(0, calls)
        assertIs<VaultOutcome.Done<Unit>>(r.vault.erase(id, pin) { calls++ })
        assertEquals(1, calls)
    }

    /** A lock that is really gone: Back and open again in the same run keeps the verdict of that run. */
    @Test fun aReallyLostLockStaysLostAfterBackAndReopenInTheSecondRun() {
        val a = VaultRig().also { it.vault.setLock(LockKind.PIN, pin); it.vault.addWithSeed(it.vault.newId(), PHRASE_24, "", "W", pin); it.wallets.start() }.restart()
        a.files.map.remove("lock.json"); a.wallets.start()
        val b = a.restart(); b.wallets.start()
        assertEquals(UnreadableKind.LOCK_LOST, b.wallets.unreadable())
        val v2 = Vault(b.files, b.keys, b.sdk, Throttle(b.throttleStore, { b.now }), { b.now }, java.security.SecureRandom(), FAST_KDF) { }
        val w2 = VaultWallets(v2, b.seals, StubNetwork(), b.sdk) { n, r -> NewWords.generate(n, r) }
        w2.start()
        assertEquals(UnreadableKind.LOCK_LOST, w2.unreadable(), "the same run, a new holder: the verdict is not lost")
    }

    /** A damaged wallet takes a place; a folder with no record (swept at the next start) does not. */
    @Test fun aDamagedWalletCountsAndALeftoverFolderDoesNot() {
        val r = VaultRig(34); r.vault.setLock(LockKind.PIN, pin)
        repeat(3) { assertIs<VaultOutcome.Done<*>>(r.vault.addWatch(r.vault.newId(), Keygen.account(NewWords.generate(12, null), "").xpub(), "W$it")) }
        assertEquals(3, r.vault.walletCount())
        val id = r.vault.list().wallets.first().id
        r.files.map["wallets/$id/wallet.json"] = "broken".toByteArray()
        assertEquals(3, r.vault.walletCount(), "a damaged record still takes its place")
        r.files.map["wallets/leftover/wallet.json.tmp"] = ByteArray(1)
        assertEquals(3, r.vault.walletCount(), "a folder with no record takes none")
        r.vault.sweepUnfinished()
        assertEquals(3, r.vault.walletCount())
    }
}
