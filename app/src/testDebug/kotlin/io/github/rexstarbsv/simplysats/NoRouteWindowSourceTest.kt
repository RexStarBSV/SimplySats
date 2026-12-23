// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.core.net.NoRouteWindow
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The no-route window is tied to the notice the screen already times out, and Home ticks it. */
class NoRouteWindowSourceTest {
    @Test
    fun theNoticeConstantsAgree() {
        val notice = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/NoticeTimeout.kt").readText()
        val seconds = Regex("const val NOTICE_SECONDS = (\\d+)").find(notice)!!.groupValues[1].toLong()
        assertEquals(seconds * 1000L, NoRouteWindow.NOTICE_MS)
        assertTrue(NoRouteWindow.TIMEOUT_MS > seconds * 1000L)
    }

    @Test
    fun homeTicksTheWindow() {
        assertTrue(File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/HomeScreen.kt").readText().contains("vm.tickNoRoute("))
    }
}
