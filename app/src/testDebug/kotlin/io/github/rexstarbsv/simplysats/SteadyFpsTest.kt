// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scanner asks for a steady 30 fps only where the camera lists exactly (30, 30); nothing else about its setup changed. */
class SteadyFpsTest {
    private val scan = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/QrScanScreen.kt").readText()

    @Test
    fun theRequestIsGuardedByTheCameraListingExactly30To30() {
        assertTrue(scan.contains("Range(30, 30)"))
        assertTrue(scan.contains("CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES"))
        assertTrue(scan.contains("QrScanProfile.steadyFpsListed("))
        assertEquals(1, Regex("CONTROL_AE_TARGET_FPS_RANGE,").findAll(scan).count())
        assertEquals(2, Regex("if \\(steady\\) SteadyFps\\.request\\(").findAll(scan).count())
        assertTrue(scan.contains("val steady = SteadyFps.supported(provider)"))
        assertTrue(scan.contains("DEFAULT_BACK_CAMERA.filter("))
        assertFalse(scan.contains("cameraIdList"))
    }

    @Test
    fun theOnlyCaptureRequestOptionIsTheFpsRange() {
        assertEquals(1, Regex("setCaptureRequestOption").findAll(scan).count())
        for (other in listOf("CONTROL_AF", "CONTROL_AE_MODE", "CONTROL_AE_EXPOSURE", "SENSOR_EXPOSURE", "SENSOR_SENSITIVITY", "setMeteringRegions", "MeteringPoint", "FocusMeteringAction")) {
            assertFalse(other, scan.contains(other))
        }
    }

    @Test
    fun analysisSizeComesFromTheProfileAndAdaptiveScreensRebindOnce() {
        assertFalse(scan.contains("ANIMATED_SIZE"))
        assertFalse(scan.contains("SINGLE_SIZE"))
        assertFalse(scan.contains("android.util.Size(1280, 720)"))
        assertTrue(scan.contains("QrScanProfile.analysisSize(largestCodeBytes)"))
        assertTrue(scan.contains("AdaptiveQrSize.START"))
        assertTrue(scan.contains("bindAnalysis(AdaptiveQrSize.ESCALATED)"))
        assertTrue(scan.contains("bindAnalysis(startSize)"))
        assertTrue(scan.contains("RATIO_16_9_FALLBACK_AUTO_STRATEGY"))
        assertTrue(scan.contains("CameraPreview(onText, continuous = true, adaptive = true)"))
        assertTrue(scan.contains("STRATEGY_KEEP_ONLY_LATEST"))
        assertTrue(scan.contains("FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER"))
    }

    @Test
    fun eachSingleCodeScreenStatesItsLargestCode() {
        val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")
        assertTrue(File(ui, "SetupScreens.kt").readText().contains("largestCodeBytes = QrScanProfile.XPUB_CODE_BYTES"))
        assertTrue(File(ui, "SweepScreens.kt").readText().contains("largestCodeBytes = QrScanProfile.SWEEP_KEY_CODE_BYTES"))
        val home = File(ui, "HomeScreen.kt").readText()
        assertFalse(home.contains("largestCodeBytes"))
        assertTrue(home.contains("adaptive = true"))
    }
}
