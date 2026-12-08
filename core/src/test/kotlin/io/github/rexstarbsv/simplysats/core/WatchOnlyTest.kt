// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Watch-only derivation against the gold wallets (g1-simplysats-wallets.json). The account xpub and every
 * derived P2PKH address must match the gold vector byte for byte: a wrong address means a user's funds go
 * somewhere they can't spend from, so exact equality is the only acceptable bar.
 */
class WatchOnlyTest {

    private val wallets: List<Map<String, Any?>> = run {
        @Suppress("UNCHECKED_CAST")
        val all = JsonReader.parseObject(GoldFiles.text("g1-simplysats-wallets.json"))["wallets"] as List<Map<String, Any?>>
        all
    }

    private fun Map<String, Any?>.str(k: String) = this[k] as String

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.strs(k: String) = this[k] as List<String>

    private val mainnet = Address.P2PKH_MAINNET

    // ── the account xpub matches what Kotlin derives from the words ──────────────────────────────

    @Test
    fun the_account_xpub_round_trips_from_the_words() {
        for (w in wallets) {
            assertEquals(w.str("account_xpub"), Keygen.account(w.str("words"), w.str("passphrase")).xpub(), w.str("id"))
        }
    }

    // ── every receive and change address matches the gold vector ─────────────────────────────────

    @Test
    fun receive_addresses_match_the_gold_vector() {
        for (w in wallets) {
            w.strs("receive_m_44h_0h_0h_0_i").forEachIndexed { i, want ->
                assertEquals(want, WatchOnly.receiveAddress(w.str("account_xpub"), i.toLong(), mainnet), "${w.str("id")} receive[$i]")
            }
        }
    }

    @Test
    fun change_addresses_match_the_gold_vector() {
        for (w in wallets) {
            w.strs("change_m_44h_0h_0h_1_i").forEachIndexed { i, want ->
                assertEquals(want, WatchOnly.changeAddress(w.str("account_xpub"), i.toLong(), mainnet), "${w.str("id")} change[$i]")
            }
        }
    }

    @Test
    fun the_derived_public_key_matches_before_hashing_to_an_address() {
        // If the pubkey is right the address will be; this isolates a derivation bug from an encoding bug.
        for (w in wallets) {
            val account = Keygen.account(w.str("words"), w.str("passphrase"))
            for (chain in listOf(WatchOnly.RECEIVE_CHAIN, WatchOnly.CHANGE_CHAIN)) {
                for (index in 0L..4L) {
                    val fromXpub = WatchOnly.publicKeyAt(w.str("account_xpub"), chain, index)
                    assertEquals(Hex.encode(account.child(chain).child(index).pubKey), Hex.encode(fromXpub), "${w.str("id")} $chain/$index")
                }
            }
        }
    }

    @Test
    fun the_change_chain_is_distinct_from_receive() {
        val w = wallets.first()
        assertEquals(w.strs("change_m_44h_0h_0h_1_i")[0], WatchOnly.changeAddress(w.str("account_xpub"), 0, mainnet))
        assertTrue(w.strs("change_m_44h_0h_0h_1_i")[0] != w.strs("receive_m_44h_0h_0h_0_i")[0])
    }

    @Test
    fun a_window_of_receive_addresses_matches_one_by_one() {
        for (w in wallets) {
            val window = WatchOnly.receiveAddresses(w.str("account_xpub"), 0, 3, mainnet)
            assertEquals(w.strs("receive_m_44h_0h_0h_0_i").take(3), window, w.str("id"))
        }
    }

    // ── fail-closed on bad input ─────────────────────────────────────────────────────────────────

    @Test
    fun an_xprv_is_refused_where_an_xpub_is_required() {
        for (w in wallets) {
            assertFailsWith<IllegalArgumentException> { WatchOnly.requireValidXpub(w.str("account_xprv")) }
        }
    }

    @Test
    fun garbage_is_not_a_valid_xpub() {
        for (bad in listOf("", "not-an-xpub", "xpub-too-short")) {
            var threw = false
            try { WatchOnly.requireValidXpub(bad) } catch (e: Exception) { threw = true }
            assertTrue(threw, "should reject: $bad")
        }
    }

    @Test
    fun hardened_indexes_are_refused() {
        val xpub = wallets.first().str("account_xpub")
        assertFailsWith<IllegalArgumentException> { WatchOnly.publicKeyAt(xpub, WatchOnly.RECEIVE_CHAIN, Bip32.HARDENED) }
        assertFailsWith<IllegalArgumentException> { WatchOnly.publicKeyAt(xpub, Bip32.HARDENED, 0) }
    }
}
