// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source checks (there is no device): bottom sheets keep their buttons above the navigation bar, scan screens keep their text. */
class EdgeToEdgeSourceTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")

    @Test
    fun everyBottomSheetPadsForTheNavigationBar() {
        val files = ui.listFiles { f -> f.extension == "kt" && f.name != "GuardedWindows.kt" }!!.filter { it.readText().contains("ModalBottomSheet(") }
        assertTrue("no bottom sheet found", files.size >= 2)
        for (f in files) {
            val src = f.readText()
            val sheets = Regex("ModalBottomSheet\\(").findAll(src).count()
            val pads = Regex("navigationBarsPadding\\(\\)").findAll(src).count()
            assertTrue("${f.name} has $sheets bottom sheet(s) and $pads navigation bar padding(s)", pads >= sheets)
        }
    }

    @Test
    fun theCameraScreensGiveTheirTextItsOwnRegion() {
        val comp = File(ui, "Components.kt").readText()
        assertTrue(comp.contains("fun ScanLayout("))
        assertTrue(comp.contains("weight(1f, fill = false)"))
        for (name in listOf("SignerScreens.kt", "SendScreens.kt")) {
            assertTrue("$name does not use ScanLayout", File(ui, name).readText().contains("ScanLayout("))
        }
        // the hosts must not scroll while ScanLayout scrolls its own text
        assertTrue(File(ui, "SetupScreens.kt").readText().contains("scroll = !signerScan"))
        assertTrue(File(ui, "SendScreens.kt").readText().contains("scroll = !(st.phase == SendPhase.REQUEST && st.answerScanning)"))
    }
}
