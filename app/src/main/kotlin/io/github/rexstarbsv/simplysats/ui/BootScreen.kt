// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.AppSession
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.data.UnreadableKind
import io.github.rexstarbsv.simplysats.core.model.StartFailureCause
import io.github.rexstarbsv.simplysats.core.vm.UnlockError
import io.github.rexstarbsv.simplysats.core.startup.StartupArt
import io.github.rexstarbsv.simplysats.core.startup.StartupColors
import io.github.rexstarbsv.simplysats.core.startup.StartupFrame
import io.github.rexstarbsv.simplysats.core.startup.StartupTimeline

internal fun Int.opaque() = Color(0xFF000000L.toInt() or this)

/** False when the system's "remove animations" setting (animator duration scale 0) is on. */
@Composable
fun rememberAnimationsOn(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f }
}

/** The frame of the start-up animation now. With animations off it is the last frame at once. */
@Composable
fun rememberStartupFrame(animate: Boolean): StartupFrame {
    var t by remember { mutableStateOf(if (animate) 0f else StartupTimeline.TOTAL.toFloat()) }
    LaunchedEffect(animate) {
        if (animate) {
            val clock = Animatable(0f)
            clock.animateTo(
                StartupTimeline.TOTAL.toFloat(),
                tween((StartupTimeline.TOTAL * 1000).toInt(), easing = LinearEasing),
            ) { t = value }
        }
    }
    return StartupTimeline.frame(t.toDouble())
}

/**
 * The SimplySats Glacier icon, drawn from the same vector art as the launcher icon in a 100 unit box: the tile, the S as one
 * stroke and the four-point spark. [frame] says how far each part has come. Square: give it a size.
 */
@Composable
fun StartupIcon(frame: StartupFrame, colors: StartupColors.Set, modifier: Modifier = Modifier) {
    val sPath = remember { PathParser().parsePathString(StartupArt.S_PATH).toPath() }
    val spark = remember { PathParser().parsePathString(StartupArt.SPARK_PATH).toPath() }
    val measure = remember { PathMeasure().also { it.setPath(sPath, false) } }
    val part = remember { Path() }
    val tile = colors.tile.opaque()
    val ink = colors.ink.opaque()
    Canvas(modifier) {
        val u = size.minDimension / StartupArt.BOX.toFloat()
        val s = frame.tileScale.toFloat()
        scale(s, s, pivot = Offset(size.width / 2, size.height / 2)) {
            drawRoundRect(tile, Offset.Zero, Size(size.minDimension, size.minDimension), CornerRadius(22f * u))
            scale(u, u, pivot = Offset.Zero) {
                if (frame.strokeEnd > 0.001) {
                    part.rewind()
                    measure.getSegment(0f, measure.length * frame.strokeEnd.toFloat(), part, true)
                    drawPath(part, ink, style = Stroke(StartupArt.S_STROKE.toFloat(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                if (frame.sparkAlpha > 0.0 && frame.sparkScale > 0.0) {
                    val pivot = Offset(StartupArt.SPARK_CX.toFloat(), StartupArt.SPARK_CY.toFloat())
                    rotate(frame.sparkRotation.toFloat(), pivot) {
                        scale(frame.sparkScale.toFloat(), frame.sparkScale.toFloat(), pivot) {
                            drawPath(spark, ink, alpha = frame.sparkAlpha.toFloat())
                        }
                    }
                }
            }
        }
    }
}

/**
 * The boot panel. A normal start plays the animation with the icon at the middle of the screen, where the system's own
 * splash (Android 12 and newer) has the same icon still, so the hand-over has no jump. Every error panel and the
 * "Tor is starting" panel show the same icon, static, above their message.
 */
@Composable
fun BootScreen(holder: AppSession, animate: Boolean = rememberAnimationsOn()) {
    val st = holder.boot.observe()
    // Retry and the erase run the start check again: off the main thread, one at a time
    val offMain = rememberOffMain()
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val colors = StartupColors.of(dark)
    val cause = st.failed
    if (cause == null && !st.torStarting && !st.sharedKeysLeft) {
        StartupPanel(
            rememberStartupFrame(animate), colors,
            if (st.showOpening && st.openingTotal > 0) stringResource(R.string.boot_opening_wallets, st.openingDone, st.openingTotal) else null,
        )
    } else {
        Box(Modifier.fillMaxSize().background(colors.ground.opaque())) {
            CenteredScroll {
                StartupIcon(StartupTimeline.FINAL, colors, Modifier.size(96.dp))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onBackground)
                Body(
                    stringResource(
                        when {
                            st.sharedKeysLeft -> R.string.boot_keys_left
                            cause == StartFailureCause.STORAGE_UNREADABLE -> R.string.boot_storage
                            cause == StartFailureCause.DATA_DAMAGED && st.unreadable == UnreadableKind.LOCK_RETRY -> R.string.lock_retry
                            cause == StartFailureCause.DATA_DAMAGED -> R.string.boot_damaged
                            cause == StartFailureCause.DATA_NEWER -> R.string.boot_newer
                            cause == StartFailureCause.TOR_UNAVAILABLE -> R.string.boot_tor
                            else -> R.string.boot_tor_starting
                        },
                    ),
                )
                if (st.sharedKeysLeft) PinnedBottom { AppButton(stringResource(R.string.erase_keys_continue), { holder.boot.continueAfterReset() }, Modifier.fillMaxWidth()) }
                if (cause != null && st.unreadable != UnreadableKind.LOCK_RETRY) PinnedBottom { AppButton(stringResource(R.string.retry), { offMain { holder.boot.start() } }, Modifier.fillMaxWidth()) }
                if (cause == StartFailureCause.DATA_DAMAGED && st.unreadable != UnreadableKind.NONE && st.unreadable != UnreadableKind.LOCK_RETRY) {
                    val error = when (st.eraseError) {
                        UnlockError.WRONG -> stringResource(R.string.error_password_wrong)
                        UnlockError.THROTTLED -> pluralText(R.plurals.error_throttled, st.waitSeconds)
                        UnlockError.STORAGE, UnlockError.UNAVAILABLE -> stringResource(R.string.error_storage_lost)
                        null -> null
                    }
                    EraseUnreadable(st.unreadable == UnreadableKind.WALLETS_DAMAGED, error) { secret -> offMain { holder.boot.eraseUnreadable(secret) } }
                }
            }
        }
    }
}

@Composable
internal fun StartupPanel(frame: StartupFrame, colors: StartupColors.Set, note: String? = null) {
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.ground.opaque())) {
        val tile = 150.dp
        StartupIcon(frame, colors, Modifier.size(tile).align(Alignment.Center))
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = maxHeight / 2 + tile / 2 + 20.dp)
                .offset(y = frame.textRiseDp.dp)
                .alpha(frame.textAlpha.toFloat()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onBackground)
            Muted(stringResource(R.string.tagline))
            if (note != null) Muted(note)
        }
    }
}
