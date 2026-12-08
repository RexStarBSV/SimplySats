// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.check

/** What the checker can say about text typed or pasted as the data of a seal, where every character counts. */
object CheckerText {
    /** True when the text starts or ends with white space or holds a line break: it cannot be seen, and it changes the seal. */
    fun hasInvisibleEdge(text: String): Boolean =
        text.isNotEmpty() && (text.first().isWhitespace() || text.last().isWhitespace() || text.any { it == '\n' || it == '\r' })
}
