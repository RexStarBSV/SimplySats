// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import io.github.rexstarbsv.simplysats.app.AndroidLanguageStore
import io.github.rexstarbsv.simplysats.app.AppLocale
import io.github.rexstarbsv.simplysats.app.FingerprintGate
import io.github.rexstarbsv.simplysats.app.ScreenGuard
import io.github.rexstarbsv.simplysats.core.model.LanguageChoice
import io.github.rexstarbsv.simplysats.ui.AddressClipboard
import io.github.rexstarbsv.simplysats.ui.AppRoot
import io.github.rexstarbsv.simplysats.ui.observe
import io.github.rexstarbsv.simplysats.ui.theme.SimplySatsTheme

/** A FragmentActivity, because the phone's fingerprint prompt needs one. */
class MainActivity : GuardedActivity() {
    private val holder: AppHolder by viewModels()

    /** The language this activity was made with; a different choice later recreates it (Android 13 and newer: the system does). */
    private var madeWith = LanguageChoice.SYSTEM

    /**
     * The device screen turned off, so the phone is locking. Lock the app now rather than wait for onStop, which a
     * quick power-off then fingerprint unlock can skip (the activity is only paused, never stopped). ACTION_SCREEN_OFF
     * is a protected system broadcast, so a plain registration is allowed.
     */
    private val inputHook: () -> Unit = { holder.session.idle.input() }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) holder.session.onBackground()
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        io.github.rexstarbsv.simplysats.ui.SealShare.clearOld(this)
        madeWith = AndroidLanguageStore(this).load()
        // the extra is never read in a release build, and a malformed one from another app cannot crash the launch
        if (!(BuildConfig.DEBUG && runCatching { intent?.getBooleanExtra(ScreenshotSwitch.EXTRA, false) == true }.getOrDefault(false))) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // FLAG_SECURE does not stop an accessibility service: from Android 14 the window says its content is sensitive
            window.decorView.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
        }
        handOverFromSystemSplash()
        val session = holder.session
        setContent {
            val settings = session.settings.observe()
            LaunchedEffect(settings.language) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && settings.language != madeWith) recreate()
            }
            SimplySatsTheme(settings.theme) {
                AppRoot(session, onExit = { finish() }, onFingerprint = { askFingerprint() })
            }
        }
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        ScreenGuard.onInput = inputHook
    }

    override fun onDestroy() {
        if (ScreenGuard.onInput === inputHook) ScreenGuard.onInput = {}
        unregisterReceiver(screenOff)
        super.onDestroy()
    }

    /**
     * Android 12 and newer show the static icon on the ground colour while the app starts. When the first frame is
     * ready the splash dissolves over the in-app animation, which begins with the tile at 55 percent, so there is no
     * hard jump. With "remove animations" on it goes at once, and the in-app first frame is the same static icon.
     * Older Android has no system splash: the window shows the ground colour and the same animation plays.
     */
    private fun handOverFromSystemSplash() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val animated = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
        splashScreen.setOnExitAnimationListener { splash ->
            if (animated) {
                splash.animate().alpha(0f).setDuration(SPLASH_FADE_MS).withEndAction { splash.remove() }.start()
            } else {
                splash.remove()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        holder.session.onForeground()
        holder.session.idle.input()
        clipTimer.removeCallbacks(idleSweep)
        clipTimer.postDelayed(idleSweep, IDLE_TICK_MS)
    }

    /** While the app is in front, a copied address comes off the clipboard when its time is up. */
    private val clipTimer = Handler(Looper.getMainLooper())
    private val clipSweep = object : Runnable {
        override fun run() {
            AddressClipboard.sweep(this@MainActivity)
            clipTimer.postDelayed(this, CLIP_SWEEP_MS)
        }
    }

    /** Once a second while the app is in front: the idle lock looks at its timer. */
    private val idleSweep = object : Runnable {
        override fun run() {
            holder.session.idleTick()
            clipTimer.postDelayed(this, IDLE_TICK_MS)
        }
    }

    override fun onResume() {
        super.onResume()
        clipTimer.removeCallbacks(clipSweep)
        clipTimer.postDelayed(clipSweep, CLIP_SWEEP_MS)
    }

    override fun onPause() {
        clipTimer.removeCallbacks(clipSweep)
        super.onPause()
    }

    /** Android lets an app reach the clipboard only once its window has focus, which comes after onResume. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) AddressClipboard.sweep(this)
    }

    override fun onStop() {
        clipTimer.removeCallbacks(idleSweep)
        super.onStop()
        if (!isChangingConfigurations) holder.session.onBackground()
    }

    private fun askFingerprint() {
        holder.fingerprint.authenticate(this) { outcome ->
            val screen = holder.session.lockScreen
            when (outcome) {
                FingerprintGate.Outcome.Passed -> screen.fingerprintPassed()
                FingerprintGate.Outcome.Rejected -> screen.fingerprintFailed()
                FingerprintGate.Outcome.KeyLost -> screen.fingerprintUnavailable()
                FingerprintGate.Outcome.Dismissed -> Unit
            }
        }
    }

    private companion object {
        const val SPLASH_FADE_MS = 200L
        const val CLIP_SWEEP_MS = 15_000L
        const val IDLE_TICK_MS = 1_000L
    }
}
