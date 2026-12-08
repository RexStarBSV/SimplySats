// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import inkan.SealV3
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class InkanVectorsTest {
    private fun vectors(): Map<String, Any?> {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            val f = File(d, "inkan/src/test/resources/test-vectors/seal-v3-vectors.json")
            if (f.isFile) return JsonReader.parseObject(f.readText())
            d = d.parentFile
        }
        fail("seal-v3-vectors.json not found")
    }

    private fun hex(h: String) = ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun sha256Hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test
    fun `every sampled seal vector is reproduced byte for byte`() {
        @Suppress("UNCHECKED_CAST")
        val sampled = vectors()["sampled"] as List<Map<String, Any?>>
        assertTrue(sampled.size >= 75, "expected the full sampled set, got ${sampled.size}")
        for (v in sampled) {
            val kind = v["kind"] as String
            val f = SealV3.sealFields(hex(v["digest_hex"] as String), kind)
            @Suppress("UNCHECKED_CAST")
            val words = (v["words"] as List<Number>).map { it.toInt() }.toIntArray()
            assertTrue(f.words.contentEquals(words), "words for $kind")
            assertEquals((v["palette_ix"] as Number).toInt(), f.paletteIx, "palette for $kind")
            assertEquals((v["core_pattern"] as Number).toInt(), f.corePattern, "core pattern for $kind")
            val rgb = SealV3.sealRgbFromFields(f.words, f.paletteIx, f.corePattern, kind)
            assertEquals(SealV3.CANVAS * SealV3.CANVAS * 3, rgb.size)
            assertEquals(v["rgb_sha256"], sha256Hex(ByteArray(rgb.size) { rgb[it].toByte() }), "pixels for $kind")
        }
    }
}
