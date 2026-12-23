// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import kotlinx.coroutines.delay
import io.github.rexstarbsv.simplysats.core.model.ClipboardClaim
import java.security.SecureRandom

/** What is being copied: decides the wording of the notice and whether the clip is marked sensitive. */
enum class CopyKind(val sensitive: Boolean) {
    /** A receiving address. */
    ADDRESS(true),

    /** An xpub, a transaction id or anything else that should not linger in a keyboard history. */
    PRIVATE(true),

    /** A public web address (an update link, a relay link). Not secret, but still comes off the clipboard. */
    LINK(false),
}

/**
 * THE way to put anything on the clipboard in SimplySats (owner rulings 2026-12-15 and 2026-12-19): every copy, of an
 * address, an xpub, a transaction id, a link, goes through [AddressClipboard.copy], and nothing else may call
 * setPrimaryClip or a Compose clipboard manager (a source test enforces it). Any new copy action, such as the
 * explorer lookup's "Copy full ID", calls it too, with [CopyKind.PRIVATE]. It takes the text off the clipboard again. The rules,
 * and what Android allows, are in [ClipboardClaim]; this is the part that touches Android.
 *
 * The clip is marked sensitive (keyboards with a clipboard history keep it out, Android 13+) and
 * carries a random marker in its description. Clearing looks only at the description, never at the
 * content, so another app's clip is never read.
 */
object AddressClipboard {
    private const val MARKER_KEY = "io.github.rexstarbsv.simplysats.CLIP_MARKER"
    private const val COPIED_AT_KEY = "io.github.rexstarbsv.simplysats.CLIP_COPIED_AT"
    private const val SENSITIVE_KEY = "android.content.extra.IS_SENSITIVE"
    private val claim = ClipboardClaim()
    private val random = SecureRandom()

    /** Whether this process has looked once for a clip an earlier process of the app left behind. */
    private var looked = false

    /** When the last copy was made, on the monotonic clock: the notice shows only shortly after it. */
    var lastCopyAt = 0L
        private set

    /** Counts address copies, so the screen shows its notice once per copy. */
    var copies by mutableIntStateOf(0)
        private set

    /** Whether the last copy was refused by the phone. */
    var lastRefused by mutableStateOf(false)
        private set

    /** What the last copy was, so the notice can say it. */
    var lastKind by mutableStateOf(CopyKind.ADDRESS)
        private set

    /** Put [text] on the clipboard. False if the phone refused it; nothing is then claimed. */
    fun copy(context: Context, text: String, kind: CopyKind = CopyKind.ADDRESS): Boolean {
        val marker = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val clip = ClipData.newPlainText("", text)
        clip.description.extras = PersistableBundle().apply {
            if (kind.sensitive) putBoolean(SENSITIVE_KEY, true)
            putString(MARKER_KEY, marker)
            putLong(COPIED_AT_KEY, System.currentTimeMillis())
        }
        val ok = try {
            manager(context).setPrimaryClip(clip)
            claim.copied(marker, SystemClock.elapsedRealtime())
            true
        } catch (e: RuntimeException) {
            false
        }
        lastRefused = !ok
        lastKind = kind
        lastCopyAt = SystemClock.elapsedRealtime()
        looked = true
        copies += 1
        return ok
    }

    /** Called while the window has focus: takes our address off when its time is up. */
    fun sweep(context: Context) {
        val now = SystemClock.elapsedRealtime()
        val m = manager(context)
        if (!looked && !claim.holding) adoptLeftBehind(m, now)
        if (!claim.due(now)) return
        val current: String? = try {
            m.primaryClipDescription?.let { it.extras?.getString(MARKER_KEY) ?: "" }
        } catch (e: RuntimeException) {
            null
        }
        if (claim.check(now, current) != ClipboardClaim.Action.CLEAR) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) m.clearPrimaryClip()
            else m.setPrimaryClip(ClipData.newPlainText("", ""))
            claim.cleared()
        } catch (e: RuntimeException) {
            // Refused (focus lost between the look and the clear): the claim stays for the next sweep.
        }
    }

    /** Once per process: an address an earlier process copied is still ours to clear. Reads the description only. */
    private fun adoptLeftBehind(m: ClipboardManager, now: Long) {
        try {
            val description = m.primaryClipDescription ?: return // no focus yet, or nothing on the clipboard: look again at the next sweep
            looked = true
            val extras = description.extras ?: return
            val marker = extras.getString(MARKER_KEY) ?: return
            if (!extras.containsKey(COPIED_AT_KEY)) return
            claim.adopt(marker, System.currentTimeMillis() - extras.getLong(COPIED_AT_KEY), now)
        } catch (e: RuntimeException) {
            looked = true // a clip we cannot read is not ours
        }
    }

    private fun manager(context: Context) = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
}

/** How long the notice after a copy stays: long enough to read two lines. */
private const val COPIED_NOTICE_MS = 8_000L

/** Says what just happened to the copied text, and what will happen to it. Shown once per copy. */
@Composable
fun AddressCopiedNotice(modifier: Modifier = Modifier) {
    val copies = AddressClipboard.copies
    // Timed from the copy itself, so a screen rebuilt later (rotation, theme, language) does not show it again.
    fun left() = COPIED_NOTICE_MS - (SystemClock.elapsedRealtime() - AddressClipboard.lastCopyAt)
    var shown by remember(copies) { mutableStateOf(copies > 0 && left() > 0) }
    LaunchedEffect(copies) {
        if (shown) {
            delay(left().coerceAtLeast(0L))
            shown = false
        }
    }
    if (!shown) return
    val address = AddressClipboard.lastKind == CopyKind.ADDRESS
    val text = stringResource(
        when {
            AddressClipboard.lastRefused -> if (address) R.string.address_copy_refused else R.string.copy_refused
            address -> R.string.address_copied_clears
            else -> R.string.copied_clears
        },
    )
    // A plain Box, not a Surface: touches pass through to the buttons under it.
    Box(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)) {
        Text(
            text,
            Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
