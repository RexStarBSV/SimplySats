// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import io.github.rexstarbsv.simplysats.app.ScreenGuard
import android.annotation.SuppressLint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.model.Reveal
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.model.FieldPolicy
import io.github.rexstarbsv.simplysats.core.model.FieldRules

/**
 * A text field for words, the 25th word, a PIN, a password, a private key or dice rolls. It is a platform text field because
 * Compose 1.6 cannot ask the keyboard not to learn: it carries `IME_FLAG_NO_PERSONALIZED_LEARNING`, no suggestions and no
 * auto-correct, no autofill, no copy, cut, paste or share (so nothing goes to the clipboard or its history), and no extracted
 * text window. The rules are core's [FieldPolicy]; a source test checks that this file applies every one.
 */
@Composable
fun PrivateField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    kind: FieldKind,
    mono: Boolean = false,
    error: String? = null,
    readOnly: Boolean = false,
    /** Words that are typed from paper (Spend from paper) also get the show/hide toggle, hidden by default. */
    hideable: Boolean = false,
    focus: FieldFocus? = null,
    /** True only where the value lives in a view model that is wiped when the app locks; every other private field reports the hide-wipe as empty text. */
    keepWhenHidden: Boolean = false,
    /** Shown (not hidden) over up to four lines instead of one that scrolls sideways. */
    wrap: Boolean = false,
    /** A button at the end of the label line, such as Paste for an address. */
    trailing: @Composable (() -> Unit)? = null,
) {
    val rules = FieldPolicy.rules(kind)
    val toggle = rules.hidden || hideable
    val c = MaterialTheme.colorScheme
    val onChangeNow by rememberUpdatedState(onChange)
    val valueNow by rememberUpdatedState(value)
    val density = LocalDensity.current.density
    val text = c.onSurface.toArgb()
    val muted = c.onSurfaceVariant.toArgb()
    val line = (if (error != null) c.error else c.outline).toArgb()
    val fill = c.surface.toArgb()
    val startShown = LocalFieldsStartShown.current && toggle
    val reveal = remember { Reveal(startShown) }
    var shown by remember { mutableStateOf(startShown) }
    val applied = remember { Applied(if (toggle) !startShown else rules.hidden, kind) }
    val hide = { reveal.screenLeft(); shown = false }
    if (toggle) {
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) hide() }
            owner.lifecycle.addObserver(watcher)
            onDispose {
                owner.lifecycle.removeObserver(watcher)
                hide()
            }
        }
    }
    if (focus != null) DisposableEffect(focus) { onDispose { focus.edit = null } }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                color = if (error != null) c.error else c.onSurfaceVariant,
            )
            if (toggle) {
                val word = stringResource(if (shown) R.string.field_hide else R.string.field_show)
                val description = stringResource(if (shown) R.string.field_hide_description else R.string.field_show_description, label)
                TextButton(
                    onClick = { reveal.toggle(); shown = reveal.shown },
                    modifier = Modifier.semantics { contentDescription = description },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) { Text(word, style = MaterialTheme.typography.bodySmall) }
            }
            trailing?.invoke()
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            factory = { ctx ->
                // D7: the toolbar callbacks below stop the floating menu, and nothing stopped
                // Ctrl+C from a hardware keyboard: onTextContextMenuItem was never overridden, and a
                // word field uses the visible-password variation with no transformation, which
                // satisfies the platform's own copy check. The word then reached the system clipboard
                // without the sensitive flag this app's own copy helper sets.
                object : EditText(ctx) {
                    /**
                     * D5: MainActivity.onStop calls super.onStop() before onBackground(), so the
                     * recomposer has already paused and nothing recomposes until the next start. Every
                     * EditText of the word list kept its text, strongly reachable, for as long as the
                     * app sat in the background. The comment above abandonSetup, "let go of anything
                     * shown or typed, words included", was true of the view model only. The view lets
                     * go of its own text when its window goes away, which is the same moment.
                     *
                     * For the setup word fields the wipe is silent: it only clears what is on screen, and the view model keeps what
                     * the user typed. Reporting it made a rotation, a step change or the level 2 cover
                     * erase the typed words and the 25th word. When the window comes back the field shows
                     * the current value again.
                     */
                    override fun onWindowVisibilityChanged(visibility: Int) {
                        super.onWindowVisibilityChanged(visibility)
                        if (!rules.wipeWhenHidden) return
                        if (visibility != VISIBLE) {
                            if (keepWhenHidden) tag = ""
                            setText("")
                        } else if (keepWhenHidden && getText().isEmpty() && valueNow.isNotEmpty()) {
                            tag = valueNow
                            setText(valueNow)
                            setSelection(valueNow.length)
                        }
                    }

                    override fun onTextContextMenuItem(id: Int): Boolean = when (id) {
                        android.R.id.copy, android.R.id.cut, android.R.id.shareText, android.R.id.paste,
                        android.R.id.pasteAsPlainText, android.R.id.replaceText,
                        -> if (rules.noClipboardActions) true else super.onTextContextMenuItem(id)
                        else -> super.onTextContextMenuItem(id)
                    }
                }.apply {
                    focus?.edit = this
                    applyPrivateRules(rules, hidden = applied.hidden, wrap = wrap)
                    typeface = if (mono) Typeface.MONOSPACE else Typeface.SANS_SERIF
                    textSize = 16f
                    val pad = (12 * density).toInt()
                    setPadding(pad, pad, pad, pad)
                    val focusHolder = focus
                    val edit = this
                    if (toggle) {
                        setOnFocusChangeListener { _, focus ->
                            reveal.fieldFocusChanged(focus); shown = reveal.shown
                            if (focus) focusHolder?.onFocused?.invoke()
                        }
                        val windowFocus = ViewTreeObserver.OnWindowFocusChangeListener { focus -> reveal.windowFocusChanged(focus); shown = reveal.shown }
                        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                            override fun onViewAttachedToWindow(v: View) = v.viewTreeObserver.addOnWindowFocusChangeListener(windowFocus)
                            override fun onViewDetachedFromWindow(v: View) {
                                v.viewTreeObserver.removeOnWindowFocusChangeListener(windowFocus)
                                reveal.screenLeft(); shown = false
                            }
                        })
                    } else {
                        // A field with no reveal toggle set no focus listener at all, so without
                        // this the scroll-to-top only worked on the fields that happen to have one.
                        setOnFocusChangeListener { _, hasFocus -> if (hasFocus) focusHolder?.onFocused?.invoke() }
                    }
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                        override fun afterTextChanged(s: Editable?) {
                            val now = s?.toString().orEmpty()
                            if (now != tag) {
                                tag = now
                                if (edit.hasFocus()) ScreenGuard.input()
                                onChangeNow(now)
                            }
                        }
                    })
                }
            },
            update = { et ->
                et.contentDescription = label
                et.setTextColor(text)
                et.setHintTextColor(muted)
                et.background = GradientDrawable().apply {
                    setColor(fill)
                    setStroke((1 * density).toInt().coerceAtLeast(1), line)
                    cornerRadius = 4 * density
                }
                et.isEnabled = !readOnly
                val hidden = if (toggle) !shown else rules.hidden
                if (hidden != applied.hidden || kind != applied.kind) {
                    applied.hidden = hidden
                    applied.kind = kind
                    val at = et.selectionStart
                    et.applyPrivateRules(rules, hidden, wrap)
                    et.typeface = if (mono) Typeface.MONOSPACE else Typeface.SANS_SERIF
                    if (at >= 0) et.setSelection(at.coerceAtMost(et.text.length))
                }
                if (et.text.toString() != value) {
                    et.tag = value
                    et.setText(value)
                    et.setSelection(value.length)
                }
            },
        )
        if (error != null) Text(error, style = MaterialTheme.typography.bodySmall, color = c.error)
    }
}

/** Only the debug gallery sets this, to draw the shown state; a real screen always starts hidden. */
val LocalFieldsStartShown = androidx.compose.runtime.compositionLocalOf { false }

/** What the field draws now: the dots are on while [hidden], whatever the toggle did. */
private class Applied(var hidden: Boolean, var kind: FieldKind)

/**
 * Puts every rule of [rules] on this field. Nothing here is optional for a secret kind. [hidden] only chooses between the
 * dots and the letters; the private keyboard flags are the same either way.
 */
@SuppressLint("InlinedApi")
internal fun EditText.applyPrivateRules(rules: FieldRules, hidden: Boolean = rules.hidden, wrap: Boolean = false) {
    setSingleLine(true)
    val flow = wrap && !hidden && !rules.digitsOnly
    inputType = (when {
        rules.digitsOnly && hidden -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        rules.digitsOnly -> InputType.TYPE_CLASS_NUMBER
        // D4, settled on the test phones rather than from the code.
        //
        // A password variation makes Samsung Keyboard and Gboard drop to a Latin layout with
        // composition off, so a BIP39 passphrase in Korean, Chinese, Japanese or holding an emoji
        // cannot be typed at all, and the paste menu is denied as well. The KDF is faithful to
        // arbitrary UTF-8, so this field was the only thing narrowing it.
        //
        // The obvious fix, dropping the variation, is wrong below API 26. Measured 2026-12-15:
        // SM-N920G reports sdk=24 and SM-N986U sdk=33, and minSdk here is 24. IME_FLAG_NO_PERSONALIZED
        // _LEARNING arrived in API 26, so on 24 and 25 the visible-password variation is the ONLY
        // do-not-learn signal a field has, and it is applied to the WORD fields too, where a learned
        // seed word is far worse than an untypeable passphrase.
        //
        // So the variation goes only where the flag replaces it: a SHOWN field on API 26 or newer,
        // which keeps NO_SUGGESTIONS and NO_PERSONALIZED_LEARNING and composes. Below 26 nothing
        // changes. Words are read off paper in English and never needed composition.
        hidden -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        rules.mayCompose && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ->
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }) or (if (flow) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
    if (flow) {
        setHorizontallyScrolling(false)
        minLines = 2
        maxLines = 4
        filters = arrayOf(android.text.InputFilter { src, _, _, _, _, _ -> if (src.contains('\n')) src.toString().replace("\n", "") else null })
    } else {
        minLines = 1
        filters = emptyArray()
    }
    var ime = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
    if (rules.noPersonalizedLearning) ime = ime or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    imeOptions = ime
    if (rules.noAutofill && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        setAutofillHints(*emptyArray<String>())
    }
    if (rules.noClipboardActions) {
        isLongClickable = false
        val deny = object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode?, menu: Menu?) = false
            override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?) = false
            override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?) = false
            override fun onDestroyActionMode(mode: ActionMode?) = Unit
        }
        customSelectionActionModeCallback = deny
        customInsertionActionModeCallback = deny
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
    }
}
