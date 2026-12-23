// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.nav.AccessPolicy
import io.github.rexstarbsv.simplysats.core.nav.Navigator
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.vault.Unreadable
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vm.LockScreenViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

/** The races a review found around the start pass, the repair and the fingerprint. */
class VaultRaceTest {
    private val pin = "4829150731"

    private fun rig() = VaultRig().also { it.vault.setLock(LockKind.PIN, pin); it.wallets.start() }

    private fun VaultRig.add(words: String): String {
        assertIs<VaultOutcome.Done<*>>(vault.addWithSeed(vault.newId(), words, "", "W", pin))
        return vault.list().wallets.last { it.name == "W" }.id
    }

    @Test
    fun aFingerprintThatPassedBeforeTheAppLockedDoesNotUnlockIt() {
        val r = rig(); r.add(PHRASE_24); r.wallets.start()
        val fx = FakeBackend(r.seals, SampleWordList(), { r.now }, 0, null) { r.wallets.wallets() }
        val s = Services(r.wallets, r.wallets, r.wallets, r.wallets.addressBook(fx), fx, fx, r.lock, Bip39WordList(), r.seals) { r.now }
        val nav = Navigator(AccessPolicy(r.wallets, r.lock))
        val queued = ArrayList<() -> Unit>()
        val screen = LockScreenViewModel(s, nav, AccessPolicy(r.wallets, r.lock), { queued += it })
        assertIs<VaultOutcome.Done<Unit>>(r.lock.setFingerprint(pin, true))
        r.lock.relock(); screen.locked(); nav.replaceAll(Route.Unlock)
        screen.fingerprintPassed()                                         // checked here, the opening waits in the queue
        r.lock.relock(); screen.locked(); nav.replaceAll(Route.Unlock)     // the app goes to the background
        queued.forEach { it() }
        assertFalse(r.lock.isUnlocked)
        assertEquals(Route.Unlock, nav.top)
    }

    @Test
    fun aFingerprintThatIsNotAcceptedQueuesNothing() {
        val r = rig(); r.add(PHRASE_24)
        val fx = FakeBackend(r.seals, SampleWordList(), { r.now }, 0, null) { r.wallets.wallets() }
        val s = Services(r.wallets, r.wallets, r.wallets, r.wallets.addressBook(fx), fx, fx, r.lock, Bip39WordList(), r.seals) { r.now }
        val queued = ArrayList<() -> Unit>()
        val screen = LockScreenViewModel(s, Navigator(AccessPolicy(r.wallets, r.lock)), AccessPolicy(r.wallets, r.lock), { queued += it })
        r.lock.relock()
        screen.fingerprintPassed()
        assertEquals(0, queued.size)
        assertFalse(r.lock.isUnlocked)
    }

    @Test
    fun startShowsTheRepairedLevelWhenTheKeyDeleteFails() {
        val r = rig(); val id = r.add(PHRASE_24)
        r.files.names("wallets/$id").filter { it.startsWith("seed") }.forEach { r.files.deleteFile("wallets/$id/$it") }
        r.keys.deleteFault = IllegalStateException("busy")
        r.wallets.start()
        assertEquals(r.vault.meta(id, fresh = true)!!.level, r.wallets.wallets().single().level)
    }

    @Test
    fun aRepairWithAnOldListKeepsTheSeedOfAWalletRaisedMeanwhile() {
        val r = rig(); val id = r.add(PHRASE_24)
        assertIs<VaultOutcome.Done<*>>(r.vault.lowerToLevelTwo(id, PHRASE_24, "", pin))
        val old = r.vault.list(fresh = true).wallets
        assertIs<VaultOutcome.Done<*>>(r.vault.raiseToLevelOne(id, PHRASE_24, "", pin))
        r.vault.reconcileLevels(old)
        assertEquals(ColdLevel.ONE, r.vault.meta(id, fresh = true)!!.level)
        assertIs<VaultOutcome.Done<*>>(r.vault.reveal(id, pin))
    }

    @Test
    fun openingTheAppAgainInTheSameRunIsNotASecondStart() {
        val first = VaultRig().also { it.vault.setLock(LockKind.PIN, pin) }
        first.add(PHRASE_24)
        first.files.map.remove("lock.json")
        first.wallets.start()
        first.wallets.start()
        first.wallets.start()
        assertEquals(Unreadable.LOCK_RETRY, first.vault.unreadable(), "three starts in one run count once")
        val second = first.restart()
        second.wallets.start()
        assertEquals(Unreadable.LOCK_LOST, second.vault.unreadable(), "the next run is the second start")
    }
}
