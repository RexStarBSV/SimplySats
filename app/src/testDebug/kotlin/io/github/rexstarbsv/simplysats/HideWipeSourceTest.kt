// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source checks for which private fields keep their typed value when the window is hidden. */
class HideWipeSourceTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")

    private fun text(name: String) = File(ui, name).readText()

    @Test
    fun aPrivateFieldReportsTheHideWipeUnlessItOptsIn() {
        val field = text("PrivateField.kt")
        assertTrue(field.contains("keepWhenHidden: Boolean = false"))
        assertTrue(text("Components.kt").contains("keepWhenHidden: Boolean = false"))
        val wipe = field.substringAfter("override fun onWindowVisibilityChanged").substringBefore("override fun onTextContextMenuItem")
        assertTrue(wipe.contains("if (keepWhenHidden) tag = \"\""))
        assertTrue(wipe.contains("keepWhenHidden && getText().isEmpty()"))
        assertFalse("the wipe must not be silent for every field", wipe.contains("                            tag = \"\"\n"))
    }

    @Test
    fun onlyTheSetupWordAndPassphraseFieldsOptIn() {
        val optedIn = ui.listFiles()!!.filter { it.name.endsWith(".kt") && it.name != "Components.kt" && it.name != "PrivateField.kt" }
            .filter { it.readText().contains("keepWhenHidden = true") }.map { it.name }
        assertEquals(listOf("ChangeLevelScreens.kt", "SetupScreens.kt"), optedIn.sorted())
        val lines = (text("SetupScreens.kt").lines() + text("ChangeLevelScreens.kt").lines()).filter { it.contains("keepWhenHidden = true") }
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.all { it.contains("FieldKind.WORD") || it.contains("FieldKind.PASSPHRASE") })
        val setup = text("SetupScreens.kt")
        assertEquals("every passphrase field opts in", 0, Regex("FieldKind\\.PASSPHRASE\\)").findAll(setup).count())
        assertEquals(0, Regex("password = !pin, numeric = pin[^\\n]*keepWhenHidden").findAll(setup).count())
    }

    @Test
    fun theChangeLevelWordsAndTwentyFifthWordSurviveARotation() {
        val src = text("ChangeLevelScreens.kt")
        val word = src.lines().single { it.contains("vm.setWord(i, it)") && it.contains("AppField(") }
        assertTrue(word.contains("keepWhenHidden = true"))
        val pass = src.lines().single { it.contains("vm.setTypedPassphrase(it)") && it.contains("AppField(") }
        assertTrue(pass.contains("keepWhenHidden = true"))
    }

    @Test
    fun theUnlockScreenClearsItsSecretWhenTheAppStops() {
        val unlock = text("UnlockScreen.kt")
        assertTrue(unlock.contains("Lifecycle.Event.ON_STOP) secret = \"\""))
        assertTrue(unlock.contains("removeObserver"))
    }
}
