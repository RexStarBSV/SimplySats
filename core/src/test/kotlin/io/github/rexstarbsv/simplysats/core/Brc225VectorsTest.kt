// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.Collected
import io.github.rexstarbsv.simplysats.core.signer.FrameCollector
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * The four test vectors published in BRC-225's Test Vectors section, as literal values.
 *
 * AnimatedQrTest checks this transport against expectations it builds with the same algorithm, which
 * proves the two agree with each other. These are the vectors the standard itself publishes, and the
 * standard says an implementation that reproduces these frame strings exactly, and round-trips them,
 * is conformant. Nothing here is computed: the frames are written out, so a change that moved the
 * wire would have to edit this file to pass.
 */
class Brc225VectorsTest {
    private val vectorD = """{"v":1,"type":"takara-cosign-request","profile_id":"dd9dab1693b0df869d0676bb716934b6","instance":"02a64db41e2968c849c2a5615ba0d6e816734a6d3e6ea6ecd6f3acb7d59daa9102","device":"037a231472751ae59c1be60ba1876e8e776ec3f05ffa10ea863f0ed3e857fb6d80","account_label":"Joint Savings","account_ref":"acct-1","tx":"0100000002010000000000000000000000000000000000000000000000000000000000000000000000050001ff01ffffffffff020000000000000000000000000000000000000000000000000000000000000000000000050001ff01ffffffffff0150c30000000000001976a9146ec0a3b242271bafc4bf8e982224b21744a73c8588ac00000000","inputs":[{"index":0,"value":100000,"script_code":"5221036a00d2d783c4c663a9f4e776ad9867da0cf0000c569221cc5f8fecc1ac9431ae2102133dff80583066888906f0e5bc59cab71c37a02e0cf16c0a012e0987a40ad1af52ae","derivation":[0,5]},{"index":1,"value":100001,"script_code":"522102f6d6e0036a8ccd8c5a18b1fcb414f35242456999b7f37f64aac1148940f3e41a21034518933bbfeddbdbd22089b0d13335e7ec30a4a700d3a284285b8d413fb7c92752ae","derivation":[1,9]}]}"""

    private val vectorDFrames = listOf(
        "TKQR1|608823f264b82113|0|5|eyJ2IjoxLCJ0eXBlIjoidGFrYXJhLWNvc2lnbi1yZXF1ZXN0IiwicHJvZmlsZV9pZCI6ImRkOWRhYjE2OTNiMGRmODY5ZDA2NzZiYjcxNjkzNGI2IiwiaW5zdGFuY2UiOiIwMmE2NGRiNDFlMjk2OGM4NDljMmE1NjE1YmEwZDZlODE2NzM0YTZkM2U2ZWE2ZWNkNmYzYWNiN2Q1OWRhYTkxMDIiLCJkZXZpY2UiOiIwMzdhMjMxNDcyNzUxYWU1OWMxYmU2MGI=",
        "TKQR1|608823f264b82113|1|5|YTE4NzZlOGU3NzZlYzNmMDVmZmExMGVhODYzZjBlZDNlODU3ZmI2ZDgwIiwiYWNjb3VudF9sYWJlbCI6IkpvaW50IFNhdmluZ3MiLCJhY2NvdW50X3JlZiI6ImFjY3QtMSIsInR4IjoiMDEwMDAwMDAwMjAxMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDA1MDAwMWZmMDFmZmY=",
        "TKQR1|608823f264b82113|2|5|ZmZmZmZmZjAyMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDA1MDAwMWZmMDFmZmZmZmZmZmZmMDE1MGMzMDAwMDAwMDAwMDAwMTk3NmE5MTQ2ZWMwYTNiMjQyMjcxYmFmYzRiZjhlOTgyMjI0YjIxNzQ0YTczYzg1ODhhYzAwMDAwMDAwIiwiaW5wdXRzIjpbeyJpbmRleCI6MCw=",
        "TKQR1|608823f264b82113|3|5|InZhbHVlIjoxMDAwMDAsInNjcmlwdF9jb2RlIjoiNTIyMTAzNmEwMGQyZDc4M2M0YzY2M2E5ZjRlNzc2YWQ5ODY3ZGEwY2YwMDAwYzU2OTIyMWNjNWY4ZmVjYzFhYzk0MzFhZTIxMDIxMzNkZmY4MDU4MzA2Njg4ODkwNmYwZTViYzU5Y2FiNzFjMzdhMDJlMGNmMTZjMGEwMTJlMDk4N2E0MGFkMWFmNTJhZSIsImRlcml2YXRpb24iOlswLDVdfSx7ImluZGU=",
        "TKQR1|608823f264b82113|4|5|eCI6MSwidmFsdWUiOjEwMDAwMSwic2NyaXB0X2NvZGUiOiI1MjIxMDJmNmQ2ZTAwMzZhOGNjZDhjNWExOGIxZmNiNDE0ZjM1MjQyNDU2OTk5YjdmMzdmNjRhYWMxMTQ4OTQwZjNlNDFhMjEwMzQ1MTg5MzNiYmZlZGRiZGJkMjIwODliMGQxMzMzNWU3ZWMzMGE0YTcwMGQzYTI4NDI4NWI4ZDQxM2ZiN2M5Mjc1MmFlIiwiZGVyaXZhdGlvbiI6WzEsOV19XX0="
    )

    private fun roundTrip(frames: List<String>): ByteArray {
        val c = FrameCollector()
        var last: Collected = Collected.Progress(0, frames.size)
        for (f in frames) last = c.add(f)
        assertIs<Collected.Complete>(last, "the set should have completed")
        return (last as Collected.Complete).payload
    }

    @Test
    fun `vector A is an empty payload in one empty chunk`() {
        val want = listOf("TKQR1|e3b0c44298fc1c14|0|1|")
        assertEquals(want, AnimatedQr.frames(ByteArray(0)))
        assertContentEquals(ByteArray(0), roundTrip(want))
    }

    @Test
    fun `vector B splits fifteen ascii bytes into two padded chunks`() {
        val payload = "Hello, air-gap!".toByteArray()
        val want = listOf(
            "TKQR1|46d95be0f89a7ce9|0|2|SGVsbG8sIGE=",
            "TKQR1|46d95be0f89a7ce9|1|2|aXItZ2FwIQ==")
        assertEquals(want, AnimatedQr.frames(payload, chunk = 8))
        assertContentEquals(payload, roundTrip(want))
        assertContentEquals(payload, roundTrip(want.reversed()))
    }

    @Test
    fun `vector C is one frame of json`() {
        val payload = "{\"ok\":true}".toByteArray()
        val want = listOf("TKQR1|4062edaf750fb807|0|1|eyJvayI6dHJ1ZX0=")
        assertEquals(want, AnimatedQr.frames(payload, chunk = 800))
        // Round-tripped through parse rather than the collector: a lone payload that starts with '{'
        // is taken as a complete plain-JSON code by FrameCollector before any frame is parsed.
        val (frame, problem) = AnimatedQr.parse(want[0])
        assertEquals(null, problem)
        assertContentEquals(payload, frame!!.chunk)
    }

    @Test
    fun `vector D is five two hundred byte chunks of a thousand byte payload`() {
        val payload = vectorD.toByteArray(Charsets.UTF_8)
        assertEquals(1000, payload.size)
        assertEquals(vectorDFrames, AnimatedQr.frames(payload, chunk = 200))
        assertContentEquals(payload, roundTrip(vectorDFrames))
        assertContentEquals(payload, roundTrip(vectorDFrames.reversed()))
    }

    @Test
    fun `every vector D frame carries the same tag and a single pad`() {
        for ((seq, f) in vectorDFrames.withIndex()) {
            val parts = f.split("|")
            assertEquals("TKQR1", parts[0])
            assertEquals("608823f264b82113", parts[1])
            assertEquals(seq.toString(), parts[2])
            assertEquals("5", parts[3])
            assertEquals(268, parts[4].length, "the standard states a 268-character field")
            assertEquals(1, parts[4].count { it == '=' }, "200 mod 3 = 2, so exactly one pad")
            assertEquals(200, AnimatedQr.fromB64url(parts[4])!!.size)
        }
    }
}
