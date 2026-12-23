// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.help.HelpBlock
import io.github.rexstarbsv.simplysats.core.help.HelpDoc
import io.github.rexstarbsv.simplysats.core.help.HelpFiles
import io.github.rexstarbsv.simplysats.core.help.HelpParser
import io.github.rexstarbsv.simplysats.core.help.HelpSpan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TARGET = "section"

/** The manual text of the app's language from the app's own assets, or the English one. Nothing is fetched; nothing is opened. */
private fun loadManual(context: android.content.Context): HelpDoc {
    val locale = context.resources.configuration.locales[0]
    fun read(path: String) = context.assets.open(path).use { String(it.readBytes(), Charsets.UTF_8) }
    val text = runCatching { read(HelpFiles.assetFor(locale)) }.getOrElse { read(HelpFiles.FALLBACK) }
    return HelpParser.parse(text)
}

/**
 * The whole manual in the app's language. A link to another section jumps there and remembers where you were; Back
 * returns through those jumps one at a time and leaves the screen when there are none. Links to web addresses are
 * shown as text and are never opened.
 */
@Composable
fun HelpScreen(onBack: () -> Unit, start: String? = null, onHome: (() -> Unit)? = null) {
    val context = LocalContext.current
    val doc by produceState<HelpDoc?>(null) { value = withContext(Dispatchers.IO) { loadManual(context) } }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val trail = remember { mutableStateListOf<Int>() }
    fun jump(id: String) {
        val d = doc ?: return
        val to = d.indexOf(id)
        if (to < 0) return
        trail.add(list.firstVisibleItemIndex)
        scope.launch { list.scrollToItem(to) }
    }
    fun back() {
        if (trail.isEmpty()) { onBack(); return }
        val at = trail.removeAt(trail.lastIndex)
        scope.launch { list.scrollToItem(at) }
    }
    BackHandler(enabled = trail.isNotEmpty()) { back() }
    androidx.compose.runtime.LaunchedEffect(doc) {
        val d = doc ?: return@LaunchedEffect
        val i = start?.let { d.indexOf(it) } ?: -1
        if (i >= 0) list.scrollToItem(i)
    }
    ScreenScaffold(
        title = stringResource(R.string.more_help),
        onBack = { back() },
        scroll = false,
        actions = {
            QuietButton(stringResource(R.string.help_contents), { jump("contents") })
            if (onHome != null) QuietButton(stringResource(R.string.help_home), onHome, Modifier.padding(start = 4.dp))
        },
    ) {
        // old phones: a finger move counts as a scroll sooner, so a small slow swipe moves the page (the stock slop is 8 dp)
        val base = androidx.compose.ui.platform.LocalViewConfiguration.current
        val eased = remember(base) { EasedSlop(base) }
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides eased) {
            ManualList(doc, list, ::jump)
        }
    }
}

@Composable
private fun ColumnScope.ManualList(doc: HelpDoc?, list: androidx.compose.foundation.lazy.LazyListState, jump: (String) -> Unit) {
    val blocks = doc?.blocks.orEmpty()
    val link = MaterialTheme.colorScheme.primary
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list) {
        items(blocks.size) { i ->
            when (val b = blocks[i]) {
                is HelpBlock.Heading -> Text(
                    styled(b.spans, link),
                    style = when (b.level) { 1 -> MaterialTheme.typography.headlineSmall; 2 -> MaterialTheme.typography.titleLarge; else -> MaterialTheme.typography.titleMedium },
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = if (b.level == 1) 4.dp else 20.dp, bottom = 6.dp),
                )
                is HelpBlock.Para -> Linked(b.spans, link, jump, Modifier.padding(vertical = 6.dp))
                is HelpBlock.Bullet -> Linked(b.spans, link, jump, Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp), prefix = "• ")
                is HelpBlock.Numbered -> Linked(b.spans, link, jump, Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp), prefix = "${b.number}. ")
                is HelpBlock.Code -> Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(b.text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                }
            }
        }
    }
}

@Composable
private fun Linked(spans: List<HelpSpan>, link: androidx.compose.ui.graphics.Color, jump: (String) -> Unit, modifier: Modifier, prefix: String = "") {
    val text = remember(spans, link) { styled(spans, link, prefix) }
    ClickableText(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onBackground),
        onClick = { off -> text.getStringAnnotations(TARGET, off, off).firstOrNull()?.let { jump(it.item) } },
    )
}

private fun styled(spans: List<HelpSpan>, link: androidx.compose.ui.graphics.Color, prefix: String = ""): AnnotatedString = buildAnnotatedString {
    append(prefix)
    for (s in spans) {
        val style = SpanStyle(
            fontWeight = if (s.bold) FontWeight.Bold else null,
            fontFamily = if (s.code) FontFamily.Monospace else null,
            color = if (s.target != null) link else androidx.compose.ui.graphics.Color.Unspecified,
            textDecoration = if (s.target != null) TextDecoration.Underline else null,
        )
        if (s.target != null) {
            pushStringAnnotation(TARGET, s.target!!)
            withStyle(style) { append(s.text) }
            pop()
        } else {
            withStyle(style) { append(s.text) }
        }
    }
}

/** The phone's own touch settings with a smaller slop (half), so short finger moves start a scroll in the manual. */
private class EasedSlop(private val base: androidx.compose.ui.platform.ViewConfiguration) : androidx.compose.ui.platform.ViewConfiguration by base {
    override val touchSlop: Float get() = base.touchSlop * 0.5f
}
