// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.release.ApkSigning
import io.github.rexstarbsv.simplysats.core.release.ReleaseSeal
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApkSigningTest {
    private fun le(v: Long, n: Int) = ByteArray(n) { ((v shr (8 * it)) and 0xff).toByte() }

    /** A zip-shaped file: [body], an optional signing block, a one-byte central directory stand-in, an end record. */
    private fun fakeApk(dir: File, name: String, block: Boolean, trailer: ByteArray = ByteArray(0)): File {
        val out = ByteArrayOutputStream()
        out.write("PK-body-".toByteArray())
        out.write(trailer)
        if (block) {
            val pairs = ByteArray(8)
            val size = (pairs.size + 8 + 16).toLong()
            out.write(le(size, 8)); out.write(pairs); out.write(le(size, 8)); out.write("APK Sig Block 42".toByteArray())
        }
        val cd = out.size()
        out.write(byteArrayOf(1, 2, 3))
        val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
        eocd.putInt(0x06054b50).putShort(0).putShort(0).putShort(1).putShort(1).putInt(3).putInt(cd).putShort(0)
        out.write(eocd.array())
        return File(dir, name).apply { writeBytes(out.toByteArray()) }
    }

    @Test
    fun the_signing_block_is_found_from_the_central_directory_not_by_a_text_search() {
        val dir = createTempDir("apksign")
        try {
            assertTrue(ApkSigning.hasSigningBlock(fakeApk(dir, "a.apk", block = true)))
            assertFalse(ApkSigning.hasSigningBlock(fakeApk(dir, "b.apk", block = false)))
            val tricky = fakeApk(dir, "c.apk", block = false, trailer = "APK Sig Block 42".toByteArray())
            assertFalse(ApkSigning.hasSigningBlock(tricky))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sealing_refuses_an_unsigned_apk_and_a_file_named_unsigned() {
        val dir = createTempDir("apksign")
        try {
            val signed = fakeApk(dir, "ok.apk", block = true)
            assertNull(ApkSigning.refusal(signed))
            assertNotNull(ApkSigning.refusal(fakeApk(dir, "plain.apk", block = false)))
            assertNotNull(ApkSigning.refusal(fakeApk(dir, "x-unsigned.apk", block = true)))
            val unsigned = fakeApk(dir, "plain2.apk", block = false)
            assertFailsWith<IllegalStateException> { ReleaseSeal.main(arrayOf(unsigned.path)) }
            assertFalse(File(unsigned.path + ".inkan.json").exists())
            ReleaseSeal.main(arrayOf(signed.path))
            assertEquals(emptyList(), ReleaseSeal.check(signed))
        } finally {
            dir.deleteRecursively()
        }
    }
}
