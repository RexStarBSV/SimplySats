// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Seals are at least 48 dp wherever an address seal is drawn and at least 96 dp on confirmation surfaces. */
class SealSizesSourceTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")
    private fun text(n: String) = File(ui, n).readText()

    @Test
    fun theMinimumsAreFixed() {
        val c = text("Components.kt")
        assertTrue(c.contains("val ADDRESS = 48.dp"))
        assertTrue(c.contains("val CONFIRM = 96.dp"))
        assertTrue(c.contains("fun SealView(seal: Seal, size: Dp = SealSizes.ADDRESS"))
        assertTrue(c.contains("fun SealLine(seal: Seal, size: Dp = SealSizes.ADDRESS"))
    }

    @Test
    fun confirmationSurfacesUseTheLargeSize() {
        assertEquals(1, Regex("SealLine\\(it, SealSizes\\.CONFIRM, subject = o\\.address\\)").findAll(text("SendScreens.kt")).count())
        assertTrue(text("SendScreens.kt").contains("SealLine(d.seal, SealSizes.CONFIRM)"))
        assertTrue(text("SweepScreens.kt").contains("SealLine(it, SealSizes.CONFIRM, subject = l.address)"))
    }

    @Test
    fun noCallSiteDrawsASealBelowTheMinimum() {
        val call = Regex("Seal(?:View|Line|Picture)\\([^\\n]*?(\\d+)\\.dp")
        for (f in ui.listFiles { x -> x.extension == "kt" }!!) {
            for (m in call.findAll(f.readText())) {
                assertTrue("${f.name}: ${m.value}", m.groupValues[1].toInt() >= 48)
            }
        }
    }
}
