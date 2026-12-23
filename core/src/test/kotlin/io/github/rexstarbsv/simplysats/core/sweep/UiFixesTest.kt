// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.net.GoOnlinePrompt
import io.github.rexstarbsv.simplysats.core.net.NetworkMode
import io.github.rexstarbsv.simplysats.core.net.NetworkSession
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Offline Read in the import keeps what was typed, and the "Go online?" question does not outlive a lock. */
class UiFixesTest {
    private val words = "glimpse basket south private later black flush you rocket arm stool castle"

    @Test
    fun `Read offline is local so the words and the path stay and the step moves to the check`() = SweepRig().use { s ->
        s.services.net = NetworkSession()
        val vm = s.importVm()
        vm.setBox(words); vm.setPath("m/44'/0'/0'")
        vm.read()
        assertEquals(ImportPhase.CONFIRM, vm.state.phase)
        assertEquals(words, vm.state.box, "the typed words are kept")
        assertEquals("m/44'/0'/0'", vm.state.pathField)
        assertNull(vm.state.error)
        assertNull(s.services.net.state.prompt, "reading never asks to go online")
        assertEquals(NetworkMode.OFFLINE, s.services.net.mode)
    }

    @Test
    fun `Scan offline asks, keeps the words, and cancelling brings the typed words back`() = SweepRig().use { s ->
        s.services.net = NetworkSession()
        val vm = s.importVm()
        vm.setBox(words); vm.read(); vm.scan()
        assertEquals(GoOnlinePrompt(viaTor = true), s.services.net.state.prompt)
        assertEquals(ImportPhase.CONFIRM, vm.state.phase)
        assertEquals(words, vm.state.box)
        s.services.net.decline()
        assertNull(s.services.net.state.prompt)
        vm.setBox(vm.state.box)
        assertEquals(ImportPhase.INPUT, vm.state.phase)
        assertEquals(words, vm.state.box)
    }

    @Test
    fun `a lock drops the question and what waited on it, and the next ask asks again`() {
        val net = NetworkSession()
        var ran = 0; var declined = 0
        assertFalse(net.ensure({ ran++ }, { declined++ }))
        assertEquals(GoOnlinePrompt(viaTor = true), net.state.prompt)
        net.dismissPrompt()
        assertNull(net.state.prompt, "no question survives the lock")
        net.accept()
        assertEquals(0, ran, "nothing waits to run after unlock")
        assertEquals(NetworkMode.OFFLINE, net.mode)
        assertEquals(0, declined)
        assertFalse(net.ensure({ ran++ }))
        assertEquals(GoOnlinePrompt(viaTor = true), net.state.prompt, "after unlock the user asks again and is asked again")
    }
}
