// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The About screen says the project is independent, in every language, and the screen shows the line. */
class AboutIndependenceTest {
    private val res = File("src/main/res")

    private fun text(dir: String): String? =
        Regex("<string name=\"about_independent\">(.*?)</string>").find(File(res, "$dir/strings.xml").readText())?.groupValues?.get(1)

    @Test
    fun englishLineIsExact() {
        assertEquals(
            "SimplySats is an independent project. It is not affiliated with or endorsed by Simply Cash Limited. " +
                "It began from the MIT-licensed SimplyCash source, whose copyright notice is kept.",
            text("values"),
        )
    }

    @Test
    fun everyLanguageHasTheLineAndNamesTheCompany() {
        for (dir in listOf("values-de", "values-es", "values-fr", "values-ja", "values-pt", "values-ru", "values-zh-rCN")) {
            val t = text(dir)
            assertTrue("$dir has no about_independent", t != null && t.contains("Simply Cash Limited") && t.contains("MIT"))
        }
    }

    @Test
    fun theAboutScreenShowsIt() {
        val src = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/MoreScreens.kt").readText()
        assertTrue(src.contains("R.string.about_credit, R.string.about_independent"))
    }
}
