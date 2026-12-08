// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.release

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseLinkTest {
    @Test
    fun theUrlIsHttpsToTheReleasesPageAndOnlyThatIsOpenable() {
        assertEquals("https://github.com/RexStarBSV/SimplySats/releases", RELEASES_URL)
        assertTrue(ReleaseLink.mayOpen(RELEASES_URL))
        assertTrue(ReleaseLink.mayOpen("$RELEASES_URL/tag/0.1.0"))
        for (bad in listOf(
            "http://github.com/RexStarBSV/SimplySats/releases",
            "https://github.com.evil.example/RexStarBSV/SimplySats/releases",
            "https://github.com/RexStarBSV/SimplySats/releasesx",
            "https://github.com/RexStarBSV/Other/releases",
            "https://github.com@evil.example/RexStarBSV/SimplySats/releases/x",
            "intent://github.com/RexStarBSV/SimplySats/releases", "",
        )) assertFalse(bad, ReleaseLink.mayOpen(bad))
    }

    @Test
    fun openOnlyReturnsAViewActionAndNeverForABadUrl() {
        assertEquals(ReleaseAction.View(RELEASES_URL), ReleaseLink.actionFor(ReleaseChoice.OPEN))
        assertEquals(ReleaseAction.None, ReleaseLink.actionFor(ReleaseChoice.OPEN, "http://example.com"))
        assertEquals(ReleaseAction.CopyText(RELEASES_URL), ReleaseLink.actionFor(ReleaseChoice.COPY_LINK))
        assertEquals(ReleaseAction.None, ReleaseLink.actionFor(ReleaseChoice.CANCEL))
    }

    @Test
    fun theAboutStateShowsTheVersionTheChannelAndTheButton() {
        val rc = AboutRelease.of("0.1.0-rc1")
        assertEquals("0.1.0-rc1", rc.version)
        assertEquals(ReleaseChannel.BETA, rc.channel)
        assertTrue(rc.hasCheckButton)
        assertEquals(ReleaseChannel.STABLE, AboutRelease.of("0.1.0").channel)
        assertEquals(ReleaseChannel.STABLE, AboutRelease.of("1.2.3").channel)
    }

    @Test
    fun theReleaseLinkFileHasNoNetworkLayer() {
        val src = File("src/main/kotlin/io/github/rexstarbsv/simplysats/core/release/ReleaseLink.kt").readText()
        for (w in listOf("import java.net", "import okhttp", "Http", "Socket", "Transport", "Tor", "URL(", "openConnection")) {
            assertFalse(w, src.contains(w))
        }
    }
}
