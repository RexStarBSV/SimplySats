// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * A strict JSON reader for bytes that come from a server. Objects read as maps in order, arrays as lists, strings as
 * strings, numbers without a fraction or exponent as Long, other numbers as Double, plus Boolean and null. It refuses
 * duplicate keys, bad UTF-8, control characters in strings, leading zeros, trailing text and nesting past [MAX_DEPTH].
 * Error messages never repeat the input.
 */
object Json {
    const val MAX_DEPTH = 32

    open class JsonException(message: String) : Exception(message)

    /** The text holds more JSON values than the caller allowed; it is refused before the rest is read. */
    class TooManyValues : JsonException("too many values")

    fun parse(bytes: ByteArray, maxValues: Int = Int.MAX_VALUE): Any? {
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            throw JsonException("not valid UTF-8")
        }
        return parse(text, maxValues)
    }

    fun parse(text: String, maxValues: Int = Int.MAX_VALUE): Any? {
        val p = Parser(text, maxValues)
        val v = p.value(0)
        p.skip()
        if (p.pos != text.length) throw JsonException("text after the value")
        return v
    }

    private class Parser(val s: String, val maxValues: Int) {
        var pos = 0
        var values = 0

        fun skip() {
            while (pos < s.length && (s[pos] == ' ' || s[pos] == '\t' || s[pos] == '\n' || s[pos] == '\r')) pos++
        }

        private fun peek(): Char {
            if (pos >= s.length) throw JsonException("ends early")
            return s[pos]
        }

        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw JsonException("nested too deep")
            if (++values > maxValues) throw TooManyValues()
            skip()
            return when (val c = peek()) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else throw JsonException("unexpected character")
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            if (!s.startsWith(word, pos)) throw JsonException("bad literal")
            pos += word.length
            return v
        }

        private fun obj(depth: Int): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            pos++
            skip()
            if (peek() == '}') { pos++; return m }
            while (true) {
                skip()
                if (peek() != '"') throw JsonException("key expected")
                val k = str()
                skip()
                if (peek() != ':') throw JsonException("colon expected")
                pos++
                val v = value(depth + 1)
                if (m.containsKey(k)) throw JsonException("duplicate key")
                m[k] = v
                skip()
                when (peek()) {
                    ',' -> pos++
                    '}' -> { pos++; return m }
                    else -> throw JsonException("comma or end expected")
                }
            }
        }

        private fun arr(depth: Int): List<Any?> {
            val l = ArrayList<Any?>()
            pos++
            skip()
            if (peek() == ']') { pos++; return l }
            while (true) {
                l.add(value(depth + 1))
                skip()
                when (peek()) {
                    ',' -> pos++
                    ']' -> { pos++; return l }
                    else -> throw JsonException("comma or end expected")
                }
            }
        }

        private fun str(): String {
            pos++
            val sb = StringBuilder()
            while (true) {
                val c = peek()
                pos++
                when {
                    c == '"' -> return sb.toString()
                    c < ' ' -> throw JsonException("control character in a string")
                    c == '\\' -> {
                        when (val e = peek()) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000c')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 5 > s.length) throw JsonException("ends early")
                                var v = 0
                                for (i in 1..4) {
                                    val ch = s[pos + i]
                                    val d = if (ch.code < 128) Character.digit(ch, 16) else -1
                                    if (d < 0) throw JsonException("bad escape")
                                    v = v * 16 + d
                                }
                                sb.append(v.toChar())
                                pos += 4
                            }
                            else -> throw JsonException("bad escape")
                        }
                        pos++
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun digits(): Int {
            val start = pos
            while (pos < s.length && s[pos] in '0'..'9') pos++
            return pos - start
        }

        private fun num(): Any {
            val start = pos
            if (s[pos] == '-') pos++
            if (pos >= s.length) throw JsonException("bad number")
            if (s[pos] == '0') {
                pos++
                if (pos < s.length && s[pos] in '0'..'9') throw JsonException("leading zero")
            } else if (digits() == 0) throw JsonException("bad number")
            var whole = true
            if (pos < s.length && s[pos] == '.') {
                whole = false
                pos++
                if (digits() == 0) throw JsonException("bad number")
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                whole = false
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                if (digits() == 0) throw JsonException("bad number")
            }
            val t = s.substring(start, pos)
            if (whole) return t.toLongOrNull() ?: throw JsonException("number out of range")
            val d = t.toDouble()
            if (d.isInfinite() || d.isNaN()) throw JsonException("number out of range")
            return d
        }
    }
}
