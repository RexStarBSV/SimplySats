// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.model.Seal
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.util.zip.Inflater
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SealPngTest {
    private fun chunks(png: ByteArray): List<String> {
        val d = DataInputStream(ByteArrayInputStream(png))
        d.skipBytes(8)
        val names = ArrayList<String>()
        while (d.available() > 0) {
            val len = d.readInt()
            val t = ByteArray(4).also { d.readFully(it) }
            d.skipBytes(len + 4)
            names += String(t, Charsets.US_ASCII)
        }
        return names
    }

    private val seal = Seal("address", "0cac3ebb9e119b8b" + "0".repeat(48))

    @Test
    fun theFileHoldsOnlyTheHeaderThePixelsAndTheEnd() {
        val n = InkanSealProvider.canvas
        val png = SealPng.encode(IntArray(n * n) { 0xFF112233.toInt() }, n)
        assertEquals(listOf("IHDR", "IDAT", "IEND"), chunks(png))
        for (banned in listOf("tEXt", "zTXt", "iTXt", "tIME", "eXIf", "iCCP", "gAMA", "pHYs", "sRGB", "cHRM", "bKGD")) {
            assertTrue(chunks(png).none { it == banned }, banned)
        }
    }

    @Test
    fun thePicturesIsFiveHundredTwelveSquareAndKeepsThePixels() {
        val n = 4
        val px = IntArray(n * n) { if (it % 2 == 0) 0xFFFF0000.toInt() else 0xFF0000FF.toInt() }
        val png = SealPng.encode(px, n)
        val d = DataInputStream(ByteArrayInputStream(png)); d.skipBytes(8 + 8)
        assertEquals(512, d.readInt()); assertEquals(512, d.readInt())
        // the first pixel of the first row is the first seal pixel, red
        val idatStart = 8 + 8 + 13 + 4 + 8
        val len = ByteArrayInputStream(png).let { DataInputStream(ByteArrayInputStream(png, 8 + 8 + 13 + 4, 4)).readInt() }
        val inf = Inflater(); inf.setInput(png, idatStart, len)
        val first = ByteArray(6); inf.inflate(first)
        assertEquals(0, first[0].toInt())
        assertEquals(0xFF, first[1].toInt() and 0xFF)
        assertEquals(0, first[2].toInt())
        assertEquals(0, first[3].toInt())
    }

    @Test
    fun theSameSealGivesTheSameBytesAndTheFileIsNamedByTheShortCode() {
        val n = InkanSealProvider.canvas
        val argb = InkanSealProvider.argb(seal)
        assertEquals(n * n, argb.size)
        assertTrue(SealPng.encode(argb, n).contentEquals(SealPng.encode(argb, n)))
        assertEquals("ik10cac3ebb9e119b8b.png", SealPng.fileName(seal.code))
    }

    @Test
    fun theBytesShareAndSaveWriteAreTheSameMetadataFreePicture() {
        val bytes = SealPng.forSeal(seal)
        assertTrue(bytes.contentEquals(SealPng.forSeal(seal)))
        assertEquals(listOf("IHDR", "IDAT", "IEND"), chunks(bytes))
    }
}
