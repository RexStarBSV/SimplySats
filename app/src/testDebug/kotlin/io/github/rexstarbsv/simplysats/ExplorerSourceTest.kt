// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.app.TorBrowserOpener
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner ruling 2026-12-19: the explorer lookup is opt-in, copies through the clearing helper, and opens only in Tor Browser. */
class ExplorerSourceTest {
    private val main = File("src/main/kotlin/io/github/rexstarbsv/simplysats")
    private val sources = main.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test
    fun torBrowserIsChosenByPackageAndNothingElse() {
        assertEquals("org.torproject.torbrowser", TorBrowserOpener.pick { true })
        assertEquals("org.torproject.torbrowser_alpha", TorBrowserOpener.pick { it.endsWith("_alpha") })
        assertNull(TorBrowserOpener.pick { false })
        val text = File(main, "app/TorBrowserOpener.kt").readText()
        assertTrue(text.contains(".setPackage(pkg)"))
        assertEquals(1, Regex("startActivity\\(").findAll(text).count())
        assertFalse("no chooser", text.contains("createChooser"))
        assertTrue(text.contains(".addCategory(Intent.CATEGORY_BROWSABLE)"))
        assertTrue("any failure to start falls back to Copy address", text.contains("} catch (_: Exception) {"))
        assertFalse(text.contains("catch (_: ActivityNotFoundException)"))
    }

    @Test
    fun onlyTheOpenerAndTheUpdateLinkStartAnotherApp() {
        val users = sources.filter { it.readText().contains("startActivity(") }.map { it.name }.toSet()
        assertEquals(setOf("TorBrowserOpener.kt", "MoreScreens.kt", "BatterySaverHint.kt", "CopyActions.kt"), users)
        val history = File(main, "ui/HistoryScreen.kt").readText()
        assertFalse(history.contains("ACTION_VIEW"))
        assertTrue(history.contains("TorBrowserOpener.open(context, link)"))
    }

    @Test
    fun copyFullIdAndCopyAddressGoThroughTheClearingHelper() {
        val history = File(main, "ui/HistoryScreen.kt").readText()
        assertTrue(history.contains("onCopy(row.txid)"))
        assertTrue(history.contains("onCopy(link)"))
        val root = File(main, "ui/AppRoot.kt").readText()
        assertTrue(root.contains("val copy: (String) -> Unit = { AddressClipboard.copy(context, it, CopyKind.PRIVATE) }"))
        assertTrue(root.contains("HistoryScreen(vm, { nav.back() }, copy, holder.addressBook)"))
        assertFalse(File(main, "ui/ExplorerDialog.kt").readText().contains("AddressClipboard"))
    }

    @Test
    fun theLookupIsOffByDefaultAndTheLinkIsOnlyBuiltWhenOn() {
        val store = File(main, "app/AndroidExplorerStore.kt").readText()
        assertTrue(store.contains("getBoolean(KEY_ON, false)"))
        assertTrue(File("../core/src/main/kotlin/io/github/rexstarbsv/simplysats/core/explorer/ExplorerLink.kt").readText()
            .contains("fun linkFor(txid: String): String? = if (enabled)"))
    }

    @Test
    fun theManifestOnlyLooksForTorBrowser() {
        val m = File("src/main/AndroidManifest.xml").readText()
        assertTrue(m.contains("<package android:name=\"org.torproject.torbrowser\" />"))
        assertEquals(2, Regex("<package android:name=").findAll(m).count())
    }

    @Test
    fun theStringsExistInAllLocales() {
        val res = File("src/main/res")
        val dirs = res.listFiles { f -> f.name.startsWith("values") && File(f, "strings.xml").exists() }!!
        assertEquals(8, dirs.size)
        for (d in dirs) {
            val s = File(d, "strings.xml").readText()
            for (k in listOf("setting_explorer", "explorer_explain", "explorer_open", "explorer_no_tor", "explorer_copy_address", "explorer_turn_on", "explorer_turn_off")) {
                assertTrue("${d.name} $k", s.contains("name=\"$k\""))
            }
            assertTrue("${d.name} says New Identity", Regex("<string name=\"explorer_explain\">[^<]*(New Identity|Neue Identität|Nueva identidad|Nouvelle identité|Nova identidade|Новая личность|新しいアイデンティティ|新身份)").containsMatchIn(s))
            assertTrue("${d.name} tells the lookup opens in Tor Browser", Regex("<string name=\"explorer_explain\">[^<]*Tor Browser").containsMatchIn(s))
        }
    }
}
