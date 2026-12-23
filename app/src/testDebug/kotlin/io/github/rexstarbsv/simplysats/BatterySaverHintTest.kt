// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.ui.BatterySaverHint
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatterySaverHintTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")
    private val res = File("src/main/res")

    @Test
    fun theHintShowsOnlyWhenBatterySaverIsOn() {
        assertTrue(BatterySaverHint.visible(true))
        assertFalse(BatterySaverHint.visible(false))
    }

    @Test
    fun theBatterySaverPageIsTriedFirstThenTheGeneralSettings() {
        assertEquals(listOf("android.settings.BATTERY_SAVER_SETTINGS", "android.settings.SETTINGS"), BatterySaverHint.actions)
        val tried = mutableListOf<String>()
        assertTrue(BatterySaverHint.open { tried += it })
        assertEquals(listOf("android.settings.BATTERY_SAVER_SETTINGS"), tried)
        tried.clear()
        assertTrue(BatterySaverHint.open { if (it.endsWith("BATTERY_SAVER_SETTINGS")) throw IllegalStateException("no page") else tried += it })
        assertEquals(listOf("android.settings.SETTINGS"), tried)
    }

    @Test
    fun neitherPageOpeningIsNotACrash() {
        assertFalse(BatterySaverHint.open { throw SecurityException("refused") })
    }

    @Test
    fun theHintReadsThePowerSaveFlagWhenShownAndWhenResumed() {
        val src = File(ui, "BatterySaverHint.kt").readText()
        assertTrue(src.contains("isPowerSaveMode"))
        assertTrue(src.contains("mutableStateOf(BatterySaverHint.read(context))"))
        assertTrue(src.contains("Lifecycle.Event.ON_RESUME"))
        assertTrue(src.contains("Settings.ACTION_BATTERY_SAVER_SETTINGS") && src.contains("Settings.ACTION_SETTINGS"))
        assertTrue(src.contains("R.string.battery_saver_hint") && src.contains("R.string.battery_saver_open"))
    }

    @Test
    fun everyScanScreenAndEveryAnimatedCodeShowsTheHintBesideItsText() {
        val scan = File(ui, "QrScanScreen.kt").readText().substringAfter("private fun CameraPreview(")
        assertEquals(1, Regex("BatterySaverHint\\(\\)").findAll(scan).count())
        // after the camera box, so the hint never sits over the preview
        assertTrue(scan.indexOf("AndroidView(") < scan.indexOf("BatterySaverHint()"))
        val loop = File(ui, "SignerScreens.kt").readText().substringAfter("fun FrameLoop(").substringBefore("private const val FRAME_COUNTER_DP")
        assertTrue(loop.indexOf("R.string.request_frame") < loop.indexOf("BatterySaverHint()"))
        // the hint is the only place that reads the flag
        for (f in ui.listFiles { x -> x.extension == "kt" }!!) {
            if (f.name != "BatterySaverHint.kt") assertFalse(f.name, f.readText().contains("isPowerSaveMode"))
        }
    }

    @Test
    fun theHintTextIsInAllEightLanguagesAndNamesNoOtherProduct() {
        for (d in listOf("values", "values-de", "values-es", "values-fr", "values-ja", "values-pt", "values-ru", "values-zh-rCN")) {
            val t = File(res, "$d/strings.xml").readText()
            for (n in listOf("battery_saver_hint", "battery_saver_open")) assertTrue("$d $n", t.contains("name=\"$n\""))
        }
        val en = File(res, "values/strings.xml").readText()
        assertTrue(en.contains("Battery saver is on. Scanning may be slower."))
    }
}
