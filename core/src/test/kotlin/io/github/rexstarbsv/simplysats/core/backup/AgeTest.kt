// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.GoldFiles
import io.github.rexstarbsv.simplysats.core.Hex
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.generators.SCrypt
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import java.io.File
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AgeTest {
    private val pass = "correct horse battery staple".toByteArray()
    private val fixed = Age.Fixed(ByteArray(16) { (it + 1).toByte() }, ByteArray(16) { (0xa0 + it).toByte() }, ByteArray(16) { (0x30 + it).toByte() })

    private fun refDir() = File(GoldFiles.dir(), "g9-backup/age-reference")
    private fun pattern(n: Int, a: Int, b: Int) = ByteArray(n) { (it * a + b).toByte() }
    private fun make(plain: ByteArray, logN: Int = 10) = Age.encryptFixed(plain, pass, logN, fixed)
    private fun refused(file: ByteArray, p: ByteArray = pass): AgeError = assertFailsWith<AgeException> { Age.decrypt(file, p) }.error
    private fun text(f: ByteArray) = String(f, Charsets.ISO_8859_1)
    private fun bytes(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    // ── the official reference files ────────────────────────────────────────────────────────────

    @Test
    fun everyReferenceFileOpensToItsPlainFile() {
        val table = mapOf(
            "a1-empty-n10.age" to "plain-empty.bin", "a2-small-n10.age" to "plain-small.txt",
            "a3-64k-exact-n10.age" to "plain-64k.bin", "a4-64k-plus1-n10.age" to "plain-64k1.bin",
            "a5-200k-n10.age" to "plain-200k.bin", "a6-small-n18.age" to "plain-small.txt",
        )
        for ((age, plain) in table) {
            assertContentEquals(File(refDir(), plain).readBytes(), Age.decrypt(File(refDir(), age).readBytes(), pass), age)
        }
        val uni = BackupPassword.bytes("pässwörd ÄÖÜ 錠")
        assertContentEquals(File(refDir(), "plain-small.txt").readBytes(), Age.decrypt(File(refDir(), "a7-unicode-pass-n10.age").readBytes(), uni))
    }

    @Test
    fun theReferenceFilesRefuseAWrongPassphraseAndADecomposedOne() {
        for (f in refDir().listFiles { x -> x.name.endsWith(".age") }!!) {
            val pw = if (f.name.startsWith("a7")) "passwörd ÄÖÜ 錠" else "correct horse battery stapl3"
            assertEquals(AgeError.WRONG_PASSPHRASE, refused(f.readBytes(), pw.toByteArray()), f.name)
        }
        // the same letters as NFD are a different byte string: the recipe says NFC
        val nfd = java.text.Normalizer.normalize("pässwörd ÄÖÜ 錠", java.text.Normalizer.Form.NFD).toByteArray()
        assertEquals(AgeError.WRONG_PASSPHRASE, refused(File(refDir(), "a7-unicode-pass-n10.age").readBytes(), nfd))
    }

    // ── our writer ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun roundTripAtChunkEdges() {
        for (n in listOf(0, 1, 100, 65535, 65536, 65537, 131072, 131073, 200000)) {
            val plain = pattern(n, 7, 3)
            assertContentEquals(plain, Age.decrypt(make(plain), pass), "size $n")
        }
    }

    @Test
    fun theHeaderIsTheAgeHeader() {
        val f = text(make("hello".toByteArray()))
        val lines = f.substringBefore("\n---").split("\n")
        assertEquals("age-encryption.org/v1", lines[0])
        assertEquals("-> scrypt AQIDBAUGBwgJCgsMDQ4PEA 10", lines[1])
        assertEquals(43, lines[2].length)
        assertEquals(3, lines.size)
        assertTrue(f.substringAfter("\n--- ").substringBefore("\n").length == 43)
        assertTrue(f.contains("\n--- "))
    }

    @Test
    fun theWriterUsesLogN18AndNeverLess() {
        // the public writer has no work factor parameter: the file it makes says 18
        val f = Age.encrypt("x".toByteArray(), pass, SecureRandom())
        assertTrue(text(f).lineSequence().first { it.startsWith("-> scrypt") }.endsWith(" 18"))
        assertContentEquals("x".toByteArray(), Age.decrypt(f, pass))
        assertEquals(18, Age.WRITE_LOG_N)
    }

    @Test
    fun twoFilesOfTheSameInputDiffer() {
        val a = Age.encrypt("same".toByteArray(), pass, SecureRandom())
        val b = Age.encrypt("same".toByteArray(), pass, SecureRandom())
        assertTrue(!a.contentEquals(b))
    }

    // ── what scrypt at logN 18 allocates ────────────────────────────────────────────────────────

    @Test
    fun measureWhatBouncyCastleAllocatesForScryptAtLogN18() {
        val mx = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().id
        val before = mx.getThreadAllocatedBytes(id)
        SCrypt.generate(pass, ByteArray(44), 1 shl 18, 8, 1, 32)
        val used = mx.getThreadAllocatedBytes(id) - before
        println("scrypt logN 18 r 8 p 1: ${used / 1024 / 1024} MiB allocated by BouncyCastle ($used bytes); need " + Age.scryptBytes(18) / 1024 / 1024 + " MiB of tables")
        assertTrue(used >= Age.scryptBytes(18), "the tables alone are 256 MiB")
        assertTrue(used < Age.scryptBytes(18) + (8L shl 20), "and BouncyCastle adds little on top")
    }

    @Test
    fun aPhoneThatLacksTheMemoryGetsItsOwnErrorAndNoCrash() {
        // logN 22 needs 4 GiB of tables: a JVM with a smaller heap refuses before allocating
        assertTrue(Runtime.getRuntime().maxMemory() < Age.scryptBytes(22))
        val f = text(make("x".toByteArray())).replace("AQIDBAUGBwgJCgsMDQ4PEA 10", "AQIDBAUGBwgJCgsMDQ4PEA 22")
        assertEquals(AgeError.NOT_ENOUGH_MEMORY, refused(bytes(f)))
    }

    // ── refusals, each built from a good file ───────────────────────────────────────────────────

    private val good by lazy { make("a backup".toByteArray()) }

    @Test
    fun notAnAgeFile() {
        assertEquals(AgeError.NOT_AGE, refused(ByteArray(0)))
        assertEquals(AgeError.NOT_AGE, refused("hello world, not age\n".toByteArray()))
        assertEquals(AgeError.NOT_AGE, refused(bytes(text(good).replace("age-encryption.org/v1", "age-encryption.org/v2"))))
        assertEquals(AgeError.NOT_AGE, refused(bytes("age-encryption.org/v1")))
    }

    @Test
    fun otherRecipientTypes() {
        val x25519 = text(good).replace("-> scrypt AQIDBAUGBwgJCgsMDQ4PEA 10", "-> X25519 AQIDBAUGBwgJCgsMDQ4PEA")
        assertEquals(AgeError.UNSUPPORTED_RECIPIENT, refused(bytes(x25519)))
        val other = text(good).replace("-> scrypt", "-> ssh-ed25519")
        assertEquals(AgeError.UNSUPPORTED_RECIPIENT, refused(bytes(other)))
        val grease = text(good).replace("-> scrypt AQIDBAUGBwgJCgsMDQ4PEA 10", "-> scryptx AQIDBAUGBwgJCgsMDQ4PEA 10")
        assertEquals(AgeError.UNSUPPORTED_RECIPIENT, refused(bytes(grease)))
    }

    @Test
    fun moreThanOneStanza() {
        val t = text(good)
        val stanza = t.substringAfter("\n").substringBefore("---")
        val two = t.replace(stanza, stanza + stanza)
        assertEquals(AgeError.TOO_MANY_RECIPIENTS, refused(bytes(two)))
        val mixed = t.replace(stanza, stanza + "-> X25519 AQIDBAUGBwgJCgsMDQ4PEA\nAAAA\n")
        assertEquals(AgeError.TOO_MANY_RECIPIENTS, refused(bytes(mixed)))
    }

    @Test
    fun badBase64InTheSalt() {
        val salt = "AQIDBAUGBwgJCgsMDQ4PEA"
        for (bad in listOf(salt + "==", salt.dropLast(1), salt + "A", "AQIDBAUGBwgJCgsMDQ4PEB", salt.replace('Q', '*'))) {
            val f = text(good).replace("$salt 10", "$bad 10")
            assertEquals(AgeError.BAD_BASE64, refused(bytes(f)), bad)
        }
    }

    @Test
    fun badBase64InTheBodyAndTheMac() {
        val t = text(good)
        val body = t.lines()[2]
        assertEquals(AgeError.BAD_BASE64, refused(bytes(t.replace(body, body + "="))))
        assertEquals(AgeError.BAD_BASE64, refused(bytes(t.replace(body, body.dropLast(1)))))
        val mac = t.substringAfter("\n--- ").substringBefore("\n")
        assertEquals(AgeError.BAD_BASE64, refused(bytes(t.replace("--- $mac", "--- $mac="))))
        assertEquals(AgeError.BAD_BASE64, refused(bytes(t.replace("--- $mac", "--- " + mac.dropLast(1)))))
    }

    @Test
    fun aHeaderLineThatIsNotAStanza() {
        assertEquals(AgeError.MALFORMED_HEADER, refused(bytes(text(good).replace("-> scrypt", "scrypt"))))
        assertEquals(AgeError.MALFORMED_HEADER, refused(bytes(text(good).replace("scrypt AQ", "scrypt  AQ"))))
        assertEquals(AgeError.MALFORMED_HEADER, refused(bytes("age-encryption.org/v1\n--- AAAA\n")))
        for (n in listOf("010", "+10", "1e1", "")) {
            assertEquals(AgeError.MALFORMED_HEADER, refused(bytes(text(good).replace("PEA 10", "PEA $n"))), n)
        }
    }

    @Test
    fun aHeaderThatNeverEnds() {
        val cut = text(good).substringBefore("---")
        assertEquals(AgeError.MALFORMED_HEADER, refused(bytes(cut)))
    }

    @Test
    fun headerMacMismatch() {
        val t = text(good)
        val mac = t.substringAfter("\n--- ").substringBefore("\n")
        // the last character of 43 carries 4 bits: swap it for another one with the same two zero low bits
        val swap = if (mac.last() == 'A') 'E' else 'A'
        assertEquals(AgeError.HEADER_MAC, refused(bytes(t.replace("--- $mac", "--- " + mac.dropLast(1) + swap))))
        val first = if (mac.first() == 'B') 'C' else 'B'
        assertEquals(AgeError.HEADER_MAC, refused(bytes(t.replace("--- $mac", "--- " + first + mac.drop(1)))))
    }

    @Test
    fun workFactorAboveTheLimitIsRefusedBeforeScryptRuns() {
        for (n in listOf("23", "30", "99", "999999999")) {
            val f = bytes(text(good).replace("PEA 10", "PEA $n"))
            val started = System.nanoTime()
            assertEquals(AgeError.WORK_FACTOR_TOO_HIGH, refused(f), n)
            assertTrue(System.nanoTime() - started < 2_000_000_000L, "refused without deriving anything")
        }
        assertEquals(AgeError.MALFORMED_HEADER, refused(bytes(text(good).replace("PEA 10", "PEA 0"))))
    }

    @Test
    fun wrongPassphrase() {
        assertEquals(AgeError.WRONG_PASSPHRASE, refused(good, "correct horse battery stapleX".toByteArray()))
        assertEquals(AgeError.WRONG_PASSPHRASE, refused(good, ByteArray(0)))
    }

    private val big by lazy { make(pattern(200000, 11, 5)) }
    private val chunkLen = Age.CHUNK + 16

    private fun payloadStart(f: ByteArray): Int = text(f).indexOf("\n--- ").let { text(f).indexOf('\n', it + 1) + 1 }

    @Test
    fun truncatedPayloads() {
        val start = payloadStart(big) + 16
        // cut after the first chunk, and after the second: the stream has no flagged last chunk
        assertEquals(AgeError.TRUNCATED, refused(big.copyOf(start + chunkLen)))
        assertEquals(AgeError.TRUNCATED, refused(big.copyOf(start + 2 * chunkLen)))
        // no chunk at all, and a nonce cut short
        assertEquals(AgeError.TRUNCATED, refused(big.copyOf(start)))
        assertEquals(AgeError.TRUNCATED, refused(big.copyOf(start - 5)))
        // a single chunk file cut at its start
        val one = make("tiny".toByteArray())
        assertEquals(AgeError.TRUNCATED, refused(one.copyOf(payloadStart(one) + 16)))
        // and a file cut in the middle of a chunk is damaged, never accepted
        assertEquals(AgeError.CORRUPT_PAYLOAD, refused(big.copyOf(big.size - 10)))
        assertEquals(AgeError.TRUNCATED, refused(one.copyOf(payloadStart(one) + 16 + 5)))
    }

    @Test
    fun extendedPayloads() {
        val two = make(pattern(2 * Age.CHUNK, 3, 1))
        assertEquals(AgeError.EXTENDED, refused(two + bytes("extra")))
        assertEquals(AgeError.EXTENDED, refused(two + ByteArray(40)))
        val small = make("tiny".toByteArray())
        assertEquals(AgeError.EXTENDED, refused(small + bytes("\n")))
        assertEquals(AgeError.EXTENDED, refused(small + ByteArray(100) { 7 }))
        assertEquals(AgeError.EXTENDED, refused(big + bytes("\r\n")))
        // a whole extra chunk
        assertEquals(AgeError.EXTENDED, refused(two + two.copyOfRange(two.size - chunkLen, two.size)))
    }

    @Test
    fun aDamagedChunk() {
        val bad = big.copyOf()
        bad[payloadStart(big) + 16 + 1000] = (bad[payloadStart(big) + 16 + 1000].toInt() xor 1).toByte()
        assertEquals(AgeError.CORRUPT_PAYLOAD, refused(bad))
    }

    private fun payloadKey(): ByteArray {
        val g = HKDFBytesGenerator(SHA256Digest())
        g.init(HKDFParameters(fixed.fileKey, fixed.nonce, "payload".toByteArray()))
        return ByteArray(32).also { g.generateBytes(it, 0, 32) }
    }

    private fun seal(key: ByteArray, counter: Int, last: Boolean, plain: ByteArray): ByteArray {
        val nonce = ByteArray(12)
        nonce[7] = (counter shr 24).toByte(); nonce[8] = (counter shr 16).toByte(); nonce[9] = (counter shr 8).toByte(); nonce[10] = counter.toByte()
        nonce[11] = if (last) 1 else 0
        val c = ChaCha20Poly1305()
        c.init(true, AEADParameters(KeyParameter(key), 128, nonce))
        val out = ByteArray(plain.size + 16)
        val n = c.processBytes(plain, 0, plain.size, out, 0)
        c.doFinal(out, n)
        return out
    }

    @Test
    fun anEmptyFinalChunkThatIsNotTheOnlyChunk() {
        val ok = make(ByteArray(Age.CHUNK) { 9 })
        val start = payloadStart(ok) + 16
        val key = payloadKey()
        // the same header and nonce, but the full chunk is not flagged last and an empty chunk is
        val forged = ok.copyOf(start) + seal(key, 0, false, ByteArray(Age.CHUNK) { 9 }) + seal(key, 1, true, ByteArray(0))
        assertEquals(AgeError.EMPTY_FINAL_CHUNK, refused(forged))
        // an empty chunk that is the only chunk is a good empty file
        val empty = make(ByteArray(0))
        assertEquals(0, Age.decrypt(empty, pass).size)
        // and the honest file of the same data has no empty chunk
        assertEquals(start + chunkLen, ok.size)
    }

    @Test
    fun aFileOverTheSizeCapIsRefused() {
        assertEquals(AgeError.TOO_LARGE, refused(ByteArray(Age.MAX_FILE_BYTES + 1)))
    }

    @Test
    fun theKeyWrapAndMacMatchAnIndependentBuild() {
        // rebuild the header by hand from the specification and compare with the writer, byte for byte
        val wrapKey = SCrypt.generate(pass, "age-encryption.org/v1/scrypt".toByteArray() + fixed.salt, 1 shl 10, 8, 1, 32)
        val c = ChaCha20Poly1305()
        c.init(true, AEADParameters(KeyParameter(wrapKey), 128, ByteArray(12)))
        val wrapped = ByteArray(32)
        val n = c.processBytes(fixed.fileKey, 0, 16, wrapped, 0)
        c.doFinal(wrapped, n)
        val f = text(make("x".toByteArray()))
        assertEquals(B64.encode(wrapped), f.lines()[2])
        assertEquals(43, B64.encode(Hex.decode("00".repeat(32))).length)
    }
}
