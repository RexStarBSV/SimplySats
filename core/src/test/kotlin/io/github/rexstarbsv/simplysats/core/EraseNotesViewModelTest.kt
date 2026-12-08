// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.nav.AccessPolicy
import io.github.rexstarbsv.simplysats.core.nav.Navigator
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vm.BootViewModel
import io.github.rexstarbsv.simplysats.core.vm.EraseViewModel
import io.github.rexstarbsv.simplysats.core.vm.LockScreenViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What the person sees after an erase or a reset that left a key: the boot note and the keys-left erase screen. */
class EraseNotesViewModelTest {
    private val pin = "4829150731"

    private class Env(val rig: VaultRig) {
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }
        val policy = AccessPolicy(rig.wallets, rig.lock)
        val nav = Navigator(policy)
    }

    private fun lostLockRig(): VaultRig {
        val first = VaultRig()
        assertIs<VaultOutcome.Done<Unit>>(first.vault.setLock(LockKind.PIN, pin))
        first.vault.addWithSeed(first.vault.newId(), PHRASE_24, "", "one", pin)
        first.files.map.remove("lock.json")
        first.vault.observeStart()
        val rig = first.restart()
        rig.vault.observeStart()
        return rig
    }

    @Test
    fun `a reset from the unlock screen shows the note on the boot panel once`() {
        val rig = lostLockRig()
        rig.keys.keys[DeviceSeal.ALIAS] = rig.keys.create("tmp")
        rig.keys.deleteFaultAliases += DeviceSeal.ALIAS
        val e = Env(rig)
        LockScreenViewModel(e.services, e.nav, e.policy).eraseUnreadable()
        val boot = BootViewModel(e.services, e.nav, e.policy)
        assertTrue(boot.check())
        boot.proceed()
        assertTrue(boot.state.sharedKeysLeft, "told after an unlock-screen reset too")
        boot.continueAfterReset()
        assertFalse(boot.state.sharedKeysLeft)
        boot.start()
        assertFalse(boot.state.sharedKeysLeft, "never shown again for the same reset")
    }

    @Test
    fun `a clean reset shows no note, and an old flag does not show later`() {
        val rig = lostLockRig()
        val e = Env(rig)
        LockScreenViewModel(e.services, e.nav, e.policy).eraseUnreadable()
        val boot = BootViewModel(e.services, e.nav, e.policy)
        boot.start()
        assertFalse(boot.state.sharedKeysLeft)
    }

    @Test
    fun `a flag left unread is cleared when a new lock is set`() {
        val rig = lostLockRig()
        rig.keys.keys[DeviceSeal.ALIAS] = rig.keys.create("tmp")
        rig.keys.deleteFaultAliases += DeviceSeal.ALIAS
        rig.vault.eraseUnreadable(null)
        rig.keys.deleteFaultAliases.clear()
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.setLock(LockKind.PIN, pin, true))
        assertFalse(rig.vault.takeResetKeysLeft())
    }

    @Test
    fun `the erase screen keeps the wallet's leftover keys until Back, which finishes through the landing`() {
        val rig = VaultRig()
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.setLock(LockKind.PIN, pin))
        val id = (rig.vault.addWithSeed(rig.vault.newId(), PHRASE_24, "", "one", pin) as VaultOutcome.Done).value.id
        rig.wallets.start()
        rig.wallets.select(id)
        rig.keys.deleteFaultAliases += Vault.WALLET_ALIAS_PREFIX + id + Vault.SEED_ALIAS_SUFFIX
        val e = Env(rig)
        val vm = EraseViewModel(e.services, "ERASE")
        vm.setPhrase("ERASE"); vm.setPassword(pin); vm.confirm()
        assertFalse(vm.state.erased)
        assertEquals(listOf(Vault.KeyRole.WORDS), vm.state.keysLeft)
        vm.finish()
        assertTrue(vm.state.erased, "finish runs the same landing as a finished erase")
        assertEquals(emptyList(), vm.state.keysLeft)
        assertEquals(emptyList(), rig.vault.undeletedKeys())
    }
}
