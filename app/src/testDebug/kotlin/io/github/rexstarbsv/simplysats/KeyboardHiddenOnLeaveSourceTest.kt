// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** A screen with a secret field hides the keyboard when it leaves, so the next screen does not open under a keypad. */
class KeyboardHiddenOnLeaveSourceTest {
    private fun src(name: String) = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/$name").readText()

    @Test
    fun theHelperClearsFocusAndHidesTheKeyboardOnDispose() {
        val h = src("AutoFocus.kt").substringAfter("fun HideKeyboardOnLeave()")
        assertTrue(h.contains("onDispose"))
        assertTrue(h.contains("keyboard?.hide()"))
        assertTrue(h.contains("view.clearFocus()"))
        assertTrue(h.contains("hideSoftInputFromWindow"))
    }

    @Test
    fun everyScreenThatLeadsOutOfASecretFieldUsesIt() {
        val screens = mapOf(
            "UnlockScreen.kt" to "fun UnlockScreen(",
            "SetupScreens.kt" to "fun SetupScreen(",
            "BackupFileScreens.kt" to "fun BackupFileScreen(",
            "SweepScreens.kt" to "fun SweepScreen(",
        )
        for ((file, head) in screens) {
            val body = src(file).substringAfter(head).substringBefore("\n}\n")
            assertTrue("$file hides the keyboard on leave", body.contains("HideKeyboardOnLeave()"))
        }
        assertTrue(src("BackupFileScreens.kt").substringAfter("fun TestBackupScreen(").substringBefore("\n}\n").contains("HideKeyboardOnLeave()"))
        assertTrue(src("SweepScreens.kt").substringAfter("fun ImportScreen(").substringBefore("\n}\n").contains("HideKeyboardOnLeave()"))
    }

    @Test
    fun everyScreenBarHidesTheKeyboardOnLeaveAndOnTheBackArrow() {
        val c = src("Components.kt").substringAfter("fun ScreenScaffold(")
        assertTrue(c.contains("HideKeyboardOnLeave()"))
        assertTrue(c.contains("IconButton(onClick = { keyboard?.hide(); focus.clearFocus(); onBack() })"))
    }

    @Test
    fun pairingALevelThreeWalletSaysNotAvailableWhenLevelThreeIsOff() {
        val c = src("ChangeLevelScreens.kt")
        assertTrue(c.contains("if (level3) onFresh() else unavailable = true"))
        assertTrue(c.contains("R.string.not_available_here"))
    }

    @Test
    fun theOpenButtonNeverDeadEndsForTheReleaseLink() {
        val m = src("MoreScreens.kt")
        assertTrue(m.contains("R.string.check_newer_offline") && m.contains("R.string.check_newer_no_app"))
        assertTrue(m.contains("catch (_: Exception)"))
        assertTrue(m.contains("AddressClipboard.copy(context, RELEASES_URL, CopyKind.LINK)"))
    }

    @Test
    fun theHelpHasAHomeButtonAndEasedTouchSlop() {
        val h = src("HelpScreen.kt")
        assertTrue(h.contains("QuietButton(stringResource(R.string.help_home), onHome"))
        assertTrue(h.contains("touchSlop * 0.5f"))
        assertTrue(src("AppRoot.kt").contains("HelpScreen({ nav.back() }, onHome = { nav.popToHome() })"))
    }
}
