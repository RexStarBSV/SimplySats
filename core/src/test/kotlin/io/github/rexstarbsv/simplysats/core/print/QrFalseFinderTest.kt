// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class QrFalseFinderTest {
    private val m = ErrorCorrectionLevel.M

    /** Frames 12, 30 (both fail the strict recipe on the automatic mask) and 13 (reads fine). */
    private val frames = QrFalseFinderTest::class.java.getResource("/qr-falsefinder-frames.txt")!!.readText().lines().filter { it.isNotEmpty() }

    private fun auto(text: String) =
        QRCodeWriter().encode(
            text, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to m, EncodeHintType.CHARACTER_SET to "UTF-8"),
        )

    private fun random(seed: Int, n: Int): List<String> {
        val r = Random(seed.toLong())
        return List(n) { i -> "TKQR1|0123456789abcdef|$i|$n|" + java.util.Base64.getEncoder().encodeToString(ByteArray(160).also { r.nextBytes(it) }) }
    }

    private fun blind(texts: List<String>) = texts.filter { !QrFalseFinder.reads(auto(it), it) }

    @Test
    fun frames_12_and_30_fail_on_the_automatic_mask_and_frame_13_does_not() {
        assertFalse(QrFalseFinder.reads(auto(frames[0]), frames[0]))
        assertFalse(QrFalseFinder.reads(auto(frames[1]), frames[1]))
        assertTrue(QrFalseFinder.reads(auto(frames[2]), frames[2]))
    }

    @Test
    fun the_display_check_gives_blind_frames_a_matrix_the_strict_recipe_reads() {
        val texts = frames.take(2) + blind(random(7, 300)).also { assertTrue(it.isNotEmpty(), "no blind random frame to test") }
        for (t in texts) {
            val fixed = QrFalseFinder.encode(t, m, utf8 = true)
            assertTrue(QrFalseFinder.reads(fixed, t), t)
            assertEquals(auto(t).width, fixed.width, "version must not change")
        }
    }

    @Test
    fun the_scanner_rotated_retry_reads_the_blind_matrix_the_normal_attempts_miss() {
        val texts = frames.take(2) + blind(random(11, 300))
        for (t in texts) {
            val source = QrFalseFinder.picture(auto(t))
            assertEquals(null, QrReading.read(QrReading.newReader(), source), "normal path should miss")
            assertEquals(t, QrReading.readWithRetry(QrReading.newReader(), source), t)
        }
    }

    @Test
    fun a_normal_frame_keeps_its_automatic_mask_and_reads_without_the_retry() {
        val t = frames[2]
        val fixed = QrFalseFinder.encode(t, m, utf8 = true)
        val a = auto(t)
        for (y in 0 until a.height) for (x in 0 until a.width) assertEquals(a[x, y], fixed[x, y])
        assertEquals(t, QrReading.read(QrReading.newReader(), QrFalseFinder.picture(a)))
        assertEquals(t, QrReading.readWithRetry(QrReading.newReader(), QrFalseFinder.picture(a)))
    }

    @Test
    fun most_random_frames_are_left_on_their_automatic_mask() {
        val texts = random(3, 100)
        var same = 0
        for (t in texts) {
            val fixed = QrFalseFinder.encode(t, m, utf8 = true)
            val a = auto(t)
            if ((0 until a.height).all { y -> (0 until a.width).all { x -> a[x, y] == fixed[x, y] } }) same++
            assertTrue(QrFalseFinder.reads(fixed, t))
        }
        assertTrue(same >= 90, "same=$same")
    }

    @Test
    fun the_result_is_cached_per_text() {
        val t = frames[0]
        val a = QrFalseFinder.encode(t, m, utf8 = true)
        val b = QrFalseFinder.encode(t, m, utf8 = true)
        assertEquals(a, b)
        assertFalse(a === b)
        a.flip(0, 0)
        assertEquals(b, QrFalseFinder.encode(t, m, utf8 = true))
        assertNotNull(QrFalseFinder.encode(t))
    }

    @Test
    fun the_print_path_leaves_nothing_in_the_cache() {
        val t = "secret-xprv-test-" + frames[0]
        QrMatrix.encode(t)
        assertFalse(QrFalseFinder.contains(t, m, true))
        QrFalseFinder.encode(t, m, true)
        assertTrue(QrFalseFinder.contains(t, m, true))
        QrFalseFinder.clear()
        assertFalse(QrFalseFinder.contains(t, m, true))
    }

    @Test
    fun the_same_text_with_other_settings_is_cached_separately() {
        val t = frames[0]
        val plain = QrFalseFinder.encode(t)
        val strong = QrFalseFinder.encode(t, ErrorCorrectionLevel.H, true)
        assertEquals(t, QrReading.read(QrReading.newReader(), QrFalseFinder.picture(plain)))
        assertEquals(t, QrReading.read(QrReading.newReader(), QrFalseFinder.picture(strong)))
        assertNotEquals(plain.width, strong.width)
    }

    @Test
    fun rotated_fills_a_supplied_buffer() {
        val src = com.google.zxing.PlanarYUVLuminanceSource(byteArrayOf(1, 2, 3, 4, 5, 6), 3, 2, 0, 0, 3, 2, false)
        val buf = ByteArray(10)
        assertEquals(listOf<Byte>(4, 1, 5, 2, 6, 3), QrReading.rotated(src, buf).matrix.take(6))
        assertEquals(listOf<Byte>(4, 1, 5, 2, 6, 3), buf.take(6))
    }

    @Test
    fun the_rotation_is_a_clockwise_quarter_turn() {
        val src = com.google.zxing.PlanarYUVLuminanceSource(byteArrayOf(1, 2, 3, 4, 5, 6), 3, 2, 0, 0, 3, 2, false)
        val r = QrReading.rotated(src)
        assertEquals(2, r.width)
        assertEquals(3, r.height)
        assertEquals(listOf<Byte>(4, 1, 5, 2, 6, 3), r.matrix.toList())
    }

    @Test
    fun clearDropsTheCacheAndTheWarmLoopStopsWhenAskedTo() {
        QrFalseFinder.clear()
        QrFalseFinder.encode("clear-test-1")
        assertTrue(QrFalseFinder.contains("clear-test-1"))
        QrFalseFinder.clear()
        assertFalse(QrFalseFinder.contains("clear-test-1"))
        QrFalseFinder.warm(listOf("clear-test-2"), keepGoing = { false })
        assertFalse(QrFalseFinder.contains("clear-test-2"))
        QrFalseFinder.clear()
    }
}
