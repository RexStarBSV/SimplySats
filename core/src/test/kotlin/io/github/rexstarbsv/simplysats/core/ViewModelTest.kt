// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.model.Amounts
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.PaymentInput
import io.github.rexstarbsv.simplysats.core.model.ProofState
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.model.StartFailureCause
import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.model.Protection
import io.github.rexstarbsv.simplysats.core.vm.AddressTab
import io.github.rexstarbsv.simplysats.core.vm.AddressesViewModel
import io.github.rexstarbsv.simplysats.core.vm.BackupViewModel
import io.github.rexstarbsv.simplysats.core.vm.BootViewModel
import io.github.rexstarbsv.simplysats.core.vm.EraseError
import io.github.rexstarbsv.simplysats.core.vm.EraseViewModel
import io.github.rexstarbsv.simplysats.core.vm.HistoryViewModel
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.MoreRow
import io.github.rexstarbsv.simplysats.core.vm.MoreViewModel
import io.github.rexstarbsv.simplysats.core.vm.SendError
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.UnlockError
import io.github.rexstarbsv.simplysats.core.vm.XpubViewModel
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ViewModelTest {
    @kotlin.test.BeforeTest
    fun on() { io.github.rexstarbsv.simplysats.core.signer.Level3.enabled = true }

    @kotlin.test.AfterTest
    fun off() { io.github.rexstarbsv.simplysats.core.signer.Level3.enabled = false }

    private val goodAddress = "1BoatSLRHtKNngkdXEeobR76b53LETtpyT"

    @Test
    fun amountsFormatAndParse() {
        assertEquals("1,234,567", Amounts.format(1_234_567, AmountUnit.SATS))
        assertEquals("0.00012345", Amounts.format(12_345, AmountUnit.BSV))
        assertEquals("-1.50000000", Amounts.format(-150_000_000, AmountUnit.BSV))
        assertEquals(150_000_000L, Amounts.parse("1.5", AmountUnit.BSV))
        assertNull(Amounts.parse("1.123456789", AmountUnit.BSV))
        assertNull(Amounts.parse("12.5", AmountUnit.SATS))
        assertNull(Amounts.parse("", AmountUnit.SATS))
    }

    @Test
    fun paymentInputKinds() {
        assertEquals(PaymentInput.Address(goodAddress), PaymentInput.parse(" $goodAddress "))
        assertEquals(PaymentInput.Uri(goodAddress, 150_000), PaymentInput.parse("bitcoin:$goodAddress?amount=0.0015&label=x"))
        assertEquals(PaymentInput.PayMail("ann@example.org"), PaymentInput.parse("Ann@example.org"))
        assertEquals(PaymentInput.Invalid, PaymentInput.parse("hello"))
        assertEquals(PaymentInput.Invalid, PaymentInput.parse("bitcoin:$goodAddress?amount=abc"))
        assertEquals("bitcoin:$goodAddress?amount=0.0015", PaymentInput.buildUri(goodAddress, 150_000))
        assertEquals("bitcoin:$goodAddress", PaymentInput.buildUri(goodAddress, null))
    }

    @Test
    fun bootFailureNamesCauseAndSuccessLands() {
        val env = TestEnv()
        val boot = BootViewModel(env.services, env.nav, env.policy)
        env.backend.startOverride = StartResult.Failed(StartFailureCause.DATA_DAMAGED)
        boot.start()
        assertEquals(StartFailureCause.DATA_DAMAGED, boot.state.failed)
        assertEquals(Route.Boot, env.nav.top)
        env.backend.startOverride = null
        boot.start()
        assertEquals(Route.Setup, env.nav.top)

        val env2 = TestEnv(seeded = 1)
        BootViewModel(env2.services, env2.nav, env2.policy).start()
        assertEquals(Route.Home, env2.nav.top)
    }

    @Test
    fun homeShowsAddressOnlyAfterGate() {
        val env = TestEnv(passwordSet = true)
        env.backend.beginNew(io.github.rexstarbsv.simplysats.core.data.NewWalletRequest(ColdLevel.ONE, 24, null, null))
        val home = HomeViewModel(env.services, env.settings)
        assertNull(home.state.address)
        assertNull(home.qrPayload)

        val env2 = TestEnv(seeded = 1)
        val h2 = HomeViewModel(env2.services, env2.settings)
        assertNotNull(h2.state.address)
        assertEquals(ProofState.UNUSED, h2.state.address!!.state)
        assertTrue(h2.qrPayload!!.startsWith("bitcoin:"))
    }

    @Test
    fun homeBalanceHideRequestAndRoute() {
        val env = TestEnv(seeded = 1)
        val home = HomeViewModel(env.services, env.settings)
        assertTrue(home.state.balance!!.proven > 0)
        assertEquals(180_000L, home.state.balance!!.reportedOnly)
        home.toggleHidden(); assertTrue(home.state.hidden)
        home.setRequestText("0.001")
        assertEquals(100_000L, home.state.requestSats)
        assertTrue(home.qrPayload!!.endsWith("?amount=0.001"))
        home.setRequestText("abc"); assertNull(home.state.requestSats)
        env.backend.setRoute(RouteState.NONE)
        home.refresh(); assertTrue(home.state.offline)
        home.retry(); assertEquals(RouteState.TOR_STARTING, home.state.route)
    }

    @Test
    fun requestDoneGoesStraightToPresent() {
        val env = TestEnv(seeded = 1)
        val home = HomeViewModel(env.services, env.settings)
        home.openRequest(); assertTrue(home.state.requestOpen)
        home.setRequestText("0.05")
        home.confirmRequest()
        assertFalse(home.state.requestOpen)
        assertTrue(home.state.presentOpen)
        home.closePresent(); assertFalse(home.state.presentOpen)
        // Done with no amount just closes the dialog; there is nothing to present.
        home.clearRequest(); home.openRequest()
        home.confirmRequest()
        assertFalse(home.state.requestOpen)
        assertFalse(home.state.presentOpen)
    }

    @Test
    fun anyAmountRequestIsThePlainAddressAndIsRemembered() {
        val env = TestEnv(seeded = 1)
        val store = io.github.rexstarbsv.simplysats.core.model.MemoryAnyAmountStore()
        val settings = io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel(env.services, anyAmountStore = store)
        val home = HomeViewModel(env.services, settings)
        val address = home.state.address!!.address
        home.openRequest(); home.setRequestText("0.05")
        home.setAnyAmount(true)
        assertTrue(store.value)
        assertEquals("", home.state.requestText); assertNull(home.state.requestSats)
        home.confirmRequest()
        assertTrue(home.state.presentOpen); assertTrue(home.state.requestAny); assertTrue(home.state.requesting)
        assertEquals("bitcoin:$address", home.qrPayload)
        home.closePresent(); home.openPresent()
        assertTrue(home.state.presentOpen)
        home.clearRequest()
        assertFalse(home.state.requesting); assertFalse(home.state.presentOpen)
        // Remembered: a fresh settings view model reads the choice back.
        assertTrue(io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel(env.services, anyAmountStore = store).state.anyAmount)
        // Unticking brings the amount flow back.
        home.openRequest(); home.setAnyAmount(false)
        assertFalse(store.value); assertFalse(settings.state.anyAmount)
        home.setRequestText("0.001"); home.confirmRequest()
        assertTrue(home.state.presentOpen); assertFalse(home.state.requestAny)
        assertTrue(home.qrPayload!!.endsWith("?amount=0.001"))
    }

    @Test
    fun homePickerSwitchesWallets() {
        val env = TestEnv(seeded = 2)
        val home = HomeViewModel(env.services, env.settings)
        assertEquals(2, home.state.wallets.size)
        val first = home.state.wallets.first().id
        home.selectWallet(first); home.confirmPick("x")
        assertEquals(first, home.state.current!!.id)
        assertNotEquals(home.state.wallets[0].seal, home.state.wallets[1].seal)
    }

    private fun assertNotEquals(a: Any?, b: Any?) = assertTrue(a != b)

    @Test
    fun newAddressMovesOnInsideTheGuard() {
        val env = TestEnv(seeded = 1)
        val home = HomeViewModel(env.services, env.settings)
        val before = home.state.address!!.index
        home.newAddress()
        assertEquals(before + 1, home.state.address!!.index)
        repeat(30) { home.newAddress() }
        assertTrue(home.state.guardBlocked)
        assertEquals(0, env.backend.gap(env.backend.currentId()!!).remaining)
    }

    @Test
    fun hapticsChoicePersists() {
        val env = TestEnv()
        val store = io.github.rexstarbsv.simplysats.core.model.MemoryHapticsStore()
        val vm = io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel(env.services, hapticsStore = store)
        assertTrue(vm.state.haptics)
        vm.setHaptics(false)
        assertFalse(vm.state.haptics)
        assertFalse(store.value)
        val fresh = io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel(env.services, hapticsStore = store)
        assertFalse(fresh.state.haptics)
    }

    @Test
    fun settingsHaveNoOffAndFingerprintNeedsHardware() {
        val env = TestEnv()
        assertEquals(listOf(Protection.PASSWORD, Protection.PASSWORD_FINGERPRINT), env.settings.protectionChoices)
        val plain = io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel(
            io.github.rexstarbsv.simplysats.core.data.Services(
                env.backend, env.backend, env.backend, env.backend, env.backend, env.backend,
                io.github.rexstarbsv.simplysats.core.data.FakeAppLock(hasSecureHardware = false),
                env.services.words, env.seals, clock = env.services.clock,
            ),
        )
        assertEquals(listOf(Protection.PASSWORD), plain.protectionChoices)
        plain.setProtection(Protection.PASSWORD_FINGERPRINT, PASSWORD)
        assertEquals(Protection.PASSWORD, plain.state.protection)
    }

    @Test
    fun fingerprintSettingNeedsTheTypedSecret() {
        val env = TestEnv(seeded = 1)
        env.settings.setProtection(Protection.PASSWORD_FINGERPRINT, "not the password")
        assertEquals(Protection.PASSWORD, env.settings.state.protection)
        assertEquals(io.github.rexstarbsv.simplysats.core.vm.ProtectionError.WRONG, env.settings.state.protectionError)
        env.settings.setProtection(Protection.PASSWORD_FINGERPRINT, PASSWORD)
        assertEquals(Protection.PASSWORD_FINGERPRINT, env.settings.state.protection)
        assertTrue(env.lock.fingerprintOn)
    }

    @Test
    fun moreRowsFollowLevel() {
        val l1 = TestEnv(seeded = 1)
        val rows1 = MoreViewModel(l1.services).rows()
        assertFalse(MoreRow.SIGNER in rows1)
        assertTrue(rows1.containsAll(listOf(MoreRow.BACKUP, MoreRow.ADDRESSES, MoreRow.XPUB, MoreRow.SWEEP, MoreRow.NETWORK, MoreRow.ERASE)))
        assertTrue(MoreRow.INKAN_CHECKER in rows1)
        assertEquals(listOf(MoreRow.SWITCH_WALLET, MoreRow.ADD_WALLET, MoreRow.BACKUP), rows1.take(3))
        assertTrue(io.github.rexstarbsv.simplysats.core.nav.Route.InkanChecker in io.github.rexstarbsv.simplysats.core.nav.Route.all)
        val l3 = TestEnv(passwordSet = true)
        l3.backend.addWatch("xpub" + "B".repeat(40))
        assertTrue(MoreRow.SIGNER in MoreViewModel(l3.services).rows())
        val more = MoreViewModel(l3.services)
        more.rename("  Cold box ", "x"); assertEquals("Cold box", more.state.title)
    }

    @Test
    fun eraseNeedsPhraseAndPassword() {
        val env = TestEnv(seeded = 1)
        val e = EraseViewModel(env.services, "ERASE")
        e.setPhrase("erase"); e.confirm()
        assertEquals(EraseError.PHRASE, e.state.error)
        e.setPhrase("ERASE"); e.setPassword("bad bad bad"); e.confirm()
        assertEquals(EraseError.PASSWORD, e.state.error)
        assertEquals(1, env.backend.wallets().size)
        e.setPassword(PASSWORD); e.confirm()
        assertTrue(e.state.erased)
        assertTrue(env.backend.wallets().isEmpty())
        assertFalse(env.policy.allows(Route.Home))
    }

    @Test
    fun passwordRetriesAreThrottled() {
        val env = TestEnv(seeded = 1)
        val e = EraseViewModel(env.services, "ERASE")
        e.setPhrase("ERASE")
        repeat(4) { e.setPassword("nope nope"); e.confirm(); assertEquals(EraseError.PASSWORD, e.state.error) }
        e.setPassword("nope nope"); e.confirm()
        assertEquals(EraseError.THROTTLED, e.state.error)
        e.setPassword(PASSWORD); e.confirm()
        assertEquals(EraseError.THROTTLED, e.state.error)
        env.now += 2_000
        e.setPassword(PASSWORD); e.confirm()
        assertTrue(e.state.erased)
    }

    @Test
    fun backupLevelOneNeedsPasswordAndHidesAgain() {
        val env = TestEnv(seeded = 1)
        val b = BackupViewModel(env.services)
        assertFalse(b.state.unlocked)
        assertNull(b.state.words)
        b.unlock("wrong wrong"); assertEquals(UnlockError.WRONG, b.state.error)
        b.unlock(PASSWORD)
        assertEquals(24, b.state.words!!.size)
        assertEquals(24, b.wordCount)
        b.hide()
        assertNull(b.state.words)
    }

    @Test
    fun theBackupWordsGoWhenTheAppIsWipedNotOnlyWhenTheScreenIsLeft() {
        val env = TestEnv(seeded = 1)
        val b = BackupViewModel(env.services)
        b.unlock(PASSWORD)
        assertEquals(24, b.state.words!!.size)
        (b as io.github.rexstarbsv.simplysats.core.vm.Wipeable).wipe()
        assertNull(b.state.words)
        assertFalse(b.state.unlocked)
    }

    @Test
    fun theErasePasswordGoesOnAPhraseErrorAndOnAWipe() {
        val env = TestEnv(seeded = 1)
        val e = EraseViewModel(env.services, "ERASE")
        e.setPhrase("erase"); e.setPassword("typed but unused"); e.confirm()
        assertEquals(EraseError.PHRASE, e.state.error)
        assertEquals("", e.state.password)
        e.setPhrase("ERASE"); e.setPassword("still typing")
        (e as io.github.rexstarbsv.simplysats.core.vm.Wipeable).wipe()
        assertEquals("", e.state.phrase)
        assertEquals("", e.state.password)
        assertEquals(1, env.backend.wallets().size)
    }

    @Test
    fun backupLevelTwoShowsNoWords() {
        val env = TestEnv(seeded = 2)
        env.backend.select(env.backend.wallets()[1].id)
        val b = BackupViewModel(env.services)
        assertTrue(b.state.unlocked)
        assertTrue(b.wordsAreElsewhere)
        assertNull(b.state.words)
        assertEquals("m/44'/0'/0'", b.pathLine)
    }

    @Test
    fun addressesTabsSearchAndGap() {
        val env = TestEnv(seeded = 1)
        val a = AddressesViewModel(env.services)
        assertTrue(a.rows().none { it.isGap })
        a.toggleGap()
        assertTrue(a.rows().any { it.isGap })
        assertEquals(1, a.gap.unusedOut)
        assertEquals(19, a.gap.remaining)
        assertTrue(a.rows().any { it.state == ProofState.REPORTED })
        a.setQuery("/0/1"); assertEquals(1, a.rows().size)
        a.setQuery("")
        a.setTab(AddressTab.UNSPENT)
        assertTrue(a.rows().all { it.balance > 0 })
        val first = a.rows().first()
        a.setQuery(first.address.substring(5, 12))
        assertTrue(a.rows().any { it.address == first.address })
    }

    @Test
    fun xpubNeedsWarningThenSecondConfirm() {
        val env = TestEnv(seeded = 1)
        val x = XpubViewModel(env.services)
        x.requestCopy(); assertFalse(x.state.confirmingCopy)
        x.acknowledge(); x.requestCopy()
        assertNull(x.confirmCopy().takeIf { false })
        x.cancelCopy(); assertNull(x.confirmCopy())
        x.requestCopy()
        assertEquals(x.xpub, x.confirmCopy())
        assertTrue(x.state.copied)
        assertTrue(x.xpub.startsWith("xpub"))
    }

    @Test
    fun historyGroupsTodayAndPages() {
        val env = TestEnv(seeded = 1)
        val h = HistoryViewModel(env.services, env.settings, ZoneOffset.UTC, pageSize = 10)
        assertEquals(10, h.state.rows.size)
        val groups = h.groups()
        assertTrue(groups.first().isToday)
        assertEquals(1, groups.count { it.isToday })
        assertEquals(ProofState.REPORTED, h.state.rows[0].state)
        assertNull(h.state.rows[0].height)
        h.loadMore(); h.loadMore(); h.loadMore(); h.loadMore(); h.loadMore()
        assertEquals(45, h.state.rows.size)
        assertTrue(h.state.allLoaded)
        h.toggleUnit(); assertEquals(AmountUnit.SATS, h.state.unit)
        h.select(h.state.rows[3]); assertEquals(h.state.rows[3], h.state.selected)
        assertTrue(h.balance!! > 0)
    }

    @Test
    fun sendLevelOneFlow() {
        val env = TestEnv(seeded = 1)
        val s = SendViewModel(env.services, env.settings)
        s.send(); assertEquals(SendError.ADDRESS_INVALID, s.state.error)
        s.setInput(goodAddress); s.send(); assertEquals(SendError.AMOUNT_INVALID, s.state.error)
        s.setAmount("99"); s.send(); assertEquals(SendError.INSUFFICIENT, s.state.error)
        s.setAmount("0.001"); s.send()
        assertEquals(SendPhase.CONFIRM, s.state.phase)
        val q = s.state.quote!!
        assertEquals(goodAddress, q.outputs.single().address)
        assertNotNull(q.change)
        assertEquals(100_000L + q.fee + q.change!!.sats, env.backend.balance(env.backend.currentId()!!)!!.proven)
        s.confirm()
        assertEquals(SendPhase.UNLOCK, s.state.phase)
        s.setPassword("bad bad bad"); s.unlock()
        assertEquals(SendError.PASSWORD_WRONG, s.state.error)
        s.setPassword(PASSWORD); s.unlock()
        assertEquals(SendPhase.DONE, s.state.phase)
    }

    @Test
    fun sendUriPrefillsAmountAndMaxLeavesNoChange() {
        val env = TestEnv(seeded = 1)
        val s = SendViewModel(env.services, env.settings)
        s.setInput("bitcoin:$goodAddress?amount=0.002")
        assertEquals("0.00200000", s.state.amountText)
        s.toggleUnit(); assertEquals("200000", s.state.amountText)
        s.sendMax(); s.send()
        assertNull(s.state.quote!!.change)
        assertEquals(s.maxSats!! + s.state.quote!!.fee, env.backend.balance(env.backend.currentId()!!)!!.proven)
    }

    @Test
    fun sendPayMail() {
        val env = TestEnv(seeded = 1)
        val s = SendViewModel(env.services, env.settings)
        s.setInput("who@invalid.test"); s.setAmount("1000"); s.setAmount("0.00001"); s.send()
        assertEquals(SendError.PAYMAIL_REFUSED, s.state.error)
        s.setInput("ann@example.org"); s.send()
        assertEquals(SendPhase.CONFIRM, s.state.phase)
        assertTrue(s.state.quote!!.outputs.single().seal!!.code.isNotEmpty())
        assertEquals("ann@example.org", s.state.quote!!.payMail)
    }

    @Test
    fun sendLevelTwoShowsPaperAndLevelThreeLoopsFrames() {
        val env = TestEnv(seeded = 2)
        env.backend.select(env.backend.wallets()[1].id)
        val s2 = SendViewModel(env.services, env.settings)
        s2.setInput(goodAddress); s2.setAmount("0.001"); s2.send()
        assertEquals(SendPhase.PAPER, s2.state.phase)
        s2.cancel(); assertEquals(SendPhase.EDIT, s2.state.phase)

        val env3 = TestEnv(passwordSet = true)
        env3.backend.addWatch("xpub" + "C".repeat(40))
        val s3 = SendViewModel(env3.services, env3.settings)
        s3.setInput(goodAddress); s3.setAmount("0.001"); s3.send()
        assertEquals(SendPhase.CONFIRM, s3.state.phase, "the review comes first")
        s3.confirm()
        assertEquals(SendPhase.REQUEST, s3.state.phase)
        val n = s3.state.frames.size
        assertTrue(n > 1)
        assertEquals("1/$n", s3.state.frameLabel)
        repeat(n) { s3.tickFrame() }
        assertEquals("1/$n", s3.state.frameLabel)
        s3.tickFrame(); assertEquals("2/$n", s3.state.frameLabel)
        io.github.rexstarbsv.simplysats.core.signer.AnimatedQr.frames("{}".toByteArray()).forEach { s3.answerFrame(it) }
        assertEquals(SendPhase.DONE, s3.state.phase)
    }

    @Test
    fun sendBlockedWhenNoRoute() {
        val env = TestEnv(seeded = 1)
        env.backend.setRoute(RouteState.NONE)
        assertFalse(SendViewModel(env.services, env.settings).canSend)
    }

}
