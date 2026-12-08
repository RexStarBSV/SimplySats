// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.vault.LockLostGate
import io.github.rexstarbsv.simplysats.core.vault.LockLostMarker
import io.github.rexstarbsv.simplysats.core.vault.LockLostVerdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LockLostGateTest {
    private class Marker(var on: Boolean = false, var writable: Boolean = true, var readable: Boolean = true) : LockLostMarker {
        override fun isSet(): Boolean = if (readable) on else error("unreadable")
        override fun set(): Boolean { if (writable) on = true; return writable }
        override fun clear() { on = false }
    }

    @Test
    fun theFirstFailureIsRetryAndOffersNoErase() {
        val m = Marker()
        val g = LockLostGate(m)
        assertEquals(LockLostVerdict.RETRY, g.observe(true))
        assertFalse(g.eraseAllowed)
        assertTrue(m.on)
    }

    @Test
    fun aSecondFailureOnANewStartIsLost() {
        val m = Marker()
        LockLostGate(m).observe(true)
        val g = LockLostGate(m)
        assertEquals(LockLostVerdict.LOST, g.observe(true))
        assertTrue(g.eraseAllowed)
    }

    @Test
    fun theSameRunNeverCountsTwice() {
        val g = LockLostGate(Marker())
        g.observe(true)
        assertEquals(LockLostVerdict.RETRY, g.observe(true))
        assertFalse(g.eraseAllowed)
    }

    @Test
    fun aSuccessfulReadClearsTheMarker() {
        val m = Marker()
        LockLostGate(m).observe(true)
        val g = LockLostGate(m)
        assertEquals(LockLostVerdict.CLEAR, g.observe(false))
        assertFalse(m.on)
        assertEquals(LockLostVerdict.RETRY, LockLostGate(m).observe(true))
    }

    @Test
    fun aFailureThenSuccessThenFailureStartsOver() {
        val m = Marker()
        LockLostGate(m).observe(true)
        LockLostGate(m).observe(false)
        val g = LockLostGate(m)
        assertEquals(LockLostVerdict.RETRY, g.observe(true))
        assertFalse(g.eraseAllowed)
    }

    @Test
    fun aMarkerThatCannotBeWrittenNeverLetsTheEraseThrough() {
        val m = Marker(writable = false)
        repeat(3) {
            val g = LockLostGate(m)
            assertEquals(LockLostVerdict.RETRY, g.observe(true))
            assertFalse(g.eraseAllowed)
        }
    }

    @Test
    fun aMarkerThatCannotBeReadNeverLetsTheEraseThrough() {
        val m = Marker(on = true, readable = false)
        val g = LockLostGate(m)
        assertEquals(LockLostVerdict.RETRY, g.observe(true))
        assertFalse(g.eraseAllowed)
    }

    @Test
    fun resetAfterAnEraseClearsTheMarker() {
        val m = Marker()
        LockLostGate(m).observe(true)
        val g = LockLostGate(m)
        g.observe(true)
        g.reset()
        assertFalse(m.on)
        assertFalse(g.eraseAllowed)
    }
}
