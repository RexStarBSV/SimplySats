// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** System Back on the erase screen goes through the same finish as the on-screen Back when keys are left. */
class EraseBackSourceTest {
    private val src = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/AppRoot.kt").readText()

    @Test
    fun theBackHandlerFinishesAnEraseThatLeftKeys() {
        val handler = src.substringAfter("BackHandler {").substringBefore("val settings = holder.settings.observe()")
        assertTrue(handler.contains("Route.Erase ->"))
        assertTrue(handler.substringAfter("Route.Erase ->").substringBefore("Route.ChangeLevel").contains("vm.finish()"))
    }
}
