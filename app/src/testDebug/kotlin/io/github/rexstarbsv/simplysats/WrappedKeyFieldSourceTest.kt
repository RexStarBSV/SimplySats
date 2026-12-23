// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** A key checked against paper shows over several lines, and a scan result never takes focus or opens the keyboard. */
class WrappedKeyFieldSourceTest {
    private fun src(name: String) = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/$name").readText()

    @Test
    fun theSweepKeyAndTheImportWordsWrap() {
        val s = src("SweepScreens.kt")
        assertTrue(s.contains("kind = FieldKind.SECRET_KEY, wrap = true)"))
        assertTrue(s.contains("kind = FieldKind.WORD, wrap = true)"))
    }

    @Test
    fun aWrappedShownFieldIsMultiLineAndStaysMonospaceWithTheHideToggle() {
        val p = src("PrivateField.kt")
        val rules = p.substringAfter("fun EditText.applyPrivateRules(")
        assertTrue(rules.contains("val flow = wrap && !hidden"))
        assertTrue(rules.contains("TYPE_TEXT_FLAG_MULTI_LINE"))
        assertTrue(rules.contains("maxLines = 4"))
        assertTrue("a pasted or typed new line is dropped", rules.contains("replace(\"\\n\", \"\")"))
        assertTrue(p.contains("typeface = if (mono) Typeface.MONOSPACE"))
        assertTrue(p.contains("val toggle = rules.hidden || hideable"))
    }

    @Test
    fun aScanResultOnlyFillsTheKey() {
        val s = src("SweepScreens.kt")
        val scan = s.substringAfter("QrScanScreen(onResult = { vm.setKey(it); scanning = false }")
        assertTrue(scan.isNotEmpty())
        val sweepKey = s.substringAfter("AppField(st.key, a.setKey").substringBefore("\n")
        assertTrue("the key field takes no focus request", !sweepKey.contains("focus ="))
    }
}
