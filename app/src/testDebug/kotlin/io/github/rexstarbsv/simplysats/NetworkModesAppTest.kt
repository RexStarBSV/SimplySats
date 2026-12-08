// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source and resource checks for the network modes (there is no device): what is saved, what starts, and the words. */
class NetworkModesAppTest {
    private val main = File("src/main/kotlin/io/github/rexstarbsv/simplysats")
    private val core = File("../core/src/main/kotlin/io/github/rexstarbsv/simplysats/core")
    private val strings = File("src/main/res/values/strings.xml").readText()

    private fun sources(vararg dirs: File) = dirs.flatMap { d -> d.walkTopDown().filter { it.extension == "kt" }.toList() }

    private fun text(name: String): String {
        val m = Regex("<string name=\"$name\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(strings)
        assertTrue("no string $name", m != null)
        return m!!.groupValues[1].replace("\\'", "'")
    }

    private val newFields = Regex("withoutTor|NetworkMode|NetworkSession|NetworkSettings|NetworkState|GoOnlinePrompt|\\bnet\\.(mode|state)")
    private val writes = Regex(
        "SharedPreferences|getSharedPreferences|PreferenceManager|DataStore|rememberSaveable|onSaveInstanceState|SavedStateHandle|" +
            "SavedStateRegistry|saveable|Bundle\\.put|putBoolean|putString|putInt|openFileOutput|FileOutputStream|\\.writeText|writeBytes|" +
            "VaultFiles|\\.write\\(",
    )

    @Test
    fun noPreferenceSavedStateOrFileWriteMentionsTheNetworkFields() {
        val files = sources(main, core)
        assertTrue(files.size > 100)
        for (f in files) {
            f.readLines().forEachIndexed { i, line ->
                if (writes.containsMatchIn(line) && newFields.containsMatchIn(line)) {
                    throw AssertionError("${f.name}:${i + 1} writes the network state: $line")
                }
            }
        }
        // the files that hold the state use no way to keep anything at all
        for (name in listOf("NetworkSession.kt", "NetworkSettings.kt", "ModeRouteNetwork.kt")) {
            val t = File(core, "net/$name").readText()
            for (banned in listOf("java.io", "SharedPreferences", "Files.", "VaultFiles", "Bundle", "saveable")) {
                assertFalse("$name uses $banned", t.contains(banned))
            }
        }
        // no screen keeps the switch or the mode across a rebuild or a restart
        for (f in sources(main)) {
            val t = f.readText()
            if (newFields.containsMatchIn(t)) assertFalse("${f.name} keeps state with rememberSaveable", t.contains("rememberSaveable"))
        }
        val apps = File("src/main/res/xml/data_extraction_rules.xml").readText()
        assertFalse(apps.contains("network"))
    }

    @Test
    fun theHolderStartsNoTorAndTheSwitchIsOffAtEveryStart() {
        val holder = File(main, "AppHolder.kt").readText()
        assertTrue(holder.contains("NetworkSession(NetworkSettings(store = FileNetworkStore(vaultFiles, deviceSeal)), startOnline = false"))
        val init = holder.substringAfter("    init {").substringBefore("override fun onCleared")
        assertFalse("Tor is started at launch", init.contains("torControl.start()") || init.contains("startTor()") || init.contains("tor.start()"))
        // the only starts of Tor are the control the session drives and the retry that only runs online over Tor
        assertEquals(1, Regex("tor\\.start\\(\\)").findAll(holder).count())
        assertTrue(holder.contains("if (net.mode == NetworkMode.ONLINE_TOR) torControl.start()"))
        // a Tor an earlier holder of this process left running is stopped
        assertTrue(init.contains("torControl.stop()"))
        // every transport asks the session first
        assertTrue(holder.contains("gate = net"))
        assertEquals(2, Regex("gate = net").findAll(holder).count())
    }

    @Test
    fun theBootPanelNoLongerWaitsForTor() {
        val root = File(main, "ui/AppRoot.kt").readText()
        val boot = root.substringAfter("Route.Boot -> {").substringBefore("Route.Unlock ->")
        assertFalse(boot.contains("TorStatus"))
        assertFalse(boot.contains("torStatus"))
        // the panel for the time Tor needs is shown only online over Tor, when it is starting
        assertTrue(root.contains("mode == NetworkMode.ONLINE_TOR && tor == TorStatus.STARTING"))
        assertTrue(root.contains("TorStartingPanel("))
    }

    @Test
    fun theBannerIsOnEveryScreenWhileTheSwitchIsOn() {
        val root = File(main, "ui/AppRoot.kt").readText()
        val outer = root.substringBefore("private fun Screens")
        assertTrue(outer.contains("if (withoutTor) NonTorBanner("))
        assertTrue("one tap back to Tor", outer.contains("net.setWithoutTor(false)"))
    }

    @Test
    fun theWarningAndTheQuestionSayWhatTheOwnerDecided() {
        assertEquals(
            "The servers will see this phone's IP address and can link its addresses together. The phone also looks up each server's " +
                "name itself and sends it in the clear when it connects, so this phone's network and its DNS provider will see the name of " +
                "every server and PayMail host you ask. This lasts until you close the app.",
            text("without_tor_warning"),
        )
        assertTrue(text("go_online_body_direct").contains("DNS provider"))
        assertTrue(text("paymail_direct_warning").contains("DNS provider"))
        assertEquals("Connect without Tor", text("network_without_tor"))
        assertTrue(text("go_online_title") == "Go online?")
        assertTrue(text("go_online_body_direct").contains("IP address"))
        assertEquals("Offline. Last checked %1\$s ago.", text("offline_line_age"))
        assertTrue(text("banner_without_tor").contains("without Tor"))
        for (unit in listOf("seconds", "minutes", "hours", "days")) {
            val p = Regex("<plurals name=\"offline_age_$unit\">(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL).find(strings)
            assertTrue("no plural for $unit", p != null)
            assertTrue(p!!.groupValues[1].contains("quantity=\"one\"") && p.groupValues[1].contains("quantity=\"other\""))
        }
        assertTrue(Regex("<plurals name=\"offline_age_hours\">.*?quantity=\"other\">%1\\\$d hours<", RegexOption.DOT_MATCHES_ALL).containsMatchIn(strings))
    }

    @Test
    fun theNewScreensHaveNoLiteralText() {
        val ui = File(main, "ui/NetworkUi.kt").readText()
        assertFalse(Regex("Text\\(\"").containsMatchIn(ui))
        assertFalse(Regex("(AppButton|QuietButton)\\(\"").containsMatchIn(ui))
    }
}
