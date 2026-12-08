// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R

/** The three pictures of pairing: which device shows the code and which one looks at it. Drawn with shapes, no photos. */
enum class PairingPicture { PHONE_SHOWS, PHONE_LOOKS, COMPARE }

/** A small vector drawing of [which], with a spoken description. */
@Composable
fun PairingDrawing(which: PairingPicture, modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onBackground
    val accent = MaterialTheme.colorScheme.primary
    val screen = MaterialTheme.colorScheme.surface
    val description = stringResource(
        when (which) {
            PairingPicture.PHONE_SHOWS -> R.string.pair_picture_shows
            PairingPicture.PHONE_LOOKS -> R.string.pair_picture_looks
            PairingPicture.COMPARE -> R.string.pair_picture_compare
        },
    )
    Canvas(modifier.fillMaxWidth().height(72.dp).semantics { contentDescription = description }) {
        when (which) {
            PairingPicture.PHONE_SHOWS -> shows(ink, accent, screen)
            PairingPicture.PHONE_LOOKS -> looks(ink, accent, screen)
            PairingPicture.COMPARE -> compare(ink, accent, screen)
        }
    }
}

private val CODE = listOf("11101", "10011", "11101", "01110", "10111")

private fun DrawScope.code(at: Offset, side: Float, ink: Color) {
    val cell = side / 5f
    for (y in 0 until 5) for (x in 0 until 5) if (CODE[y][x] == '1') drawRect(ink, Offset(at.x + x * cell, at.y + y * cell), Size(cell, cell))
}

private fun DrawScope.phone(topLeft: Offset, size: Size, ink: Color, screen: Color) {
    val line = Stroke(width = 2.dp.toPx())
    drawRoundRect(screen, topLeft, size, CornerRadius(6.dp.toPx()))
    drawRoundRect(ink, topLeft, size, CornerRadius(6.dp.toPx()), line)
}

private fun DrawScope.arrow(from: Offset, to: Offset, color: Color) {
    val w = 2.dp.toPx()
    drawLine(color, from, to, w, StrokeCap.Round)
    val dir = Offset(to.x - from.x, to.y - from.y)
    val len = kotlin.math.sqrt(dir.x * dir.x + dir.y * dir.y)
    val u = Offset(dir.x / len, dir.y / len)
    val n = Offset(-u.y, u.x)
    val h = 6.dp.toPx()
    drawLine(color, to, Offset(to.x - u.x * h + n.x * h * 0.6f, to.y - u.y * h + n.y * h * 0.6f), w, StrokeCap.Round)
    drawLine(color, to, Offset(to.x - u.x * h - n.x * h * 0.6f, to.y - u.y * h - n.y * h * 0.6f), w, StrokeCap.Round)
}

/** Step 1: this phone (left, tall) shows the code; the signer (right, wide) looks at it with its camera ring. */
private fun DrawScope.shows(ink: Color, accent: Color, screen: Color) {
    val h = size.height
    val cx = size.width / 2f
    val phoneW = h * 0.62f
    val phone = Offset(cx - h * 1.5f, 2.dp.toPx())
    phone(phone, Size(phoneW, h - 4.dp.toPx()), ink, screen)
    code(Offset(phone.x + phoneW * 0.17f, phone.y + h * 0.2f), phoneW * 0.66f, ink)
    arrow(Offset(phone.x + phoneW + 6.dp.toPx(), h / 2f), Offset(cx + h * 0.15f, h / 2f), accent)
    val signer = Offset(cx + h * 0.35f, h * 0.14f)
    val signerSize = Size(h * 1.25f, h * 0.72f)
    phone(signer, signerSize, ink, screen)
    drawCircle(accent, h * 0.11f, Offset(signer.x + 10.dp.toPx(), signer.y + signerSize.height / 2f))
    drawCircle(ink, h * 0.11f, Offset(signer.x + 10.dp.toPx(), signer.y + signerSize.height / 2f), style = Stroke(1.5f.dp.toPx()))
}

/** Step 2: the signer (below, wide) shows its code; this phone is held 15 to 25 cm over it, back to the screen. */
private fun DrawScope.looks(ink: Color, accent: Color, screen: Color) {
    val h = size.height
    val cx = size.width / 2f
    val signer = Offset(cx - h * 1.0f, h * 0.46f)
    val signerSize = Size(h * 2.0f, h * 0.5f)
    phone(signer, signerSize, ink, screen)
    code(Offset(cx - h * 0.22f, signer.y + h * 0.05f), h * 0.4f, ink)
    val phoneW = h * 0.34f
    val phoneTop = Offset(cx - phoneW / 2f, 2.dp.toPx())
    phone(phoneTop, Size(phoneW, h * 0.3f), ink, screen)
    drawCircle(accent, 3.dp.toPx(), Offset(cx, phoneTop.y + h * 0.3f - 6.dp.toPx()))
    arrow(Offset(cx + phoneW, phoneTop.y + h * 0.05f), Offset(cx + phoneW, signer.y - 3.dp.toPx()), accent)
    arrow(Offset(cx + phoneW, signer.y - 3.dp.toPx()), Offset(cx + phoneW, phoneTop.y + h * 0.05f), accent)
}

/** Step 3: two seals side by side with an equals sign: the same on both screens. */
private fun DrawScope.compare(ink: Color, accent: Color, screen: Color) {
    val h = size.height
    val cx = size.width / 2f
    val r = h * 0.36f
    for (side in listOf(-1f, 1f)) {
        val c = Offset(cx + side * h * 0.9f, h / 2f)
        drawCircle(screen, r, c)
        drawCircle(accent, r, c, style = Stroke(3.dp.toPx()))
        drawCircle(ink, r * 0.45f, c, style = Stroke(2.dp.toPx()))
    }
    val w = 2.5f.dp.toPx()
    drawLine(ink, Offset(cx - h * 0.2f, h * 0.42f), Offset(cx + h * 0.2f, h * 0.42f), w, StrokeCap.Round)
    drawLine(ink, Offset(cx - h * 0.2f, h * 0.58f), Offset(cx + h * 0.2f, h * 0.58f), w, StrokeCap.Round)
}
