// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.ui.markerInView
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The first setup page names the chosen level's notes (its description, the old-phone warning, the radio instructions). At a large
 * text size, in German or in Russian they can reach below the fold, so Next stays off until the line after them has been in view.
 */
class SetupNotesSeenTest {
    private val setup = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/SetupScreens.kt").readText()
    private val options = setup.substringAfter("private fun NewOptions(").substringBefore("private fun DiceHeading(")

    @Test
    fun aMarkerBelowTheFoldIsNotSeenAndOneInViewIsSeen() {
        // the visible part runs from 200 px to 1900 px
        assertFalse(markerInView(1950f, 1, 200f, 1700))
        assertFalse(markerInView(1900f, 2, 200f, 1700))
        assertTrue(markerInView(1899f, 1, 200f, 1700))
        assertTrue("a marker scrolled past the top was seen", markerInView(50f, 1, 200f, 1700))
        assertFalse("a page not measured yet shows nothing", markerInView(10f, 1, 0f, 0))
    }

    @Test
    fun everyLevelEndsItsNotesWithTheMarkerAndNextNeedsIt() {
        assertEquals("one marker after the notes of level 1 and 2, one after the note of level 3", 2, Regex("SeenMarker\\(st\\.level\\)").findAll(options).count())
        assertTrue(options.indexOf("SeenMarker(st.level)") > options.indexOf("LevelTwoRadios(st)"))
        assertTrue(options.contains("var seen by remember(st.level)"))
        assertTrue(options.contains("AppButton(stringResource(R.string.next), { vm.nextFromOptions() }, Modifier.fillMaxWidth(), enabled = seen)"))
        assertTrue("the person is told why Next is off", options.contains("if (!seen) Muted(stringResource(R.string.setup_read_first))"))
        // the notes come before the number of words and the dice, so they are the first thing under the choice
        assertTrue(options.indexOf("SeenMarker(st.level)") < options.indexOf("R.string.setup_words_heading"))
    }

    @Test
    fun largeTextTightensTheSpacingOfEveryPage() {
        val c = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/Components.kt").readText()
        assertTrue(c.contains("val tight = LocalDensity.current.fontScale > 1.15f"))
        assertTrue(c.contains("spacedBy(if (tight) 1.dp else 6.dp)"))
    }
}
