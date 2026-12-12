// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source checks for the screens, which cannot be run without a device: every seal can be tapped, every start panel has the icon. */
class SealTapTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")

    @Test
    fun everySealOnScreenGoesThroughTheTappableView() {
        val users = ui.listFiles { f -> f.extension == "kt" }!!.filter { it.name != "Components.kt" && it.name != "SealSheet.kt" }
        assertTrue(users.isNotEmpty())
        for (f in users) {
            val text = f.readText()
            assertTrue("${f.name} draws a seal without the tap to enlarge", !text.contains("SealPicture(") && !text.contains("sealImage("))
        }
        val components = File(ui, "Components.kt").readText()
        assertTrue(components.contains("fun SealView(") && components.contains("clickable(onClickLabel = label, role = Role.Button)") && components.contains("host(SealDetails(seal, subject, generic)) else open = true"))
        assertTrue(components.contains("SealSheet(SealDetails(seal, subject, generic))"))
    }

    @Test
    fun theSheetShowsKindCodeAnchorOriginAndHowToCompare() {
        val sheet = File(ui, "SealSheet.kt").readText()
        val parts = listOf(
            "roleName(details)", "details.shortCode", "details.anchorGroups", "originText(details)", "R.string.seal_compare",
            "details.kind", "details.cells", "details.data", "R.string.seal_recreate_body", "R.string.seal_open_checker", "details.checkerPrefill",
        )
        for (part in parts) {
            assertTrue("sheet lacks $part", sheet.contains(part))
        }
        val strings = File("src/main/res/values/strings.xml").readText()
        for (kind in listOf("wallet", "address", "signer", "release")) assertTrue(strings.contains("name=\"seal_kind_$kind\""))
    }

    @Test
    fun theCheckerOpensFromTheSheetOnlyWhereItsRouteIsOpen() {
        val root = File(ui, "AppRoot.kt").readText()
        assertTrue(root.contains("LocalCheckerOpener provides openChecker"))
        assertTrue(root.contains("holder.canOpenChecker()") && root.contains("route != Route.InkanChecker"))
        val session = File("src/main/kotlin/io/github/rexstarbsv/simplysats/AppSession.kt").readText()
        assertTrue(session.contains("fun openChecker(p: CheckerPrefill): Boolean"))
        assertTrue(session.contains("if (!canOpenChecker()) return false"))
    }

    @Test
    fun everyBootPanelShowsTheIcon() {
        val boot = File(ui, "BootScreen.kt").readText()
        // the animated start and the static error panels both draw it
        assertTrue(boot.contains("StartupIcon(frame, colors"))
        assertTrue(boot.contains("StartupIcon(StartupTimeline.FINAL, colors"))
        for (id in listOf("boot_storage", "boot_damaged", "boot_tor", "boot_tor_starting")) assertTrue(boot.contains("R.string.$id"))
    }
}
