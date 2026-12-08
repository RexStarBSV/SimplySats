// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.QrFit
import io.github.rexstarbsv.simplysats.core.model.Reveal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The show/hide toggle of a secret field, and how small a QR code may be drawn. */
class RevealTest {
    @Test
    fun `a field starts hidden and only a tap shows it`() {
        val r = Reveal()
        assertFalse(r.shown)
        r.fieldFocusChanged(true)
        r.windowFocusChanged(true)
        assertFalse(r.shown, "gaining focus shows nothing")
        r.toggle()
        assertTrue(r.shown)
        r.toggle()
        assertFalse(r.shown)
    }

    @Test
    fun `it hides again when the field loses focus, when the window loses focus and when the screen is left`() {
        val r = Reveal()
        r.toggle(); r.fieldFocusChanged(false)
        assertFalse(r.shown)
        r.toggle(); r.windowFocusChanged(false)
        assertFalse(r.shown)
        r.toggle(); r.screenLeft()
        assertFalse(r.shown)
        r.toggle(); r.fieldFocusChanged(true); r.windowFocusChanged(true)
        assertTrue(r.shown, "a change to focus does not hide it")
    }

    @Test
    fun `a code never shrinks under 40 percent of the full width and never grows past it`() {
        assertEquals(0.4f, QrFit.MIN_FRACTION)
        assertEquals(131.2f, QrFit.side(328f, 10f), 0.01f)
        assertEquals(328f, QrFit.side(328f, 900f))
        assertEquals(200f, QrFit.side(328f, 200f))
        assertEquals(131.2f, QrFit.side(328f, -5f), 0.01f)
    }
}
