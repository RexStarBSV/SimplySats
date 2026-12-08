// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * A watch-only account: an account xpub and the addresses it derives, with no private key on the
 * device. It shows balance and history and generates receive addresses at zero key-loss risk.
 * Single-key P2PKH.
 *
 * The account xpub is the BIP44 account node (m/44'/0'/0'); addresses descend BIP44-style as
 * account_xpub / chain / index, where chain 0 is the external (receive) chain and chain 1 is the
 * internal (change) chain. Only PUBLIC derivation is used, so an xpub is all that is ever needed.
 *
 * Pure JVM (public-only [Bip32] derivation + [Address]) so it unit-tests against the gold vectors;
 * the app owns storage and gap-limit / used-address bookkeeping.
 */
object WatchOnly {
    const val RECEIVE_CHAIN = 0L
    const val CHANGE_CHAIN = 1L

    /** Validate that [xpub] parses as an extended PUBLIC key. Throws on anything else (e.g. an xprv). */
    fun requireValidXpub(xpub: String): Bip32 {
        // A real xpub's key data is a compressed point (0x02/0x03 prefix) that lies on the curve; an xprv's
        // key data is 0x00 followed by the private key. The strict parser refuses both; the checks below
        // are kept as a second line.
        val node = ExtendedFormat.parseXpub(xpub)   // throws on bad length, checksum, version or point
        val pub = node.pubKey
        require(pub.size == 33 && (pub[0].toInt() and 0xff) in intArrayOf(0x02, 0x03)) {
            "expected an xpub: the key data is not a compressed public key (an xprv or corrupt key)"
        }
        try {
            Secp256k1.decodePoint(pub)     // throws if the point is not on secp256k1
        } catch (e: Exception) {
            throw IllegalArgumentException("xpub does not encode a valid public key", e)
        }
        return node
    }

    /** The public key at account_xpub / chain / index. */
    fun publicKeyAt(accountXpub: String, chain: Long, index: Long): ByteArray {
        require(index in 0 until Bip32.HARDENED && chain in 0 until Bip32.HARDENED) {
            "watch-only derivation is non-hardened only"
        }
        return requireValidXpub(accountXpub).child(chain).child(index).pubKey
    }

    /** The P2PKH address at account_xpub / chain / index for [version] (Address.P2PKH_*). */
    fun addressAt(accountXpub: String, chain: Long, index: Long, version: Int): String =
        Address.p2pkh(publicKeyAt(accountXpub, chain, index), version)

    /** The external (receive) address at [index]. */
    fun receiveAddress(accountXpub: String, index: Long, version: Int): String =
        addressAt(accountXpub, RECEIVE_CHAIN, index, version)

    /** The internal (change) address at [index]. */
    fun changeAddress(accountXpub: String, index: Long, version: Int): String =
        addressAt(accountXpub, CHANGE_CHAIN, index, version)

    /** A contiguous window of receive addresses [from, from+count), for the receive screen / gap scan. */
    fun receiveAddresses(accountXpub: String, from: Long, count: Int, version: Int): List<String> {
        require(count in 0..1000) { "unreasonable address window" }
        val node = requireValidXpub(accountXpub).child(RECEIVE_CHAIN)
        return (from until from + count).map { i -> Address.p2pkh(node.child(i).pubKey, version) }
    }
}
