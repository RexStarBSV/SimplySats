// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.core.content.FileProvider
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.print.SealPng
import java.io.File

/**
 * Long press copies [text] through [AddressClipboard.copy] (the one copy helper: private clip, Copied notice, timed clear),
 * and a screen reader gets the same action under [label]. A tap still goes to [onClick] when one is given. Only for what is
 * public or already shown on the screen: never recovery words, private keys or passwords.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.copyOnLongPress(text: String, label: String, kind: CopyKind = CopyKind.ADDRESS, onClick: (() -> Unit)? = null, onDoubleClick: (() -> Unit)? = null): Modifier {
    val context = LocalContext.current
    val copy = { AddressClipboard.copy(context, text, kind); Unit }
    return this
        .combinedClickable(onLongClickLabel = label, onLongClick = copy, onDoubleClick = onDoubleClick, onClick = onClick ?: {})
        .semantics { customActions = listOf(CustomAccessibilityAction(label) { copy(); true }) }
}

/** Long press on a seal's code copies its FULL code (the short code is the start of it, so a checker takes it too). */
@Composable
fun Modifier.copySealCode(seal: Seal, onClick: (() -> Unit)? = null): Modifier =
    copyOnLongPress(seal.fullCode, androidx.compose.ui.res.stringResource(io.github.rexstarbsv.simplysats.R.string.copy_seal_label), CopyKind.PRIVATE, onClick)

/** Long press on a shown address copies the FULL address, whatever the screen shows of it. */
@Composable
fun Modifier.copyFullAddress(address: String, onClick: (() -> Unit)? = null): Modifier =
    copyOnLongPress(address, androidx.compose.ui.res.stringResource(io.github.rexstarbsv.simplysats.R.string.copy_address_label), CopyKind.ADDRESS, onClick)

/**
 * Hands one seal picture to the share sheet. The PNG has no metadata, is named by the short seal code, and sits in a private
 * cache folder that a narrow FileProvider path exposes; only the chosen app gets read access. Old files go at the next
 * share (those over ten minutes old, so an app still reading the last one is not cut off) and at app start (all of them).
 */
object SealShare {
    private const val FOLDER = "seal-share"
    private const val KEEP_MS = 10 * 60 * 1000L

    private fun dir(context: Context) = File(context.cacheDir, FOLDER)

    fun clearAll(context: Context) {
        dir(context).listFiles()?.forEach { if (it.isFile && it.name.endsWith(".png")) it.delete() }
    }

    /** The picture is made and written off the main thread; any failure shows a plain message. */
    /** Drops the handoff pictures older than ten minutes: at a start, a turn of the phone must not break a share in progress. */
    fun clearOld(context: Context) {
        val now = System.currentTimeMillis()
        dir(context).listFiles()?.forEach { if (it.isFile && it.name.endsWith(".png") && now - it.lastModified() > KEEP_MS) it.delete() }
    }

    fun share(context: Context, seal: Seal) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val failed = { main.post { android.widget.Toast.makeText(context.applicationContext, context.getString(io.github.rexstarbsv.simplysats.R.string.seal_share_failed), android.widget.Toast.LENGTH_LONG).show() }; Unit }
        Thread {
            try {
                val folder = dir(context).also { it.mkdirs() }
                val now = System.currentTimeMillis()
                folder.listFiles()?.forEach { if (it.isFile && it.name.endsWith(".png") && now - it.lastModified() > KEEP_MS) it.delete() }
                val file = File(folder, SealPng.fileName(seal.code))
                file.writeBytes(SealPng.forSeal(seal))
                val uri = FileProvider.getUriForFile(context, context.packageName + ".sealshare", file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri("", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                main.post { try { context.startActivity(chooser) } catch (_: Exception) { failed() } }
            } catch (_: Exception) {
                failed()
            }
        }.start()
    }
}

/** Saves a seal picture where the person chooses, through the system save dialog (no storage permission). */
object SealSave {
    /** The seal waiting for the system save dialog to answer; kept here so it survives the screen being rebuilt. */
    @Volatile var pending: Seal? = null

    fun suggestedName(seal: Seal): String = SealPng.fileName(seal.code)

    /** A file address came back with no seal waiting (the process was rebuilt meanwhile): the empty file is removed and the failure is said. */
    fun discard(context: Context, uri: android.net.Uri) {
        // only a new, empty file is removed: a file the person chose to overwrite is theirs and is left as it is
        val empty = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length == 0L } == true }.getOrDefault(false)
        if (empty) runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) }
        android.widget.Toast.makeText(context.applicationContext, context.getString(io.github.rexstarbsv.simplysats.R.string.seal_save_failed), android.widget.Toast.LENGTH_SHORT).show()
    }

    /** Writes the same picture as Share image to [uri]. A failed write removes the half-made file and says so. */
    fun write(context: Context, seal: Seal, uri: android.net.Uri) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        fun say(id: Int) { main.post { android.widget.Toast.makeText(context.applicationContext, context.getString(id), android.widget.Toast.LENGTH_SHORT).show() } }
        Thread {
            try {
                val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("no output")
                out.use { it.write(SealPng.forSeal(seal)) }
                say(io.github.rexstarbsv.simplysats.R.string.seal_saved)
            } catch (_: Exception) {
                runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) }
                say(io.github.rexstarbsv.simplysats.R.string.seal_save_failed)
            }
        }.start()
    }
}
