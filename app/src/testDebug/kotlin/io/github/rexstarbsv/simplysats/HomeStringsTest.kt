// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.core.model.HonestLine
import io.github.rexstarbsv.simplysats.ui.honestLineRes
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Home shows the owner's honest wording for every level. */
class HomeStringsTest {
    private val strings = File("src/main/res/values/strings.xml").readText()

    private fun text(name: String) = Regex("<string name=\"$name\">(.*?)</string>").find(strings)!!.groupValues[1]

    private val ids = mapOf(
        R.string.honest_not_cold to "honest_not_cold",
        R.string.level_two_honest to "level_two_honest",
        R.string.honest_signer to "honest_signer",
        R.string.honest_watch_only to "honest_watch_only",
    )

    private fun line(l: HonestLine) = text(ids.getValue(honestLineRes(l)))

    @Test
    fun theWordingIsTheOwners() {
        assertEquals("Not cold. Anyone who takes over this phone can spend.", line(HonestLine.NOT_COLD))
        assertEquals("This phone cannot spend. To spend you type your words.", line(HonestLine.TYPE_WORDS))
        assertEquals(
            "Spends are signed on your offline device. A phone kept offline keeps your words away from the internet, but it has no secure chip like a dedicated hardware wallet.",
            line(HonestLine.SIGNER),
        )
        assertEquals("This phone cannot spend.", line(HonestLine.WATCH_ONLY))
    }
}
