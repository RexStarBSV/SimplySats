// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scan-wait hold on Home: text and button share a column that sits outside the height-limited code box, so the button keeps its full height at any font size. */
class HomeHoldLayoutTest {
    private val home = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/HomeScreen.kt").readText()

    @Test
    fun theHoldTextAndButtonShareAColumnOutsideTheCodeBox() {
        val boxAt = home.indexOf("if (!holdShown) BoxWithConstraints(Modifier.weight(3f, fill = false)")
        val boxEnd = home.indexOf("if (holdShown) {", boxAt)
        assertTrue(boxAt > 0 && boxEnd > boxAt)
        val inBox = home.substring(boxAt, boxEnd)
        assertFalse("the button is not inside the limited box", inBox.contains("R.string.restore_scan_retry"))
        val block = home.substring(boxEnd, home.indexOf("st.address?.let { a ->", boxEnd))
        assertTrue(block.contains("Column("))
        assertTrue(block.indexOf("R.string.receive_scan_retry") > block.indexOf("Column("))
        assertTrue(block.indexOf("R.string.restore_scan_retry") > block.indexOf("Column("))
        assertTrue(block.contains("verticalScroll(rememberProbedScroll("))
        assertTrue("the hold column takes the weight the code box had", block.contains("weight(3f, fill = false)"))
        assertFalse("no weight 1 share for the hold", block.contains("weight(1f"))
        assertTrue(block.contains("Arrangement.spacedBy("))
        assertFalse("no fixed heights", Regex("\\.height\\(|\\.size\\(|maxLines").containsMatchIn(block))
    }

    @Test
    fun noCodeBoxIsEmittedWhileTheHoldShows() {
        assertTrue(home.contains("if (!holdShown) BoxWithConstraints("))
        assertFalse("the empty hold branch is gone", home.contains("drawn below, outside this height-limited box"))
        val holdAt = home.indexOf("if (holdShown) {")
        val boxAt = home.indexOf("if (!holdShown) BoxWithConstraints(")
        assertTrue("the hold column comes right after the guarded box", boxAt in 1 until holdAt)
    }

    @Test
    fun theCodeBoxNeverDrawsOverItsNeighbours() {
        val boxAt = home.indexOf("if (!holdShown) BoxWithConstraints(")
        val head = home.substring(boxAt, home.indexOf("\n", boxAt))
        assertTrue("the box clips what it draws", head.contains(".clipToBounds()"))
        val block = home.substring(boxAt, home.indexOf("if (vm.qrPayload != null) BatterySaverHint()", boxAt))
        assertFalse("no minimum side that could outgrow the room", block.contains("QrFit.side("))
        assertTrue(block.contains("QrFit.within(full, maxHeight.value)"))
        assertTrue(block.contains("QrFit.within(full - 32f, maxHeight.value - 100f)"))
    }

    @Test
    fun theTorchControlIsWhiteOnADarkScrimInBothThemes() {
        val t = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/QrScanScreen.kt").readText()
        val at = t.indexOf("if (hasFlash) {")
        val block = t.substring(at, t.indexOf("R.string.scan_light_on", at))
        assertTrue(block.contains("Color(0xCC000000)"))
        assertTrue(block.contains("contentColor = androidx.compose.ui.graphics.Color.White"))
        assertFalse("no theme colour over the camera picture", block.contains("MaterialTheme") || block.contains("QuietButton"))
    }

    @Test
    fun theCameraScreensHaveABlackBarAndTheLightButtonSitsBesideCancel() {
        val ui = "src/main/kotlin/io/github/rexstarbsv/simplysats/ui/"
        val t = File(ui + "QrScanScreen.kt").readText()
        assertTrue(t.contains("ScreenScaffold(stringResource(title), onCancel, scroll = false, cameraBar = true)"))
        val row = t.substringAfter("if (hasFlash || onCancel != null) {")
        assertTrue(row.indexOf("QuietButton(stringResource(R.string.cancel), onCancel)") in 0 until row.indexOf("TorchState.toggled"))
        assertTrue(row.contains("Arrangement.SpaceBetween") && row.contains("BorderStroke") && row.contains("TorchIcon"))
        val c = File(ui + "Components.kt").readText().substringAfter("cameraBar: Boolean = false")
        assertTrue(c.contains("containerColor = Color.Black"))
        for (f in listOf("SetupScreens.kt", "SendScreens.kt", "ChangeLevelScreens.kt")) assertTrue(f, File(ui + f).readText().contains("cameraBar ="))
    }
}
