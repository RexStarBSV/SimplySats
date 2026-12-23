// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.widget.Toast
import io.github.rexstarbsv.simplysats.R

/**
 * Protection against a tap-jacking overlay: another app that draws over this one so the person taps something other
 * than what they see. Every window of the app asks Android to hide other apps' overlay windows (Android 12 and newer),
 * and every touch that arrives while something covers the window is dropped, with a short notice. From Android 14 every
 * window also marks its content as sensitive, so an accessibility service that is not declared as one cannot read it.
 */
object ScreenGuard {
    /** The least time between two notices, so a finger resting on a covered screen does not flood the person with them. */
    const val NOTICE_GAP_MS = 4_000L

    /**
     * True when a touch must be dropped (MotionEvent flags). From Android 12 (SDK 31) a window that is fully or partly covered.
     * Before that the system also calls a touch partly covered when the app's own pop-ups (text handles, menus, a toast)
     * sit above it, so there only a fully covered window drops the touch.
     */
    fun shouldDrop(flags: Int, sdk: Int = Build.VERSION.SDK_INT): Boolean {
        val mask = if (sdk >= 31) MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED else MotionEvent.FLAG_WINDOW_IS_OBSCURED
        return flags and mask != 0
    }

    /** True when the notice may be shown now; [lastShown] is the clock reading of the previous notice, or null for none yet. */
    fun noticeDue(lastShown: Long?, now: Long): Boolean = lastShown == null || now - lastShown >= NOTICE_GAP_MS || now < lastShown

    private var lastNotice: Long? = null

    /** Shows the notice unless one was shown a moment ago. */
    fun notice(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (!noticeDue(lastNotice, now)) return
        lastNotice = now
        Toast.makeText(context.applicationContext, context.getString(R.string.overlay_blocked), Toast.LENGTH_LONG).show()
    }

    /** Told about every real touch or key press in any window of the app (the idle lock's timer). Set by the main activity. */
    @Volatile var onInput: () -> Unit = {}

    private val idleHolds = java.util.concurrent.atomic.AtomicInteger(0)

    /** True while a screen that keeps the display awake is shown: the idle time is then at least 15 minutes. */
    val idleHeld: Boolean get() = idleHolds.get() > 0

    fun holdIdle() { idleHolds.incrementAndGet() }

    fun releaseIdle() { if (idleHolds.decrementAndGet() < 0) idleHolds.set(0) }

    /** A real touch or key press happened: a dropped (covered) touch is not one. */
    fun input() = onInput()

    /** The touch decision for a window: true means the event was dropped (and the person told). */
    fun dropped(event: MotionEvent, context: Context): Boolean {
        if (!shouldDrop(event.flags)) {
            input()
            return false
        }
        notice(context)
        return true
    }

    /** Hides other apps' overlays while this window is up, and drops touches on the window's root view while it is covered. */
    fun protect(window: Window) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) window.setHideOverlayWindows(true)
        window.decorView.filterTouchesWhenObscured = true
        markSensitive(window.decorView)
    }

    /** The same for a window the app opens itself (a dialog or sheet): its callback drops covered touches before the view does. */
    fun protectDialog(window: Window, context: Context) {
        protect(window)
        val inner = window.callback
        if (inner == null || inner is Guarded) return
        window.callback = Guarded(inner, context)
    }

    /** A view in a window that is not a dialog (a popup menu or a sheet): the flags on its root view. */
    fun protectView(view: View) {
        view.rootView.filterTouchesWhenObscured = true
        markSensitive(view.rootView)
    }

    /** FLAG_SECURE does not stop an accessibility service; a window does not take this mark from the one under it. */
    private fun markSensitive(root: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) root.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
    }

    private class Guarded(private val inner: Window.Callback, private val context: Context) : Window.Callback by inner {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean =
            if (dropped(event, context)) true else inner.dispatchTouchEvent(event)

        override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
            if (dropped(event, context)) true else inner.dispatchGenericMotionEvent(event)

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            input()
            return inner.dispatchKeyEvent(event)
        }
    }
}
