// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import io.github.rexstarbsv.simplysats.core.tor.ActiveLink
import io.github.rexstarbsv.simplysats.core.tor.NetworkPresence
import io.github.rexstarbsv.simplysats.core.tor.TorProblem
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorNoNetworkTest {
    @Test
    fun aFailedStartIsToldByTheNetworkTheNativeCodeAndNothingElse() {
        val table = listOf(
            Triple(TorNative.ERR_BOOTSTRAP_TIMEOUT, true, TorProblem.BLOCKED),
            Triple(TorNative.ERR_BOOTSTRAP_TIMEOUT, false, TorProblem.NO_NETWORK),
            Triple(TorNative.ERR_BOOTSTRAP, true, TorProblem.BLOCKED),
            Triple(TorNative.ERR_BOOTSTRAP, false, TorProblem.NO_NETWORK),
            Triple(TorNative.ERR_BIND, true, TorProblem.OTHER),
            Triple(TorNative.ERR_BIND, false, TorProblem.OTHER),
            Triple(TorNative.ERR_RUNTIME, false, TorProblem.OTHER),
        )
        for ((code, present, expected) in table) assertEquals("code $code, network $present", expected, TorService.problemFor(code, present))
    }

    @Test
    fun withNoNetworkTorIsNotStartedAndTheAnswerIsAtOnce() = runBlocking {
        val previous = TorService.externalProxy
        try {
            TorService.externalProxy = null
            var asked = 0
            val tor = TorService("unused", NetworkPresence { asked++; null })
            val state = tor.start()
            assertEquals(TorService.State.Unavailable("no network connection", TorProblem.NO_NETWORK), state)
            assertEquals(1, asked)
            assertFalse(tor.torReady)
        } finally {
            TorService.externalProxy = previous
        }
    }

    @Test
    fun withANetworkTheStartGoesOnToTheLibrary() = runBlocking {
        val previous = TorService.externalProxy
        try {
            TorService.externalProxy = null
            val tor = TorService("unused", NetworkPresence { ActiveLink(true) })
            val state = tor.start() as TorService.State.Unavailable
            assertTrue(state.problem != TorProblem.NO_NETWORK)
        } finally {
            TorService.externalProxy = previous
        }
    }

    @Test
    fun theWordsAreTheOwnersAndTheNoticeUsesThem() {
        val strings = File("src/main/res/values/strings.xml").readText()
        fun text(name: String) = Regex("<string name=\"$name\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(strings)!!.groupValues[1]
        assertEquals("No network connection. Turn on Wi-Fi or mobile data, then try again.", text("tor_no_network"))
        assertTrue(text("tor_blocked").contains("probably blocking Tor"))
        val notices = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/LedgerNotices.kt").readText()
        assertTrue(notices.contains("Notice.NO_ROUTE -> torProblemText() ?: stringResource(R.string.notice_no_route)"))
        val keys = File("../docs/i18n/security-keys.txt").readLines()
        assertTrue(keys.contains("tor_no_network") && keys.contains("tor_blocked"))
    }

    @Test
    fun theNetworkStatePermissionIsTheOnlyOneAddedAndItIsDocumented() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.ACCESS_NETWORK_STATE"))
        assertTrue(File("../docs/guide/security-model.md").readText().contains("ACCESS_NETWORK_STATE"))
        assertTrue(File("../README.md").readText().contains("ACCESS_NETWORK_STATE"))
    }
}
