// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Turning the phone must not wipe the sweep and import screens; leaving them still does. */
class SweepRotationSourceTest {
    private val src = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/SweepScreens.kt").readText()

    @Test
    fun bothScreensSkipTheWipeWhileTheActivityIsChangingConfiguration() {
        val guarded = "onDispose { if (activity?.isChangingConfigurations != true) vm.wipe() }"
        assertEquals(2, Regex(Regex.escape(guarded)).findAll(src).count())
        assertTrue(!src.contains("onDispose { vm.wipe() }"))
    }
}
