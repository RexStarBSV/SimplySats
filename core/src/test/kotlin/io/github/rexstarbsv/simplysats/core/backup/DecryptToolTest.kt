// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The bundled decryption tool: the shipped files match SHA256SUMS, and the folder writer checks what it wrote. */
class DecryptToolTest {
    private val assets = File("../app/src/main/assets/decrypt")

    private fun shipped(name: String): ByteArray? = File(assets, name).takeIf { it.isFile }?.readBytes()

    @Test
    fun theShippedAssetsMatchSha256Sums() {
        val sums = DecryptTool.parseSums(File(assets, "SHA256SUMS").readText())
        assertNotNull(sums)
        assertEquals(DecryptTool.BINARIES.toSet(), sums.keys)
        for ((name, hash) in sums) assertEquals(hash, DecryptTool.sha256(File(assets, name).readBytes()), "$name does not match SHA256SUMS")
        val onDisk = assets.listFiles().orEmpty().map { it.name }.toSet()
        assertEquals(DecryptTool.FILES.toSet(), onDisk, "the assets folder holds exactly the files the app writes")
    }

    /** Pinned here, not read from the assets: a commit that swaps a binary and its SHA256SUMS line must also change these. */
    private val pinned = mapOf(
        "age-darwin-amd64" to "08478d1c18e9d236ea80b0f54541182486a13fb35d9fb21410f5ad747ae1a64a",
        "age-darwin-arm64" to "62c970eb511e5aaa22a61cc4acd8c950257e640cf26f198e86bab68b3c8b2dde",
        "age-linux-amd64" to "f7207713c53f96a54b9b8d264d1c1cf68044facc25df3b1b9649e2a433b67546",
        "age-linux-arm64" to "b527e1268f732f8f8c8d4e936415cd0628bcc22440df601355ae26717498a084",
        "age-windows-amd64.exe" to "8ec41fcd54575651c0ce09755c3e2f8fea08a6416539f2130b93ea2ca5b83c99",
    )

    @Test
    fun theFiveBinariesAreThePinnedOnes() {
        assertEquals(DecryptTool.BINARIES.toSet(), pinned.keys)
        for ((name, hash) in pinned) assertEquals(hash, DecryptTool.sha256(File(assets, name).readBytes()), "$name is not the pinned binary")
        assertEquals(pinned, DecryptTool.parseSums(File(assets, "SHA256SUMS").readText()), "SHA256SUMS is not the pinned list")
    }

    @Test
    fun aSwappedBinaryWithItsOwnSumsLineStillPassesTheSumsCheckButNotThePin() {
        val swapped = "not age".toByteArray()
        val sums = pinned + ("age-linux-amd64" to DecryptTool.sha256(swapped))
        val m = Memory()
        val asset = { n: String ->
            when (n) {
                "age-linux-amd64" -> swapped
                DecryptTool.SUMS -> sums.entries.joinToString("\n", postfix = "\n") { "${it.value}  ${it.key}" }.toByteArray()
                else -> shipped(n)
            }
        }
        assertEquals(ToolSaveResult.SAVED, DecryptTool.save(asset, m))
        assertTrue(pinned.getValue("age-linux-amd64") != DecryptTool.sha256(m.files.getValue("age-linux-amd64")))
    }

    @Test
    fun theHowToHasTheSteps() {
        val text = String(shipped(DecryptTool.HOWTO)!!, Charsets.UTF_8)
        assertTrue(text.contains("age -d -o backup.json"))
        assertTrue(text.contains("jq -r '.attachments[] | [.name, .data] | @tsv'"))
        for (os in listOf("Windows", "Linux", "macOS")) assertTrue(text.contains(os), os)
        for (b in listOf("age-windows-amd64.exe", "age-linux-amd64", "age-darwin-arm64")) assertTrue(text.contains(b), b)
        assertTrue(!text.contains(0x2014.toChar()))
    }

    /** A folder in memory. [corrupt] changes the named file as it is written. */
    private class Memory(val failOn: String? = null, val corrupt: String? = null, val unreadable: String? = null) : ToolFolder {
        val files = LinkedHashMap<String, ByteArray>()
        var deleted = false
        override fun write(name: String, bytes: ByteArray): Boolean {
            if (name == failOn) return false
            files[name] = if (name == corrupt) bytes.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() } else bytes
            return true
        }
        override fun read(name: String): ByteArray? = if (name == unreadable) null else files[name]
        override fun deleteAll() { files.clear(); deleted = true }
    }

    @Test
    fun everyFileIsWrittenReadBackAndKept() {
        val m = Memory()
        assertEquals(ToolSaveResult.SAVED, DecryptTool.save(::shipped, m))
        assertEquals(DecryptTool.FILES.toSet(), m.files.keys)
        for ((n, b) in m.files) assertEquals(DecryptTool.sha256(shipped(n)!!), DecryptTool.sha256(b), n)
        assertEquals(false, m.deleted)
    }

    @Test
    fun theGoLicencesBesideTheAgeLicenceNameTheCompiledInModules() {
        val text = String(shipped(DecryptTool.GO_LICENCES)!!, Charsets.UTF_8)
        for (m in listOf("golang.org/x/crypto v0.24.0", "golang.org/x/sys v0.21.0", "golang.org/x/term v0.21.0", "filippo.io/edwards25519 v1.1.0", "Go 1.27.4")) {
            assertTrue(text.contains(m), m)
        }
        assertEquals(2, Regex("Redistribution and use in source and binary forms").findAll(text).count())
        assertTrue(text.contains("The Go Authors"))
        assertTrue(DecryptTool.GO_LICENCES in DecryptTool.FILES)
        val m = Memory()
        assertEquals(ToolSaveResult.SAVED, DecryptTool.save(::shipped, m))
        assertTrue(m.files.containsKey(DecryptTool.GO_LICENCES))
    }

    @Test
    fun aBinaryThatDoesNotMatchItsHashIsDeletedAndReported() {
        for (name in listOf("age-linux-amd64", DecryptTool.SUMS, DecryptTool.HOWTO)) {
            val m = Memory(corrupt = name)
            assertEquals(ToolSaveResult.MISMATCH, DecryptTool.save(::shipped, m), name)
            assertTrue(m.deleted)
            assertTrue(m.files.isEmpty())
        }
    }

    @Test
    fun aFileThatCannotBeReadBackOrWrittenDeletesWhatWasWritten() {
        val unreadable = Memory(unreadable = "age-darwin-arm64")
        assertEquals(ToolSaveResult.MISMATCH, DecryptTool.save(::shipped, unreadable))
        assertTrue(unreadable.deleted)
        val failing = Memory(failOn = DecryptTool.LICENCE)
        assertEquals(ToolSaveResult.WRITE_FAILED, DecryptTool.save(::shipped, failing))
        assertTrue(failing.deleted)
        val throwing = object : ToolFolder {
            var deleted = false
            override fun write(name: String, bytes: ByteArray): Boolean = throw java.io.IOException("full")
            override fun read(name: String): ByteArray? = null
            override fun deleteAll() { deleted = true }
        }
        assertEquals(ToolSaveResult.WRITE_FAILED, DecryptTool.save(::shipped, throwing))
        assertTrue(throwing.deleted)
    }

    @Test
    fun aMissingAssetWritesNothing() {
        val m = Memory()
        assertEquals(ToolSaveResult.MISSING, DecryptTool.save({ if (it == "age-linux-arm64") null else shipped(it) }, m))
        assertTrue(m.files.isEmpty())
        assertEquals(ToolSaveResult.MISSING, DecryptTool.save({ if (it == DecryptTool.SUMS) "nonsense".toByteArray() else shipped(it) }, Memory()))
    }

    @Test
    fun sumsAreParsedStrictly() {
        val h = "a".repeat(64)
        assertEquals(mapOf("x" to h), DecryptTool.parseSums("$h  x\n"))
        assertNull(DecryptTool.parseSums("$h x\n"))
        assertNull(DecryptTool.parseSums("${h.take(63)}  x\n"))
    }
}
