// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.model.Seal
import java.io.File
import java.security.MessageDigest

/**
 * The picture hashes of gold/g11-sheet-page.json: the SHA-256 of the 128 by 128 by 3 pixels the Inkan engine draws for the
 * page seal of each anchor in the file. `gradle :core:writeG11Pixels` writes a map from anchor to hash, which
 * gold/generators/gen_g11_sheet_page.py reads as its second step. The test compares every hash in the file with the engine.
 */
object G11Pixels {
    fun hash(anchor: String): String {
        val px = InkanSealProvider.rgb(Seal(PageSeals.KIND, anchor))
        return Hex.encode(MessageDigest.getInstance("SHA-256").digest(px.map { it.toByte() }.toByteArray()))
    }

    @Suppress("UNCHECKED_CAST")
    fun anchors(root: Map<String, Any?>): List<Map<String, Any?>> =
        (root["prints"] as List<Map<String, Any?>>).flatMap { it["pages"] as List<Map<String, Any?>> } +
            (root["extra_pages"] as List<Map<String, Any?>>) + (root["receive_cards"] as List<Map<String, Any?>>)

    @JvmStatic
    fun main(args: Array<String>) {
        val root = JsonReader.parseObject(File(PrintFixtures.goldDir(), "g11-sheet-page.json").readText(Charsets.UTF_8))
        val map = anchors(root).map { it["anchor"] as String }.distinct().joinToString(",\n", "{\n", "\n}\n") { "\"$it\": \"${hash(it)}\"" }
        File(args[0]).writeText(map, Charsets.UTF_8)
    }
}
