// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The About screen's "Check for a newer version" button: shown, wired to the fixed link, and with no network call (source checks; there is no device here). */
class AboutReleaseSourceTest {
    private val more = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/MoreScreens.kt").readText()
    private val button = more.substringAfter("private fun CheckNewerVersion()").substringBefore("fun AboutScreen(")
    private val about = button + more.substringAfter("fun AboutScreen(").substringBefore("fun NetworkScreen(").substringBefore("val context = LocalContext.current")
    private val folders = listOf("values", "values-de", "values-es", "values-fr", "values-ja", "values-pt", "values-ru", "values-zh-rCN")
    private val keys = listOf("channel_line", "channel_beta", "channel_stable", "check_newer", "check_newer_body", "check_newer_open", "check_newer_copy", "check_newer_copied")

    @Test
    fun aboutShowsTheVersionTheChannelAndTheButton() {
        assertTrue(about.contains("R.string.version_line"))
        assertTrue(about.contains("R.string.channel_line"))
        assertTrue(about.contains("CheckNewerVersion()"))
        assertTrue(button.contains("contentDescription = label"))
    }

    @Test
    fun theDialogHasOpenCopyLinkAndCancelAndNoNetworkLayer() {
        for (id in listOf("check_newer_open", "check_newer_copy", "R.string.cancel")) assertTrue(id, about.contains(id))
        for (w in listOf("Transport", "Http", "Socket", "Tor", "Endpoint", "openConnection", "URL(", "okhttp", "java.net")) assertFalse(w, button.contains(w))
        assertTrue(button.contains("ReleaseLink.actionFor(choice)"))
        assertFalse(button.contains("https://"))
    }

    @Test
    fun everyLocaleHasEveryString() {
        for (f in folders) {
            val xml = File("src/main/res/$f/strings.xml").readText()
            for (k in keys) assertTrue("$f $k", Regex("<string name=\"$k\">[^<]+</string>").containsMatchIn(xml))
        }
    }
}
