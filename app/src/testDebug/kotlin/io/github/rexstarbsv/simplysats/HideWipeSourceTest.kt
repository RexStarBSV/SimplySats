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
    fun onlyFieldsWhoseValueLivesInAViewModelOptIn() {
        val optedIn = ui.listFiles()!!.filter { it.name.endsWith(".kt") && it.name != "Components.kt" && it.name != "PrivateField.kt" }
            .filter { it.readText().contains("keepWhenHidden = true") }.map { it.name }
        assertEquals(listOf("ChangeLevelScreens.kt", "SendScreens.kt", "SetupScreens.kt", "SweepScreens.kt"), optedIn.sorted())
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

    @Test
    fun theSweepImportAndSendUnlockFieldsSurviveARotation() {
        val sweep = text("SweepScreens.kt")
        for (field in listOf("AppField(st.key, a.setKey,", "AppField(st.box, a.setBox,", "AppField(st.passphraseField, a.setPassphrase,", "AppField(pass, a.setPassphrase,"))
            assertTrue(field, sweep.lines().single { it.contains(field) }.contains("keepWhenHidden = true"))
        assertTrue("the paper key's passphrase is shown from the view model", sweep.contains("PassphraseDialog(actions, st.passphrase,"))
        val send = text("SendScreens.kt")
        for (field in listOf("AppField(st.password, { vm.setPassword(it) }", "AppField(st.passphrase, { vm.setPassphrase(it) }"))
            assertTrue(field, send.lines().single { it.contains(field) }.contains("keepWhenHidden = true"))
    }

    @Test
    fun thePrintScreenLetsGoOfThe25thWordWhenItIsUsed() {
        val press = text("PrintScreen.kt").substringBefore("offMain { vm.unlock(typed, word) }").substringAfter("val word = passphrase")
        assertTrue(press.contains("password = \"\"") && press.contains("passphrase = \"\""))
    }

    @Test
    fun theNewLockFormLetsGoOfTheSecretAndHoldsTheScreenOnWhileItIsSet() {
        val form = text("UnlockScreen.kt").substringAfter("private fun ChangeLockForm")
        assertTrue(form.contains("first = \"\"; again = \"\"; offMain { vm.submitChange(kind, a, b) }"))
        assertTrue(form.contains("if (busy) KeepScreenOn()"))
    }

    @Test
    fun theBackupFileKeepsTheScreenOnInEveryPhaseThatWorks() {
        val src = text("BackupFileScreens.kt")
        val on = src.substringAfter("EXPORT_KEEP_ON = setOf(").substringBefore(")")
        for (phase in listOf("WORKING", "WRITING", "CHECKING", "TOOL_WRITING")) assertTrue(phase, Regex("ExportPhase\\.$phase\\b").containsMatchIn(on))
        assertTrue(src.substringAfter("OpenPhase.WORKING -> {").substringBefore("}").contains("KeepScreenOn()"))
    }

    @Test
    fun theXpubAndTheRecipientAreTypedOnThePrivateKeyboard() {
        assertTrue(text("SetupScreens.kt").lines().single { it.contains("AppField(st.xpub,") }.contains("kind = FieldKind.ADDRESS"))
        assertTrue(text("SendScreens.kt").lines().single { it.contains("R.string.send_address_label") }.contains("kind = FieldKind.ADDRESS"))
    }

    @Test
    fun everyWindowMarksItsContentAsSensitive() {
        val guard = File("src/main/kotlin/io/github/rexstarbsv/simplysats/app/ScreenGuard.kt").readText()
        assertTrue(guard.substringAfter("fun protect(window: Window) {").substringBefore("    }\n").contains("markSensitive(window.decorView)"))
        assertTrue(guard.substringAfter("fun protectView(view: View) {").substringBefore("    }\n").contains("markSensitive(view.rootView)"))
        assertTrue(guard.contains("root.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)"))
    }
}
