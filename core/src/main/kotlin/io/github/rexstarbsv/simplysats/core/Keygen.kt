// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * The wallet's keys. The path is fixed for life: m/44'/0'/0', receive chain 0, change chain 1, P2PKH, compressed
 * keys, address version 0x00. There is no other default path.
 */
object Keygen {
    const val PATH = "m/44'/0'/0'"
    const val RECEIVE = 0L
    const val CHANGE = 1L
    const val ADDRESS_VERSION = 0x00
    const val GAP_LIMIT = 20

    /** The line printed on a paper sheet beside the words, so the restore path is never a guess. */
    const val PATH_LINE = "BIP39  $PATH  P2PKH  gap $GAP_LIMIT  BSV"

    private val ACCOUNT_PATH = listOf(44L or Bip32.HARDENED, Bip32.HARDENED, Bip32.HARDENED)

    /** A new phrase of 24 words (default) or 12. */
    fun newMnemonic(words: Int = 24): String {
        require(words == 24 || words == 12) { "24 words, or 12" }
        return Bip39.generateMnemonic(if (words == 24) 256 else 128)
    }

    /**
     * The private account node m/44'/0'/0' of [mnemonic] with an optional BIP 39 [passphrase]. The seed is made
     * from the normalised phrase (lower case, single spaces), so typed case and spacing never give another wallet.
     */
    /**
     * What is and is not wiped here, so nobody reads more into it than is true: the 64-byte seed is
     * zeroed, and so is the entropy [Bip39.isValidMnemonic] derives. The BIP32 private key is a
     * BigInteger and the normalised phrase is a String; neither can be zeroed on the JVM, and on a
     * restore the words are already held as unzeroable Strings by the screen above. See docs/seed-wipe-s5.md.
     */
    fun account(mnemonic: String, passphrase: String = ""): Bip32 {
        require(Bip39.isValidMnemonic(mnemonic)) { "not a valid BIP 39 phrase" }
        val seed = Bip39.seed(Bip39.normalizeWords(mnemonic).joinToString(" "), passphrase)
        try {
            return accountFromSeed(seed)
        } finally {
            seed.fill(0)
        }
    }

    /**
     * As [account], for a phrase that must stay wipeable (the decrypted stored seed). A phrase already in the
     * stored form (lower case a to z, single spaces, a valid checksum) is checked and turned into the seed
     * straight from the arrays, so the only un-zeroable copy is the one transient normalised String
     * [Bip39.seed] makes (docs/seed-wipe-s5.md). Any other phrase takes the String path, so the result is
     * byte for byte what [account] gives for the same words. The caller wipes [mnemonic] and [passphrase].
     */
    fun account(mnemonic: CharArray, passphrase: CharArray = CharArray(0)): Bip32 {
        if (!isStoredForm(mnemonic)) return account(String(mnemonic), String(passphrase))
        val seed = Bip39.seed(mnemonic, passphrase)
        try {
            return accountFromSeed(seed)
        } finally {
            seed.fill(0)
        }
    }

    /** Whether [m] is single-spaced lower case words of the list with a valid BIP 39 checksum, checked without making a String. */
    internal fun isStoredForm(m: CharArray): Boolean {
        val idx = IntArray(24)
        var n = 0
        var start = 0
        for (i in 0..m.size) {
            if (i < m.size && m[i] != ' ') {
                if (m[i] !in 'a'..'z') return false
                continue
            }
            if (i == start || n == idx.size) return false
            val w = Bip39Wordlist.indexOfChars(m, start, i)
            if (w < 0) return false
            idx[n++] = w
            start = i + 1
        }
        if (n % 3 != 0 || n < 12) return false
        val totalBits = n * 11
        val entBits = totalBits * 32 / 33
        val csBits = totalBits - entBits
        val bits = ByteArray((totalBits + 7) / 8)
        var entropy = ByteArray(0)
        try {
            for (k in 0 until n) for (j in 0 until 11) {
                if ((idx[k] shr (10 - j)) and 1 == 1) {
                    val pos = k * 11 + j
                    bits[pos / 8] = (bits[pos / 8].toInt() or (0x80 shr (pos % 8))).toByte()
                }
            }
            entropy = bits.copyOf(entBits / 8)
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(entropy)
            try {
                for (k in 0 until csBits) {
                    val want = (hash[k / 8].toInt() shr (7 - k % 8)) and 1
                    val pos = entBits + k
                    val have = (bits[pos / 8].toInt() shr (7 - pos % 8)) and 1
                    if (want != have) return false
                }
                return true
            } finally {
                hash.fill(0)
            }
        } finally {
            idx.fill(0)
            bits.fill(0)
            entropy.fill(0)
        }
    }

    fun accountFromSeed(seed: ByteArray): Bip32 = Bip32.fromSeed(seed).derivePath(ACCOUNT_PATH)

    /** The key at [chain] (0 receive, 1 change) and [index] below an account node (public or private). */
    fun key(account: Bip32, chain: Long, index: Long): Bip32 {
        require(chain == RECEIVE || chain == CHANGE) { "chain is 0 (receive) or 1 (change)" }
        require(index in 0 until Bip32.HARDENED) { "address index out of range" }
        return account.child(chain).child(index)
    }

    /** The private key that signs for the address at [chain] and [index]. */
    fun signingKey(account: Bip32, chain: Long, index: Long): Bip32 {
        require(account.privKey != null) { "signing needs the private account node" }
        return key(account, chain, index)
    }

    fun address(account: Bip32, chain: Long, index: Long): String =
        Address.p2pkh(key(account, chain, index).pubKey, ADDRESS_VERSION)
}
