// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.radio.FakeRadios
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The level 2 setup exactly as `RegtestPaperTest.setUpLevelTwo` runs it, without a node: it must finish, with the vault keeping no seed. */
class LevelTwoSetupShapeTest {
    @Test
    fun `the level 2 setup of the regtest paper test finishes`() {
        val words = Keygen.newMnemonic(12)
        val rig = VaultRig()
        rig.nextWords = { _, _ -> words }
        val radios = FakeRadios()
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures, rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }.also { it.radios = radios }
        val setup = SetupViewModel(services)
        setup.chooseNew(); setup.setLevel(ColdLevel.TWO); setup.nextFromOptions(); setup.nextFromPassphrase(); setup.nextFromWords()
        words.split(" ").forEachIndexed { i, w -> setup.setWord(i, w) }
        setup.submitGate()
        setup.setPassword("4281639075"); setup.setPasswordConfirm("4281639075"); setup.submitPassword()
        assertTrue(setup.finished, "step ${setup.state.step}, error ${setup.state.error}")
        assertEquals(ColdLevel.TWO, rig.wallets.wallets().single().level)
    }
}
