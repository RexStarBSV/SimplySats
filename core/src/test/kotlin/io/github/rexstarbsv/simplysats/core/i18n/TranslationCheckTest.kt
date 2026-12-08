// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.i18n

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TranslationCheckTest {
    private val english = """
        <?xml version="1.0" encoding="utf-8"?>
        <resources>
            <string name="app_name" translatable="false">SimplySats</string>
            <string name="hello">Send %1${'$'}s sats over Tor to %2${'$'}d wallets, 100%% sure. Say \"yes\".</string>
            <string name="plain">It\'s fine.</string>
            <plurals name="n">
                <item quantity="one">%1${'$'}d coin</item>
                <item quantity="other">%1${'$'}d coins</item>
            </plurals>
        </resources>
    """.trimIndent()

    private val good = """
        <?xml version="1.0" encoding="utf-8"?>
        <resources>
            <string name="hello">Sende %1${'$'}s sats ueber Tor an %2${'$'}d Wallets, zu 100%% sicher. Sage \"ja\".</string>
            <string name="plain">Alles gut.</string>
            <plurals name="n">
                <item quantity="one">%1${'$'}d Coin</item>
                <item quantity="other">%1${'$'}d Coins</item>
            </plurals>
        </resources>
    """.trimIndent()

    private fun problems(translation: String) = TranslationCheck.check("de", english, translation)

    @Test
    fun aGoodTranslationPasses() {
        assertEquals(emptyList(), problems(good))
    }

    @Test
    fun aBrokenPlaceholderFails() {
        val bad = good.replace("%2${'$'}d", "%2${'$'}s")
        assertTrue(problems(bad).any { "placeholders" in it }, problems(bad).toString())
        val lost = good.replace(" %1${'$'}s", "")
        assertTrue(problems(lost).any { "placeholders" in it })
        val percent = good.replace("100%%", "100%")
        assertTrue(problems(percent).isNotEmpty())
    }

    @Test
    fun aMissingKeyFails() {
        val bad = good.replace(Regex("<string name=\"plain\">.*</string>\\n"), "")
        assertTrue(problems(bad).any { "plain: missing" in it }, problems(bad).toString())
    }

    @Test
    fun anEmDashFails() {
        val bad = good.replace("Alles gut.", "Alles ${0x2014.toChar()} gut.")
        assertTrue(problems(bad).any { "em dash" in it })
    }

    @Test
    fun anExtraKeyAnEmptyValueAndACopiedFixedStringFail() {
        assertTrue(problems(good.replace("</resources>", "<string name=\"more\">x</string></resources>")).any { "not in the English" in it })
        assertTrue(problems(good.replace("Alles gut.", " ")).any { "empty value" in it })
        assertTrue(problems(good.replace("<string name=\"plain\"", "<string name=\"app_name\">SimplySats</string><string name=\"plain\"")).any { "not translatable" in it })
    }

    @Test
    fun aLostProtectedTermOrQuoteFails() {
        assertTrue(problems(good.replace("Tor", "Zwiebel")).any { "\"Tor\"" in it })
        assertTrue(problems(good.replace("sats", "Sats")).any { "\"sats\"" in it })
        assertTrue(problems(good.replace("\\\"ja\\\"", "ja")).any { "escaped quotes" in it })
        assertTrue(problems(good.replace("Alles gut.", "Es ist's gut.")).any { "apostrophe" in it })
    }

    @Test
    fun aPluralNeedsItsQuantities() {
        assertTrue(problems(good.replace(Regex("<item quantity=\"one\">.*</item>\\n"), "")).any { "fewer" in it })
    }

    @Test
    fun theRealTranslationsPass() {
        val problems = TranslationCheck.checkAll(File("../app/src/main/res"))
        assertEquals(emptyList(), problems.take(30))
    }
}
