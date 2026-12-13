// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.signer

import io.github.rexstarbsv.simplysats.core.Base64Std
import io.github.rexstarbsv.simplysats.core.Hex
import java.security.MessageDigest

/**
 * BRC-225, the animated-QR multipart air-gap transport. One frame is
 * `<prefix>|<first 8 bytes of sha256(payload), hex>|<seq>|<total>|<chunk, URL-safe base64 with padding>`.
 * Every chunk is encoded on its own, so padding may end any frame. The prefix is a literal wire constant of the standard.
 */
object AnimatedQr {
    const val PREFIX = "TKQR1"
    /**
     * The chunk size of the frames this app draws. The standard's default is 800 bytes, but a phone camera never read an
     * 800 byte frame (nor, reliably, a 300 byte one) off another phone's screen on the first device test; 160 byte
     * frames were read every time within seconds. The reader accepts any chunk size.
     */
    const val DEFAULT_CHUNK = 160

    /** Each frame stays on screen at least this long (the loops show a frame for this many milliseconds). */
    const val FRAME_DISPLAY_MS = 700L

    /** A reader holds at most this many frames of one payload. */
    const val MAX_FRAMES = 400

    fun hashOf(payload: ByteArray): String =
        Hex.encode(MessageDigest.getInstance("SHA-256").digest(payload).copyOfRange(0, 8))

    fun frames(payload: ByteArray, chunk: Int = DEFAULT_CHUNK): List<String> {
        require(chunk > 0) { "a chunk has at least one byte" }
        val hash = hashOf(payload)
        val total = maxOf(1, (payload.size + chunk - 1) / chunk)
        return List(total) { seq ->
            val part = payload.copyOfRange(minOf(payload.size, seq * chunk), minOf(payload.size, (seq + 1) * chunk))
            "$PREFIX|$hash|$seq|$total|${b64url(part)}"
        }
    }

    class Frame(val hash: String, val seq: Int, val total: Int, val chunk: ByteArray)

    enum class Problem {
        /** Not a frame of this transport at all. */
        NOT_A_FRAME,

        /** A field is malformed: the hash, a number, the padding or the base64 text. */
        BAD_FRAME,

        /** A frame of another payload than the ones collected so far. */
        MIXED,

        /** The same position arrived twice with different bytes. */
        CONFLICT,

        /** Every frame is here and the bytes do not hash to what the frames say. */
        BAD_HASH,
    }

    /** The five fields of a frame, or the problem. The split is on `|` with a limit of 5 (base64 never holds one). */
    fun parse(text: String): Pair<Frame?, Problem?> {
        val parts = text.split("|", limit = 5)
        if (parts.size != 5 || parts[0] != PREFIX) return null to Problem.NOT_A_FRAME
        val hash = parts[1]
        if (hash.length != 16 || !hash.all { it in '0'..'9' || it in 'a'..'f' }) return null to Problem.BAD_FRAME
        val seq = plainInt(parts[2]) ?: return null to Problem.BAD_FRAME
        val total = plainInt(parts[3]) ?: return null to Problem.BAD_FRAME
        if (total < 1 || total > MAX_FRAMES || seq >= total) return null to Problem.BAD_FRAME
        val chunk = fromB64url(parts[4]) ?: return null to Problem.BAD_FRAME
        return Frame(hash, seq, total, chunk) to null
    }

    private fun plainInt(s: String): Int? =
        if (s.isEmpty() || s.length > 6 || !s.all { it in '0'..'9' } || (s.length > 1 && s[0] == '0')) null else s.toInt()

    fun b64url(b: ByteArray): String = Base64Std.encode(b).replace('+', '-').replace('/', '_')

    /** Canonical padded URL-safe base64 only: the text must be exactly what [b64url] writes for the bytes it decodes to. */
    fun fromB64url(s: String): ByteArray? {
        if (s.any { it == '+' || it == '/' }) return null
        val bytes = try { Base64Std.decode(s.replace('-', '+').replace('_', '/')) } catch (e: IllegalArgumentException) { return null }
        return bytes.takeIf { b64url(it) == s }
    }
}

/** What [FrameCollector.add] made of a frame. */
sealed interface Collected {
    data class Progress(val have: Int, val total: Int) : Collected
    class Complete(val payload: ByteArray) : Collected
    data class Rejected(val problem: AnimatedQr.Problem) : Collected
}

/**
 * Collects the frames of one payload, in any order, as a camera sees them. A frame of another payload, or a position
 * that arrives with other bytes, refuses and starts over. A repeated frame changes nothing. Complete only when every
 * position 0 to total-1 is here and the joined bytes hash to the 8 bytes every frame carries.
 */
class FrameCollector {
    private var hash: String? = null
    private var total = 0
    private val parts = HashMap<Int, ByteArray>()

    val have: Int get() = parts.size
    val expected: Int get() = total

    fun reset() {
        hash = null
        total = 0
        parts.clear()
    }

    fun add(text: String): Collected {
        // A small payload may travel as plain JSON in one QR, without the frame header. BRC-225 has no such
        // allowance: this is an extension beyond the standard, on our side of the gap only, and a sender that
        // relies on it is talking to this wallet rather than to the transport.
        // It is complete as it is; the reader of each payload checks it strictly.
        if (hash == null && text.trimStart().startsWith("{")) return Collected.Complete(text.trim().toByteArray(Charsets.UTF_8))
        val (frame, problem) = AnimatedQr.parse(text)
        if (frame == null) return Collected.Rejected(problem!!)
        if (hash != null && (hash != frame.hash || total != frame.total)) {
            reset()
            return Collected.Rejected(AnimatedQr.Problem.MIXED)
        }
        hash = frame.hash
        total = frame.total
        val seen = parts[frame.seq]
        if (seen != null) {
            if (seen.contentEquals(frame.chunk)) return Collected.Progress(parts.size, total)
            reset()
            return Collected.Rejected(AnimatedQr.Problem.CONFLICT)
        }
        parts[frame.seq] = frame.chunk
        if (parts.size < total) return Collected.Progress(parts.size, total)
        val joined = java.io.ByteArrayOutputStream().also { out -> for (i in 0 until total) out.write(parts.getValue(i)) }.toByteArray()
        val ok = AnimatedQr.hashOf(joined) == hash
        reset()
        return if (ok) Collected.Complete(joined) else Collected.Rejected(AnimatedQr.Problem.BAD_HASH)
    }
}
