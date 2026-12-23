// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/** How many pills of these [widths] fit whole on one line of [room], [gap] apart. The first always counts. */
internal fun pillsThatFit(widths: List<Int>, gap: Int, room: Int): Int {
    if (widths.isEmpty()) return 0
    var used = widths[0]
    var n = 1
    while (n < widths.size && used + gap + widths[n] <= room) {
        used += gap + widths[n]
        n++
    }
    return n
}

/**
 * The words that match what is typed so far, on one line. Only pills that fit whole are shown: a plain Row squeezed the last
 * one into the width left over, which stacked its letters in a column, or left a tall empty gap when no width was left.
 * Typing more letters brings up a word that did not fit: four letters are enough for any word of the list.
 */
@Composable
fun WordSuggestions(words: List<String>, onPick: (String) -> Unit) {
    if (words.isEmpty()) return
    Layout(content = { words.forEach { w -> QuietButton(w, { onPick(w) }) } }, modifier = Modifier.fillMaxWidth()) { items, limits ->
        val gap = 4.dp.roundToPx()
        val room = limits.maxWidth
        val pills = items.mapIndexed { i, m -> m.measure(if (i == 0) Constraints(maxWidth = room) else Constraints()) }
        val shown = pills.take(pillsThatFit(pills.map { it.width }, gap, room))
        layout(room, shown.maxOf { it.height }) {
            var x = 0
            shown.forEach { it.placeRelative(x, 0); x += it.width + gap }
        }
    }
}
