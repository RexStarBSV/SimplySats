// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import io.github.rexstarbsv.simplysats.app.ScreenGuard
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import io.github.rexstarbsv.simplysats.core.model.QrFit
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.Role
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.model.privateKeyboard
import io.github.rexstarbsv.simplysats.core.model.SealDetails
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import android.graphics.Bitmap
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import kotlin.math.roundToInt
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.model.ProofState
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.vm.Store
import io.github.rexstarbsv.simplysats.ui.theme.LocalSatsColors

/**
 * Runs work off the main thread, one at a time. Checking a PIN or password runs Argon2id twice (the lock, then the wallet),
 * which takes seconds on a slow phone and would freeze the screen, and the system would stop an app that stays frozen.
 */
@Composable
fun rememberOffMain(): (() -> Unit) -> Unit {
    val scope = rememberCoroutineScope()
    val busy = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    return { work ->
        if (busy.compareAndSet(false, true)) {
            scope.launch(Dispatchers.Default) {
                try { work() } finally { busy.set(false) }
            }
        }
    }
}

@Composable
fun <S> Store<S>.observe(): S {
    var current by remember(this) { mutableStateOf(state) }
    DisposableEffect(this) {
        current = state
        val off = subscribe { current = state }
        onDispose { off() }
    }
    return current
}

/** The buttons a screen with a code keeps at its bottom, outside the scrolling part. */
class PinnedSlot {
    private class Entry(val key: Any, val content: @Composable ColumnScope.() -> Unit)

    private val entries = mutableStateListOf<Entry>()

    /** What is drawn: the block registered last, and an earlier one again when the later one leaves. */
    val content: (@Composable ColumnScope.() -> Unit)? get() = entries.lastOrNull()?.content

    fun set(key: Any, content: @Composable ColumnScope.() -> Unit) {
        val at = entries.indexOfFirst { it.key === key }
        if (at >= 0) entries[at] = Entry(key, content) else entries.add(Entry(key, content))
    }

    fun remove(key: Any) { entries.removeAll { it.key === key } }
}

/** The scrolling part of a screen: its height, where it starts in the window and how far it is scrolled, so a code can size itself to the room. */
class Viewport(val scroll: ScrollState) {
    var heightPx by mutableIntStateOf(0)
    var topPx by mutableFloatStateOf(0f)
}

val LocalPinned = compositionLocalOf<PinnedSlot?> { null }
val LocalViewport = compositionLocalOf<Viewport?> { null }

/** Whether level 3 is switched on in this build (core's [Level3]); the debug gallery supplies the other state to draw it. */
val LocalLevel3 = compositionLocalOf { io.github.rexstarbsv.simplysats.core.signer.Level3.enabled }

/**
 * The main button or buttons of a screen, kept at its bottom above the navigation bar while the content above them scrolls
 * only when it truly overflows. Inside a [ScreenScaffold] (or [CenteredScroll]) they are drawn pinned and the content is given
 * the room that is left; anywhere else (a dialog, the gallery's own host) they are drawn where they are. A quiet second
 * button that answers the same question belongs in the same block.
 */
@Composable
fun PinnedBottom(content: @Composable ColumnScope.() -> Unit) {
    val slot = LocalPinned.current
    if (slot == null) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
        return
    }
    val key = remember { Any() }
    SideEffect { slot.set(key, content) }
    DisposableEffect(slot) { onDispose { slot.remove(key) } }
}

@Composable
private fun PinnedHost(slot: PinnedSlot) {
    val c = slot.content ?: return
    val scroll = rememberProbedScroll("Components1")
    val fade = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.16f)
    Surface(Modifier.fillMaxWidth().atMostHalf(), color = MaterialTheme.colorScheme.background, tonalElevation = 3.dp) {
        Column(
            Modifier
                .drawWithContent {
                    drawContent()
                    if (scroll.canScrollForward) drawRect(Brush.verticalGradient(listOf(Color.Transparent, fade)), topLeft = Offset(0f, size.height - 24.dp.toPx()), size = Size(size.width, 24.dp.toPx()))
                }
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            content = c,
        )
    }
}

/** At most half of the room the parent offers, so pinned buttons at the largest font never take the screen from the content; they scroll inside that. */
private fun Modifier.atMostHalf(): Modifier = layout { measurable, constraints ->
    val cap = if (constraints.hasBoundedHeight) constraints.maxHeight / 2 else constraints.maxHeight
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = cap))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/**
 * A screen with no top bar and little content (the lock screen, the start-up error panel): the content is centred when it
 * fits, scrolls when it does not, and the pinned buttons stay below it.
 */
@Composable
fun CenteredScroll(modifier: Modifier = Modifier, horizontalAlignment: Alignment.Horizontal = Alignment.CenterHorizontally, content: @Composable ColumnScope.() -> Unit) {
    val pinned = remember { PinnedSlot() }
    Column(modifier.fillMaxSize().safeDrawingPadding()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val min = maxHeight
            CompositionLocalProvider(LocalPinned provides pinned) {
                Column(
                    Modifier.fillMaxWidth().heightIn(min = min).verticalScroll(rememberProbedScroll("Components2")).padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                    horizontalAlignment = horizontalAlignment,
                    content = content,
                )
            }
        }
        PinnedHost(pinned)
    }
}

/** The text of a dialog: it scrolls when the dialog is shorter than the text (a small screen, a large font), so no line is cut off. */
@Composable
fun DialogColumn(spacing: Dp = 8.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.verticalScroll(rememberProbedScroll("Components3")), verticalArrangement = Arrangement.spacedBy(spacing), content = content)
}

/**
 * A QR code that takes the room the screen has: below the text above it, above the pinned button, never under 40 percent of
 * the width ([QrFit.MIN_FRACTION]) and never over [max]. [below] is the height of what is drawn under it (a frame counter).
 * Where no room is known (the gallery) it is [max] or the width, whichever is smaller.
 */
@Composable
fun FitQr(text: String, modifier: Modifier = Modifier, max: Dp = 320.dp, below: Dp = 0.dp, onClick: (() -> Unit)? = null) {
    val vp = LocalViewport.current
    val density = LocalDensity.current.density
    var offsetPx by remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(
        modifier.fillMaxWidth().onGloballyPositioned { c ->
            if (vp != null) offsetPx = c.positionInWindow().y - vp.topPx + vp.scroll.value
        },
        contentAlignment = Alignment.Center,
    ) {
        val full = minOf(maxWidth, max).value
        val room = if (vp == null || vp.heightPx == 0) full else (vp.heightPx - offsetPx) / density - below.value - 12f
        QrCode(text, QrFit.side(full, room).dp, onClick = onClick)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenScaffold(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    scroll: Boolean = true,
    /** A camera screen: the bar is black like the rest of the area round the picture, not the brand colour. */
    cameraBar: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val pinned = remember { PinnedSlot() }
    val scrollState = rememberProbedScroll("Components4")
    val viewport = remember { Viewport(scrollState) }
    // every screen with a bar hides the keyboard when it is left, and the back arrow hides it before it goes back
    HideKeyboardOnLeave()
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = { keyboard?.hide(); focus.clearFocus(); onBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                        }
                    }
                },
                actions = actions,
                colors = if (cameraBar) TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White,
                ) else TopAppBarDefaults.topAppBarColors(
                    containerColor = LocalSatsColors.current.banner,
                    titleContentColor = LocalSatsColors.current.onBrand,
                    navigationIconContentColor = LocalSatsColors.current.onBrand,
                    actionIconContentColor = LocalSatsColors.current.onBrand,
                ),
            )
            val measured = modifier.weight(1f).fillMaxWidth().onGloballyPositioned { c ->
                viewport.heightPx = c.size.height
                viewport.topPx = c.positionInWindow().y
            }
            val body = if (scroll) measured.verticalScroll(scrollState) else measured
            CompositionLocalProvider(LocalPinned provides pinned, LocalViewport provides viewport) {
                val tight = LocalDensity.current.fontScale > 1.15f
                Column(body.padding(horizontal = 16.dp, vertical = if (tight) 2.dp else 6.dp), verticalArrangement = Arrangement.spacedBy(if (tight) 1.dp else 6.dp)) {
                    content()
                }
                PinnedHost(pinned)
            }
        }
    }
}

@Composable
fun AppButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = LocalSatsColors.current.brand,
            contentColor = LocalSatsColors.current.onBrand,
        ),
    ) { Text(text) }
}

@Composable
fun DangerButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
    ) { Text(text) }
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    // The secondary pill: the same shape as the main button, outlined in the brand colour instead of filled.
    androidx.compose.material3.OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        border = androidx.compose.foundation.BorderStroke(1.5.dp, LocalSatsColors.current.brand),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onBackground),
    ) { Text(text) }
}

@Composable
fun AppField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    /** A PIN: digits on the keypad, and hidden. */
    numeric: Boolean = false,
    mono: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    /** Off for a field where a corrected word changes the meaning, such as a PayMail name. */
    autoCorrect: Boolean = true,
    error: String? = null,
    readOnly: Boolean = false,
    singleLine: Boolean = true,
    trailing: @Composable (() -> Unit)? = null,
    /** What the field is for. A secret kind (words, 25th word, PIN, password, private key, rolls) is typed on a private keyboard. */
    kind: FieldKind? = null,
    /** Words typed from paper get the show/hide toggle too (every password and PIN field has it already). */
    hideable: Boolean = false,
    /** Only the setup and restore word fields and the 25th-word fields set this: their value lives in the setup state and is shown again after the wipe. */
    keepWhenHidden: Boolean = false,
    /** Takes focus (and the keyboard) when it appears, or lets the caller focus it later. */
    focus: FieldFocus? = null,
    /** A key or code that is checked against paper: shown over several lines, so the whole of it is in view. */
    wrap: Boolean = false,
) {
    val fieldKind = kind ?: if (numeric) FieldKind.PIN else if (password) FieldKind.PASSWORD else FieldKind.TEXT
    if (fieldKind.privateKeyboard) {
        PrivateField(value, onChange, label, modifier, fieldKind, mono, error, readOnly, hideable, focus, keepWhenHidden, wrap)
        return
    }
    val c = MaterialTheme.colorScheme
    var focused by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = { if (focused) ScreenGuard.input(); onChange(it) },
        label = { Text(label) },
        modifier = (if (focus != null) modifier.focusRequester(focus.requester) else modifier).onFocusChanged { focused = it.isFocused }.fillMaxWidth(),
        singleLine = singleLine,
        readOnly = readOnly,
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        trailingIcon = trailing,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrect = autoCorrect),
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = if (mono) FontFamily.Monospace else FontFamily.SansSerif),
        colors = TextFieldDefaults.colors(
            focusedTextColor = c.onSurface,
            unfocusedTextColor = c.onSurface,
            focusedContainerColor = c.surface,
            unfocusedContainerColor = c.surface,
            errorContainerColor = c.surface,
            focusedLabelColor = c.onSurfaceVariant,
            unfocusedLabelColor = c.onSurfaceVariant,
            errorLabelColor = c.error,
            focusedIndicatorColor = c.primary,
            unfocusedIndicatorColor = c.outline,
            cursorColor = c.onSurface,
            errorSupportingTextColor = c.error,
            focusedSupportingTextColor = c.onSurfaceVariant,
            unfocusedSupportingTextColor = c.onSurfaceVariant,
        ),
    )
}

/**
 * The layout of a screen with a camera: the instruction text sits in its own region, which takes whatever height the
 * camera view and the buttons leave and scrolls when that is short, and the camera and buttons are measured first and
 * kept in place. The text is never squeezed by the camera view. The host screen must not scroll ([ScreenScaffold]
 * `scroll = false`), because this column scrolls its text by itself.
 */
@Composable
fun ScanLayout(
    top: @Composable ColumnScope.() -> Unit,
    middle: @Composable ColumnScope.() -> Unit,
    bottom: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.weight(1f, fill = false).heightIn(min = 96.dp).verticalScroll(rememberProbedScroll("Components5")),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = top,
        )
        middle()
        bottom()
    }
}

/** The same parts drawn in order inside a host that scrolls (the debug gallery). */
@Composable
fun ScanInline(
    top: @Composable ColumnScope.() -> Unit,
    middle: @Composable ColumnScope.() -> Unit,
    bottom: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        top()
        middle()
        bottom()
    }
}

/** Whether a marker of [markerHeightPx] at [markerTopPx] (window coordinates) lies inside, or above, the visible part of a scrolling page. */
fun markerInView(markerTopPx: Float, markerHeightPx: Int, viewTopPx: Float, viewHeightPx: Int): Boolean =
    viewHeightPx > 0 && markerTopPx + markerHeightPx <= viewTopPx + viewHeightPx

/**
 * A one-pixel line placed after text the person must have read before going on: [onSeen] runs once the line has been scrolled
 * into view (at once on a page that does not scroll). A new [key] starts again.
 */
@Composable
fun SeenMarker(key: Any?, onSeen: () -> Unit) {
    val vp = LocalViewport.current
    var y by remember { mutableFloatStateOf(Float.NaN) }
    val inView by remember(key) { derivedStateOf { !y.isNaN() && (vp == null || markerInView(y, 1, vp.topPx, vp.heightPx)) } }
    // it must stay in view for a moment: while a page is first laid out, the room for its text is briefly larger than it ends up
    LaunchedEffect(key, inView) {
        if (inView) {
            kotlinx.coroutines.delay(300)
            onSeen()
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).onGloballyPositioned { y = it.positionInWindow().y })
}

/**
 * A part of a page folded to one slim row: its title, its state in one line (in the error colour when the state needs
 * attention) and Show or Hide. A part that has something to say (a problem, a question, a typed value) opens by itself.
 */
@Composable
fun FoldSection(title: String, summary: String, startOpen: Boolean = false, alert: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shown = open || startOpen
    Row(
        // a part held open by its own problem or question cannot be closed, so it shows neither Hide nor a tap that does nothing
        Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (startOpen) Modifier else Modifier.clickable { open = !shown }),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
            if (alert) ErrorText(summary) else Muted(summary)
        }
        if (!startOpen) Text(stringResource(if (shown) R.string.fold_hide else R.string.fold_show), color = MaterialTheme.colorScheme.primary)
    }
    if (shown) Column(verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.headlineLarge.copy(fontSize = 22.sp, lineHeight = 28.sp), color = MaterialTheme.colorScheme.onBackground)
}

@Composable
fun Body(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 21.sp), color = MaterialTheme.colorScheme.onBackground, modifier = modifier)
}

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 18.sp), color = LocalSatsColors.current.muted, modifier = modifier)
}

/**
 * The release version as a bare, muted string on the first screens (unlock, first setup). A quiet label
 * only: a lookalike app can print any string, so it is never styled as a check and carries no seal. The
 * real check is the SHA-256 and signing certificate compared before installing (More, About has the detail).
 */
@Composable
fun VersionLabel() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }.getOrDefault("") }
    if (version.isNotEmpty()) Muted(version)
}

@Composable
fun ErrorText(text: String?) {
    if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

/** A tick with its text: the whole row is one control with the text as its name, so a screen reader says what is being ticked. */
@Composable
fun TickRow(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    text: String,
    modifier: Modifier = Modifier,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium,
) {
    Row(
        modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = null)
        Text(text, style = style, color = MaterialTheme.colorScheme.onBackground)
    }
}

@Composable
fun WarningCard(text: String, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(12.dp)) {
        Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyLarge, color = LocalSatsColors.current.warning)
    }
}

/** The saved history cannot be read: the plain reason and Retry, in place of every figure that would come from it. */
@Composable
fun HistoryUnavailableNote(onRetry: () -> Unit) {
    WarningCard(stringResource(R.string.history_unavailable_why))
    QuietButton(stringResource(R.string.retry), onRetry)
}

@Composable
fun InfoCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(if (LocalDensity.current.fontScale > 1.15f) 8.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
}

@Composable
fun Fact(label: String, value: String, mono: Boolean = false, copyText: String? = null, copyLabel: String? = null, copyKind: CopyKind = CopyKind.ADDRESS) {
    Column {
        Muted(label)
        Text(
            value,
            modifier = if (copyText != null && copyLabel != null) Modifier.copyOnLongPress(copyText, copyLabel, copyKind) else Modifier,
            style = MaterialTheme.typography.bodyLarge,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.SansSerif,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun proofLabel(state: ProofState): String = stringResource(
    when (state) {
        ProofState.PROVEN -> R.string.state_proven
        ProofState.REPORTED -> R.string.state_reported
        ProofState.IMMATURE -> R.string.state_immature
        ProofState.UNUSED -> R.string.state_unused
    },
)

/** Minimum seal sizes: 48 dp wherever an address seal is drawn, 96 dp on confirmation surfaces (BRC-271 proposal). */
object SealSizes {
    val ADDRESS = 48.dp
    val CONFIRM = 96.dp
}

/**
 * A seal at its small size. Tapping it opens the sheet with the seal large (see [SealSheet]); this holds for every seal
 * in the app. [subject] is the address text behind an address seal.
 */
@Composable
fun SealView(seal: Seal, size: Dp = SealSizes.ADDRESS, modifier: Modifier = Modifier, subject: String? = null, generic: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.seal_open)
    val host = LocalSealOpener.current
    SealPicture(seal, size, modifier.clickable(onClickLabel = label, role = Role.Button) {
        if (host != null) host(SealDetails(seal, subject, generic)) else open = true
    })
    if (open) SealSheet(SealDetails(seal, subject, generic)) { open = false }
}

@Composable
fun SealPicture(seal: Seal, size: Dp, modifier: Modifier = Modifier) {
    val image = remember(seal) { sealImage(seal) }
    Canvas(modifier.size(size)) {
        drawImage(
            image,
            srcSize = IntSize(image.width, image.height),
            dstSize = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt()),
            filterQuality = FilterQuality.None,
        )
    }
}

/** The seal's own pixels from the Inkan engine, drawn as they are: no tint, no theme colour. */
fun sealImage(seal: Seal): ImageBitmap {
    val n = InkanSealProvider.canvas
    return Bitmap.createBitmap(InkanSealProvider.argb(seal), n, n, Bitmap.Config.ARGB_8888).asImageBitmap()
}

@Composable
fun SealLine(seal: Seal, size: Dp = SealSizes.ADDRESS, subject: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SealView(seal, size, subject = subject)
        Text(seal.code, Modifier.copySealCode(seal), fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onBackground)
    }
}

@Composable
/** [copyText], when set (an address or a payment link the code shows), is copied on a long press. */
fun QrCode(text: String, size: Dp = 200.dp, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, copyText: String? = null, copyIsLink: Boolean = true, onDoubleClick: (() -> Unit)? = null) {
    val matrix = remember(text) {
        io.github.rexstarbsv.simplysats.core.print.QrFalseFinder.encode(text)
    }
    val base = modifier.size(size).background(Color.White, RoundedCornerShape(8.dp)).padding(8.dp)
    val shown = if (copyText != null) base.copyOnLongPress(copyText, stringResource(if (copyIsLink) R.string.copy_link_label else R.string.copy_address_label), CopyKind.ADDRESS, onClick, onDoubleClick) else if (onClick != null) base.clickable(onClick = onClick) else base
    Canvas(shown) {
        val cell = this.size.width / matrix.width
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix.get(x, y)) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

@Composable
fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    /** A line under the list. */
    note: String? = null,
    /** A tap only marks the choice; it applies, and the window closes, when Apply is pressed. Close drops it. */
    withApply: Boolean = false,
) {
    var marked by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(selected) }
    val choose = { value: T -> if (withApply) marked = value else { onSelect(value); onDismiss() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberProbedScroll("Components6"))) {
                for ((value, label) in options) {
                    Row(
                        Modifier.fillMaxWidth().clickable { choose(value) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == (if (withApply) marked else selected), onClick = { choose(value) })
                        Text(label, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                if (note != null) Muted(note, Modifier.padding(top = 12.dp))
            }
        },
        confirmButton = {
            if (withApply) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietButton(stringResource(R.string.close), onDismiss)
                    AppButton(stringResource(R.string.apply), { onSelect(marked); onDismiss() })
                }
            } else QuietButton(stringResource(R.string.close), onDismiss)
        },
    )
}

@Composable
fun ListRow(text: String, modifier: Modifier = Modifier, value: String? = null, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(vertical = if (LocalDensity.current.fontScale > 1.15f) 4.dp else 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
        if (value != null) Muted(value)
    }
}

@Composable
fun Divider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

@Composable
fun Gap(h: Dp = 8.dp) = Spacer(Modifier.height(h))
