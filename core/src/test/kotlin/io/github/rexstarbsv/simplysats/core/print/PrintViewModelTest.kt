// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.PASSWORD
import io.github.rexstarbsv.simplysats.core.TestEnv
import io.github.rexstarbsv.simplysats.core.data.NoSecrets
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.vm.MoreRow
import io.github.rexstarbsv.simplysats.core.vm.MoreViewModel
import io.github.rexstarbsv.simplysats.core.vm.PrintError
import io.github.rexstarbsv.simplysats.core.vm.PrintPhase
import io.github.rexstarbsv.simplysats.core.vm.PrintViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PrintViewModelTest {
    private fun env() = TestEnv(seeded = 1)

    private fun toPrinting(vm: PrintViewModel) {
        vm.beginSecret()
        vm.confirm(PrintViewModel.CONFIRM_PHRASE)
        vm.unlock(PASSWORD)
        assertTrue(vm.startPrinting())
    }

    @Test
    fun the_standard_sheet_needs_no_gate_and_holds_no_secret() {
        val e = env()
        val vm = PrintViewModel(e.services)
        val doc = assertNotNull(vm.standardDocument(Paper.A4))
        assertEquals(listOf("front", "back"), doc.pages.map { it.name })
        val words = e.backend.words(e.backend.currentId()!!)!!
        val text = doc.content().joinToString("\n")
        assertFalse(text.contains(words.take(3).joinToString(" ")))
        assertFalse(text.contains(words.joinToString(" ")))
        assertFalse(text.contains(e.backend.accountXprv(e.backend.currentId()!!)!!))
        assertEquals(PrintPhase.MENU, vm.state.phase)
    }

    @Test
    fun the_secret_sheet_is_off_by_default_and_cannot_be_built_without_the_steps() {
        val vm = PrintViewModel(env().services)
        assertEquals(PrintPhase.MENU, vm.state.phase)
        assertFailsWith<IllegalStateException> { vm.secretDocument(Paper.A4) }
        vm.confirm(PrintViewModel.CONFIRM_PHRASE)
        vm.unlock(PASSWORD)
        assertFalse(vm.startPrinting())
        assertFailsWith<IllegalStateException> { vm.secretDocument(Paper.A4) }
    }

    @Test
    fun a_typed_confirmation_is_needed() {
        val vm = PrintViewModel(env().services)
        vm.beginSecret()
        assertEquals(PrintPhase.CONFIRM, vm.state.phase)
        vm.confirm("print secret")
        assertEquals(PrintPhase.CONFIRM, vm.state.phase)
        assertEquals(PrintError.PHRASE, vm.state.error)
        vm.confirm("")
        assertEquals(PrintPhase.CONFIRM, vm.state.phase)
        vm.confirm(PrintViewModel.CONFIRM_PHRASE)
        assertEquals(PrintPhase.PASSWORD, vm.state.phase)
    }

    @Test
    fun the_app_password_is_needed_and_throttled() {
        val e = env()
        val vm = PrintViewModel(e.services)
        vm.beginSecret()
        vm.confirm(PrintViewModel.CONFIRM_PHRASE)
        vm.unlock("wrong")
        assertEquals(PrintPhase.PASSWORD, vm.state.phase)
        assertEquals(PrintError.PASSWORD_WRONG, vm.state.error)
        repeat(4) { vm.unlock("wrong") }                 // the lock's free tries end at the fifth wrong secret
        assertEquals(PrintError.THROTTLED, vm.state.error)
        vm.unlock(PASSWORD)
        assertEquals(PrintPhase.PASSWORD, vm.state.phase, "still throttled, even with the right password")
        e.now += 10 * 60_000
        vm.unlock(PASSWORD)
        assertEquals(PrintPhase.PDF_NOTICE, vm.state.phase)
    }

    @Test
    fun without_an_app_password_the_secret_sheet_is_refused() {
        val e = TestEnv(seeded = 1, passwordSet = false)
        val vm = PrintViewModel(e.services)
        vm.beginSecret()
        vm.confirm(PrintViewModel.CONFIRM_PHRASE)
        assertEquals(PrintError.NO_PASSWORD, vm.state.error)
        assertEquals(PrintPhase.CONFIRM, vm.state.phase)
    }

    @Test
    fun the_secret_print_keeps_the_wallet_it_began_with() {
        val e = TestEnv(seeded = 2)
        val ids = e.backend.wallets().map { it.id }
        e.backend.select(ids[0])
        val vm = PrintViewModel(e.services)
        vm.beginSecret()
        e.backend.select(ids[1])
        vm.confirm(PrintViewModel.CONFIRM_PHRASE)
        vm.unlock(PASSWORD)
        assertTrue(vm.startPrinting())
        e.backend.select(ids[1])
        val page = vm.secretDocument(Paper.A4).pages.single()
        assertEquals(e.backend.words(ids[0]), page.texts.filter { it.mono && it.size == 10.5 }.flatMap { it.lines }.takeLast(24))
    }

    @Test
    fun the_pdf_notice_comes_right_before_the_print_dialog() {
        val vm = PrintViewModel(env().services)
        vm.beginSecret()
        vm.confirm(PrintViewModel.CONFIRM_PHRASE)
        vm.unlock(PASSWORD)
        assertEquals(PrintPhase.PDF_NOTICE, vm.state.phase)
        assertFailsWith<IllegalStateException> { vm.secretDocument(Paper.A4) }
        assertTrue(vm.startPrinting())
        assertEquals(PrintPhase.PRINTING, vm.state.phase)
    }

    @Test
    fun the_printed_sheet_has_the_words_and_the_key_and_is_not_kept() {
        val e = env()
        val id = e.backend.currentId()!!
        val vm = PrintViewModel(e.services)
        toPrinting(vm)
        val doc = vm.secretDocument(Paper.LETTER)
        val page = doc.pages.single()
        assertEquals(e.backend.words(id), page.texts.filter { it.mono && it.size == 10.5 }.flatMap { it.lines }.takeLast(24))
        assertEquals(e.backend.accountXprv(id), page.qrs.single().payload)
        vm.finished()
        assertEquals(PrintPhase.DONE, vm.state.phase)
        assertFailsWith<IllegalStateException> { vm.secretDocument(Paper.LETTER) }
        val fields = PrintViewModel::class.java.declaredFields.map { it.type.name }
        assertTrue(fields.none { it.contains("PrintDocument") || it.contains("PrintPage") }, "the view model keeps no page")
    }

    @Test
    fun every_print_needs_a_fresh_confirmation() {
        val vm = PrintViewModel(env().services)
        toPrinting(vm)
        vm.finished()
        vm.reset()
        assertEquals(PrintPhase.MENU, vm.state.phase)
        assertFalse(vm.startPrinting())
        assertFailsWith<IllegalStateException> { vm.secretDocument(Paper.A4) }
        toPrinting(vm)
        vm.reset()
        assertFailsWith<IllegalStateException> { vm.secretDocument(Paper.A4) }
    }

    @Test
    fun a_cancelled_job_also_drops_the_state() {
        val vm = PrintViewModel(env().services)
        vm.beginSecret()
        vm.finished()
        assertEquals(PrintPhase.MENU, vm.state.phase)
    }

    @Test
    fun no_secret_sheet_when_the_device_holds_no_words() {
        val e = TestEnv(seeded = 2)
        e.backend.select(e.backend.wallets()[1].id)
        assertEquals(ColdLevel.TWO, e.backend.wallets()[1].level)
        val vm = PrintViewModel(e.services)
        assertFalse(vm.canPrintSecret)
        vm.beginSecret()
        assertEquals(PrintError.NOT_AVAILABLE, vm.state.error)
        assertEquals(PrintPhase.MENU, vm.state.phase)
        assertNotNull(vm.standardDocument(Paper.A4))
    }

    @Test
    fun without_a_secret_source_nothing_secret_can_print() {
        val e = env()
        val s = e.services
        val none = Services(s.wallets, s.gate, s.backup, s.addresses, s.history, s.send, s.lock, s.words, s.seals, NoSecrets, s.clock)
        assertFalse(PrintViewModel(none).canPrintSecret)
    }

    @Test
    fun created_and_printed_dates_come_from_the_clock() {
        val e = env()
        val vm = PrintViewModel(e.services)
        val front = vm.standardDocument(Paper.A4)!!.pages[0]
        assertTrue(PrintViewModel.date(e.services.clock()) in front.lines())
        toPrinting(vm)
        assertTrue(PrintViewModel.date(e.services.clock()) in vm.secretDocument(Paper.A4).pages[0].lines())
    }

    @Test
    fun print_is_reachable_from_the_more_list_and_the_policy() {
        val e = env()
        assertTrue(MoreRow.PRINT in MoreViewModel(e.services).rows())
        assertTrue(Route.Print in Route.all)
        assertTrue(e.policy.allows(Route.Print))
        assertFalse(TestEnv().policy.allows(Route.Print))
    }

    @Test
    fun the_reminder_can_be_shown_after_the_screen_was_lost() {
        val vm = PrintViewModel(env().services)
        vm.showReminder()
        assertEquals(PrintPhase.DONE, vm.state.phase)
    }
}
