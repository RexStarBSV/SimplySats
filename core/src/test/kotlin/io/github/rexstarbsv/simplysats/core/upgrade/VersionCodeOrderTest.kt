// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.upgrade

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Android installs an update only over a lower versionCode, and refuses a downgrade. The code is one literal in
 * app/build.gradle.kts; releases/version-codes.txt lists every released one. Bumping the version without a new line, or with a
 * code that is not higher, fails here.
 */
class VersionCodeOrderTest {
    private fun root(): File {
        var d: File? = File("").absoluteFile
        while (d != null) {
            if (File(d, "app/build.gradle.kts").isFile) return d
            d = d.parentFile
        }
        fail("repository root not found")
    }

    private class Entry(val name: String, val code: Int)

    private fun released(): List<Entry> = File(root(), "releases/version-codes.txt").readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { l -> l.trim().split(Regex("\\s+")).let { assertEquals(2, it.size, l); Entry(it[0], it[1].toInt()) } }

    /** 0.1.0-rc1 sorts below 0.1.0, and rc2 above rc1. */
    private fun key(name: String): List<Int> {
        val m = Regex("(\\d+)\\.(\\d+)\\.(\\d+)(?:-rc(\\d+))?").matchEntire(name) ?: fail("version name $name")
        val (a, b, c) = m.destructured
        return listOf(a.toInt(), b.toInt(), c.toInt(), m.groupValues[4].takeIf { it.isNotEmpty() }?.toInt() ?: Int.MAX_VALUE)
    }

    private fun compare(x: String, y: String): Int {
        val a = key(x); val b = key(y)
        for (i in a.indices) if (a[i] != b[i]) return a[i].compareTo(b[i])
        return 0
    }

    private fun gradle(): Entry {
        val text = File(root(), "app/build.gradle.kts").readText()
        val code = Regex("""(?m)^\s*versionCode\s*=\s*(\d+)\s*$""").findAll(text).toList()
        val name = Regex("""(?m)^\s*versionName\s*=\s*"([^"]+)"\s*$""").findAll(text).toList()
        assertEquals(1, code.size, "versionCode is defined once, as a plain integer")
        assertEquals(1, name.size, "versionName is defined once, as a plain string")
        assertTrue(!text.contains("versionCodeOverride") && !text.contains("splits {"), "no per-ABI code that could order two files differently")
        return Entry(name[0].groupValues[1], code[0].groupValues[1].toInt())
    }

    @Test
    fun `released codes strictly increase with the version order`() {
        val r = released()
        assertTrue(r.isNotEmpty())
        for ((a, b) in r.zipWithNext()) {
            assertTrue(b.code > a.code, "${b.name} (${b.code}) must have a higher code than ${a.name} (${a.code})")
            assertTrue(compare(b.name, a.name) > 0, "${b.name} must be a later version than ${a.name}")
        }
        assertEquals(r.size, r.map { it.name }.toSet().size)
        assertTrue(r.all { it.code >= 1 })
    }

    @Test
    fun `the build file is the last release line, or a later release with a higher code`() {
        val r = released().last()
        val g = gradle()
        if (g.name == r.name) assertEquals(r.code, g.code, "a released version keeps its code")
        else {
            assertTrue(compare(g.name, r.name) > 0, "${g.name} is not later than the last release ${r.name}")
            assertTrue(g.code > r.code, "${g.name} needs a versionCode above ${r.code}; add its line to releases/version-codes.txt when it is released")
        }
    }
}

/** The frozen rc1 files have not changed: a change needs a dated ledger line with the new hash. */
class Rc1FixtureLedgerTest {
    @Test
    fun `the rc1 fixture files match their latest ledger line`() {
        val ledger = io.github.rexstarbsv.simplysats.core.GoldFiles.text("FORMAT-LEDGER.md")
        for (name in listOf("rc1-device.json", "rc1-backup.age")) {
            val rows = ledger.lines().filter { it.startsWith("| `g12-upgrade/$name`") }
            assertTrue(rows.isNotEmpty(), "$name has no ledger line")
            val want = rows.last().split("|")[2].trim().trim('`')
            val got = io.github.rexstarbsv.simplysats.core.Hex.encode(java.security.MessageDigest.getInstance("SHA-256").digest(File(Rc1Fixture.dir(), name).readBytes()))
            assertEquals(want, got, "$name changed since its latest ledger line; a change needs a dated decision")
        }
        assertTrue(File(Rc1Fixture.dir(), "README.md").isFile)
    }
}
