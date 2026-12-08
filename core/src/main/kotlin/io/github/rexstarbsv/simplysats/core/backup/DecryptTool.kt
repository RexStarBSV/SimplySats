// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.Hex
import java.security.MessageDigest

/** Where the decryption tool is written: a folder the user chose. The app implements it over the system folder picker. */
interface ToolFolder {
    /** Creates the file inside the folder (and the folder itself on first use). False when it could not be written. */
    fun write(name: String, bytes: ByteArray): Boolean

    /** The bytes of a file just written, read through the same address, or null. */
    fun read(name: String): ByteArray?

    /** Deletes every file and folder this object created, as far as it can. */
    fun deleteAll()
}

enum class ToolSaveResult { SAVED, WRITE_FAILED, MISMATCH, MISSING }

/**
 * The `simplysats-decrypt` folder: the five age binaries bundled in the app, their licences (age's and those of the Go code compiled into them), a how-to and `SHA256SUMS`.
 * After writing, every file is read back and its SHA-256 compared with `SHA256SUMS` (for the binaries) or with the bytes
 * that were written (for the other files). A difference deletes what was written.
 */
object DecryptTool {
    const val FOLDER = "simplysats-decrypt"
    const val ASSET_DIR = "decrypt"
    const val LICENCE = "AGE-LICENSE.txt"
    const val GO_LICENCES = "GO-LICENSES.txt"
    const val HOWTO = "HOW-TO-OPEN.txt"
    const val SUMS = "SHA256SUMS"
    val BINARIES = listOf("age-darwin-amd64", "age-darwin-arm64", "age-linux-amd64", "age-linux-arm64", "age-windows-amd64.exe")
    val FILES = BINARIES + listOf(LICENCE, GO_LICENCES, HOWTO, SUMS)

    /** `sha256sum` format: 64 hex characters, two spaces, a file name. Null when a line is malformed. */
    fun parseSums(text: String): Map<String, String>? {
        val out = LinkedHashMap<String, String>()
        for (line in text.lines().filter { it.isNotBlank() }) {
            val m = Regex("^([0-9a-f]{64})  ([A-Za-z0-9._-]+)$").matchEntire(line) ?: return null
            out[m.groupValues[2]] = m.groupValues[1]
        }
        return out
    }

    fun sha256(b: ByteArray): String = Hex.encode(MessageDigest.getInstance("SHA-256").digest(b))

    /** [asset] gives the bytes of a bundled file by name, or null. */
    fun save(asset: (String) -> ByteArray?, folder: ToolFolder): ToolSaveResult {
        val files = LinkedHashMap<String, ByteArray>()
        for (n in FILES) files[n] = asset(n) ?: return ToolSaveResult.MISSING
        val sums = parseSums(String(files.getValue(SUMS), Charsets.UTF_8)) ?: return ToolSaveResult.MISSING
        if (!sums.keys.containsAll(BINARIES)) return ToolSaveResult.MISSING
        val expected = files.mapValues { (n, b) -> sums[n] ?: sha256(b) }
        try {
            for ((n, b) in files) if (!folder.write(n, b)) return fail(folder, ToolSaveResult.WRITE_FAILED)
            for ((n, want) in expected) {
                val back = folder.read(n) ?: return fail(folder, ToolSaveResult.MISMATCH)
                if (sha256(back) != want) return fail(folder, ToolSaveResult.MISMATCH)
            }
        } catch (e: Exception) {
            return fail(folder, ToolSaveResult.WRITE_FAILED)
        }
        return ToolSaveResult.SAVED
    }

    private fun fail(folder: ToolFolder, r: ToolSaveResult): ToolSaveResult {
        try { folder.deleteAll() } catch (e: Exception) { /* the user can delete the folder */ }
        return r
    }
}
