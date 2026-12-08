// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class KeygenTest {
    private val abandon = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    @Test
    fun the_path_is_fixed_and_the_known_first_address_comes_out() {
        assertEquals("m/44'/0'/0'", Keygen.PATH)
        val account = Keygen.account(abandon)
        assertEquals(3, account.depth)
        assertEquals(Bip32.HARDENED, account.childNumber)
        assertEquals("1LqBGSKuX5yYUonjxT5qGfpUsXKYYWeabA", Keygen.address(account, Keygen.RECEIVE, 0))
    }

    @Test
    fun new_phrases_are_24_words_by_default_and_12_on_request() {
        assertEquals(24, Keygen.newMnemonic().split(" ").size)
        assertEquals(12, Keygen.newMnemonic(12).split(" ").size)
        assertFailsWith<IllegalArgumentException> { Keygen.newMnemonic(18) }
        assertTrue(Bip39.isValidMnemonic(Keygen.newMnemonic()))
    }

    @Test
    fun only_chains_0_and_1_and_a_valid_phrase_are_accepted() {
        val account = Keygen.account(abandon)
        assertFailsWith<IllegalArgumentException> { Keygen.key(account, 2, 0) }
        assertFailsWith<IllegalArgumentException> { Keygen.key(account, 0, Bip32.HARDENED) }
        assertFailsWith<IllegalArgumentException> { Keygen.account(abandon.replace("about", "abandon")) }
        assertFailsWith<IllegalArgumentException> { Keygen.signingKey(ExtendedFormat.parseXpub(account.xpub()), 0, 0) }
    }
}
