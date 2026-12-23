// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source check: the first screens show the bare version as a quiet label, never as a check, and the gate marks its boxes. */
class FirstScreenVersionSourceTest {
    private val ui = "src/main/kotlin/io/github/rexstarbsv/simplysats/ui/"
    private val unlock = File(ui + "UnlockScreen.kt").readText()
    private val setup = File(ui + "SetupScreens.kt").readText()
    private val components = File(ui + "Components.kt").readText()

    private fun label(): String {
        val start = components.indexOf("fun VersionLabel()")
        return components.substring(start, components.indexOf("\n}\n", start))
    }

    @Test
    fun unlockAndTheFirstSetupScreenShowTheLabel() {
        assertTrue(unlock.contains("VersionLabel()"))
        val choose = setup.substring(setup.indexOf("private fun Choose("), setup.indexOf("private fun LevelPicker"))
        assertTrue(choose.contains("VersionLabel()"))
    }

    @Test
    fun theLabelIsABareMutedVersionNameWithNoWordsOrSeal() {
        val body = label()
        assertTrue(body.contains("versionName"))
        assertTrue(body.contains("Muted(version)"))
        assertFalse(body.contains("stringResource"))
        listOf("seal", "Seal", "verified", "Verified", "sha256", "signature", "Check(").forEach { assertFalse(it, body.contains(it)) }
    }

    @Test
    fun noVerifiedStylingNearTheLabelOnTheTwoScreens() {
        listOf(unlock, setup).forEach { src ->
            Regex("""VersionLabel\(\)[^\n]*""").findAll(src).forEach { assertEquals("VersionLabel()", it.value.trim()) }
        }
    }

    @Test
    fun theGateBoxesAreMarkedFromTheViewModelState() {
        assertTrue(setup.contains("(i + 1) in st.wrongWords -> stringResource(R.string.word_check_this)"))
        assertTrue(setup.contains("st.wrongPassphrase) stringResource(R.string.word25_check)"))
    }
}
