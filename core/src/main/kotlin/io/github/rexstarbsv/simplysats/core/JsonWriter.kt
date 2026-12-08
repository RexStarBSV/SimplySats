// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * Writes the values [JsonReader] reads: maps (in order), lists, strings, whole numbers, booleans and null.
 * Compact output, so the same value always gives the same text.
 */
object JsonWriter {
    fun write(value: Any?): String = StringBuilder().also { put(it, value) }.toString()

    private fun put(out: StringBuilder, v: Any?) {
        when (v) {
            null -> out.append("null")
            is String -> str(out, v)
            is Boolean -> out.append(v.toString())
            is Int, is Long -> out.append(v.toString())
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) out.append(',')
                    first = false
                    str(out, k as String)
                    out.append(':')
                    put(out, x)
                }
                out.append('}')
            }
            is List<*> -> {
                out.append('[')
                v.forEachIndexed { i, x ->
                    if (i > 0) out.append(',')
                    put(out, x)
                }
                out.append(']')
            }
            else -> throw IllegalArgumentException("cannot write ${v.javaClass.simpleName}")
        }
    }

    private fun str(out: StringBuilder, s: String) {
        out.append('"')
        for (c in s) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> out.append(c)
            }
        }
        out.append('"')
    }
}
