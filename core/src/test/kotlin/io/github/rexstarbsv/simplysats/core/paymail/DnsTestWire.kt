// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import java.io.ByteArrayOutputStream

/** DNS answers for the fake resolver of the PayMail tests, built byte by byte from the query the client sent. */
object DnsTestWire {
    private fun u16(o: ByteArrayOutputStream, v: Int) { o.write(v shr 8); o.write(v and 0xff) }

    private fun name(o: ByteArrayOutputStream, text: String) {
        if (text.isNotEmpty()) for (l in text.split('.')) { o.write(l.length); o.write(l.toByteArray()) }
        o.write(0)
    }

    /** The id (first two bytes) of [query]. */
    fun idOf(query: ByteArray): Int = ((query[0].toInt() and 0xff) shl 8) or (query[1].toInt() and 0xff)

    /** The question name of [query], dotted. */
    fun nameOf(query: ByteArray): String {
        val sb = StringBuilder()
        var p = 12
        while (query[p].toInt() != 0) {
            if (sb.isNotEmpty()) sb.append('.')
            val n = query[p].toInt()
            sb.append(String(query, p + 1, n, Charsets.US_ASCII))
            p += 1 + n
        }
        return sb.toString()
    }

    /** The answer to [query]: [rcode], and one SRV record for the question name for each of [records] (priority, weight, port, target). */
    fun answer(query: ByteArray, records: List<SrvRecord>, rcode: Int = 0, flags: Int = 0x8180): ByteArray {
        val qname = nameOf(query)
        val o = ByteArrayOutputStream()
        u16(o, idOf(query)); u16(o, flags or rcode); u16(o, 1); u16(o, records.size); u16(o, 0); u16(o, 0)
        name(o, qname); u16(o, 33); u16(o, 1)
        for (r in records) {
            u16(o, 0xC00C); u16(o, 33); u16(o, 1); u16(o, 0); u16(o, 300)
            val data = ByteArrayOutputStream()
            u16(data, r.priority); u16(data, r.weight); u16(data, r.port); name(data, r.target)
            u16(o, data.size()); o.write(data.toByteArray())
        }
        return o.toByteArray()
    }

    fun srv(target: String, port: Int = 443, priority: Int = 10, weight: Int = 100) = SrvRecord(priority, weight, port, target)
}
