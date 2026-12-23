// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source checks (there is no device) for the guided pairing steps, the pinned buttons, the show/hide toggles and the
 * level 3 switch in the screens and the build.
 */
class PairingUiSourceTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")
    private val strings = File("src/main/res/values/strings.xml").readText()
    private val gradle = File("build.gradle.kts").readText()

    private fun src(name: String) = File(ui, name).readText()

    private fun text(name: String) = Regex("<string name=\"$name\">(.*?)</string>").find(strings)!!.groupValues[1]

    // ---- guided steps -------------------------------------------------------------------------------------------

    @Test
    fun thePhoneShowsStepsOneToThreeWithTheOwnersLines() {
        assertEquals("Step %1\$d of %2\$d", text("pair_step_of"))
        assertEquals("On the signer: tap Scan the phone\\'s code, then hold its camera over this code.", text("pair_1_instruction"))
        assertEquals(
            "On the signer: tap Make the code and unlock twice when asked. Then hold this phone 15 to 25 cm over the signer\\'s screen.",
            text("pair_2_instruction"),
        )
        val screens = src("SignerScreens.kt")
        // step 1 is the code, the count, the name and the button on one screen: no header or picture; steps 2 and 3 keep theirs
        for (n in 2..3) assertTrue("step $n has its header", screens.contains("StepHeader($n,"))
        assertFalse(screens.contains("StepHeader(1,"))
        // each step has a picture, and the help names glare, distance, the sides and any order
        assertTrue(screens.contains("PairingPicture.COMPARE"))
        for (h in listOf("pair_help_glare", "pair_help_distance", "pair_help_sides", "pair_help_any_order")) assertTrue(screens.contains("R.string.$h"))
        assertTrue(text("pair_help_distance").contains("15 to 25 cm"))
        assertTrue(text("pair_help_glare").contains("tilt"))
        assertTrue(text("pair_help_sides").contains("sides"))
        assertTrue(text("pair_help_any_order").contains("any order"))
        // pictures are drawn with shapes: no image resources, no photos
        val pictures = src("PairingPictures.kt")
        assertTrue(pictures.contains("Canvas("))
        assertFalse(pictures.contains("painterResource") || pictures.contains("ImageBitmap") || pictures.contains("R.drawable"))
    }

    @Test
    fun theKeyCheckScreensAreGoneFromThePairingFlow() {
        val screens = src("SignerScreens.kt")
        for (gone in listOf("KEYCHECK_SHOW", "KEYCHECK_SCAN", "onKeyCheckShown", "onNewKeyCheck", "enrol_keycheck")) {
            assertFalse("$gone is still in the pairing screens", screens.contains(gone))
        }
        assertFalse(strings.contains("enrol_keycheck"))
    }

    // ---- pinned buttons -----------------------------------------------------------------------------------------

    @Test
    fun everyScreenWithACodeKeepsItsMainButtonPinnedAndTheCodeFitsTheRoom() {
        val comp = src("Components.kt")
        assertTrue(comp.contains("fun PinnedBottom("))
        assertTrue(comp.contains("fun FitQr("))
        assertTrue(comp.contains("QrFit.side("))
        // the scaffold draws the pinned part outside the scrolling part
        assertTrue(comp.contains("PinnedHost(pinned)"))
        val needPin = mapOf("SignerScreens.kt" to 3, "SendScreens.kt" to 1, "AddressScreens.kt" to 2)
        for ((name, minimum) in needPin) {
            val s = src(name)
            assertTrue("$name keeps a main button pinned", Regex("PinnedBottom \\{").findAll(s).count() >= minimum)
        }
        // no screen draws a code at a fixed size, except the one that sizes it from the room it has (Home, and Components itself)
        for (f in ui.listFiles { x -> x.extension == "kt" }!!) {
            if (f.name == "Components.kt") continue
            val body = f.readText()
            assertFalse("${f.name} draws a code at a fixed size", Regex("QrCode\\([^)]*\\d\\.dp\\)").containsMatchIn(body))
        }
        assertTrue("Home sizes its code from the room it has", src("HomeScreen.kt").contains("QrFit.within(full, maxHeight.value)"))
    }

    @Test
    fun aCodeNeverShrinksBelowFortyPercentOfTheFullWidth() {
        assertEquals(0.4f, io.github.rexstarbsv.simplysats.core.model.QrFit.MIN_FRACTION, 0f)
    }

    // ---- show/hide toggles --------------------------------------------------------------------------------------

    @Test
    fun everyHiddenKindAndThePaperWordsHaveAToggleThatStartsHiddenAndHidesAgain() {
        val field = src("PrivateField.kt")
        assertTrue(field.contains("val toggle = rules.hidden || hideable"))
        // hidden when the field loses focus, when the window loses focus, and when the screen is left
        assertTrue(field.contains("reveal.fieldFocusChanged(focus)"))
        assertTrue(field.contains("reveal.windowFocusChanged(focus)"))
        assertTrue(field.contains("OnWindowFocusChangeListener"))
        assertTrue(field.contains("Lifecycle.Event.ON_PAUSE") && field.contains("Lifecycle.Event.ON_STOP"))
        assertTrue(field.contains("onDispose"))
        assertTrue(field.contains("onViewDetachedFromWindow"))
        // the rules stay: the keyboard flags are applied for the shown state too
        assertTrue(field.contains("applyPrivateRules(rules, hidden, wrap)"))
        assertEquals("Show", text("field_show"))
        assertEquals("Hide", text("field_hide"))
        // the paper words are hideable and the private kinds are not changed
        assertTrue(src("SendScreens.kt").contains("kind = FieldKind.WORD, hideable = true"))
        // nothing is added that a secret field must not have
        for (banned in listOf("autofill(", "setAutofillHints(\"", "ClipboardManager", "performClick(")) assertFalse(field.contains(banned))
    }

    @Test
    fun theMainActivityKeepsFlagSecure() {
        assertTrue(File("src/main/kotlin/io/github/rexstarbsv/simplysats/MainActivity.kt").readText().contains("FLAG_SECURE"))
    }

    // ---- the level 3 switch -------------------------------------------------------------------------------------

    @Test
    fun theOneBuildSwitchIsOnForDebugAndOffForRelease() {
        assertTrue(gradle.contains("buildConfigField(\"boolean\", \"LEVEL3_ENABLED\", \"true\")"))
        assertTrue(Regex("release \\{[^}]*buildConfigField\\(\"boolean\", \"LEVEL3_ENABLED\", \"false\"\\)").containsMatchIn(gradle))
        assertEquals(2, Regex("\"LEVEL3_ENABLED\"").findAll(gradle).count())
        val holder = File("src/main/kotlin/io/github/rexstarbsv/simplysats/AppHolder.kt").readText()
        assertTrue(holder.contains("Level3.enabled = BuildConfig.LEVEL3_ENABLED"))
        assertTrue(holder.contains("if (Level3.enabled) vault.signerOf(id) else null"))
        // this unit test runs the debug variant
        assertTrue(BuildConfig.LEVEL3_ENABLED)
    }

    @Test
    fun withTheSwitchOffTheScreensHideEveryLevelThreeEntry() {
        val setup = src("SetupScreens.kt")
        assertTrue("the signer restore is hidden", setup.contains("if (LocalLevel3.current) Choice(stringResource(R.string.setup_signer)"))
        assertTrue("the level 3 choice is greyed and disabled", setup.contains("enabled = false") && setup.contains("R.string.level_three_not_yet"))
        assertEquals("Not available yet", text("level_three_not_yet"))
        assertTrue(src("HomeScreen.kt").contains("R.string.scan_not_recognised_basic"))
        assertFalse("the plain scan line names no signer", text("scan_not_recognised_basic").contains("signer"))
        assertTrue(src("MoreScreens.kt").contains("R.string.guide_intro_two"))
        assertTrue(src("HomeScreen.kt").contains("R.string.level_three_off_note"))
        assertTrue(text("level_three_off_note").contains("watch only"))
        // the words the setup and the watch screen show do not name a signer at all
        for (n in listOf("setup_watch_body", "watch_body", "bf_watch_note", "error_keys_newer_android", "guide_intro_two")) {
            assertFalse("$n names a signer", text(n).contains("signer", ignoreCase = true))
        }
    }

    @Test
    fun noEmDashesInTheStrings() {
        assertFalse(strings.contains('—'))
    }
}
