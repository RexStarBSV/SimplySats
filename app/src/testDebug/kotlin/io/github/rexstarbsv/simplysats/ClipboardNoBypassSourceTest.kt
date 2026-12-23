// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner ruling 2026-12-19: every copy in the app comes off the clipboard again. This walks all main sources and
 * fails if any file other than AddressClipboard.kt writes to the clipboard, so a new copy action cannot skip the helper.
 */
class ClipboardNoBypassSourceTest {
    private val main = File("src/main/kotlin")
    private val helper = "AddressClipboard.kt"
    private val sources = main.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test
    fun onlyTheHelperWritesToTheClipboard() {
        assertTrue(sources.size > 50)
        val banned = listOf("setPrimaryClip", "ClipData.newPlainText", "clipboard.setText", "setText(AnnotatedString", "CLIPBOARD_SERVICE",
            "setClipEntry", "getSystemService(ClipboardManager::class.java)", "ClipData(")
        for (f in sources.filter { it.name != helper }) {
            val text = f.readText()
            for (b in banned) assertFalse("${f.name} bypasses the clearing helper with $b", text.contains(b))
        }
    }

    @Test
    fun everyCopyCallUsesTheHelperWithAKind() {
        val users = sources.filter { it.name != helper && it.readText().contains("AddressClipboard.copy(") }.map { it.name }.toSet()
        assertEquals(setOf("AppRoot.kt", "BridgeScreens.kt", "CopyActions.kt", "MoreScreens.kt", "SealSheet.kt"), users)
    }

    @Test
    fun theHelperClearsAndMarksSensitive() {
        val h = sources.first { it.name == helper }.readText()
        assertTrue(h.contains("enum class CopyKind"))
        assertTrue(h.contains("if (kind.sensitive) putBoolean(SENSITIVE_KEY, true)"))
        assertTrue(h.contains("android.content.extra.IS_SENSITIVE"))
        assertTrue("only a clip still carrying our marker is cleared", h.contains("claim.check(now, current) != ClipboardClaim.Action.CLEAR"))
        assertTrue(h.contains("explorer lookup's \"Copy full ID\""))
    }

    @Test
    fun everyCopyNoticeSaysItComesOffInAllLocales() {
        val res = File("src/main/res")
        val dirs = res.listFiles { f -> f.name.startsWith("values") && File(f, "strings.xml").exists() }!!
        assertEquals(8, dirs.size)
        for (d in dirs) {
            val s = File(d, "strings.xml").readText()
            for (k in listOf("copied_clears", "copy_refused", "address_copied_clears")) assertTrue("${d.name} $k", s.contains("name=\"$k\""))
        }
        val en = File(res, "values/strings.xml").readText()
        assertTrue(Regex("<string name=\"copied_clears\">[^<]*about two minutes").containsMatchIn(en))
    }
}
