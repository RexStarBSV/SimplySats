// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.GoldFiles
import io.github.rexstarbsv.simplysats.core.backup.Age
import io.github.rexstarbsv.simplysats.core.backup.AgeError
import io.github.rexstarbsv.simplysats.core.backup.AgeException
import java.io.File
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Target 1: Age.decrypt on an age file picked by the user (up to 8 MiB, scrypt work factor up to 22). */
class AgeFuzzTest {
    private val pass = "correct horse battery staple".toByteArray()
    private val ref = File(GoldFiles.dir(), "g9-backup/age-reference")

    private fun fixed(r: Random) = Age.Fixed(ByteArray(16).also { r.nextBytes(it) }, ByteArray(16).also { r.nextBytes(it) }, ByteArray(16).also { r.nextBytes(it) })
    private fun make(plain: ByteArray, logN: Int = 10, r: Random = Random(1)) = Age.encryptFixed(plain, pass, logN, fixed(r))
    private fun text(b: ByteArray) = String(b, Charsets.ISO_8859_1)
    private fun bytes(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    private val plains: List<ByteArray> = listOf(
        ByteArray(0), "small".toByteArray(), ByteArray(1_000) { (it * 7).toByte() }, ByteArray(5_000) { (it * 13 + 1).toByte() },
        ByteArray(70_000) { (it * 31 + 5).toByte() },
    )

    private val smallPlains = plains.take(4)

    private val corpus: List<ByteArray> by lazy {
        val files = listOf("a1-empty-n10.age", "a2-small-n10.age").map { File(ref, it).readBytes() }
        files + smallPlains.mapIndexed { i, p -> make(p, 10, Random(i.toLong())) }
    }

    private val bigCorpus: List<ByteArray> by lazy {
        listOf("a3-64k-exact-n10.age", "a4-64k-plus1-n10.age").map { File(ref, it).readBytes() } + make(plains[4], 10, Random(9))
    }

    private val plainsOfCorpus: Set<List<Byte>> by lazy {
        (listOf("plain-empty.bin", "plain-small.txt", "plain-64k.bin", "plain-64k1.bin").map { File(ref, it).readBytes() } + plains).map { it.toList() }.toSet()
    }

    /** The work factor the header names, or null when the header is not in the written shape; scrypt past 2^13 is not worth the seconds. */
    private fun costly(b: ByteArray): Boolean {
        val m = Regex("^age-encryption\\.org/v1\n-> scrypt \\S+ (\\d{1,9})\n").find(text(b.copyOf(minOf(b.size, 200)))) ?: return false
        val n = m.groupValues[1].toLong()
        return n in 14..22
    }

    @Test
    fun `mutated age files are refused with an AgeException or open to a corpus plaintext, never anything else`() {
        val originals = (corpus + bigCorpus).map { it.toList() }.toSet()
        val s = FuzzKit.campaign("age-decrypt", corpus, maxLen = 400_000, maxAllocBytes = 256L shl 20, weight = 5) { input, stats ->
            if (costly(input)) return@campaign
            try {
                val out = Age.decrypt(input, pass)
                stats.accepted++
                // AEAD and the header MAC: a file that opens is one of the corpus files byte for byte
                if (input.toList() !in originals) throw AssertionError("a changed file was accepted")
                if (out.toList() !in plainsOfCorpus) throw AssertionError("an accepted file opened to an unknown plaintext")
            } catch (e: AgeException) {
                stats.refused++
            }
        }
        assertTrue(s.done > 0)
        val big = FuzzKit.campaign("age-decrypt-big", bigCorpus, maxLen = 400_000, maxAllocBytes = 256L shl 20, weight = 60) { input, stats ->
            if (costly(input)) return@campaign
            try {
                Age.decrypt(input, pass)
                stats.accepted++
                if (input.toList() !in originals) throw AssertionError("a changed file was accepted")
            } catch (e: AgeException) {
                stats.refused++
            }
        }
        assertTrue(big.done > 0)
    }

    @Test
    fun `the header fields refuse by name before any key work is done`() {
        val base = text(make("hello".toByteArray()))
        val saltLine = base.lines()[1]
        val logN = saltLine.substringAfterLast(' ')
        fun withLogN(n: String) = bytes(base.replaceFirst("scrypt ${saltLine.split(' ')[2]} $logN", "scrypt ${saltLine.split(' ')[2]} $n"))
        // past the largest work factor read, however it is written
        for (n in listOf("23", "30", "99", "999999999")) assertEquals(AgeError.WORK_FACTOR_TOO_HIGH, refusal(withLogN(n)), n)
        for (n in listOf("1000000000", "99999999999", "-1", "+10", "0x10", "010", "1e1", "", "0", " 10", "٣")) {
            assertEquals(AgeError.MALFORMED_HEADER, refusal(withLogN(n)), n)
        }
        // a work factor that does not fit the memory ends as a refusal, quickly
        val t = System.nanoTime()
        for (n in listOf("21", "22")) assertEquals(AgeError.NOT_ENOUGH_MEMORY, refusal(withLogN(n)), n)
        assertTrue((System.nanoTime() - t) / 1_000_000 < 2_000)
        assertEquals(AgeError.NOT_AGE, refusal(bytes(base.replace("age-encryption.org/v1", "age-encryption.org/v2"))))
        assertEquals(AgeError.NOT_AGE, refusal(ByteArray(0)))
        assertEquals(AgeError.NOT_AGE, refusal(bytes("age-encryption.org/v1")))
        assertEquals(AgeError.TOO_LARGE, refusal(ByteArray(Age.MAX_FILE_BYTES + 1)))
        assertEquals(AgeError.NOT_AGE, refusal(ByteArray(Age.MAX_FILE_BYTES) { '\n'.code.toByte() }))
        assertEquals(AgeError.MALFORMED_HEADER, refusal(bytes("age-encryption.org/v1\n" + "-> scrypt x 10\n".repeat(1))))
        assertEquals(AgeError.TOO_MANY_RECIPIENTS, refusal(bytes(base.replaceFirst("---", "-> scrypt " + saltLine.split(' ')[2] + " 10\n---"))))
        assertEquals(AgeError.NOT_AGE, refusal(bytes(base.replace("\n", "\r\n"))))
        assertEquals(AgeError.MALFORMED_HEADER, refusal(bytes("age-encryption.org/v1\n" + "-> x\n" + "A".repeat(64) + "\n").let { it + bytes("A".repeat(64) + "\n").repeat(100_000) }))
    }

    private fun ByteArray.repeat(n: Int): ByteArray { val o = ByteArray(size * n); for (i in 0 until n) copyInto(o, i * size); return o }

    private fun refusal(file: ByteArray): AgeError = assertFailsWith<AgeException> { Age.decrypt(file, pass) }.error

    @Test
    fun `a stanza of base64 padding, a long line, or an endless body is a header refusal`() {
        val head = "age-encryption.org/v1\n-> scrypt AAAAAAAAAAAAAAAAAAAAAA 10\n"
        assertEquals(AgeError.BAD_BASE64, refusal(bytes(head.replace("AAAAAAAAAAAAAAAAAAAAAA", "AAAAAAAAAAAAAAAAAAAAAA==") + "x\n--- x\n")))
        assertEquals(AgeError.MALFORMED_HEADER, refusal(bytes(head + "A".repeat(5_000_000) + "\n")))
        assertEquals(AgeError.BAD_BASE64, refusal(bytes(head + "\n--- " + "A".repeat(43) + "\n")))
    }

    @Test
    fun `an encrypted file reads back to the same bytes for lengths around the chunk edges`() {
        val r = Random(FuzzKit.seed)
        val sizes = listOf(0, 1, 15, 16, 17, 65_519, 65_520, 65_535, 65_536, 65_537, 131_071, 131_072, 131_073, 200_000)
        for ((i, n) in sizes.withIndex()) {
            val plain = ByteArray(n).also { r.nextBytes(it) }
            val file = make(plain, 10, Random(i.toLong()))
            assertContentEquals(plain, Age.decrypt(file, pass), "size $n")
            if (n > 0) {
                val cut = file.copyOf(file.size - 1)
                assertTrue(runCatching { Age.decrypt(cut, pass) }.exceptionOrNull() is AgeException, "cut $n")
            }
        }
    }

    @Test
    fun `the reference files still open to their plain files`() {
        val table = mapOf("a1-empty-n10.age" to "plain-empty.bin", "a2-small-n10.age" to "plain-small.txt", "a3-64k-exact-n10.age" to "plain-64k.bin",
            "a4-64k-plus1-n10.age" to "plain-64k1.bin", "a5-200k-n10.age" to "plain-200k.bin")
        for ((age, plain) in table) assertContentEquals(File(ref, plain).readBytes(), Age.decrypt(File(ref, age).readBytes(), pass), age)
    }

    @Test
    fun `F1 a damaged last chunk allocates no more than a few chunks`() {
        val file = make(ByteArray(65_536) { (it * 3).toByte() })
        file[file.size - 40] = (file[file.size - 40].toInt() xor 1).toByte()
        val alloc = FuzzKit.allocatedBy { assertEquals(AgeError.CORRUPT_PAYLOAD, refusal(file)) }
        assertTrue(alloc < 16L shl 20, "allocated $alloc bytes")
    }
}
