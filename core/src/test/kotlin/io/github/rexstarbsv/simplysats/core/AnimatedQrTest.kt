// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.Collected
import io.github.rexstarbsv.simplysats.core.signer.FrameCollector
import java.security.MessageDigest
import java.util.Base64
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** BRC-225, the animated QR transport: the exact frame text, and every way a reader can be handed frames that do not fit. */
class AnimatedQrTest {
    @Test
    fun `each frame is shown for 300 ms and the chunk stays 160 bytes`() {
        assertEquals(300L, AnimatedQr.FRAME_DISPLAY_MS)
        assertEquals(160, AnimatedQr.DEFAULT_CHUNK)
    }

    /** The standard's literal frame prefix, written here in pieces and independently of the code under test. */
    private val prefix = listOf("T", "K", "Q", "R", "1").joinToString("")

    // bytes that give '+' and '/' in standard base64, so the URL-safe alphabet matters
    private val payload = ByteArray(2000) { if (it % 3 == 0) 0xfb.toByte() else if (it % 3 == 1) 0xff.toByte() else it.toByte() }

    private fun expected(p: ByteArray, chunk: Int = AnimatedQr.DEFAULT_CHUNK): List<String> {
        val hash = Hex.encode(MessageDigest.getInstance("SHA-256").digest(p).copyOfRange(0, 8))
        val total = (p.size + chunk - 1) / chunk
        return (0 until total).map { i ->
            "$prefix|$hash|$i|$total|" + Base64.getUrlEncoder().encodeToString(p.copyOfRange(i * chunk, minOf(p.size, (i + 1) * chunk)))
        }
    }

    @Test
    fun `frames are exactly the prefix, the 8 byte hash, seq, total and the url-safe padded chunk`() {
        assertEquals(5, prefix.length)
        assertEquals(expected(payload), AnimatedQr.frames(payload))
        assertEquals(160, AnimatedQr.DEFAULT_CHUNK)
        assertEquals(13, AnimatedQr.frames(payload).size)
        // the reader takes any chunk size, including the standard's 800
        assertEquals(expected(payload, 800), AnimatedQr.frames(payload, 800))
        assertEquals(expected(payload, 333), AnimatedQr.frames(payload, 333))
        // each chunk is encoded on its own, so padding may end any frame
        val odd = ByteArray(1601) { 7 }
        val frames = AnimatedQr.frames(odd)
        assertEquals(expected(odd), frames)
        assertTrue(frames.all { it.substringAfterLast('|').length % 4 == 0 })
        assertTrue(frames.any { it.endsWith("=") })
        // a small payload is one frame, and every frame carries the same hash
        assertEquals(1, AnimatedQr.frames("{}".toByteArray()).size)
        assertEquals(1, AnimatedQr.frames(ByteArray(0)).size)
        assertEquals(1, AnimatedQr.frames(ByteArray(160)).size)
        assertEquals(2, AnimatedQr.frames(ByteArray(161)).size)
        assertEquals(1, AnimatedQr.frames(payload).map { it.split("|")[1] }.toSet().size)
        assertTrue(AnimatedQr.frames(payload).all { it.length < 1200 })
    }

    private fun collect(frames: List<String>): List<Collected> = FrameCollector().let { c -> frames.map { c.add(it) } }

    @Test
    fun `every order and every repeat gives the payload`() {
        val frames = AnimatedQr.frames(payload, 200)
        val rnd = Random(4)
        repeat(20) {
            val order = frames.shuffled(rnd) + frames.take(2) + frames.shuffled(rnd).take(3)
            val c = FrameCollector()
            val done = order.map { c.add(it) }.filterIsInstance<Collected.Complete>()
            assertContentEquals(payload, done.first().payload)
        }
        val inOrder = collect(frames)
        assertEquals(Collected.Progress(1, frames.size), inOrder.first())
        assertContentEquals(payload, assertIs<Collected.Complete>(inOrder.last()).payload)
    }

    @Test
    fun `a missing frame never completes`() {
        val frames = AnimatedQr.frames(payload, 200)
        for (skip in frames.indices) {
            val r = collect(frames.filterIndexed { i, _ -> i != skip })
            assertTrue(r.none { it is Collected.Complete }, "without frame $skip")
            assertEquals(frames.size - 1, (r.last() as Collected.Progress).have)
        }
    }

    @Test
    fun `frames mixed from two payloads are refused and the collection starts again`() {
        val a = AnimatedQr.frames(payload, 200)
        val b = AnimatedQr.frames(payload.reversedArray(), 200)
        val c = FrameCollector()
        c.add(a[0]); c.add(a[1])
        assertEquals(Collected.Rejected(AnimatedQr.Problem.MIXED), c.add(b[2]))
        assertEquals(0, c.have)
        // another total with the same hash is also another payload
        val d = AnimatedQr.frames(payload, 100)
        c.add(a[0])
        assertEquals(Collected.Rejected(AnimatedQr.Problem.MIXED), c.add(d[1].replace(d[1].split("|")[1], a[0].split("|")[1])))
        // after that the right frames still complete
        val done = a.map { c.add(it) }.last()
        assertContentEquals(payload, assertIs<Collected.Complete>(done).payload)
    }

    @Test
    fun `the same position with other bytes is a conflict`() {
        val a = AnimatedQr.frames(payload, 200)
        val parts = a[3].split("|", limit = 5)
        val other = parts.take(4).joinToString("|") + "|" + AnimatedQr.b64url(ByteArray(200) { 1 })
        val c = FrameCollector()
        c.add(a[3])
        assertEquals(Collected.Rejected(AnimatedQr.Problem.CONFLICT), c.add(other))
    }

    @Test
    fun `a payload whose bytes do not hash to the frames is refused`() {
        val a = AnimatedQr.frames(payload, 200).toMutableList()
        val parts = a.last().split("|", limit = 5)
        a[a.size - 1] = parts.take(4).joinToString("|") + "|" + AnimatedQr.b64url(ByteArray(parts[4].length / 2) { 5 })
        val r = collect(a)
        assertEquals(Collected.Rejected(AnimatedQr.Problem.BAD_HASH), r.last())
    }

    @Test
    fun `bad padding, bad characters and bad numbers are broken frames`() {
        val good = AnimatedQr.frames("hello world".toByteArray())[0]
        val head = good.split("|").take(4).joinToString("|")
        val chunk = good.split("|")[4]
        assertEquals("aGVsbG8gd29ybGQ=", chunk)
        fun bad(text: String, what: String) = assertEquals(Pair(null, AnimatedQr.Problem.BAD_FRAME), AnimatedQr.parse(text).let { it.first to it.second }, what)
        bad("$head|aGVsbG8gd29ybGQ", "padding removed")
        bad("$head|aGVsbG8gd29ybG==", "too much padding")
        bad("$head|aGVsbG8gd29ybGR=", "bits after the end that are not zero")
        bad("$head|aGVsbG8g=d29ybGQ=", "padding in the middle")
        bad("$head|aGVsbG8gd29ybGQ===", "three pad characters")
        bad("$head|aGVsbG8gd29yb+Q=", "the standard alphabet")
        bad("$head|aGVsbG8gd29yb/Q=", "the standard alphabet")
        bad("$head|aGVsbG8gd29ybGQ=|x", "a sixth field")
        bad("$head| aGVsbG8gd29ybGQ=", "a space")
        bad("$head|aGVsbG8gd29ybGQ=\n", "a line break")
        val h = good.split("|")[1]
        bad("$prefix|${h.uppercase()}|0|1|$chunk", "upper case hash")
        bad("$prefix|${h.dropLast(2)}|0|1|$chunk", "short hash")
        bad("$prefix|$h|1|1|$chunk", "seq is not below total")
        bad("$prefix|$h|0|0|$chunk", "no frames")
        bad("$prefix|$h|-1|1|$chunk", "negative")
        bad("$prefix|$h|00|1|$chunk", "leading zero")
        bad("$prefix|$h|0|${AnimatedQr.MAX_FRAMES + 1}|$chunk", "too many frames")
        bad("$prefix|$h|x|1|$chunk", "not a number")
        assertEquals(Pair(null, AnimatedQr.Problem.NOT_A_FRAME), AnimatedQr.parse("${prefix.dropLast(1)}2|$h|0|1|$chunk").let { it.first to it.second })
        assertEquals(Pair(null, AnimatedQr.Problem.NOT_A_FRAME), AnimatedQr.parse("hello").let { it.first to it.second })
        assertNull(AnimatedQr.parse("$prefix|$h|0|1").first)
        // a frame that is not good changes nothing in a collection already running
        val c = FrameCollector()
        val frames = AnimatedQr.frames(payload, 200)
        c.add(frames[0])
        assertIs<Collected.Rejected>(c.add(frames[1].dropLast(1)))
        assertEquals(1, c.have)
    }

    @Test
    fun `a small payload shown as plain JSON in one code is complete as it is`() {
        val c = FrameCollector()
        val json = "{\"v\":1,\"type\":\"cold-signer-keycheck-response\"}"
        val r = assertIs<Collected.Complete>(c.add("  $json\n"))
        assertContentEquals(json.toByteArray(Charsets.UTF_8), r.payload)
    }

    @Test
    fun `plain JSON in the middle of a framed code does not cut the frames short`() {
        val payload = ByteArray(2000) { (it % 251).toByte() }
        val frames = AnimatedQr.frames(payload)
        val c = FrameCollector()
        assertIs<Collected.Progress>(c.add(frames[0]))
        assertIs<Collected.Rejected>(c.add("{\"v\":1}"))
    }
}
