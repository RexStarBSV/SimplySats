// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The shim's bounded isolation pool answers a refused new group with its own coded reply. */
class Socks5PoolReplyTest {
    @Test
    fun pool_full_and_bad_key_have_plain_words() {
        assertTrue(Socks5.reason(0xE0).contains("isolation"))
        assertTrue(Socks5.reason(0xE1).contains("isolation key"))
    }

    @Test
    fun a_full_pool_is_not_a_far_end_refusal() {
        // A refused isolation group says nothing about the site; it must never read as the site refusing us.
        assertFalse(Socks5.isRefusal(0xE0))
        assertFalse(Socks5.isRefusal(0xE1))
        assertEquals("the Tor proxy refused the connection (code 233)", Socks5.reason(0xE9))
    }
}
