// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.RevealResult
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.StorageProblem
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.data.UnreadableKind
import io.github.rexstarbsv.simplysats.core.lock.LockError
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.MemoryThrottleStore
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePolicy
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePrefs
import io.github.rexstarbsv.simplysats.core.lock.ThrottleState
import io.github.rexstarbsv.simplysats.core.model.StartFailureCause
import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.nav.AccessPolicy
import io.github.rexstarbsv.simplysats.core.nav.Navigator
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.vault.DamageReason
import io.github.rexstarbsv.simplysats.core.vault.LockHealth
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.Unreadable
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vm.BackupViewModel
import io.github.rexstarbsv.simplysats.core.vm.BootViewModel
import io.github.rexstarbsv.simplysats.core.vm.EraseState
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.LockScreenError
import io.github.rexstarbsv.simplysats.core.vm.LockScreenViewModel
import io.github.rexstarbsv.simplysats.core.vm.SendState
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupState
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import io.github.rexstarbsv.simplysats.core.vm.SweepState
import io.github.rexstarbsv.simplysats.core.vm.UnlockError
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The vault fixes: each fix and the test that pins it. */
class VaultReviewTest {
    private val pin = "4829150731"

    private fun VaultRig.ready(): VaultRig {
        assertIs<VaultOutcome.Done<Unit>>(vault.setLock(LockKind.PIN, pin, forKeys = true))
        return this
    }

    private fun VaultRig.addOne(words: String = PHRASE_24, name: String = "One") =
        (vault.addWithSeed(vault.newId(), words, "", name, pin) as VaultOutcome.Done).value

    private class Env(val rig: VaultRig) {
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }
        val policy = AccessPolicy(rig.wallets, rig.lock)
        val nav = Navigator(policy)
    }

    // ── M1: a lost or damaged lock is never a wrong PIN ─────────────────────────────────────────

    @Test
    fun aLostLockKeyIsNotAWrongPinAndStartsNoDelay() {
        val rig = VaultRig().ready()
        rig.addOne()
        rig.keys.keys.remove(Vault.LOCK_MAC_ALIAS)
        repeat(8) { assertEquals(VaultOutcome.Refused(Refusal.KEY_UNAVAILABLE), rig.vault.verify(pin)) }
        assertEquals(0, rig.throttleStore.fails())
        assertEquals(UnlockResult.CannotOpen(StorageProblem.LOST), rig.lock.verify(pin))
        assertEquals(LockHealth.CANNOT_OPEN, rig.vault.lockHealth())
        assertFalse(rig.lock.isUnlocked)
    }

    @Test
    fun aDamagedLockFileIsNotAWrongPinEither() {
        for (damage in listOf("not json at all", "{\"v\":2}", "{}", "")) {
            val rig = VaultRig().ready()
            rig.files.map["lock.json"] = damage.toByteArray()
            assertEquals(VaultOutcome.Refused(Refusal.DAMAGED), rig.vault.verify(pin), damage)
            assertEquals(0, rig.throttleStore.fails(), damage)
        }
    }

    @Test
    fun theLockScreenSaysTheDataCannotBeOpenedAndNeverWrong() {
        val e = Env(VaultRig().ready())
        e.rig.addOne()
        e.rig.keys.keys.remove(Vault.LOCK_MAC_ALIAS)
        val screen = LockScreenViewModel(e.services, e.nav, e.policy)
        screen.submit(pin)
        assertEquals(LockScreenError.STORAGE, screen.state.error)
        assertEquals(StorageProblem.LOST, screen.state.problem)
        screen.submit("wrong")
        assertEquals(LockScreenError.STORAGE, screen.state.error, "a wrong PIN on a lost lock is the same plain answer")
        assertEquals(0, e.rig.throttleStore.fails())
    }

    @Test
    fun anUnreadableStoreIsReportedAtStartAndCanBeErasedToRestoreFromTheWords() {
        val first = VaultRig().ready()
        first.addOne()
        first.keys.keys.remove(Vault.LOCK_MAC_ALIAS)
        assertEquals(StartResult.Failed(StartFailureCause.DATA_DAMAGED), first.wallets.start())
        val e = Env(first.restart())
        val boot = BootViewModel(e.services, e.nav, e.policy)
        assertEquals(StartResult.Failed(StartFailureCause.DATA_DAMAGED), e.rig.wallets.start())
        assertFalse(boot.check())
        assertEquals(UnreadableKind.LOCK_LOST, boot.state.unreadable)
        boot.eraseUnreadable(null)
        assertEquals(StartResult.FirstRun, e.rig.wallets.start())
        assertFalse(e.rig.vault.lockIsSet)
        assertTrue(e.rig.files.map.isEmpty())
        assertTrue(e.rig.keys.keys.isEmpty())
        assertIs<VaultOutcome.Done<Unit>>(e.rig.vault.setLock(LockKind.PIN, pin, true))
    }

    @Test
    fun theBootAndLockScreensOfAFirstLostLockOfferNoEraseAndTheSecondStartDoes() {
        val first = VaultRig().ready()
        first.addOne()
        first.keys.keys.remove(Vault.LOCK_MAC_ALIAS)
        val e1 = Env(first)
        val boot1 = BootViewModel(e1.services, e1.nav, e1.policy)
        assertFalse(boot1.check())
        assertEquals(UnreadableKind.LOCK_RETRY, boot1.state.unreadable)
        boot1.eraseUnreadable(null)
        assertEquals(UnlockError.WRONG, boot1.state.eraseError)
        assertTrue(first.files.map.keys.any { it.startsWith("wallets/") })
        assertEquals(UnreadableKind.LOCK_RETRY, LockScreenViewModel(e1.services, e1.nav, e1.policy).unreadableKind)
        val e2 = Env(first.restart())
        assertFalse(BootViewModel(e2.services, e2.nav, e2.policy).check())
        assertEquals(UnreadableKind.LOCK_LOST, LockScreenViewModel(e2.services, e2.nav, e2.policy).unreadableKind)
    }

    @Test
    fun aGoodReadClearsTheNoteSoOneLaterFailureIsOnlyARetry() {
        val a = VaultRig().ready()
        a.addOne()
        val lock = a.files.read("lock.json")!!
        a.files.map.remove("lock.json")
        assertEquals(StartResult.Failed(StartFailureCause.DATA_DAMAGED), a.wallets.start())
        assertTrue(a.files.map.containsKey("lock_lost_seen"))
        val b = a.restart()
        b.files.map["lock.json"] = lock
        assertEquals(StartResult.Ready, b.wallets.start())
        assertFalse(b.files.map.containsKey("lock_lost_seen"), "a lock that reads clears the note")
        val c = b.restart()
        c.files.map.remove("lock.json")
        assertEquals(StartResult.Failed(StartFailureCause.DATA_DAMAGED), c.wallets.start())
        assertEquals(UnreadableKind.LOCK_RETRY, c.wallets.unreadable())
        assertEquals(UnlockResult.Wrong, c.wallets.eraseUnreadable(null))
    }

    @Test
    fun eraseOfAnUnreadableStoreIsRefusedWhenTheStoreReadsFine() {
        val rig = VaultRig().ready()
        val w = rig.addOne()
        val before = rig.files.snapshot()
        assertEquals(VaultOutcome.Refused(Refusal.NOT_DAMAGED), rig.vault.eraseUnreadable(null))
        assertEquals(VaultOutcome.Refused(Refusal.NOT_DAMAGED), rig.vault.eraseUnreadable(pin))
        assertEquals(before, rig.files.snapshot(), "nothing is touched")
        assertNotNull(rig.vault.meta(w.id))
        assertEquals(Unreadable.NONE, rig.vault.unreadable())
    }

    @Test
    fun aLostLockWithNoLockFileButWalletsIsUnreadableToo() {
        val first = VaultRig().ready()
        first.addOne()
        first.files.map.remove("lock.json")
        first.vault.observeStart()
        val rig = first.restart()
        rig.vault.observeStart()
        assertEquals(Unreadable.LOCK_LOST, rig.vault.unreadable())
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.eraseUnreadable(null))
        assertFalse(rig.files.map.containsKey("lock_lost_seen"), "the erase clears the note")
        assertEquals(Unreadable.NONE, rig.vault.unreadable())
    }

    @Test
    fun aLostLockOnTheFirstStartOffersNoEraseAndTheSecondStartDoes() {
        val first = VaultRig().ready()
        first.addOne()
        first.keys.keys.remove(Vault.LOCK_MAC_ALIAS)
        assertEquals(StartResult.Failed(StartFailureCause.DATA_DAMAGED), first.wallets.start())
        assertEquals(UnreadableKind.LOCK_RETRY, first.wallets.unreadable())
        val before = first.files.snapshot().filterKeys { it != "lock_lost_seen" }
        assertEquals(VaultOutcome.Refused(Refusal.NOT_DAMAGED), first.vault.eraseUnreadable(null))
        assertEquals(UnlockResult.Wrong, first.wallets.eraseUnreadable(null))
        assertEquals(before, first.files.snapshot().filterKeys { it != "lock_lost_seen" }, "nothing is erased")
        assertEquals(StartResult.Failed(StartFailureCause.DATA_DAMAGED), first.wallets.start())
        assertEquals(UnreadableKind.LOCK_RETRY, first.wallets.unreadable(), "the same run never counts twice")
        val second = first.restart()
        assertEquals(StartResult.Failed(StartFailureCause.DATA_DAMAGED), second.wallets.start())
        assertEquals(UnreadableKind.LOCK_LOST, second.wallets.unreadable())
    }

    @Test
    fun aKeystoreFaultIsNotPermanentDamageAndNeverACrash() {
        val rig = VaultRig().ready()
        val w = rig.addOne()
        rig.keys.fault = java.security.ProviderException("keystore busy")
        assertEquals(VaultOutcome.Refused(Refusal.KEYSTORE_BUSY), rig.vault.verify(pin))
        assertEquals(UnlockResult.CannotOpen(StorageProblem.BUSY), rig.lock.verify(pin))
        assertEquals(0, rig.throttleStore.fails())
        assertEquals(LockHealth.KEYSTORE_BUSY, rig.vault.lockHealth())
        assertEquals(listOf(DamageReason.KEYSTORE_BUSY), rig.vault.list().damaged.map { it.reason })
        assertEquals(Unreadable.NONE, rig.vault.unreadable(), "a passing fault never offers an erase")
        assertEquals(VaultOutcome.Refused(Refusal.NOT_DAMAGED), rig.vault.eraseUnreadable(pin))
        assertTrue(rig.files.map.isNotEmpty())
        rig.keys.fault = IllegalStateException("keystore died")
        assertEquals(VaultOutcome.Refused(Refusal.KEYSTORE_BUSY), rig.vault.reveal(w.id, pin))
        rig.keys.fault = null
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.verify(pin))
        assertEquals(PHRASE_24.split(" "), (rig.vault.reveal(w.id, pin) as VaultOutcome.Done).value)
    }

    @Test
    fun aKeystoreFaultWhileSettingTheLockOrAddingAWalletIsAnAnswerNotACrash() {
        val rig = VaultRig()
        rig.keys.fault = java.security.ProviderException("strongbox")
        assertEquals(VaultOutcome.Refused(Refusal.KEYSTORE_BUSY), rig.vault.setLock(LockKind.PIN, pin, true))
        assertEquals(LockError.STORAGE_FAILED, rig.lock.setSecret(LockKind.PIN, pin, true))
        assertFalse(rig.vault.lockIsSet)
        rig.keys.fault = null
        rig.ready()
        rig.keys.fault = java.security.ProviderException("strongbox")
        assertEquals(VaultOutcome.Refused(Refusal.KEYSTORE_BUSY), rig.vault.addWithSeed(rig.vault.newId(), PHRASE_24, "", "x", pin))
    }

    // ── M2: a wallet that cannot be read is listed, never hidden ────────────────────────────────

    @Test
    fun aWalletThatLostItsKeyIsListedAsUnreadableAndCanBeErasedWithTheSecret() {
        val e = Env(VaultRig().ready())
        val a = e.rig.addOne(PHRASE_24, "A")
        val b = e.rig.addOne(PHRASE_12, "B")
        e.rig.keys.keys.remove(Vault.WALLET_ALIAS_PREFIX + a.id)
        assertEquals(StartResult.Ready, e.rig.wallets.start())
        assertEquals(listOf(b.id), e.rig.wallets.wallets().map { it.id })
        val damaged = e.rig.wallets.damaged()
        assertEquals(listOf(a.id), damaged.map { it.id })
        assertEquals(StorageProblem.LOST, damaged.single().problem)
        val home = HomeViewModel(e.services, SettingsViewModel(e.services))
        assertEquals(listOf(a.id), home.state.damaged.map { it.id }, "the home screen is told")
        home.eraseDamaged(a.id, "wrong secret")
        assertEquals(UnlockError.WRONG, home.state.damagedError)
        assertTrue(e.rig.files.map.keys.any { it.startsWith("wallets/${a.id}/") }, "a wrong secret erases nothing")
        home.eraseDamaged(a.id, pin)
        assertTrue(home.state.damaged.isEmpty())
        assertTrue(e.rig.files.map.keys.none { it.startsWith("wallets/${a.id}/") })
        assertNotNull(e.rig.vault.meta(b.id), "the other wallet is untouched")
    }

    @Test
    fun aWalletFromANewerBuildIsListedWithTheNewerVariant() {
        val rig = VaultRig().ready()
        val a = rig.addOne()
        val meta = String(rig.files.read("wallets/${a.id}/wallet.json")!!)
        rig.files.map["wallets/${a.id}/wallet.json"] = meta.replace("\"v\":2", "\"v\":9").toByteArray()
        val listed = rig.vault.list()
        assertEquals(listOf(DamageReason.NEWER_FORMAT), listed.damaged.map { it.reason })
        assertEquals(StartResult.Failed(StartFailureCause.DATA_NEWER), rig.wallets.start())
    }

    @Test
    fun everyWalletDamagedUnderAReadableLockNeedsTheTypedSecretToErase() {
        val e = Env(VaultRig().ready())
        val a = e.rig.addOne()
        e.rig.keys.keys.remove(Vault.WALLET_ALIAS_PREFIX + a.id)
        assertEquals(StartResult.Failed(StartFailureCause.DATA_DAMAGED), e.rig.wallets.start())
        val boot = BootViewModel(e.services, e.nav, e.policy)
        boot.check()
        assertEquals(UnreadableKind.WALLETS_DAMAGED, boot.state.unreadable)
        boot.eraseUnreadable("wrong secret")
        assertEquals(UnlockError.WRONG, boot.state.eraseError)
        assertTrue(e.rig.files.map.keys.any { it.startsWith("wallets/${a.id}/") })
        boot.eraseUnreadable(pin)
        assertEquals(StartResult.FirstRun, e.rig.wallets.start())
    }

    @Test
    fun aFolderThatNeverGotItsWalletFileIsCleanedUpAtStart() {
        val rig = VaultRig().ready()
        val a = rig.addOne()
        rig.files.map.remove("wallets/${a.id}/wallet.json")
        assertTrue(rig.keys.keys.containsKey(Vault.WALLET_ALIAS_PREFIX + a.id))
        assertEquals(StartResult.FirstRun, rig.wallets.start())
        assertTrue(rig.files.map.keys.none { it.startsWith("wallets/") })
        assertFalse(rig.keys.keys.containsKey(Vault.WALLET_ALIAS_PREFIX + a.id))
    }

    @Test
    fun theWrapKeyFieldOfTheSeedFileIsChecked() {
        val rig = VaultRig().ready()
        val a = rig.addOne()
        val seed = String(rig.files.read("wallets/${a.id}/seed_state.json")!!)
        rig.files.map["wallets/${a.id}/seed_state.json"] = seed.replace("\"wrapKey\":\"v3\"", "\"wrapKey\":\"v9\"").toByteArray()
        assertEquals(VaultOutcome.Refused(Refusal.SEED_UNREADABLE), rig.vault.reveal(a.id, pin))
        rig.files.map["wallets/${a.id}/seed_state.json"] = seed.toByteArray()
        assertIs<VaultOutcome.Done<List<String>>>(rig.vault.reveal(a.id, pin))
    }

    @Test
    fun theBackupScreenTellsTheWalletCannotBeOpenedNotWrong() {
        val e = Env(VaultRig().ready())
        val a = e.rig.addOne()
        e.rig.wallets.start()
        e.rig.keys.keys[Vault.WALLET_ALIAS_PREFIX + a.id] = javax.crypto.spec.SecretKeySpec(ByteArray(32), "AES")
        val vm = BackupViewModel(e.services)
        vm.unlock(pin)
        assertEquals(UnlockError.STORAGE, vm.state.error)
        assertEquals(StorageProblem.LOST, vm.state.problem)
        assertEquals(0, e.rig.throttleStore.fails())
        assertIs<RevealResult.CannotOpen>(e.rig.wallets.reveal(a.id, pin))
    }

    // ── S1: the throttle ────────────────────────────────────────────────────────────────────────

    @Test
    fun theWaitFollowsTheMonotonicClockNotTheWallClock() {
        var wall = 1_000_000_000L
        var mono = 50_000L
        val t = Throttle(MemoryThrottleStore(), { wall }, { mono }, { "boot-1" })
        repeat(9) { t.recordFailure() }                       // 9 failures: 32 s
        val delay = ThrottlePolicy.delayMs(9)
        assertEquals(delay, t.blockedMs())
        wall += 365L * 24 * 3600 * 1000                        // the clock set a year ahead: no effect while the phone runs
        assertEquals(delay, t.blockedMs())
        wall -= 2L * 365 * 24 * 3600 * 1000                    // or two years back
        assertEquals(delay, t.blockedMs())
        mono += delay - 1
        assertEquals(1L, t.blockedMs())
        mono += 1
        assertEquals(0L, t.blockedMs())
    }

    @Test
    fun aClockMovedForwardBeforeEachTryBuysNoTimeAndOneWrongYearAheadCostsNoMoreThanTheDelay() {
        var wall = 1_000_000_000L
        var mono = 10_000L
        val t = Throttle(MemoryThrottleStore(), { wall }, { mono }, { "b" })
        repeat(20) {
            wall += 6 * 60 * 1000L                              // six minutes forward before each try
            if (t.blockedMs() == 0L) t.recordFailure()
        }
        assertTrue(t.blockedMs() > 0L, "the wait is still there")
        assertEquals(ThrottlePolicy.delayMs(t.fails()), t.blockedMs())

        // the clock was a year ahead during the failures and was then corrected
        val fresh = Throttle(MemoryThrottleStore(), { wall }, { mono }, { "b" })
        wall += 365L * 24 * 3600 * 1000
        repeat(5) { fresh.recordFailure() }
        wall -= 365L * 24 * 3600 * 1000
        assertTrue(fresh.blockedMs() <= ThrottlePolicy.delayMs(5), "the wait is never longer than the delay it started")
    }

    @Test
    fun afterARestartOfThePhoneTheWallClockIsUsedAndCappedAtTheDelay() {
        var wall = 2_000_000_000L
        var mono = 900_000L
        var boot = "17"
        val store = MemoryThrottleStore()
        val t = Throttle(store, { wall }, { mono }, { boot })
        repeat(10) { t.recordFailure() }                        // delay 64 s
        val delay = ThrottlePolicy.delayMs(10)
        boot = "18"; mono = 3_000L                              // restarted: the elapsed clock is small again
        wall += 10_000
        assertEquals(delay - 10_000, t.blockedMs())
        wall -= 100_000                                         // the wall clock now before the failure: the full delay, no more
        assertEquals(delay, t.blockedMs())
        wall += 100_000 + delay
        assertEquals(0L, t.blockedMs())
        assertEquals(10, t.fails(), "the count never depends on a clock")
    }

    @Test
    fun theCountersReadAndAnyOtherVersionReadsReadsAsTheLongestWait() {
        val v1 = ThrottlePrefs.read(mapOf("unlock_fails" to 7, "unlock_next_at" to 1_000_000L + 3_000), 1_000_000L, 77, "b")!!
        assertEquals(ThrottlePolicy.MAX_DELAY_MS, v1.delayMs, "the first version is no longer read as a short wait")
        val unknown = ThrottlePrefs.read(mapOf("unlock_v" to 9, "unlock_fails" to 5), 1L, 2L, "b")!!
        assertEquals(ThrottlePolicy.MAX_DELAY_MS, unknown.delayMs)
        assertNull(ThrottlePrefs.read(emptyMap(), 1L, 2L, "b"))
        val round = ThrottlePrefs.read(ThrottlePrefs.write(ThrottleState(6, 2_000, 5, 6, "x")), 1L, 2L, "b")!!
        assertEquals(listOf(6, 2_000L, 5L, 6L, "x"), listOf(round.fails, round.delayMs, round.startMono, round.startWall, round.boot))
    }

    // ── S2: one attempt at a time ───────────────────────────────────────────────────────────────

    @Test
    fun parallelWrongGuessesRunOneAtATimeAndMeetTheWaitTheFirstOneStarted() {
        val rig = VaultRig().ready()
        repeat(ThrottlePolicy.FREE_ATTEMPTS) { assertEquals(VaultOutcome.WrongSecret, rig.vault.verify("0000000000")) }
        val running = AtomicInteger()
        val most = AtomicInteger()
        val checks = AtomicInteger()
        rig.keys.macHook = {
            val n = running.incrementAndGet()
            most.updateAndGet { maxOf(it, n) }
            Thread.sleep(2)
            running.decrementAndGet()
        }
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val results = (1..8).map {
            pool.submit<VaultOutcome<Unit>> { start.await(); checks.incrementAndGet(); rig.vault.verify("0000000001") }
        }
        start.countDown()
        val out = results.map { it.get() }
        pool.shutdown()
        assertEquals(8, checks.get())
        assertTrue(out.all { it is VaultOutcome.Throttled }, "the fifth wrong try starts the wait, and every other one meets it")
        assertEquals(ThrottlePolicy.FREE_ATTEMPTS + 1, rig.throttleStore.fails(), "only one guess ran in that window")
        assertEquals(1, most.get(), "never two checks inside the vault at once")
    }

    // ── level 1 needs a stronger lock ───────────────────────────────────────────────────────────

    @Test
    fun aLevelOneWalletRefusesAWeakLockAndAWeakLockCannotBeSetBackLater() {
        val rig = VaultRig()
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.setLock(LockKind.PIN, "135790"))
        assertEquals(
            VaultOutcome.Refused(Refusal.LOCK_TOO_WEAK_FOR_KEYS),
            rig.vault.addWithSeed(rig.vault.newId(), PHRASE_24, "", "x", "135790"),
        )
        assertTrue(rig.files.map.keys.none { it.startsWith("wallets/") }, "nothing is written")
        // a watch-only wallet is fine on the 6 digit PIN
        assertIs<VaultOutcome.Done<*>>(rig.vault.addWatch(rig.vault.newId(), Keygen.account(PHRASE_12_B).xpub(), "Watch"))
        // the lock is made stronger, then the level 1 wallet goes in
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.changeLock("135790", LockKind.PASSWORD, "a longer password"))
        assertIs<VaultOutcome.Done<*>>(rig.vault.addWithSeed(rig.vault.newId(), PHRASE_24, "", "x", "a longer password"))
        // now that a wallet holds keys, the lock cannot go back to 6 digits or to 9
        assertEquals(VaultOutcome.Invalid(LockError.PIN_TOO_SHORT_FOR_KEYS), rig.vault.changeLock("a longer password", LockKind.PIN, "135790"))
        assertEquals(VaultOutcome.Invalid(LockError.PIN_TOO_SHORT_FOR_KEYS), rig.vault.changeLock("a longer password", LockKind.PIN, "135790246"))
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.changeLock("a longer password", LockKind.PIN, "1357902468"))
    }

    // ── the lock is bound to this phone ─────────────────────────────────────────────────────────

    @Test
    fun theLockFileAloneCannotCheckAGuess() {
        val rig = VaultRig().ready()
        val copy = VaultRig()
        copy.files.map.putAll(rig.files.map)                    // the files of the phone, no Keystore keys
        assertEquals(VaultOutcome.Refused(Refusal.KEY_UNAVAILABLE), copy.vault.verify(pin))
        copy.keys.createMac(Vault.LOCK_MAC_ALIAS)               // a different key, as on another phone
        assertEquals(VaultOutcome.Refused(Refusal.DAMAGED), copy.vault.verify(pin))
        assertEquals(0, copy.throttleStore.fails())
        val text = String(rig.files.read("lock.json")!!)
        assertTrue("\"v\":2" in text && "keystore-hmac-sha256" in text && "wrapIv" !in text)
    }

    @Test
    fun everyGuessCostsAKeystoreCall() {
        val rig = VaultRig().ready()
        val calls = AtomicInteger()
        rig.keys.macHook = { calls.incrementAndGet() }
        rig.vault.verify("0000000009")
        assertTrue(calls.get() >= 2, "the seal and the binding both go through the hardware key")
    }

    // ── words never in text a log could carry ───────────────────────────────────────────────────

    @Test
    fun wordsAndSecretsAreNotInAnyToStringOrExceptionMessage() {
        val st = SetupState(passphrase = "river-secret", typedPassphrase = "river-secret", password = "pw-secret", shownWords = listOf("abandon", "ability"), typed = listOf("zoo"), currentSecret = "cur-secret", dice = "1234")
        val texts = listOf(
            st.toString(), RevealResult.Words(listOf("abandon", "ability")).toString(), VaultOutcome.Done(listOf("abandon")).toString(),
            EraseState(phrase = "ERASE", password = "pw-secret").toString(), SendState(
                io.github.rexstarbsv.simplysats.core.model.ColdLevel.ONE, io.github.rexstarbsv.simplysats.core.model.AmountUnit.BSV, password = "pw-secret",
            ).toString(),
            SweepState(key = "L1secretkey", passphrase = "pw-secret").toString(),
            io.github.rexstarbsv.simplysats.core.data.OpenedSecrets("abandon".toCharArray(), "xprvsecret".toCharArray()).toString(),
        )
        for (t in texts) for (s in listOf("secret", "abandon", "ability", "zoo", "1234")) assertFalse(s in t, "$s is in $t")
        val rig = VaultRig().ready()
        val e = assertFailsWith<Exception> { Keygen.account("secretword secretword secretword") }
        assertFalse("secretword" in e.message.orEmpty())
        assertEquals(VaultOutcome.Refused(Refusal.BAD_WORDS), rig.vault.addWithSeed(rig.vault.newId(), "secretword abandon", "", "x", pin))
    }

    // ── the 25th word is typed twice on restore ─────────────────────────────────────────────────

    @Test
    fun restoreAsksForThe25thWordTwiceAndWarnsOnAnEdgeSpace() {
        val e = Env(VaultRig())
        val s = SetupViewModel(e.services)
        s.chooseRestore()
        PHRASE_24.split(" ").forEachIndexed { i, w -> s.setWord(i, w) }
        s.setUsePassphrase(true)
        s.setPassphrase("river")
        s.submitRestoreWords()
        assertEquals(SetupError.PASSPHRASE_MISMATCH, s.state.error, "typed once is not enough")
        s.setPassphraseConfirm("rivet")
        s.submitRestoreWords()
        assertEquals(SetupError.PASSPHRASE_MISMATCH, s.state.error, "a one key typo is caught")
        s.setPassphraseConfirm("river")
        s.submitRestoreWords()
        assertNull(s.state.error)
        assertNotNull(s.state.seal)
        s.back()
        s.setPassphrase("river ")
        assertTrue(s.state.passphraseEdgeSpace, "a space the keyboard added is warned about")
        s.setPassphrase(" river")
        assertTrue(s.state.passphraseEdgeSpace)
        s.setPassphrase("river")
        assertFalse(s.state.passphraseEdgeSpace)
    }

    // ── S7: the warning on an old phone ─────────────────────────────────────────────────────────

    @Test
    fun anOldPhoneIsToldTheWordsAreTypedIntoAPhoneWithoutSecurityUpdates() {
        for (sdk in listOf(24, 28, 29)) assertTrue(SetupViewModel(Env(VaultRig(sdk = sdk)).services).oldPhoneWarning, "API $sdk")
        for (sdk in listOf(30, 34)) assertFalse(SetupViewModel(Env(VaultRig(sdk = sdk)).services).oldPhoneWarning, "API $sdk")
        // level 2 stays open on an old phone, after the warning
        val old = Env(VaultRig(sdk = 29))
        assertIs<VaultOutcome.Done<*>>(old.rig.vault.addWithoutSeed(old.rig.vault.newId(), PHRASE_12, "", "Paper"))
    }

    // ── S4: each format its own version ─────────────────────────────────────────────────────────

    @Test
    fun eachFormatHasItsOwnHighestVersion() {
        assertEquals(StoredFormat.Verdict.USABLE, StoredFormat.classify(2, 2))
        assertEquals(StoredFormat.Verdict.FROM_THE_FUTURE, StoredFormat.classify(3, 2))
        assertEquals(StoredFormat.Verdict.UNREADABLE, StoredFormat.classify(0, 2))
        assertEquals(StoredFormat.Verdict.UNREADABLE, StoredFormat.classify(null, 2))
        assertEquals(1, StoredFormat.CURRENT_VERSION, "raising one file's version does not touch the shared reader")
        assertEquals(2, Vault.LOCK_VERSION)
        assertEquals(1, Vault.META_VERSION)
    }

    // ── the key review's guard: messy typed words through the vault give the G1c wallet ─────────

    @Test
    @Suppress("UNCHECKED_CAST")
    fun messyTypedWordsGiveTheG1cWalletThroughTheVaultAndTheWalletRepository() {
        val wallets = JsonReader.parseObject(GoldFiles.text("g1-simplysats-wallets.json"))["wallets"] as List<Map<String, Any?>>
        for (w in wallets) {
            val words = w["words"] as String
            val pass = w["passphrase"] as String
            val messy = "  " + words.split(" ").joinToString("  ") { it.replaceFirstChar { c -> c.uppercase() } } + " \n"
            val rig = VaultRig().ready()
            val added = rig.vault.addWithoutSeed(rig.vault.newId(), messy, pass, "G1c") as VaultOutcome.Done
            assertEquals(w["account_xpub"], added.value.xpub, w["id"] as String)
            val want = rig.seals.wallet(Hex.decode(w["account_pubkey_hex"] as String))
            assertEquals(want, rig.wallets.previewRestore(messy.trim().split(Regex("\\s+")).map { it.uppercase() }, pass), w["id"] as String)
            assertTrue(rig.vault.wordsMatch(added.value.id, messy, pass), w["id"] as String)
        }
    }

    // ── S6: words and keys come out only with the typed secret, in the same call ────────────────

    @Test
    fun noInterfaceGivesWordsOrKeysOfASavedWalletWithoutTheTypedSecret() {
        val secretMethods = io.github.rexstarbsv.simplysats.core.data.SecretSource::class.java.methods.map { it.name }.toSet()
        assertEquals(setOf("available", "open"), secretMethods)
        val open = io.github.rexstarbsv.simplysats.core.data.SecretSource::class.java.methods.first { it.name == "open" }
        assertEquals(listOf(String::class.java, String::class.java, String::class.java), open.parameterTypes.toList(), "wallet id, secret, 25th word")
        val rig = VaultRig().ready()
        val a = rig.addOne()
        rig.wallets.start()
        assertNull(rig.wallets.words(a.id), "a saved wallet gives no words without the secret")
    }
}
