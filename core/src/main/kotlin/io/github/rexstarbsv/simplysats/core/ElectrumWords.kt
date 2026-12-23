// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.math.BigInteger
import java.security.MessageDigest
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.params.KeyParameter

/**
 * Reading the recovery words of Electrum and ElectrumSV, for the import sweep only. The wallet's own keys never use
 * this: it keeps one path and one kind of address. Two formats:
 *
 *  - The standard phrase of Electrum 2 and later and of ElectrumSV. The seed is PBKDF2-HMAC-SHA512 of the normalised
 *    words with the salt "electrum" and the normalised passphrase (Electrum calls it the seed extension), 2048 rounds;
 *    the BIP 32 master key comes from that seed, and the coins sit at m/0/i (receive) and m/1/i (change), P2PKH. The
 *    phrase carries its kind in the HMAC-SHA512 of the words under the key "Seed version" ([SeedOrigin.electrumKind]):
 *    "01" is standard and is read; the segwit and two-factor kinds are refused, they are not P2PKH wallets.
 *  - The old phrase of Electrum 1.x: 12 words of a 1626-word list (or 24), three words to eight hex digits, the hex
 *    text stretched by 100000 rounds of SHA-256 into a secret, a master public key that is not BIP 32, and one
 *    scalar per address added to it. Its addresses are uncompressed P2PKH. It had no passphrase.
 *
 * The 1626-word list ([OLD_LIST_SHA256]) is the one Electrum has published since 2011 (MIT, see THIRD-PARTY-NOTICES).
 */
object ElectrumWords {
    const val OLD_LIST_SHA256 = "c8da327d316f8ee758b790068e618077ac271a89fd77ec1250c59ae40e7b599e"
    private const val OLD_N = 1626
    private const val STRETCH_ROUNDS = 100000

    /** The words of the old list in index order. */
    val oldWords: List<String> by lazy { loadOld() }
    private val oldIndex: Map<String, Int> by lazy { oldWords.withIndex().associate { it.value to it.index } }

    private fun loadOld(): List<String> {
        val bytes = ElectrumWords::class.java.getResourceAsStream("/electrum-old-words.txt")?.readBytes() ?: error("electrum-old-words.txt missing from resources")
        val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        check(sum == OLD_LIST_SHA256) { "the old Electrum word list does not match its pinned hash" }
        val list = String(bytes, Charsets.UTF_8).lines().map { it.trim() }.filter { it.isNotEmpty() }
        check(list.size == OLD_N && list.toSet().size == OLD_N) { "expected 1626 distinct words" }
        return list
    }

    /** What an Electrum standard phrase is, for a refusal: the kinds [SeedOrigin.electrumKind] names. */
    enum class Kind { STANDARD, SEGWIT, TWO_FACTOR }

    fun kindOf(phrase: String): Kind? = when (SeedOrigin.electrumKind(phrase)) {
        "standard" -> Kind.STANDARD
        "segwit" -> Kind.SEGWIT
        "two-factor" -> Kind.TWO_FACTOR
        else -> null
    }

    /**
     * The BIP 32 master node of a standard phrase and its seed extension: m, whose children 0 and 1 are the receive and
     * change chains. Both texts are normalised the way Electrum does (lower case, accents dropped, spaces collapsed).
     */
    fun standardRoot(phrase: String, passphrase: String): Bip32 {
        val seed = standardSeed(phrase, passphrase)
        try {
            return Bip32.fromSeed(seed)
        } finally {
            seed.fill(0)
        }
    }

    /** The 64-byte BIP 32 seed of a standard phrase (what Electrum's `mnemonic_to_seed` gives). The caller wipes it. */
    internal fun standardSeed(phrase: String, passphrase: String): ByteArray =
        pbkdf2(SeedOrigin.electrumNormalize(phrase).toByteArray(Charsets.UTF_8),
            ("electrum" + SeedOrigin.electrumNormalize(passphrase)).toByteArray(Charsets.UTF_8))

    private fun pbkdf2(password: ByteArray, salt: ByteArray): ByteArray {
        try {
            val gen = PKCS5S2ParametersGenerator(SHA512Digest())
            gen.init(password, salt, 2048)
            return (gen.generateDerivedMacParameters(512) as KeyParameter).key
        } finally {
            password.fill(0); salt.fill(0)
        }
    }

    /**
     * The hex seed an old phrase stands for, or null when [text] is not one: 12 or 24 words, every one on the old list
     * (the first word by its index, the others read modulo 1626 as Electrum 1.x did), or 32 or 64 hex characters.
     */
    fun oldSeedHex(text: String): String? {
        val t = SeedOrigin.electrumNormalize(text)
        if (t.isEmpty()) return null
        if ((t.length == 32 || t.length == 64) && t.all { it in '0'..'9' || it in 'a'..'f' }) return t
        val words = t.split(' ')
        if (words.size != 12 && words.size != 24) return null
        val idx = words.map { oldIndex[it] ?: return null }
        val out = StringBuilder()
        for (i in 0 until idx.size / 3) {
            val w1 = idx[3 * i]
            val w2 = idx[3 * i + 1] % OLD_N
            val w3 = idx[3 * i + 2] % OLD_N
            val x = w1.toLong() + OLD_N.toLong() * Math.floorMod(w2 - w1, OLD_N) + OLD_N.toLong() * OLD_N * Math.floorMod(w3 - w2, OLD_N)
            out.append(x.toString(16).padStart(8, '0'))
        }
        return out.toString()
    }

    /** The old wallet's keys: the stretched secret and the master public key, from which every address key follows. */
    class OldWallet private constructor(private val secret: BigInteger) {
        /** The master public key, x then y (64 bytes), as Electrum 1.x showed it. */
        val masterPublicKey: ByteArray = Secp256k1.mulG(secret).getEncoded(false).copyOfRange(1, 65)

        private fun sequence(change: Int, index: Int): BigInteger {
            val prefix = "$index:$change:".toByteArray(Charsets.US_ASCII)
            return BigInteger(1, Merkle.sha256d(prefix + masterPublicKey))
        }

        /** The private key of the address at [change] (0 receive, 1 change) and [index]. */
        fun privateKey(change: Int, index: Int): BigInteger = secret.add(sequence(change, index)).mod(Secp256k1.N)

        /** Its uncompressed public key (65 bytes), the one the address hashes. */
        fun publicKey(change: Int, index: Int): ByteArray = Secp256k1.mulG(privateKey(change, index)).getEncoded(false)

        override fun toString(): String = "ElectrumWords.OldWallet(hidden)"

        companion object {
            fun fromHexSeed(hex: String): OldWallet {
                val seed = hex.toByteArray(Charsets.US_ASCII)
                val sha = MessageDigest.getInstance("SHA-256")
                var x = seed
                try {
                    for (i in 0 until STRETCH_ROUNDS) {
                        val input = x + seed
                        val next = sha.digest(input)
                        input.fill(0)
                        if (x !== seed) x.fill(0)
                        x = next
                    }
                    return OldWallet(BigInteger(1, x).mod(Secp256k1.N))
                } finally {
                    seed.fill(0)
                    x.fill(0)
                }
            }
        }
    }
}
