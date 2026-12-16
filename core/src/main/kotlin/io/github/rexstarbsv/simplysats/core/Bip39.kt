// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.nio.CharBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.params.KeyParameter

/**
 * Standard BIP39 seed derivation, salt "mnemonic" (+ passphrase), PBKDF2-HMAC-SHA512, 2048
 * iterations, 64-byte output. Deliberately not any other seed scheme's salt. Verified against the
 * canonical `abandon×11 about` → 5eb00bbd… vector.
 *
 * Also on-device mnemonic generation and validation (entropy and checksum), below.
 */
object Bip39 {
    fun seed(mnemonic: String, passphrase: String = ""): ByteArray {
        val normMnemonic = Normalizer.normalize(mnemonic, Normalizer.Form.NFKD)
        val normPass = Normalizer.normalize(passphrase, Normalizer.Form.NFKD)
        val salt = ("mnemonic$normPass").toByteArray(Charsets.UTF_8)
        val password = normMnemonic.toByteArray(Charsets.UTF_8)
        return pbkdf2Seed(password, salt)
    }

    /**
     * As [seed], but over WIPEABLE char arrays, for the reveal/sign path
     * (docs/seed-wipe-s5.md) so the decrypted mnemonic need not linger as an un-zeroable String. [mnemonic] and [passphrase] are read, never
     * modified or retained; the caller owns and wipes them. Every byte array made here is zeroed.
     *
     * BYTE-IDENTICAL to the String overload for the same content: both funnel the same NFKD UTF-8
     * bytes into [pbkdf2Seed] (Bip39SeedParityTest pins this against the String path and the
     * canonical `abandon*11 about` vector). The ONE residual is a transient normalized String:
     * java.text.Normalizer has no CharArray form, so NFKD must go through a String. It is created,
     * read once for its bytes, and dropped immediately; it is never held, but it cannot be zeroed.
     * Pass an empty array for no passphrase.
     */
    fun seed(mnemonic: CharArray, passphrase: CharArray): ByteArray {
        val password = nfkdUtf8(mnemonic)
        val salt = ("mnemonic" + nfkd(passphrase)).toByteArray(Charsets.UTF_8)
        return pbkdf2Seed(password, salt)
    }

    // Not the JCE "PBKDF2WithHmacSHA512" SecretKeyFactory: Android has it only from API 26, and it is
    // looked up by name at run time, so no lint or build step sees it missing on 7.0, where no seed
    // could be made at all. BouncyCastle (already the core's crypto dependency) computes the same
    // PBKDF2-HMAC-SHA512 on every API level, over the explicit UTF-8 bytes of the NFKD mnemonic, which
    // also settles how a non-ASCII phrase is encoded. Byte-identical to the JCE result (CodecParityTest,
    // 300 random phrases and passphrases, non-ASCII among them). Both the password and salt copies are
    // zeroed once used.
    private fun pbkdf2Seed(password: ByteArray, salt: ByteArray): ByteArray {
        try {
            val gen = PKCS5S2ParametersGenerator(SHA512Digest())
            gen.init(password, salt, 2048)
            return (gen.generateDerivedMacParameters(512) as KeyParameter).key
        } finally {
            password.fill(0)
            salt.fill(0)
        }
    }

    /** NFKD of [chars] via a CharBuffer view (no copy of the array); returns the transient String. */
    private fun nfkd(chars: CharArray): String =
        Normalizer.normalize(CharBuffer.wrap(chars), Normalizer.Form.NFKD)

    /** NFKD UTF-8 bytes of [chars], identical to `nfkd(String(chars)).toByteArray(UTF_8)`. */
    private fun nfkdUtf8(chars: CharArray): ByteArray = nfkd(chars).toByteArray(Charsets.UTF_8)

    // ── on-device generation + validation (standard BIP39) ──────────────────────────────────────
    private val VALID_STRENGTHS = setOf(128, 160, 192, 224, 256)   // -> 12,15,18,21,24 words
    private val VALID_WORD_COUNTS = setOf(12, 15, 18, 21, 24)

    /**
     * A fresh mnemonic from on-device entropy. 128 bits = 12 words, 256 = 24. Never leaves.
     *
     * `userEntropy` is OPTIONAL extra material gathered from the person holding the device ,
     * touch/gesture samples, motion-sensor readings, dice. It is MIXED IN, never substituted, and
     * cannot weaken the result; see `mixEntropy` for why that is a property and not a hope. Pass
     * null (the default) and the behaviour is byte-for-byte what it always was.
     */
    @JvmOverloads
    fun generateMnemonic(strengthBits: Int = 128, userEntropy: ByteArray? = null): String {
        require(strengthBits in VALID_STRENGTHS) { "invalid strength $strengthBits" }
        val csprng = ByteArray(strengthBits / 8)
        SecureRandom().nextBytes(csprng)
        return entropyToMnemonic(mixEntropy(csprng, userEntropy))
    }

    /**
     * Fold caller-supplied entropy into CSPRNG output so the result is never worse than the CSPRNG
     * alone.
     *
     * THE CONSTRUCTION, AND WHY THIS WAY ROUND. `csprng` is the HMAC KEY and `userEntropy` is the
     * MESSAGE, not the reverse, and not a concatenated hash of the two. HMAC under a uniformly
     * random secret key is a PRF, so its output is indistinguishable from random to anyone who
     * does not hold that key. That holds even if `userEntropy` is entirely KNOWN to an attacker,
     * entirely CHOSEN by one, or carries no real entropy at all. The user's contribution can
     * therefore only ever add; it has no arithmetic by which to subtract.
     *
     * This matters more than it may look. On Android the motion sensors need NO permission, so any
     * other app on the device can sample the accelerometer at the same moment the user is shaking
     * it at this screen, sensor data must never be treated as SECRET. Under this construction it
     * does not have to be. The same goes for a gesture someone could be filming.
     *
     * NULL OR EMPTY IS NOT A SPECIAL CASE OF MIXING, it is the untouched path, returning the
     * CSPRNG bytes exactly. That keeps the existing behaviour, and the canonical vectors that pin
     * it, entirely undisturbed for callers that do not opt in.
     *
     * WHAT THIS DOES NOT DO. It does not estimate how many bits the user supplied, and nothing
     * here should display such a number: touch coordinates are heavily correlated between samples
     * and sensor readings are quantised, so any honest estimate is far smaller than the sample
     * count suggests and a dishonest one is an overclaim. The guarantee offered is "cannot hurt,
     * may help", which is the true one.
     */
    fun mixEntropy(csprng: ByteArray, userEntropy: ByteArray?): ByteArray {
        if (userEntropy == null || userEntropy.isEmpty()) return csprng
        val mac = javax.crypto.Mac.getInstance("HmacSHA512")
        mac.init(javax.crypto.spec.SecretKeySpec(csprng, "HmacSHA512"))
        val full = mac.doFinal(userEntropy)
        // HMAC-SHA512 gives 64 bytes; every BIP39 strength (16..32 bytes) fits inside it.
        return full.copyOf(csprng.size)
    }

    fun entropyToMnemonic(entropy: ByteArray): String {
        val ent = entropy.size * 8
        require(ent in VALID_STRENGTHS) { "invalid entropy length" }
        val checksumBits = ent / 32
        val bits = StringBuilder()
        for (b in entropy) bits.append(byteBits(b))
        bits.append(byteBitsAll(sha256(entropy)).substring(0, checksumBits))
        val words = (0 until bits.length step 11)
            .map { Bip39Wordlist.wordAt(bits.substring(it, it + 11).toInt(2)) }
        return words.joinToString(" ")
    }

    /** Words -> entropy, verifying the BIP39 checksum. Throws on an invalid phrase. */
    fun mnemonicToEntropy(mnemonic: String): ByteArray {
        val words = normalizeWords(mnemonic)
        require(words.size in VALID_WORD_COUNTS) { "expected 12/15/18/21/24 words" }
        val bits = words.joinToString("") { Bip39Wordlist.indexOf(it).toString(2).padStart(11, '0') }
        val ent = bits.length * 32 / 33
        val cs = bits.length - ent
        val entropy = ByteArray(ent / 8) { bits.substring(it * 8, it * 8 + 8).toInt(2).toByte() }
        val expected = byteBitsAll(sha256(entropy)).substring(0, cs)
        require(bits.substring(ent) == expected) { "invalid mnemonic checksum" }
        return entropy
    }

    /**
     * Whether [mnemonic] is a valid BIP39 phrase. The entropy derived to find out is zeroed: this runs on
     * every restore, by way of [Keygen.account], and used to leave a copy of the wallet's entropy on the
     * heap each time (sweep finding D6).
     */
    fun isValidMnemonic(mnemonic: String): Boolean =
        try { mnemonicToEntropy(mnemonic).fill(0); true } catch (e: Exception) { false }

    /**
     * The generalised checksum, for the import only: any multiple of 3 words from 12 up, with total bits / 33 checksum
     * bits (so 12 to 24 words are the standard BIP 39 phrases). The wallet's own phrases stay at [isValidMnemonic].
     */
    fun isValidGeneralised(words: List<String>): Boolean {
        if (words.size < 12 || words.size % 3 != 0 || words.size > 768 || words.any { !Bip39Wordlist.isWord(it) }) return false
        val bits = words.joinToString("") { Bip39Wordlist.indexOf(it).toString(2).padStart(11, '0') }
        val cs = bits.length / 33
        val entropy = ByteArray((bits.length - cs) / 8) { bits.substring(it * 8, it * 8 + 8).toInt(2).toByte() }
        return bits.substring(bits.length - cs) == byteBitsAll(sha256(entropy)).substring(0, cs)
    }

    fun normalizeWords(mnemonic: String): List<String> =
        Normalizer.normalize(mnemonic, Normalizer.Form.NFKD).trim().lowercase()
            .split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun byteBits(b: Byte) = (b.toInt() and 0xff).toString(2).padStart(8, '0')
    private fun byteBitsAll(bytes: ByteArray) = buildString { for (b in bytes) append(byteBits(b)) }
}
