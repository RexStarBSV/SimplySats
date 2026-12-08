// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * A minimal, bounds-checked reader over a byte buffer with bitcoin varints, shared by the BEEF /
 * BUMP parsers so a single reader can walk an envelope (magic → BUMPs → transactions) with [pos]
 * tracking the cursor for slicing out raw-tx byte ranges.
 */
class WireReader(val data: ByteArray) {
    var pos = 0
        private set

    class WireError(message: String) : Exception(message)

    fun u8(): Int {
        if (pos >= data.size) throw WireError("unexpected end of data")
        return data[pos++].toInt() and 0xff
    }

    fun bytes(n: Int): ByteArray {
        if (n < 0 || pos + n > data.size) throw WireError("unexpected end of data")
        return data.copyOfRange(pos, pos + n).also { pos += n }
    }

    fun skip(n: Int) {
        if (n < 0 || pos + n > data.size) throw WireError("unexpected end of data")
        pos += n
    }

    fun slice(from: Int, to: Int): ByteArray = data.copyOfRange(from, to)

    fun remaining(): Int = data.size - pos

    /** Unsigned 32-bit little-endian. */
    fun u32le(): Long = le(4)

    fun varint(): Long {
        val b = u8()
        return when {
            b < 0xfd -> b.toLong()
            b == 0xfd -> le(2)
            b == 0xfe -> le(4)
            else -> le(8)
        }
    }

    private fun le(n: Int): Long {
        var v = 0L
        for (i in 0 until n) v = v or (u8().toLong() shl (8 * i))
        return v
    }
}
