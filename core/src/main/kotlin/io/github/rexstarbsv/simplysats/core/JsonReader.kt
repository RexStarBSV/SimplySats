// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * A small JSON reader, used by the stores' inner-version check and by the tests. Objects read as maps in file order, arrays as lists, strings as strings,
 * whole numbers as Long, other numbers as Double, and true, false and null as themselves.
 */
object JsonReader {
    class JsonError(message: String) : Exception(message)

    /** Nesting deeper than this is refused, so hostile input cannot overflow the stack. */
    const val MAX_DEPTH = 64

    /**
     * [maxChars] caps the text and [maxValues] caps how many JSON values (every object, array, string, number
     * and literal, member values included) it may hold. Every failure is a [JsonError], never another exception.
     */
    fun parse(text: String, maxChars: Int = Int.MAX_VALUE, maxValues: Int = Int.MAX_VALUE): Any? {
        if (text.length > maxChars) throw JsonError("text too long")
        val p = Parser(text, maxValues)
        try {
            val v = p.value(0)
            p.skip()
            if (!p.done()) throw JsonError("trailing text at ${p.pos}")
            return v
        } catch (e: IndexOutOfBoundsException) {
            throw JsonError("unexpected end")
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(text: String, maxChars: Int = Int.MAX_VALUE, maxValues: Int = Int.MAX_VALUE): Map<String, Any?> =
        parse(text, maxChars, maxValues) as? Map<String, Any?> ?: throw JsonError("not an object")

    private class Parser(val s: String, val maxValues: Int) {
        var pos = 0
        var values = 0

        fun done() = pos >= s.length

        fun skip() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun value(depth: Int): Any? {
            skip()
            if (done()) throw JsonError("unexpected end")
            if (++values > maxValues) throw JsonError("too many values")
            if (depth > MAX_DEPTH) throw JsonError("nested too deeply")
            return when (val c = s[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else throw JsonError("unexpected '$c' at $pos")
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            if (!s.startsWith(word, pos)) throw JsonError("bad literal at $pos")
            pos += word.length
            return v
        }

        private fun obj(depth: Int): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            pos++
            skip()
            if (s[pos] == '}') { pos++; return m }
            while (true) {
                skip()
                if (s[pos] != '"') throw JsonError("key expected at $pos")
                val k = str()
                skip()
                if (s[pos++] != ':') throw JsonError("':' expected at ${pos - 1}")
                m[k] = value(depth + 1)
                skip()
                when (s[pos++]) {
                    ',' -> continue
                    '}' -> return m
                    else -> throw JsonError("',' or '}' expected at ${pos - 1}")
                }
            }
        }

        private fun arr(depth: Int): List<Any?> {
            val l = ArrayList<Any?>()
            pos++
            skip()
            if (s[pos] == ']') { pos++; return l }
            while (true) {
                l.add(value(depth + 1))
                skip()
                when (s[pos++]) {
                    ',' -> continue
                    ']' -> return l
                    else -> throw JsonError("',' or ']' expected at ${pos - 1}")
                }
            }
        }

        private fun str(): String {
            val out = StringBuilder()
            pos++
            while (true) {
                if (done()) throw JsonError("unterminated string")
                val c = s[pos++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        when (val e = s[pos++]) {
                            '"', '\\', '/' -> out.append(e)
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000c')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) throw JsonError("bad escape at $pos")
                                var code = 0
                                for (i in 0 until 4) {
                                    val c4 = s[pos + i]
                                    val d = if (c4.code < 0x80) Character.digit(c4, 16) else -1
                                    if (d < 0) throw JsonError("bad escape at $pos")
                                    code = code * 16 + d
                                }
                                out.append(code.toChar()); pos += 4
                            }
                            else -> throw JsonError("bad escape '$e'")
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun num(): Any {
            val start = pos
            while (pos < s.length && (s[pos] in '0'..'9' || s[pos] in "+-.eE")) pos++
            val t = s.substring(start, pos)
            return t.toLongOrNull() ?: t.toDoubleOrNull() ?: throw JsonError("bad number '$t'")
        }
    }
}
