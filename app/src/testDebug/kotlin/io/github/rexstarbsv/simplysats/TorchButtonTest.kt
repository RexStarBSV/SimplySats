// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.ui.TorchState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorchButtonTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")

    @Test
    fun theTorchLogic() {
        assertTrue(TorchState.visible(true))
        assertFalse(TorchState.visible(false))
        assertTrue(TorchState.toggled(false))
        assertFalse(TorchState.toggled(true))
        assertFalse(TorchState.afterLeaving(true))
        assertFalse(TorchState.afterLeaving(false))
        assertTrue(TorchState.offersTurnOff(true))
        assertFalse(TorchState.offersTurnOff(false))
    }

    @Test
    fun everyScanScreenGoesThroughTheOneCameraWithTheButton() {
        val scan = File(ui, "QrScanScreen.kt").readText()
        val preview = scan.substringAfter("private fun CameraPreview(")
        assertTrue(preview.contains("hasFlashUnit()"))
        assertTrue(preview.contains("enableTorch(torchOn)"))
        assertTrue(preview.contains("R.string.scan_light_on") && preview.contains("R.string.scan_light_off"))
        assertTrue(preview.contains("enableTorch(false)"))
        assertTrue(preview.contains("Lifecycle.Event.ON_STOP"))
        // every place that opens a camera must use that one composable
        for (f in ui.listFiles { x -> x.extension == "kt" }!!) {
            val t = f.readText()
            if (f.name != "QrScanScreen.kt") {
                assertFalse(f.name, t.contains("ProcessCameraProvider") || t.contains("PreviewView"))
            }
        }
        assertEquals(2, Regex("(?<!fun )CameraPreview\\(on").findAll(scan).count())
    }
}
