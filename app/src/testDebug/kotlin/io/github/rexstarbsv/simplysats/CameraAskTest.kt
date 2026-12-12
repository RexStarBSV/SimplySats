// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The camera permission is asked only when the user starts a scan and taps Allow, never at start or on opening a screen. */
class CameraAskTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")
    private val scan = File(ui, "QrScanScreen.kt").readText()

    @Test
    fun theRequestIsOnlyInsideAButtonTap() {
        val launches = Regex("ask\\.launch\\(").findAll(scan).count()
        val inTaps = Regex("onAllow = \\{ ask\\.launch|AppButton\\([^\\n]*\\{ ask\\.launch").findAll(scan).count()
        assertEquals(2, launches)
        assertEquals(launches, inTaps)
        assertFalse(scan.contains("LaunchedEffect"))
        for (f in ui.listFiles { x -> x.extension == "kt" }!!) {
            if (f.name != "QrScanScreen.kt") assertFalse(f.name, f.readText().contains("Manifest.permission.CAMERA"))
        }
        val main = File("src/main/kotlin/io/github/rexstarbsv/simplysats/MainActivity.kt").readText()
        assertFalse(main.contains("CAMERA"))
    }

    @Test
    fun theHomeStripAndWatchOpenTheScannerOnlyOnAction() {
        val home = File(ui, "HomeScreen.kt").readText()
        assertTrue(home.contains("onLongPress = { haptic(Tap.Press); vm.openScan() }"))
        val setup = File(ui, "SetupScreens.kt").readText()
        assertTrue(setup.contains("Watch(vm, st) { vm.scanXpub(true) }"))
        assertFalse(File("src/main/res/values/strings.xml").readText().contains("arrives in a later version"))
    }
}
