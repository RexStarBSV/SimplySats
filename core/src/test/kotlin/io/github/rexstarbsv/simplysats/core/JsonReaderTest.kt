// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class JsonReaderTest {
    @Test
    fun `reads the shapes the sources send`() {
        val v = JsonReader.parse("""{"height": 12, "bits": "1d00ffff", "x": [1, 2.5, true, null], "s": "a\u0041\n"}""") as Map<*, *>
        assertEquals(12L, v["height"])
        assertEquals(listOf(1L, 2.5, true, null), v["x"])
        assertEquals("aA\n", v["s"])
    }

    @Test
    fun `the value cap counts every value`() {
        assertEquals(listOf(1L, 2L, 3L), JsonReader.parse("[1,2,3]", maxValues = 4))
        assertFailsWith<JsonReader.JsonError> { JsonReader.parse("[1,2,3]", maxValues = 3) }
        assertFailsWith<JsonReader.JsonError> { JsonReader.parse("""{"a":1,"b":2}""", maxValues = 2) }
        JsonReader.parse("""{"a":1,"b":2}""", maxValues = 3)
        assertFailsWith<JsonReader.JsonError> { JsonReader.parse("[" + "1,".repeat(10_000) + "1]", 1 shl 20, 100) }
        assertFailsWith<JsonReader.JsonError> { JsonReader.parseObject("""{"a":[1,2]}""", maxValues = 2) }
    }

    @Test
    fun `a bad unicode escape is the reader's own error`() {
        for (bad in listOf("\"\\u12\"", "\"\\uZZZZ\"", "\"\\u+123\"", "\"\\u-001\"", "\"\\u12", "\"\\u", "\"\\", "\"\\u00é1\"", "\"\\u 123\"")) {
            val e = assertFailsWith<JsonReader.JsonError>(bad) { JsonReader.parse(bad) }
            assertEquals(JsonReader.JsonError::class, e::class)
        }
        assertEquals("\u00e9", JsonReader.parse("\"\\u00E9\""))
    }

    @Test
    fun `truncated and hostile input is a JsonError and nothing else`() {
        for (bad in listOf("", "{", "[", "[1", "{\"a\"", "{\"a\":", "{\"a\":1", "[1,", "tru", "\"abc", "[1 2]", "{\"a\" 1}", "-", "[]x")) {
            assertFailsWith<JsonReader.JsonError>(bad) { JsonReader.parse(bad) }
        }
        assertFailsWith<JsonReader.JsonError> { JsonReader.parse("[".repeat(100_000)) }
        assertFailsWith<JsonReader.JsonError> { JsonReader.parse("x".repeat(11), maxChars = 10) }
        JsonReader.parse("[".repeat(JsonReader.MAX_DEPTH) + "]".repeat(JsonReader.MAX_DEPTH))
    }
}
