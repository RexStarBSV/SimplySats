// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source checks (there is no device) for copying a receiving address (owner ruling 2026-12-15): no dialog, the
 * address comes off the clipboard again, and the screen says so. The decision logic is tested in core's
 * ClipboardClaimTest; this holds the wiring.
 */
class AddressClipboardSourceTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")
    private val root = File(ui, "AppRoot.kt").readText()
    private val clip = File(ui, "AddressClipboard.kt").readText()
    private val activity = File("src/main/kotlin/io/github/rexstarbsv/simplysats/MainActivity.kt").readText()

    @Test
    fun bothAddressCopiesGoThroughTheClearingClipboard() {
        assertTrue(root.contains("val copyAddress: (String) -> Unit = { AddressClipboard.copy(context, it) }"))
        assertTrue("Home's receive copy", root.contains("onCopy = copyAddress,"))
        assertTrue("the address screen's copy", root.contains("AddressScreen(entry, { nav.back() }, copyAddress, {"))
    }

    @Test
    fun theXpubAndTxidCopiesClearToo() {
        assertTrue(root.contains("val copy: (String) -> Unit = { AddressClipboard.copy(context, it, CopyKind.PRIVATE) }"))
        assertTrue(root.contains("XpubScreen(holder.scoped(route, \"xpub\") { XpubViewModel(services) }, { nav.back() }, copy)"))
        assertTrue(root.contains("HistoryScreen(vm, { nav.back() }, copy, holder.addressBook)"))
        assertFalse("the old non-clearing helper is gone", root.contains("copyToClipboard"))
    }

    @Test
    fun theClipboardsContentIsNeverRead() {
        // Only the description, where our marker is. Reading content would read another app's clip, and
        // Android 12+ would tell the owner this app read the clipboard.
        assertFalse(clip.contains("primaryClip?") || clip.contains(".primaryClip.") || clip.contains("getPrimaryClip()"))
        assertTrue(clip.contains("primaryClipDescription"))
        assertTrue(clip.contains("android.content.extra.IS_SENSITIVE"))
    }

    @Test
    fun theSweepRunsWhileInFrontAndWhenFocusReturns() {
        assertTrue(activity.contains("override fun onWindowFocusChanged(hasFocus: Boolean)"))
        assertTrue(activity.contains("if (hasFocus) AddressClipboard.sweep(this)"))
        assertTrue(activity.contains("clipTimer.postDelayed(clipSweep, CLIP_SWEEP_MS)"))
        assertTrue("the timer stops when the app leaves the front", activity.contains("override fun onPause() {\n        clipTimer.removeCallbacks(clipSweep)"))
    }

    @Test
    fun theScreenSaysSoAndTheNoticeIsMounted() {
        assertTrue(root.contains("AddressCopiedNotice(Modifier.align(Alignment.BottomCenter))"))
        val en = File("src/main/res/values/strings.xml").readText()
        val line = Regex("<string name=\"address_copied_clears\">([^<]*)</string>").find(en)!!.groupValues[1]
        // What Android allows: no clear while you are away. The words must not promise one.
        assertTrue(line.contains("about two minutes"))
        assertTrue(line.contains("when you come back"))
        assertFalse("never a fixed promise in seconds", Regex("\\d+ ?(s|sec|seconds)\\b").containsMatchIn(line))
        assertEquals(1, Regex("name=\"address_copy_refused\"").findAll(en).count())
    }

    @Test
    fun aCopyOutlivesTheProcessAndTheNoticeNeitherRepeatsNorBlocksTouches() {
        val clip = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/AddressClipboard.kt").readText()
        assertTrue(clip.contains("putLong(COPIED_AT_KEY, System.currentTimeMillis())"))
        assertTrue(clip.contains("if (!looked && !claim.holding) adoptLeftBehind(m, now)"))
        assertTrue(clip.substringAfter("private fun adoptLeftBehind(").substringBefore("private fun manager(").contains("primaryClipDescription ?: return"))
        val notice = clip.substringAfter("fun AddressCopiedNotice(")
        assertTrue(notice.contains("AddressClipboard.lastCopyAt"))
        assertFalse(notice.contains("Surface("))
    }
}
