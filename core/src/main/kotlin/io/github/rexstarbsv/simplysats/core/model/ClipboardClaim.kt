// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

/**
 * What this app put on the clipboard, and when it should come off again.
 *
 * Copying a receiving address puts it on a clipboard every app on the phone can read. An address is
 * public, so this is not about secrecy: it is about not leaving one lying there. Owner ruling
 * 2026-12-15: no dialog before the copy, a clear a short while after, and the screen says so.
 *
 * What Android allows decides what the screen may promise. From Android 10 an app may read or clear
 * the clipboard only while its window has focus, and a read without focus returns nothing rather than
 * failing. So the clip comes off when its time is up AND the app is in front: about two minutes after
 * the copy if you stay, or the next time the app has focus after that. Nothing promises a clear while
 * you are away pasting, because nothing could keep that promise.
 *
 * The clipboard's CONTENT is never read. The app puts a random marker in its clip's description and
 * compares only that, so another app's clip is never looked at (and Android 12 and newer never tell
 * the owner this app read the clipboard). The marker is all this class sees.
 *
 * Three rules this class holds, each tested:
 *  - only OUR clip is ever cleared: if another marker, or none, is on the clipboard now, the claim is dropped;
 *  - a clipboard that cannot be looked at is not evidence of anything: the claim is kept and tried again;
 *  - the deadline is on the caller's monotonic clock, so a changed wall clock cannot move it.
 *
 * A process that died loses its claim. The clip itself carries its marker and the wall-clock time of the copy, so the
 * next process [adopt]s it once, at its first look, and the same rules apply from there.
 */
class ClipboardClaim(private val clearAfterMs: Long = CLEAR_AFTER_MS) {

    enum class Action {
        /** Nothing of ours is believed to be there. */
        NONE,
        /** Ours is there, or may be, and its time is not up. */
        WAIT,
        /** Its time is up and the clipboard holds exactly what we put there: clear it, then call [cleared]. */
        CLEAR,
        /** Its time is up but the clipboard could not be read: keep the claim and try again later. */
        RETRY,
    }

    private var ours: String? = null  // the marker, never the address
    private var dueAt: Long = 0L

    /** Whether an address we copied is still believed to be on the clipboard. */
    val holding: Boolean get() = ours != null

    /** Record a copy marked [marker], made at [nowMs] on the monotonic clock. A newer copy replaces the older claim. */
    fun copied(marker: String, nowMs: Long) {
        ours = marker
        dueAt = nowMs + clearAfterMs
    }

    /**
     * Take over a claim an earlier process of this app left on the clipboard: [marker] copied [ageMs] ago by the wall clock.
     * A negative age (the clock was set back) counts as a copy made now, so the clip is never cleared early because of it.
     */
    fun adopt(marker: String, ageMs: Long, nowMs: Long) {
        ours = marker
        dueAt = nowMs + (clearAfterMs - ageMs.coerceAtLeast(0L)).coerceAtLeast(0L)
    }

    /** Whether the clipboard needs looking at now. False keeps the app away from it entirely. */
    fun due(nowMs: Long): Boolean = ours != null && nowMs >= dueAt

    /**
     * Decide what to do at [nowMs] given [current], the marker of the clip on the clipboard now, "" for
     * a clip with no marker of ours, or null when the clipboard could not be looked at (no focus, no
     * clip, or a refusal). Drops the claim when the clipboard holds a clip that is not ours.
     */
    fun check(nowMs: Long, current: String?): Action {
        val mine = ours ?: return Action.NONE
        if (nowMs < dueAt) return Action.WAIT
        if (current == null) return Action.RETRY
        if (current != mine) {
            ours = null
            return Action.NONE
        }
        return Action.CLEAR
    }

    /** The clip was cleared: the claim is done. Not called when clearing failed, so the claim survives. */
    fun cleared() {
        ours = null
    }

    companion object {
        /** How long a copied address stays while the app is in front. */
        const val CLEAR_AFTER_MS = 120_000L
    }
}
