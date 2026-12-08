// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * One HTTP/1.1 exchange over a socket the caller has connected (directly, or through Tor with
 * [Socks5], and wrapped in TLS when the endpoint needs it). Deliberately small and strict, since
 * every reply comes from a backend the wallet does not trust:
 *  - one request per connection (`Connection: close`), so no state crosses requests;
 *  - no redirect is followed: a 3xx is returned as it is, and the caller treats anything but 2xx as
 *    a failure, so a backend can never move a request to another host or another tier;
 *  - `Accept-Encoding: identity`, and no User-Agent (nothing that tells requests apart);
 *  - a reply is bounded as a whole: the status lines, the headers, any
 *    interim 1xx replies (at most [MAX_INTERIM]), the chunk-size lines and the trailers all draw on
 *    one framing budget, and the body on another; and its body must say its length, or come in
 *    chunks, since a body read to the end of a connection cannot be told from one cut short; the one exception is a caller
 *    that sets [Limits.closeDelimited] (the request always says `Connection: close`), whose reply with no stated length is
 *    read to the server's close, within the body cap, a read that fails or times out being a failure, never a short body;
 *  - header lines are read strictly (no space before the colon, no folded lines, a status from 100
 *    to 599); a request's method, path or header that is not plain printable ASCII is refused before
 *    anything is sent.
 * The transport bounds the time an exchange takes ([Transport]); this bounds its size.
 */
object Http {

    class HttpError(message: String) : IOException(message)

    /**
     * [closeDelimited]: a reply that states no length is read to the end of the connection (RFC 9112 section 6.3, rule 8),
     * within [maxBodyBytes]. Off by default; a caller turns it on only for a reply that carries its own check against a cut
     * (a DNS message). It never applies to a chunked or declared-length reply.
     */
    data class Limits(val maxHeaderBytes: Int = 32 * 1024, val maxBodyBytes: Int = 4 * 1024 * 1024, val closeDelimited: Boolean = false)

    /** Interim (1xx) replies tolerated before the final one. */
    const val MAX_INTERIM = 4

    class Response(val status: Int, val headers: Map<String, List<String>>, val body: ByteArray) {
        fun header(name: String): String? = headers[name.lowercase()]?.firstOrNull()
        val ok: Boolean get() = status in 200..299

        /** The body as UTF-8; malformed UTF-8 is refused, never replaced. */
        fun text(): String = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body)).toString()
        } catch (e: CharacterCodingException) {
            throw HttpError("the reply is not UTF-8 text")
        }
    }

    private val HEADER_NAME = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")
    private val METHOD = Regex("^[A-Z]{1,16}$")
    private val REQUEST_HEADER_NAME = Regex("^[A-Za-z0-9-]{1,64}$")
    private val STATUS_LINE = Regex("^HTTP/1\\.[01] ([1-5][0-9]{2})(?: [\\x20-\\x7e]*)?$")
    private val CONTENT_LENGTH = Regex("^[0-9]{1,12}$")
    private val CHUNK_SIZE = Regex("^[0-9a-fA-F]{1,8}$")

    /** Send one request on [socket] and read the whole reply. The socket is not closed here. */
    fun exchange(
        socket: Socket,
        method: String,
        hostHeader: String,
        path: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        limits: Limits = Limits(),
    ): Response = exchange(socket, request(method, hostHeader, path, headers, body), limits, method == "HEAD")

    /** Write [request] (made by [request]) on [socket] and read the whole reply. */
    fun exchange(socket: Socket, request: ByteArray, limits: Limits, headOnly: Boolean = false): Response {
        val out = socket.getOutputStream()
        out.write(request)
        out.flush()
        return read(socket.getInputStream(), limits, headOnly)
    }

    /**
     * The bytes of one request, every part checked first: what cannot be sent exactly as given is
     * refused here, before any connection is opened.
     */
    fun request(
        method: String,
        hostHeader: String,
        path: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
    ): ByteArray {
        if (!method.matches(METHOD)) throw HttpError("not a method")
        if (!path.startsWith("/") || path.any { it.code <= 0x20 || it.code >= 0x7f }) throw HttpError("not a request path")
        val head = StringBuilder()
        head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
        head.append("Host: ").append(clean(hostHeader)).append("\r\n")
        head.append("Connection: close\r\n")
        head.append("Accept-Encoding: identity\r\n")
        for ((k, v) in headers) {
            if (!k.matches(REQUEST_HEADER_NAME)) throw HttpError("not a header name")
            val lower = k.lowercase()
            if (lower in setOf("host", "connection", "content-length", "transfer-encoding", "accept-encoding")) {
                throw HttpError("header $k is the client's to set")
            }
            head.append(k).append(": ").append(clean(v)).append("\r\n")
        }
        if (body != null) head.append("Content-Length: ").append(body.size).append("\r\n")
        head.append("\r\n")
        return head.toString().toByteArray(Charsets.US_ASCII) + (body ?: ByteArray(0))
    }

    /** A header value: printable ASCII (and tab) only, so it is sent exactly as given. */
    private fun clean(value: String): String {
        if (value.any { (it.code < 0x20 && it != '\t') || it.code >= 0x7f }) throw HttpError("a header value is not plain printable text")
        return value
    }

    /** Read one reply: interim 1xx replies skipped (at most [MAX_INTERIM]), the final one returned. */
    internal fun read(inp: InputStream, limits: Limits, headOnly: Boolean = false): Response {
        val framing = Budget(limits.maxHeaderBytes, "the reply's headers")
        var interim = 0
        while (true) {
            val statusLine = line(inp, framing)
            val match = STATUS_LINE.matchEntire(statusLine)
                ?: throw HttpError("not an HTTP reply")
            val status = match.groupValues[1].toInt()
            val headers = LinkedHashMap<String, MutableList<String>>()
            while (true) {
                val l = line(inp, framing)
                if (l.isEmpty()) break
                if (l[0] == ' ' || l[0] == '\t') throw HttpError("a folded header line")
                val colon = l.indexOf(':')
                if (colon <= 0) throw HttpError("malformed header line")
                val name = l.substring(0, colon)
                if (!HEADER_NAME.matches(name)) throw HttpError("malformed header name")
                headers.getOrPut(name.lowercase()) { ArrayList() }.add(l.substring(colon + 1).trim())
            }
            if (status in 100..199 && status != 101) {
                if (++interim > MAX_INTERIM) throw HttpError("too many interim replies")
                continue
            }
            if (status == 101) throw HttpError("the server tried to switch protocols")
            val body = if (headOnly || status == 204 || status == 304) ByteArray(0) else readBody(inp, headers, limits, framing)
            return Response(status, headers, body)
        }
    }

    private fun readBody(inp: InputStream, headers: Map<String, List<String>>, limits: Limits, framing: Budget): ByteArray {
        val te = headers["transfer-encoding"]
        if (te != null) {
            if (te.size != 1 || !te[0].equals("chunked", ignoreCase = true)) throw HttpError("unsupported transfer encoding")
            if (headers.containsKey("content-length")) throw HttpError("a reply with both a length and chunks")
            return chunked(inp, limits, framing)
        }
        val lengths = headers["content-length"]?.map { it.trim() }?.distinct()
            ?: return if (limits.closeDelimited) untilClose(inp, limits) else throw HttpError("the reply's body has no stated length")
        if (lengths.size != 1 || !lengths[0].matches(CONTENT_LENGTH)) throw HttpError("malformed Content-Length")
        val n = lengths[0].toLong()
        if (n > limits.maxBodyBytes) throw HttpError("reply body longer than ${limits.maxBodyBytes} bytes")
        return exactly(inp, n.toInt())
    }

    /** The rest of the connection, as the body: at most the cap, and a failed read is an exception, not an end. */
    private fun untilClose(inp: InputStream, limits: Limits): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val r = inp.read(buf)
            if (r < 0) return out.toByteArray()
            if (out.size().toLong() + r > limits.maxBodyBytes) throw HttpError("reply body longer than ${limits.maxBodyBytes} bytes")
            out.write(buf, 0, r)
        }
    }

    private fun chunked(inp: InputStream, limits: Limits, framing: Budget): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = line(inp, framing).substringBefore(';').trim()
            if (!sizeLine.matches(CHUNK_SIZE)) throw HttpError("malformed chunk size")
            val size = sizeLine.toLong(16)
            if (size == 0L) {
                // Trailers, if any, up to the empty line; their content is not used.
                while (line(inp, framing).isNotEmpty()) Unit
                return out.toByteArray()
            }
            if (out.size() + size > limits.maxBodyBytes) throw HttpError("reply body longer than ${limits.maxBodyBytes} bytes")
            out.write(exactly(inp, size.toInt()))
            if (line(inp, framing).isNotEmpty()) throw HttpError("malformed chunk")
        }
    }

    /** What a reply's framing may still take, across every line of it. */
    private class Budget(private var left: Int, private val what: String) {
        fun take() { if (--left < 0) throw HttpError("$what are longer than allowed") }
    }

    /** One line, CRLF (or a bare LF) removed, every byte drawn from [budget]. */
    private fun line(inp: InputStream, budget: Budget): String {
        val sb = StringBuilder()
        while (true) {
            budget.take()
            val b = inp.read()
            if (b < 0) throw HttpError("the connection closed before the reply ended")
            if (b == '\n'.code) return sb.toString().removeSuffix("\r")
            if (b >= 0x80) throw HttpError("a reply line is not ASCII")
            sb.append(b.toChar())
        }
    }

    private fun exactly(inp: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = inp.read(buf, got, n - got)
            if (r < 0) throw HttpError("the connection closed before the reply ended")
            got += r
        }
        return buf
    }
}
