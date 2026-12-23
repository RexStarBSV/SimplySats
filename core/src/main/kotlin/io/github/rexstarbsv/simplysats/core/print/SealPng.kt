// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * A seal as a PNG with nothing but the picture: the signature, IHDR, IDAT and IEND. No text, time, EXIF, colour profile,
 * gamma or pixel-size chunk, so the file says nothing about when, where or by what it was made. The picture is the seal's own
 * pixels, scaled up by whole-pixel repeats (no smoothing) to a fixed [SIDE]; never a screenshot.
 */
object SealPng {
    const val SIDE = 512

    fun encode(argb: IntArray, n: Int, side: Int = SIDE): ByteArray {
        require(argb.size == n * n) { "the seal is $n by $n" }
        val raw = ByteArray(side * (1 + side * 4))
        var at = 0
        for (y in 0 until side) {
            raw[at++] = 0
            val row = (y * n / side) * n
            for (x in 0 until side) {
                val p = argb[row + x * n / side]
                raw[at++] = (p shr 16).toByte(); raw[at++] = (p shr 8).toByte(); raw[at++] = p.toByte(); raw[at++] = (p ushr 24).toByte()
            }
        }
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A))
        val header = ByteArrayOutputStream().also {
            DataOutputStream(it).apply { writeInt(side); writeInt(side); writeByte(8); writeByte(6); writeByte(0); writeByte(0); writeByte(0) }
        }.toByteArray()
        chunk(out, "IHDR", header)
        chunk(out, "IDAT", deflate(raw))
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    /** The picture of [seal] as Share image and Save image both write it: the same bytes every time. */
    fun forSeal(seal: io.github.rexstarbsv.simplysats.core.model.Seal): ByteArray =
        encode(io.github.rexstarbsv.simplysats.core.data.InkanSealProvider.argb(seal), io.github.rexstarbsv.simplysats.core.data.InkanSealProvider.canvas)

    /** The file name of a shared seal: its short code. */
    fun fileName(shortCode: String): String = "$shortCode.png"

    private fun deflate(raw: ByteArray): ByteArray {
        val d = Deflater(9)
        d.setInput(raw); d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val d = DataOutputStream(out)
        d.writeInt(data.size)
        val t = type.toByteArray(Charsets.US_ASCII)
        d.write(t); d.write(data)
        val crc = CRC32(); crc.update(t); crc.update(data)
        d.writeInt(crc.value.toInt())
    }
}
