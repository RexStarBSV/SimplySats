// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import io.github.rexstarbsv.simplysats.core.Endpoint
import java.io.IOException
import java.util.Random

/** Why a DNS SRV lookup gave no PayMail host. The words shown never carry what the resolver or the domain said. */
class SrvFailure(val kind: Kind) : IOException("the DNS lookup: $kind") {
    enum class Kind {
        /** Tor is not running, or the payment is to go direct: no lookup is made. */
        NEEDS_TOR,

        /** The domain has no SRV record for the service (the resolver said so). */
        NO_RECORD,

        /** A record was found but is not accepted: no usable target, another port, or a name that is not a plain host name. */
        REFUSED,

        /** No resolver gave a usable answer. */
        FAILED,
    }
}

/** A DNS message that is not what was asked for or is not well formed. */
class DnsFormatException(reason: String) : IOException(reason)

/** One SRV record of an answer. [target] is lower case and without a trailing dot; the empty string is the root name ("no service"). */
class SrvRecord(val priority: Int, val weight: Int, val port: Int, val target: String)

/** What a response said, once it passed every check. */
sealed interface SrvAnswer {
    class Records(val records: List<SrvRecord>) : SrvAnswer

    /** The domain has no such record: NOERROR with no answer, or NXDOMAIN. */
    object NoRecord : SrvAnswer

    /** The resolver could not answer (SERVFAIL, REFUSED, and so on): another resolver may. */
    class ServerFailure(val rcode: Int) : SrvAnswer
}

/**
 * The SRV query for `_bsvalias._tcp.<domain>` and its answer, in DNS wire format (RFC 1035, RFC 2782), written for this
 * one question: a message that does not match it exactly is refused, and every read is bounds-checked.
 */
object DnsSrv {
    const val TYPE_SRV = 33
    const val CLASS_IN = 1
    const val MAX_ANSWERS = 8
    const val MAX_POINTERS = 4
    const val REQUIRED_PORT = 443
    private const val MAX_WIRE_NAME = 255
    private const val MAX_TEXT_NAME = 253
    private const val HEADER = 12

    fun serviceName(domain: String): String = "_bsvalias._tcp.$domain"

    /** The service name of [domain] is a name DNS can carry: at most 253 characters with the `_bsvalias._tcp.` prefix. */
    fun fits(domain: String): Boolean = serviceName(domain).length <= MAX_TEXT_NAME

    /** The query for [name]: id, recursion desired, one question of type SRV, class IN. */
    fun buildQuery(name: String, id: Int): ByteArray {
        require(id in 0..0xffff) { "not a 16 bit id" }
        val labels = name.split('.')
        var wire = 1
        val out = java.io.ByteArrayOutputStream()
        out.write(id shr 8); out.write(id and 0xff)
        out.write(0x01); out.write(0x00)
        out.write(0); out.write(1)
        repeat(6) { out.write(0) }
        for (l in labels) {
            require(l.length in 1..63 && l.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }) { "not a plain DNS name" }
            wire += l.length + 1
            require(wire <= MAX_WIRE_NAME) { "the name is too long" }
            out.write(l.length)
            out.write(l.toByteArray(Charsets.US_ASCII))
        }
        out.write(0)
        out.write(TYPE_SRV shr 8); out.write(TYPE_SRV and 0xff)
        out.write(CLASS_IN shr 8); out.write(CLASS_IN and 0xff)
        return out.toByteArray()
    }

    /**
     * Reads [msg], the answer to [buildQuery] of [name] with [id]. Refused with [DnsFormatException]: a short message, not a
     * response, another id, a truncated one, another question count or question, more than [MAX_ANSWERS] answers, an answer
     * that is not an SRV record of class IN for exactly [name], a bad length, a name that loops or runs out of the message.
     * Only the answer section is read; what follows is not looked at.
     */
    fun parse(msg: ByteArray, name: String, id: Int): SrvAnswer {
        val want = name.lowercase()
        if (msg.size < HEADER) bad("short")
        if (u16(msg, 0) != id) bad("id")
        val flags = u16(msg, 2)
        if (flags and 0x8000 == 0) bad("not a response")
        if ((flags shr 11) and 0xf != 0) bad("opcode")
        if (flags and 0x0200 != 0) bad("truncated")
        if (u16(msg, 4) != 1) bad("question count")
        val answers = u16(msg, 6)
        val question = readName(msg, HEADER, msg.size, allowPointer = false)
        if (question.text != want) bad("question")
        var pos = question.end
        if (pos + 4 > msg.size || u16(msg, pos) != TYPE_SRV || u16(msg, pos + 2) != CLASS_IN) bad("question type")
        pos += 4
        val rcode = flags and 0xf
        if (rcode == 3) return SrvAnswer.NoRecord
        if (rcode != 0) return SrvAnswer.ServerFailure(rcode)
        if (answers == 0) return SrvAnswer.NoRecord
        if (answers > MAX_ANSWERS) bad("too many answers")
        val records = ArrayList<SrvRecord>(answers)
        repeat(answers) {
            val owner = readName(msg, pos, msg.size, allowPointer = true)
            if (owner.text != want) bad("owner")
            pos = owner.end
            if (pos + 10 > msg.size) bad("short record")
            if (u16(msg, pos) != TYPE_SRV || u16(msg, pos + 2) != CLASS_IN) bad("record type")
            val rdlength = u16(msg, pos + 8)
            val rdata = pos + 10
            val end = rdata + rdlength
            if (end > msg.size || rdlength < 7) bad("record length")
            val target = readName(msg, rdata + 6, end, allowPointer = true)
            if (target.end != end) bad("record length")
            records.add(SrvRecord(u16(msg, rdata), u16(msg, rdata + 2), u16(msg, rdata + 4), target.text))
            pos = end
        }
        return SrvAnswer.Records(records)
    }

    /**
     * The host to use for [domain]. Every record is checked first: its target must be the domain or a host under it, a plain
     * lower-case host name, on port 443 exactly (the root name, "no service", never qualifies). The choice is then made among
     * the records that pass, by RFC 2782: the lowest priority, then a weighted choice with [random] (records of weight 0 are
     * chosen only when all are 0, or by the small chance the RFC leaves them). So an answer never sometimes pays and sometimes
     * refuses. Throws [SrvFailure]: NO_RECORD for an empty answer, REFUSED when no record passes.
     */
    fun choose(records: List<SrvRecord>, random: Random, domain: String): String {
        if (records.isEmpty()) throw SrvFailure(SrvFailure.Kind.NO_RECORD)
        val valid = records.filter {
            it.port == REQUIRED_PORT && it.target.isNotEmpty() && (it.target == domain || it.target.endsWith(".$domain")) && isPlainHostName(it.target)
        }
        if (valid.isEmpty()) throw SrvFailure(SrvFailure.Kind.REFUSED)
        val lowest = valid.minOf { it.priority }
        val group = valid.filter { it.priority == lowest }.sortedBy { if (it.weight == 0) 0 else 1 }
        val total = group.sumOf { it.weight }
        val pick = if (total == 0) group[random.nextInt(group.size)] else {
            val r = random.nextInt(total + 1)
            var running = 0
            group.first { running += it.weight; running >= r }
        }
        return pick.target
    }

    /** [host] is a lower-case DNS host name of letters, digits and hyphens: not an address, not a local name, no trailing dot. */
    fun isPlainHostName(host: String): Boolean {
        if (host.length > MAX_TEXT_NAME || host != host.lowercase()) return false
        val labels = host.split('.')
        if (labels.size < 2) return false
        for (l in labels) {
            if (l.length !in 1..63 || l.startsWith("-") || l.endsWith("-")) return false
            if (!l.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }) return false
        }
        if (labels.last().all { it in '0'..'9' }) return false
        return try { Endpoint.parse("https://$host"); true } catch (e: Endpoint.EndpointError) { false }
    }

    private class Name(val text: String, val end: Int)

    /**
     * The name at [start], decompressed. Before the first pointer the name may not run past [inlineEnd]; a pointer must point
     * strictly backwards, at most [MAX_POINTERS] are followed, and the whole name is at most 255 bytes on the wire.
     */
    private fun readName(m: ByteArray, start: Int, inlineEnd: Int, allowPointer: Boolean): Name {
        var pos = start
        var limit = inlineEnd
        var end = -1
        var pointers = 0
        var wire = 1
        val sb = StringBuilder()
        while (true) {
            if (pos >= limit) bad("name runs out")
            val len = m[pos].toInt() and 0xff
            when {
                len == 0 -> {
                    if (end < 0) end = pos + 1
                    return Name(sb.toString(), end)
                }
                len and 0xc0 == 0xc0 -> {
                    if (!allowPointer || pos + 1 >= limit) bad("pointer")
                    val to = ((len and 0x3f) shl 8) or (m[pos + 1].toInt() and 0xff)
                    if (end < 0) end = pos + 2
                    if (++pointers > MAX_POINTERS || to >= pos || to < HEADER) bad("pointer")
                    pos = to
                    limit = m.size
                }
                len and 0xc0 != 0 -> bad("label type")
                else -> {
                    if (pos + 1 + len > limit) bad("label runs out")
                    wire += len + 1
                    if (wire > MAX_WIRE_NAME) bad("name too long")
                    if (sb.isNotEmpty()) sb.append('.')
                    for (i in pos + 1..pos + len) {
                        val c = m[i].toInt() and 0xff
                        when {
                            c in 'a'.code..'z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '_'.code -> sb.append(c.toChar())
                            c in 'A'.code..'Z'.code -> sb.append((c + 32).toChar())
                            else -> bad("label byte")
                        }
                    }
                    pos += 1 + len
                }
            }
        }
    }

    private fun u16(m: ByteArray, at: Int): Int = ((m[at].toInt() and 0xff) shl 8) or (m[at + 1].toInt() and 0xff)

    private fun bad(why: String): Nothing = throw DnsFormatException(why)
}
