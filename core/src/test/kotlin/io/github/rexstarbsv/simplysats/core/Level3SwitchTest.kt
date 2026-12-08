// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.HonestLine
import io.github.rexstarbsv.simplysats.core.nav.AccessPolicy
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vm.MoreRow
import io.github.rexstarbsv.simplysats.core.vm.MoreViewModel
import io.github.rexstarbsv.simplysats.core.vm.ScanClassifier
import io.github.rexstarbsv.simplysats.core.vm.ScanReject
import io.github.rexstarbsv.simplysats.core.vm.ScanRoute
import io.github.rexstarbsv.simplysats.core.vm.ScanRouter
import io.github.rexstarbsv.simplysats.core.vm.Scanned
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SweepViewModel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The level 3 switch, in both states: nothing level 3 is reachable while it is off, and everything works while it is on. */
class Level3SwitchTest {
    @AfterTest
    fun off() { Level3.enabled = false }

    private val frames = AnimatedQr.frames(ByteArray(900) { it.toByte() })

    @Test
    fun `the switch starts off`() {
        assertFalse(Level3.enabled)
    }

    @Test
    fun `off - the level 3 choice and the signer restore do nothing`() = Level3.with(false) {
        val env = TestEnv()
        val s = env.setup
        s.chooseNew()
        s.setLevel(ColdLevel.THREE)
        assertEquals(ColdLevel.ONE, s.state.level, "level 3 cannot be chosen")
        s.nextFromOptions()
        assertTrue(s.state.step != SetupStep.SIGNER)
        val s2 = TestEnv().setup
        s2.chooseSigner()
        assertEquals(SetupStep.CHOOSE, s2.state.step, "no signer step from the first screen")
        s.back(); s.back()
        s.chooseSigner()
        assertEquals(SetupStep.CHOOSE, s.state.step, "no signer step from the first screen")
        assertEquals(io.github.rexstarbsv.simplysats.core.vm.EnrolStep.INVITE, s.signer.state.step)
        assertTrue(s.signer.state.frames.isEmpty(), "no invite was made")
        // the paste-an-xpub watch wallet is not a signer and stays
        s.chooseWatch()
        assertEquals(SetupStep.WATCH, s.state.step)
    }

    @Test
    fun `on - the level 3 choice and the signer restore reach the signer step`() = Level3.with(true) {
        val env = TestEnv()
        val s = env.setup
        s.chooseNew(); s.setLevel(ColdLevel.THREE)
        assertEquals(ColdLevel.THREE, s.state.level)
        s.nextFromOptions()
        assertEquals(SetupStep.SIGNER, s.state.step)
        assertTrue(s.back()); assertTrue(s.back())
        s.chooseSigner()
        assertEquals(SetupStep.SIGNER, s.state.step)
    }

    @Test
    fun `off - a signer code is not routed and the scan strip says it is nothing it knows`() = Level3.with(false) {
        assertEquals(Scanned.Other, ScanClassifier.classify(frames[0]))
        val env = TestEnv()
        val r = ScanRouter({ SendViewModel(env.services, env.settings) }, { SweepViewModel(env.services) })
        val out = assertIs<ScanRoute.Rejected>(r.route(frames[0]))
        assertEquals(ScanReject.NOT_RECOGNISED, out.why)
    }

    @Test
    fun `on - a signer frame is a signer frame`() = Level3.with(true) {
        assertIs<Scanned.SignerFrame>(ScanClassifier.classify(frames[0]))
        Unit
    }

    @Test
    fun `off - the signer screen cannot be entered and has no row, on - it can`() {
        val env = TestEnv()
        env.backend.wallets()
        val policy = AccessPolicy(env.backend, env.lock)
        Level3.with(false) {
            assertFalse(policy.allows(Route.Signer))
            assertFalse(MoreViewModel(env.services).rows().contains(MoreRow.SIGNER))
        }
        for (r in Route.all) if (r != Route.Signer) Level3.with(false) { policy.allows(r) }
    }

    private fun signerWalletRig(): Pair<VaultRig, String> {
        val rig = VaultRig(kdf = SeedPassphraseWrap.Params())
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.setLock(io.github.rexstarbsv.simplysats.core.lock.LockKind.PIN, "4829150731"))
        val id = rig.vault.newId()
        val xpub = Keygen.account(PHRASE_12).xpub()
        val enrolment = SignerEnrolment("02" + "a6".repeat(32), "std-0123abcd", "03" + "bd".repeat(32), "Signer wallet", "Phone")
        assertIs<VaultOutcome.Done<*>>(rig.vault.addSigner(id, xpub, "Signer wallet", enrolment))
        rig.vault.setCurrentId(id)
        return rig to id
    }

    @Test
    fun `off - a signer wallet already on the phone opens as watch-only, on - it is a signer wallet`() {
        val (rig, id) = signerWalletRig()
        Level3.with(true) {
            val w = rig.wallets.also { it.start() }.wallets().single()
            assertTrue(w.signer)
            assertEquals(HonestLine.SIGNER, w.honestLine)
            assertNotNull(rig.wallets.signerOf(id))
        }
        val again = rig.restart()
        Level3.with(false) {
            again.wallets.start()
            val w = again.wallets.wallets().single()
            assertEquals(ColdLevel.THREE, w.level, "it is still listed, and its balance and addresses still work")
            assertFalse(w.signer)
            assertTrue(w.watchOnly)
            assertEquals(HonestLine.WATCH_ONLY, w.honestLine)
            assertNull(again.wallets.signerOf(id))
            assertEquals(Keygen.account(PHRASE_12).xpub(), again.wallets.addressBook(io.github.rexstarbsv.simplysats.core.data.FakeBackend(again.seals, io.github.rexstarbsv.simplysats.core.data.SampleWordList(), { again.now }, 0, null) { again.wallets.wallets() }).xpub(id))
        }
        // the record is untouched: turning the switch on again finds the signer
        Level3.with(true) {
            val back = rig.restart()
            back.wallets.start()
            assertTrue(back.wallets.wallets().single().signer)
        }
    }

    @Test
    fun `off - nothing can enrol a signer through the wallet list`() = Level3.with(false) {
        val rig = VaultRig()
        val enrolment = SignerEnrolment("02" + "a6".repeat(32), "std-0123abcd", "03" + "bd".repeat(32), "Signer wallet", "Phone")
        assertNull(rig.wallets.addSigner(Keygen.account(PHRASE_12).xpub(), enrolment, "Signer wallet"))
    }
}
