// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Destination address -> P2PKH script, with network + checksum validation. */
class AddressScriptTest {

    private val pub = Bip32.fromSeed(ByteArray(32) { 5 }).pubKey

    @Test
    fun a_valid_address_decodes_to_the_same_script_as_the_pubkey() {
        val addr = Address.p2pkh(pub, Address.P2PKH_MAINNET)
        val script = Address.scriptForP2pkhAddress(addr, Address.P2PKH_MAINNET)
        assertTrue(script != null && script.contentEquals(TxBuilder.p2pkhScript(pub)),
            "the address's script must equal the P2PKH script of the pubkey it encodes")
    }

    @Test
    fun a_built_p2pkh_output_reads_back_as_its_address() {
        for (version in listOf(Address.P2PKH_MAINNET, Address.P2PKH_TESTNET)) {
            val addr = Address.p2pkh(pub, version)
            assertTrue(Address.addressOfP2pkhScript(TxBuilder.p2pkhScript(pub), version) == addr)
            assertTrue(Address.addressOfP2pkhScript(Address.scriptForP2pkhAddress(addr, version)!!, version) == addr)
        }
        assertNull(Address.addressOfP2pkhScript(byteArrayOf(0x51), Address.P2PKH_MAINNET))
        assertNull(Address.addressOfP2pkhScript(TxBuilder.p2pkhScript(pub) + byteArrayOf(0x51), Address.P2PKH_MAINNET))
    }

    @Test
    fun the_wrong_network_is_refused() {
        val mainnet = Address.p2pkh(pub, Address.P2PKH_MAINNET)
        assertNull(Address.scriptForP2pkhAddress(mainnet, Address.P2PKH_TESTNET), "mainnet addr, testnet expected")
        val testnet = Address.p2pkh(pub, Address.P2PKH_TESTNET)
        assertNull(Address.scriptForP2pkhAddress(testnet, Address.P2PKH_MAINNET), "testnet addr, mainnet expected")
    }

    @Test
    fun a_bad_checksum_or_garbage_is_refused() {
        val addr = Address.p2pkh(pub, Address.P2PKH_MAINNET)
        val tampered = addr.dropLast(1) + (if (addr.last() == 'A') 'B' else 'A')
        assertNull(Address.scriptForP2pkhAddress(tampered, Address.P2PKH_MAINNET))
        assertNull(Address.scriptForP2pkhAddress("not an address!!", Address.P2PKH_MAINNET))
        assertNull(Address.scriptForP2pkhAddress("", Address.P2PKH_MAINNET))
    }

    @Test
    fun a_valid_base58check_of_the_wrong_length_is_refused() {
        // 20 bytes (no version) is a well-formed base58check payload but not a 21-byte address.
        val notAnAddress = Base58.encodeCheck(ByteArray(20) { 1 })
        assertNull(Address.scriptForP2pkhAddress(notAnAddress, Address.P2PKH_MAINNET))
    }
}
