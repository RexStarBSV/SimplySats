// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** The README keeps its "BRC standards used" section, and every BRC it lists is used by code in this repository. */
class ReadmeBrcSectionTest {
    private val readme = File("../README.md").readText()

    private val section = readme.substringAfter("\n## BRC standards used\n", "").substringBefore("\n## ")

    @Test
    fun theReadmeKeepsTheHeadingAndItsContentsLink() {
        assertTrue(readme.contains("\n## BRC standards used\n"))
        assertTrue(readme.contains("- [BRC standards used](#brc-standards-used)"))
        assertTrue(section.contains("AUTHORED means"), "the status legend")
    }

    @Test
    fun everyListedBrcIsNamedInTheCodeOfTheRepository() {
        val listed = section.lines().filter { it.startsWith("| BRC-") }
            .map { Regex("""^\| (BRC-\d+)""").find(it)!!.groupValues[1] }
        assertTrue(listed.size >= 8, "the table lists its standards")
        val sources = listOf("../core/src/main", "../app/src/main", "../inkan").flatMap { dir ->
            File(dir).walkTopDown().filter { it.isFile && it.extension in setOf("kt", "md") }.map { it.readText() }.toList()
        }
        for (brc in listed) {
            assertTrue(sources.any { Regex("""$brc\b""").containsMatchIn(it) }, "$brc is in the README table but no source names it")
        }
    }
}
