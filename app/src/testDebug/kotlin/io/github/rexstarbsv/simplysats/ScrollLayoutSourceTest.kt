// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source checks for the scrolling rules: the main button of a screen is pinned, dialogs scroll, and the pinned area can never take the screen. */
class ScrollLayoutSourceTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")

    private fun text(name: String) = File(ui, name).readText()

    @Test
    fun thePinnedAreaIsCappedScrollsAndStartsAtItsButton() {
        val comp = text("Components.kt")
        assertTrue(comp.contains("fun PinnedBottom("))
        assertTrue(comp.contains("PinnedHost(pinned)"))
        val host = comp.substringAfter("private fun PinnedHost(").substringBefore("fun CenteredScroll(")
        assertTrue("the buttons area scrolls when it is tall", host.contains(".verticalScroll(scroll)"))
        assertFalse("and opens at its top, so a warning above a button is read first", host.contains("reverseScrolling"))
        assertTrue("with a fade while there is more below", host.contains("scroll.canScrollForward"))
        assertTrue("and is never more than half the room", host.contains("atMostHalf()") && host.contains("constraints.maxHeight / 2"))
        // the content gets the room that is left: it is the weighted part and the pinned area is measured outside it
        val scaffold = comp.substringAfter("fun ScreenScaffold(").substringBefore("fun AppButton(")
        assertTrue(scaffold.contains("modifier.weight(1f)") && scaffold.indexOf("PinnedHost(pinned)") > scaffold.indexOf("modifier.weight(1f)"))
        assertTrue(scaffold.contains("measured.verticalScroll(scrollState)"))
    }

    @Test
    fun theTextsStayReadable() {
        val comp = text("Components.kt")
        assertTrue(comp.contains("fontSize = 15.sp, lineHeight = 21.sp"))
        assertTrue(comp.contains("fontSize = 13.sp, lineHeight = 18.sp"))
        assertTrue(comp.contains("fontSize = 22.sp, lineHeight = 28.sp"))
        // money, key and word text keeps its size: the theme's body stays 16 sp, the money balance stays 32 sp
        val theme = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/theme/Theme.kt").readText()
        assertTrue(theme.contains("bodyLarge = TextStyle(fontFamily = Fonts, fontWeight = FontWeight.Normal, fontSize = 16.sp"))
        assertTrue(theme.contains("headlineLarge = TextStyle(fontFamily = Fonts, fontWeight = FontWeight.Bold, fontSize = 32.sp"))
    }

    /** The ids of the buttons in [file] that are not inside a PinnedBottom block, by the first line of the call. */
    private fun unpinned(file: String): List<String> {
        val t = text(file)
        val out = ArrayList<String>()
        val stack = ArrayList<Boolean>()
        for (m in Regex("""\{|\}|\b(?:AppButton|DangerButton)\(""").findAll(t)) {
            when (m.value) {
                "{" -> stack.add(t.substring(maxOf(0, m.range.first - 20), m.range.first).trimEnd().endsWith("PinnedBottom"))
                "}" -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                else -> {
                    val lineStart = t.lastIndexOf('\n', m.range.first) + 1
                    if ("fun " in t.substring(lineStart, m.range.first)) continue
                    if (stack.none { it }) {
                        val call = t.substring(m.range.first, minOf(t.length, m.range.first + 160))
                        out.add(Regex("""R\.string\.(\w+)|paperName""").find(call)?.value ?: call.take(40))
                    }
                }
            }
        }
        return out
    }

    @Test
    fun everyScreenButtonIsPinnedExceptTheListedOnes() {
        // each of these stays in the flow of its page, for the reason given
        val kept = mapOf(
            "BridgeScreens.kt" to listOf("R.string.bridge_add"), // beside its field in a settings section
            "ServersScreens.kt" to listOf("R.string.servers_add"), // beside its fields in a settings section
            "Components.kt" to listOf("R.string.apply"), // inside a dialog
            "HomeScreen.kt" to listOf("R.string.go_online"), // the Home footer bar, which is fixed already
            "PdfScreens.kt" to listOf("paperName"), // the paper choice, two small toggles
            "QrScanScreen.kt" to listOf("R.string.scan_allow", "R.string.scan_allow"), // camera pages that do not scroll
            "SealSheet.kt" to listOf("R.string.close", "R.string.seal_copy_code", "R.string.seal_open_checker", "R.string.seal_save_image", "R.string.seal_share_image"), // a bottom sheet and a small dialog
            "SendScreens.kt" to listOf("R.string.paper_new_wallet"), // inside the card that offers it
            "UnreadableScreens.kt" to listOf("R.string.cannot_open_erase_go"), // inside a dialog
        )
        for (f in ui.listFiles { x -> x.extension == "kt" }!!.sortedBy { it.name }) {
            val expected = kept[f.name].orEmpty()
            val actual = unpinned(f.name)
            // composables that are only called from inside a PinnedBottom block elsewhere
            val inside = when (f.name) {
                "PrintScreen.kt" -> listOf("R.string.print_button")
                "SetupScreens.kt" -> listOf("R.string.setup_use_watch", "R.string.setup_file_restore")
                else -> emptyList()
            }
            assertEquals("unpinned buttons in ${f.name}", expected.sorted(), (actual - inside.toSet()).sorted())
        }
    }

    @Test
    fun theScreensThatHaveAMainActionPinIt() {
        val minimum = mapOf(
            "SweepScreens.kt" to 8, "SetupScreens.kt" to 14, "BackupFileScreens.kt" to 15, "MoreScreens.kt" to 3,
            "PrintScreen.kt" to 5, "SendScreens.kt" to 6, "ChangeLevelScreens.kt" to 7, "NetworkUi.kt" to 2,
            "UnlockScreen.kt" to 1, "BootScreen.kt" to 1, "AddressScreens.kt" to 3, "SignerScreens.kt" to 3,
        )
        for ((name, n) in minimum) {
            val count = Regex("PinnedBottom \\{").findAll(text(name)).count()
            assertTrue("$name pins ${n} blocks, has $count", count >= n)
        }
    }

    @Test
    fun noPinnedBlockIsInsideADialog() {
        for (f in ui.listFiles { x -> x.extension == "kt" }!!) {
            val t = f.readText()
            var from = 0
            while (true) {
                val i = t.indexOf("AlertDialog(", from)
                if (i < 0) break
                var depth = 0
                var end = i
                for (k in i until t.length) {
                    if (t[k] == '(') depth++
                    if (t[k] == ')') { depth--; if (depth == 0) { end = k; break } }
                }
                assertFalse("${f.name} pins inside a dialog", t.substring(i, end).contains("PinnedBottom"))
                from = i + 1
            }
        }
    }

    @Test
    fun aLaterPinnedBlockTakesTheBarAndTheEarlierOneComesBack() {
        val slot = text("Components.kt").substringAfter("class PinnedSlot {").substringBefore("/** The scrolling part")
        assertTrue(slot.contains("entries.lastOrNull()"))
        assertTrue(slot.contains("fun remove(key: Any)"))
    }

    @Test
    fun theTextOfEveryDialogScrollsWhenItIsLong() {
        val plain = Regex("""^\s+text = \{ Text\(""", RegexOption.MULTILINE)
        for (f in ui.listFiles { x -> x.extension == "kt" }!!) {
            val t = f.readText()
            if (!t.contains("AlertDialog(")) continue
            assertFalse("${f.name} has a dialog text that cannot scroll", plain.containsMatchIn(t))
        }
        assertTrue(text("Components.kt").contains("fun DialogColumn("))
    }

    @Test
    fun theScreensWithNoTopBarScrollAndTheLockButtonIsPinned() {
        assertTrue(text("UnlockScreen.kt").contains("CenteredScroll("))
        assertTrue(text("BootScreen.kt").contains("CenteredScroll {"))
        assertTrue(text("NetworkUi.kt").contains("CenteredScroll {"))
        assertTrue(text("Components.kt").contains("heightIn(min = min).verticalScroll"))
    }
}
