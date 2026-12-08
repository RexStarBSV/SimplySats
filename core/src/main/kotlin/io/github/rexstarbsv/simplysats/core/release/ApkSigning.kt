// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.release

import java.io.File
import java.io.RandomAccessFile

/** Whether an APK carries an APK Signing Block (v2 or later), found the way the platform finds it: from the end of the central directory. */
object ApkSigning {
    private val MAGIC = "APK Sig Block 42".toByteArray(Charsets.ISO_8859_1)

    fun hasSigningBlock(apk: File): Boolean {
        if (!apk.isFile || apk.length() < 22) return false
        RandomAccessFile(apk, "r").use { f ->
            val tail = minOf(apk.length(), 65557L).toInt()
            val buf = ByteArray(tail)
            f.seek(apk.length() - tail)
            f.readFully(buf)
            var eocd = -1
            for (i in tail - 22 downTo 0) {
                if (buf[i] == 0x50.toByte() && buf[i + 1] == 0x4b.toByte() && buf[i + 2] == 0x05.toByte() && buf[i + 3] == 0x06.toByte()) { eocd = i; break }
            }
            if (eocd < 0) return false
            val cd = (0..3).sumOf { (buf[eocd + 16 + it].toLong() and 0xff) shl (8 * it) }
            if (cd < 32 || cd > apk.length()) return false
            val magic = ByteArray(16)
            f.seek(cd - 16)
            f.readFully(magic)
            if (!magic.contentEquals(MAGIC)) return false
            val sizeBytes = ByteArray(8)
            f.seek(cd - 24)
            f.readFully(sizeBytes)
            val size = (0..7).sumOf { (sizeBytes[it].toLong() and 0xff) shl (8 * it) }
            if (size < 24 || size + 8 > cd) return false
            val first = ByteArray(8)
            f.seek(cd - size - 8)
            f.readFully(first)
            return first.contentEquals(sizeBytes)
        }
    }

    /** Why [apk] may not be sealed as a release, or null when it is signed. */
    fun refusal(apk: File): String? = when {
        apk.name.contains("unsigned") -> "${apk.name} is named unsigned: not a release"
        !hasSigningBlock(apk) -> "${apk.name} has no signing block: not a release"
        else -> null
    }
}
