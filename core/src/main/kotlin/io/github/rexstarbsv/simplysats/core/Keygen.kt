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
    fun account(mnemonic: String, passphrase: String = ""): Bip32 {
        require(Bip39.isValidMnemonic(mnemonic)) { "not a valid BIP 39 phrase" }
        val seed = Bip39.seed(Bip39.normalizeWords(mnemonic).joinToString(" "), passphrase)
        try {
            return accountFromSeed(seed)
        } finally {
            seed.fill(0)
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
