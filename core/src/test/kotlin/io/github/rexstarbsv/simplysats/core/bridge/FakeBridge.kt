// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.bridge

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.readRequest
import java.net.Socket
import java.util.Collections

/**
 * A relay bridge on a local socket: `POST /api/broadcast`, `GET /api/v1/chain/tip/longest`, `GET /chain/header/{height}`.
 * Every request is recorded; [broadcast] decides each answer to a transaction, [headers] holds the chain it serves (the
 * header at index i is at height i + 1; the checkpoint is height 0), [tamper] edits a header's JSON before it is sent.
 */
class FakeBridge(var txid: String = "") {
    class Seen(val method: String, val path: String, val head: String, val body: String)

    sealed interface Answer {
        data class Reply(val status: Int, val body: String) : Answer
        data object Hang : Answer
        data object Drop : Answer
    }

    val seen: MutableList<Seen> = Collections.synchronizedList(ArrayList())
    var headers: List<BlockHeader> = emptyList()
    var serveHeaders = true
    var heightNotFound = false
    var broadcast: (String) -> Answer = { Answer.Reply(200, "{\"txid\":\"$txid\",\"peers\":3}") }
    var tamper: (height: Int, fields: LinkedHashMap<String, Any?>) -> Unit = { _, _ -> }

    fun headerJson(height: Int, h: BlockHeader, isTip: Boolean = false): String {
        val fields = linkedMapOf<String, Any?>(
            "height" to height.toLong(), "hash" to h.hashHex(), "merkleRoot" to Hex.encode(h.merkleRoot.reversedArray()),
            "prevHash" to Hex.encode(h.prevHash.reversedArray()), "timestamp" to h.time, "bits" to h.bits, "nonce" to h.nonce,
            "version" to h.version.toInt().toLong(),
        )
        if (isTip) { fields["validatedAt"] = 1_780_000_000_000L; fields["peers"] = 4L }
        tamper(height, fields)
        return io.github.rexstarbsv.simplysats.core.JsonWriter.write(fields)
    }

    fun serve(s: Socket) {
        val (head, body) = readRequest(s.getInputStream())
        val method = head.substringBefore(' ')
        val path = head.substringAfter(' ').substringBefore(" HTTP/1.1")
        seen += Seen(method, path, head, String(body, Charsets.UTF_8))
        val answer: Answer = when {
            method == "POST" && path == "/api/broadcast" -> broadcast(String(body, Charsets.UTF_8))
            !serveHeaders -> Answer.Reply(404, "{}")
            path == "/api/v1/chain/tip/longest" ->
                if (headers.isEmpty()) Answer.Reply(404, "{}") else Answer.Reply(200, headerJson(headers.size, headers.last(), isTip = true))
            path.startsWith("/chain/header/") -> {
                val h = path.substringAfter("/chain/header/").toIntOrNull()
                if (heightNotFound || h == null || h < 1 || h > headers.size) Answer.Reply(404, "{}") else Answer.Reply(200, headerJson(h, headers[h - 1]))
            }
            else -> Answer.Reply(404, "{}")
        }
        when (answer) {
            is Answer.Reply -> {
                val bytes = answer.body.toByteArray()
                s.getOutputStream().write("HTTP/1.1 ${answer.status} X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\n\r\n".toByteArray() + bytes)
                s.getOutputStream().flush()
            }
            Answer.Hang -> Thread.sleep(5_000)
            Answer.Drop -> {}
        }
    }

    fun posts(): List<Seen> = synchronized(seen) { seen.filter { it.method == "POST" } }
}
