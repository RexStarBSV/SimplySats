// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The restore progress line: its words, and that the screen reads the scan's counters every few seconds. */
class ScanProgressSourceTest {
    private fun plural(file: String, name: String): Map<String, String> {
        val text = File(file).readText()
        val block = Regex("<plurals name=\"$name\">(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL).find(text)!!.groupValues[1]
        return Regex("<item quantity=\"([a-z]+)\">(.*?)</item>").findAll(block).associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun theEnglishLineIsCheckedAddressesAndTime() {
        val one = plural("src/main/res/values/strings.xml", "restore_scan_progress")
        assertEquals("Checked %1\$d addresses, %2\$s", one["other"])
        assertEquals("Checked %1\$d address, %2\$s", one["one"])
        val split = plural("src/main/res/values/strings.xml", "restore_scan_progress_split")
        assertEquals("Checked %1\$d addresses (%2\$d receive, %3\$d change), %4\$s", split["other"])
    }

    @Test
    fun everyLanguageHasBothLines() {
        for (dir in listOf("values-de", "values-es", "values-fr", "values-ja", "values-pt", "values-ru", "values-zh-rCN")) {
            for (name in listOf("restore_scan_progress", "restore_scan_progress_split")) {
                val items = plural("src/main/res/$dir/strings.xml", name)
                assertTrue("$dir/$name", items.containsKey("other"))
            }
        }
    }

    @Test
    fun theRestoreScreenReadsTheCountersEveryFewSecondsAndKeepsItsChoices() {
        val screen = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/SetupScreens.kt").readText()
        val scan = screen.substringAfter("private fun RestoreScan(").substringBefore("private fun RestoreFile(")
        assertTrue(scan.contains("vm.refreshScanProgress()"))
        assertTrue(scan.contains("SCAN_PROGRESS_MS"))
        assertTrue(scan.contains("restore_scan_retry") && scan.contains("restore_scan_continue"))
        assertTrue(screen.contains("private const val SCAN_PROGRESS_MS = 2_000L"))
    }
}
