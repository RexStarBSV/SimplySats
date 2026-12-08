// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import inkan.SealV3
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** The Kotlin seal tables are the pinned tables file, and the coverage vectors reproduce byte for byte. */
class InkanTablesTest {
    private fun vectorFile(name: String): File {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            val f = File(d, "inkan/src/test/resources/test-vectors/$name")
            if (f.isFile) return f
            d = d.parentFile
        }
        fail("$name not found")
    }

    private fun json(name: String): Map<String, Any?> = JsonReader.parseObject(vectorFile(name).readText())

    private fun hex(h: String) = ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun sha256Hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun table(name: String): Any? {
        val cls = Class.forName("inkan.SealTables")
        val obj = cls.getField("INSTANCE").get(null)
        val getter = cls.methods.firstOrNull { it.name == "get$name" && it.parameterCount == 0 }
        if (getter != null) return getter.invoke(obj)
        val field = cls.declaredFields.firstOrNull { it.name == name } ?: fail("no table $name")
        field.isAccessible = true
        return field.get(obj)
    }

    private fun ints(v: Any?): List<Int> = (v as List<*>).map { (it as Number).toInt() }

    @Test
    fun `the Kotlin seal tables equal the pinned tables file`() {
        val t = json("seal-v3-tables.json")
        assertEquals((t["CANVAS"] as Number).toInt(), table("CANVAS"))
        assertEquals(ints(t["CORE_PATTERNS"]), (table("CORE_PATTERNS") as IntArray).toList())
        assertEquals(ints(t["ORBIT_REPS"]), (table("ORBIT_REPS") as IntArray).toList())
        assertEquals(ints(t["SELECT_WEIGHTS"]), (table("SELECT_WEIGHTS") as IntArray).toList())
        @Suppress("UNCHECKED_CAST")
        val palette = table("PALETTE") as Array<IntArray>
        assertEquals((t["PALETTE"] as List<*>).map { c -> (c as List<*>).flatMap { ints(it) } }, palette.map { it.toList() })
        @Suppress("UNCHECKED_CAST")
        val kmax = table("KMAX") as Map<Int, Int>
        assertEquals((t["KMAX"] as Map<*, *>).map { it.key.toString().toInt() to (it.value as Number).toInt() }.toMap(), kmax)
        @Suppress("UNCHECKED_CAST")
        val tiers = table("TIER_CELLS") as Map<String, Int>
        assertEquals((t["TIER_CELLS"] as Map<*, *>).map { it.key.toString() to (it.value as Number).toInt() }.toMap(), tiers)
        @Suppress("UNCHECKED_CAST")
        val kinds = table("KINDS") as Map<String, Triple<Int, Int, Int>>
        val fileKinds = (t["KINDS"] as Map<*, *>).map { it.key.toString() to ints(it.value) }.toMap()
        assertEquals(fileKinds.keys, kinds.keys)
        for ((k, v) in fileKinds) assertEquals(v, kinds.getValue(k).toList(), "kind $k")
        @Suppress("UNCHECKED_CAST")
        val rle = table("REGION_RLE") as Map<String, String>
        assertEquals((t["REGION_RLE"] as Map<*, *>).map { it.key.toString() to it.value.toString() }.toMap(), rle)
    }

    @Test
    fun `the tables file is the pinned one`() {
        val t = json("seal-v3-coverage-vectors.json")
        val pinned = t["tables_sha256"] as String
        assertEquals(pinned, sha256Hex(vectorFile("seal-v3-tables.json").readBytes()))
        val tables = json("seal-v3-tables.json")
        assertEquals(3, (tables["SEAL_VERSION"] as Number).toInt())
        assertEquals(3, (t["seal_version"] as Number).toInt())
    }

    @Test
    fun `every coverage vector and second block vector is reproduced byte for byte`() {
        val c = json("seal-v3-coverage-vectors.json")
        for (set in listOf("coverage", "second_block")) {
            @Suppress("UNCHECKED_CAST")
            val list = c[set] as List<Map<String, Any?>>
            assertTrue(list.isNotEmpty(), set)
            for (v in list) {
                val kind = v["kind"] as String
                val f = SealV3.sealFields(hex(v["digest_hex"] as String), kind)
                assertEquals(ints(v["words"]), f.words.toList(), "words for $kind")
                assertEquals((v["palette_ix"] as Number).toInt(), f.paletteIx, "palette for $kind")
                assertEquals((v["core_pattern"] as Number).toInt(), f.corePattern, "core pattern for $kind")
                assertEquals(ints(v["resolve"]), SealV3.resolveKind(kind).toList(), "resolve for $kind")
                val rgb = SealV3.sealRgbFromFields(f.words, f.paletteIx, f.corePattern, kind)
                assertEquals(v["rgb_sha256"], sha256Hex(ByteArray(rgb.size) { rgb[it].toByte() }), "pixels for $kind")
            }
        }
    }
}
