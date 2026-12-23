// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.fragment.app.FragmentActivity
import io.github.rexstarbsv.simplysats.app.ScreenGuard

/**
 * The base of every activity: other apps' overlay windows are hidden while it is in front, and a touch that arrives
 * while something covers the window is dropped before any screen sees it. Every real touch and key press also restarts
 * the idle lock's timer (see [ScreenGuard.input]).
 */
open class GuardedActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ScreenGuard.protect(window)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
        if (ScreenGuard.dropped(ev, this)) true else super.dispatchTouchEvent(ev)

    /** A mouse, stylus or scroll event is input too, and is dropped while a window covers this one, like a touch. */
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean =
        if (ScreenGuard.dropped(ev, this)) true else super.dispatchGenericMotionEvent(ev)

    /** A key press is real input: it restarts the idle lock's timer. */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        ScreenGuard.input()
        return super.dispatchKeyEvent(event)
    }
}
