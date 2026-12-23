// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import android.view.MotionEvent
import io.github.rexstarbsv.simplysats.app.ScreenGuard
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The touch decision, the notice rate limit, and source checks (there is no device) that every window is guarded. */
class ScreenGuardTest {
    private val main = File("src/main/kotlin/io/github/rexstarbsv/simplysats")

    @Test
    fun aTouchOnAClearWindowIsKept() {
        assertFalse(ScreenGuard.shouldDrop(0))
    }

    @Test
    fun aTouchOnACoveredWindowIsDropped() {
        assertTrue(ScreenGuard.shouldDrop(MotionEvent.FLAG_WINDOW_IS_OBSCURED))
        assertTrue(ScreenGuard.shouldDrop(MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED, 31))
        assertTrue(ScreenGuard.shouldDrop(MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED, 34))
        assertTrue(ScreenGuard.shouldDrop(MotionEvent.FLAG_WINDOW_IS_OBSCURED, 24))
    }

    @Test
    fun beforeAndroid12ThePartlyCoveredFlagDoesNotDropATouch() {
        for (sdk in listOf(24, 26, 28, 29, 30)) {
            assertFalse("sdk $sdk: the app's own text handles and menus set this flag", ScreenGuard.shouldDrop(MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED, sdk))
            assertTrue("sdk $sdk: a fully covered window still drops", ScreenGuard.shouldDrop(MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED, sdk))
        }
    }

    @Test
    fun otherEventFlagsDoNotDropATouch() {
        assertFalse(ScreenGuard.shouldDrop(0x40000000, 34))
        assertTrue(ScreenGuard.shouldDrop(0x40000000 or MotionEvent.FLAG_WINDOW_IS_OBSCURED, 34))
    }

    @Test
    fun theNoticeIsRateLimited() {
        assertTrue(ScreenGuard.noticeDue(null, 100))
        assertFalse(ScreenGuard.noticeDue(1_000, 1_000 + ScreenGuard.NOTICE_GAP_MS - 1))
        assertTrue(ScreenGuard.noticeDue(1_000, 1_000 + ScreenGuard.NOTICE_GAP_MS))
        assertTrue("a clock that went back does not hold the notice", ScreenGuard.noticeDue(5_000, 10))
    }

    @Test
    fun theManifestAsksForTheOverlayPermission() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.HIDE_OVERLAY_WINDOWS"))
        assertTrue(File("build.gradle.kts").readText().contains("\"android.permission.HIDE_OVERLAY_WINDOWS\""))
    }

    @Test
    fun everyActivityUsesTheGuardedBase() {
        val sources = listOf(main, File("src/debug/kotlin/io/github/rexstarbsv/simplysats")).flatMap { it.walkTopDown().filter { f -> f.extension == "kt" }.toList() }
        val activities = sources.filter { Regex("class \\w+\\s*:\\s*\\w*Activity\\(").containsMatchIn(it.readText()) }
        assertTrue("no activity found", activities.size >= 2)
        for (f in activities) {
            val src = f.readText()
            Regex("class (\\w+)\\s*:\\s*(\\w+)\\(").findAll(src).filter { it.groupValues[2].endsWith("Activity") }.forEach {
                assertTrue("${f.name}: ${it.groupValues[1]} must extend GuardedActivity", it.groupValues[2] == "GuardedActivity" || it.groupValues[1] == "GuardedActivity")
            }
        }
        val base = File(main, "GuardedActivity.kt").readText()
        assertTrue(base.contains("override fun dispatchTouchEvent"))
        assertTrue(base.contains("ScreenGuard.protect(window)"))
    }

    @Test
    fun noScreenOpensAnUnguardedDialogSheetOrMenu() {
        val ui = File(main, "ui")
        for (f in ui.listFiles { x -> x.extension == "kt" && x.name != "GuardedWindows.kt" }!!) {
            val src = f.readText()
            for (bad in listOf("import androidx.compose.material3.AlertDialog", "import androidx.compose.material3.ModalBottomSheet\n",
                "import androidx.compose.material3.DropdownMenu\n", "import androidx.compose.ui.window.Dialog\n", "import androidx.compose.ui.window.Popup")) {
                assertFalse("${f.name} uses the unguarded ${bad.trim()}", src.contains(bad))
            }
            assertFalse("${f.name} calls a material3 dialog directly", src.contains("androidx.compose.material3.AlertDialog("))
        }
        val g = File(ui, "GuardedWindows.kt").readText()
        for (kind in listOf("fun AlertDialog(", "fun Dialog(", "fun ModalBottomSheet(", "fun DropdownMenu(")) assertTrue(kind, g.contains(kind))
        assertEquals(4, Regex("GuardWindow\\(\\)").findAll(g).count() - 1)
        // sheets and menus are popup windows: partly covered touches are dropped by the content itself
        assertTrue(g.contains("pointerInteropFilter { ScreenGuard.dropped(it, ctx) }"))
        assertEquals(2, Regex("Column\\(Modifier\\.(fillMaxWidth\\(\\)\\.)?dropCoveredTouches\\(\\)\\)").findAll(g).count())
    }

    @Test
    fun theNoticeTextExistsInEveryLanguage() {
        val res = File("src/main/res")
        for (dir in listOf("values", "values-de", "values-es", "values-fr", "values-ja", "values-pt", "values-ru", "values-zh-rCN")) {
            assertTrue(dir, File(res, "$dir/strings.xml").readText().contains("name=\"overlay_blocked\""))
        }
        assertTrue(File("../docs/i18n/security-keys.txt").readLines().contains("overlay_blocked"))
    }
}
