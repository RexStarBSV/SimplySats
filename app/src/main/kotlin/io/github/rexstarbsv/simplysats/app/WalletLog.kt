// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The phone's fail-loud surface. Without it the phone has only `adb logcat`, which is useless to a
 * user and awkward mid-test.
 *
 * Two rules this exists to enforce:
 *  1. **Nothing fails silently.** Every refusal, exception and unexpected state is recorded with its
 *     REAL reason, not a friendly paraphrase.
 *  2. **The friendly message never replaces the technical one.** The UI may say "that isn't a valid
 *     export"; the log still says exactly which check failed.
 *
 * In-memory ring buffer only, never written to disk, so a log can't quietly become a copy of things
 * that shouldn't persist. Never log key material, seeds, or full xpubs.
 */
object WalletLog {

    private const val CAPACITY = 300
    private val entries = ArrayDeque<String>(CAPACITY)
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** A normal, noteworthy event. */
    fun info(tag: String, message: String) = record("INFO", tag, message, null)

    /** Something went wrong but the app carries on, the most important level here. */
    fun warn(tag: String, message: String, t: Throwable? = null) = record("WARN", tag, message, t)

    /** A refusal or failure the user will notice. */
    fun error(tag: String, message: String, t: Throwable? = null) = record("ERROR", tag, message, t)

    private fun record(level: String, tag: String, message: String, t: Throwable?) {
        val text = redact(message)
        val cause = t?.let { ": ${it::class.java.simpleName}: ${redact(it.message ?: "no message")}" } ?: ""
        val line = "${stamp.format(Date())} $level $tag: $text$cause"
        synchronized(entries) {
            if (entries.size >= CAPACITY) entries.removeFirst()
            entries.addLast(line)
        }
        // logcat gets the cause CHAIN as text, redacted the same way, never the raw throwable: its messages can
        // carry txids that tie this phone to its payments.
        val chain = t?.let { causeChain(it) } ?: ""
        when (level) {
            "ERROR" -> Log.e(tag, "$text$chain")
            "WARN" -> Log.w(tag, "$text$chain")
            else -> Log.i(tag, text)
        }
    }

    private val TXID_LIKE = Regex("\\b[0-9a-fA-F]{64}\\b")

    /** Shorten every txid-like (64-hex) run to its first 8 characters: enough to match two lines, not to look one up. */
    internal fun redact(text: String): String = TXID_LIKE.replace(text) { it.value.take(8) + "…" }

    private fun causeChain(t: Throwable): String {
        val parts = generateSequence(t) { it.cause }.take(5)
            .map { "${it.javaClass.simpleName}: ${redact(it.message ?: "no message")}" + (it.stackTrace.firstOrNull()?.let { f -> " @${f.fileName}:${f.lineNumber}" } ?: "") }
        return parts.joinToString(prefix = ": ", separator = " <- ")
    }
}
