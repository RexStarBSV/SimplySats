// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.check

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckerTextTest {
    @Test
    fun anEndSpaceOrALineBreakIsFlagged() {
        assertTrue(CheckerText.hasInvisibleEdge("abc "))
        assertTrue(CheckerText.hasInvisibleEdge(" abc"))
        assertTrue(CheckerText.hasInvisibleEdge("abc\n"))
        assertTrue(CheckerText.hasInvisibleEdge("a\nb"))
        assertTrue(CheckerText.hasInvisibleEdge("a\rb"))
    }

    @Test
    fun plainTextAndEmptyTextAreNot() {
        assertFalse(CheckerText.hasInvisibleEdge(""))
        assertFalse(CheckerText.hasInvisibleEdge("a b c"))
    }
}
