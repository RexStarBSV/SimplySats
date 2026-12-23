// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.*
import io.github.rexstarbsv.simplysats.core.ledger.*
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.*
import io.github.rexstarbsv.simplysats.core.nav.*
import io.github.rexstarbsv.simplysats.core.vault.*
import io.github.rexstarbsv.simplysats.core.vm.LockScreenViewModel
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.nav.Route
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

/** Regressions a re-check found around the two-starts counting, a late opening, the batch root and an erase during a figures read. */
class ManyWalletsTest {
    private val pin = "4829150731"
    private fun rig() = VaultRig().also { it.vault.setLock(LockKind.PIN, pin); it.vault.addWithSeed(it.vault.newId(), PHRASE_24, "", "W", pin); it.wallets.start() }

    /** Lost at the first look, fine on Retry in the same run; one failure at the next run. */
    @Test fun retryThatReadsFineClearsTheLostNote() {
        val a = rig().restart()
        val lock = a.files.map.remove("lock.json")!!
        a.wallets.start()
        assertEquals(UnreadableKind.LOCK_RETRY, a.wallets.unreadable())
        a.files.map["lock.json"] = lock
        a.wallets.start()
        assertFalse(a.files.map.containsKey("lock_lost_seen"), "a good read in the same run clears the note")
        val b = a.restart(); b.files.map.remove("lock.json")
        b.wallets.start()
        assertEquals(UnreadableKind.LOCK_RETRY, b.wallets.unreadable())
    }

    /** Same, with the flag's work left to observeStart itself: does it count twice in one run without the flag? */
    @Test fun observeStartAloneCountsOnceInOneInstance() {
        val a = rig().restart(); a.files.map.remove("lock.json")
        repeat(3) { a.vault.observeStart() }
        assertEquals(Unreadable.LOCK_RETRY, a.vault.unreadable())
    }

    /** Back at the boot screen, then open: the same process makes a new Vault and VaultWallets over the same files. */
    @Test fun aNewHolderInTheSameProcessIsNotASecondStart() {
        val a = rig().restart(); a.files.map.remove("lock.json")
        a.wallets.start()
        val v2 = Vault(a.files, a.keys, a.sdk, Throttle(a.throttleStore, { a.now }), { a.now }, java.security.SecureRandom(), FAST_KDF) { }
        val w2 = VaultWallets(v2, a.seals, StubNetwork(), a.sdk) { n, r -> NewWords.generate(n, r) }
        w2.start()
        assertEquals(UnreadableKind.LOCK_RETRY, w2.unreadable())
    }

    private class Slow(val inner: WalletRepository) : WalletRepository by inner {
        @Volatile var gate: CountDownLatch? = null
        val entered = CountDownLatch(1)
        override fun balance(id: String): Balance? { gate?.let { entered.countDown(); it.await(20, TimeUnit.SECONDS) }; return Balance(0, 0) }
    }

    private class Scr(val r: VaultRig, val repo: Slow, val nav: Navigator, val screen: LockScreenViewModel, val work: MutableList<Thread>) {
        fun lockNow() { r.lock.relock(); screen.locked(); nav.replaceAll(Route.Unlock) }
    }
    private fun scr(): Scr {
        val r = rig(); val repo = Slow(r.wallets)
        val fx = FakeBackend(r.seals, SampleWordList(), { r.now }, 0, null) { r.wallets.wallets() }
        val s = Services(repo, r.wallets, r.wallets, r.wallets.addressBook(fx), fx, fx, r.lock, Bip39WordList(), r.seals) { r.now }
        val pol = AccessPolicy(r.wallets, r.lock); val nav = Navigator(pol); val work = ArrayList<Thread>()
        val screen = LockScreenViewModel(s, nav, pol, { w -> Thread { w() }.also { work += it; it.start() } })
        assertIs<VaultOutcome.Done<Unit>>(r.lock.setFingerprint(pin, true))
        return Scr(r, repo, nav, screen, work).also { it.lockNow() }
    }

    @Test fun aLockWhileTheFingerprintOpensWins() {
        val x = scr(); x.repo.gate = CountDownLatch(1)
        x.screen.fingerprintPassed(); assertTrue(x.repo.entered.await(5, TimeUnit.SECONDS))
        x.lockNow(); x.repo.gate!!.countDown(); x.work.forEach { it.join() }
        assertFalse(x.r.lock.isUnlocked); assertEquals(Route.Unlock, x.nav.top); assertFalse(x.screen.state.opening)
    }

    /** Fingerprint opening is slow, the app locks, the user comes back and types the PIN; then the old opening ends. */
    @Test fun anOldOpeningDoesNotLockTheNewSession() {
        val x = scr(); val g = CountDownLatch(1); x.repo.gate = g
        x.screen.fingerprintPassed(); assertTrue(x.repo.entered.await(5, TimeUnit.SECONDS))
        x.lockNow(); x.repo.gate = null
        x.screen.submit(pin)
        g.countDown(); x.work.forEach { it.join() }
        assertTrue(x.r.lock.isUnlocked)
    }

    /** The root is zeroed after an exception, and after a key replacement inside the batch. */
    @Test fun theRootIsZeroedOnEveryExit() {
        val soft = SoftKeys(); val seen = ArrayList<ByteArray>()
        val keys = object : VaultKeys by soft { override fun mac(alias: String, data: ByteArray) = soft.mac(alias, data).also { seen += it } }
        val seal = DeviceSeal(keys); val rec = DeviceSeal.scan("w"); val f = seal.seal(rec, "x".toByteArray())
        seen.clear()
        assertFails { seal.batch { seal.open(rec, f); assertTrue(seen.single().any { it.toInt() != 0 }); error("boom") } }
        assertTrue(seen.single().all { it.toInt() == 0 })
        seen.clear(); var during = true
        seal.batch {
            seal.open(rec, f); seal.replaceKey("probe_other")
            during = seen[0].all { it.toInt() == 0 }
            assertIs<DeviceSeal.Opened.Ok>(seal.open(rec, f))
        }
        assertTrue(during, "the root is zeroed when the key is replaced")
        assertTrue(seen.all { b -> b.all { it.toInt() == 0 } })
    }

    /** A background read is between load and its clean-up save when the wallet is erased: the erase waits for it, and nothing loads again. */
    @Test fun anEraseDuringAReadLeavesNoStateFile() {
        LedgerRig().use { r ->
            r.store.save("w1", LedgerState.fresh(java.security.SecureRandom()).copy(pending = listOf(PendingSpend("p", null, listOf("aa".repeat(32) to 0), null, 0, -1, r.now, false, false))))
            val path = "scan/w1/state"
            val entered = CountDownLatch(1); val go = CountDownLatch(1); var macs = 0
            r.keys.macHook = { if (++macs == 2) { entered.countDown(); go.await(20, TimeUnit.SECONDS) } }
            val info = WalletInfo("w1", "W", ColdLevel.ONE, TestnetSeals.wallet(r.account.pubKey), true, true, 24, false)
            val hub = LedgerHub({ listOf(info) }, { r.xpub }, TestnetSeals, r.store) { _, _ -> r.ledger() }
            val load = Thread { hub.balance("w1") }.also { it.start() }
            assertTrue(entered.await(10, TimeUnit.SECONDS), "no save happened")
            val forgotten = CountDownLatch(1)
            val erase = Thread { hub.forget("w1"); forgotten.countDown() }.also { it.start() }
            assertFalse(forgotten.await(300, TimeUnit.MILLISECONDS), "the erase waits for the load")
            go.countDown(); load.join(); erase.join()
            r.files.deleteTree("scan/w1")      // what Vault.erase does next
            assertNull(hub.balance("w1"), "a load after the erase is refused, and the wallet reads unreadable, never 0")
            hub.prune(emptySet())
            assertNull(r.files.read(path))
            hub.unforget("w1")
        }
    }

    /** A wallet that is loaded answers at once while another wallet's load is stuck. */
    @Test fun aLoadedWalletIsReadableWhileAnotherLoads() {
        LedgerRig().use { r ->
            val a = WalletInfo("w1", "A", ColdLevel.ONE, TestnetSeals.wallet(r.account.pubKey), true, true, 24, false)
            val b = WalletInfo("w2", "B", ColdLevel.ONE, TestnetSeals.wallet(r.account.pubKey), true, true, 24, false)
            val entered = CountDownLatch(1); val go = CountDownLatch(1)
            val hub = LedgerHub({ listOf(a, b) }, { r.xpub }, TestnetSeals, r.store) { id, _ -> if (id == "w2") { entered.countDown(); go.await(20, TimeUnit.SECONDS) }; r.ledger(id) }
            assertNotNull(hub.balance("w1"))
            val slow = Thread { hub.balance("w2") }.also { it.start() }
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            val answered = CountDownLatch(1)
            Thread { hub.balance("w1"); answered.countDown() }.start()
            assertTrue(answered.await(2, TimeUnit.SECONDS), "w1 waited for w2's load")
            go.countDown(); slow.join()
        }
    }
}
