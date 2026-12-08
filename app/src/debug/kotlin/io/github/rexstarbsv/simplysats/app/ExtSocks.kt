// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import java.io.File

/**
 * Debug builds only: when `ext_socks.txt` exists in the app's files folder, Tor counts as ready on the SOCKS5 proxy it names
 * (`127.0.0.1:<port>`) and the bundled Tor is not started. The file is read at every start; a file that is not usable makes
 * Tor unavailable, never a quiet return to the bundled Tor.
 */
internal object ExtSocks {
    const val FILE = "ext_socks.txt"

    /** The port of a line `127.0.0.1:<port>`; anything else is refused, since the transports only connect to loopback. */
    fun parse(text: String): Int {
        val line = text.trim()
        val host = line.substringBefore(':', "")
        val port = line.substringAfter(':', "").toIntOrNull()
        if (host != "127.0.0.1" || port == null || port !in 1..65535) {
            throw IllegalArgumentException("the external proxy line must be 127.0.0.1:<port>")
        }
        return port
    }

    /** The port the file in [dir] names, null when there is no file; a file that is not usable throws. */
    fun read(dir: File): Int? {
        val file = File(dir, FILE)
        return if (file.isFile) parse(file.readText()) else null
    }

    /** [read], with what it found written to the app's log. */
    fun readLogged(dir: File): Int? = try {
        read(dir)?.also { WalletLog.info("Tor", "external SOCKS5 proxy on 127.0.0.1:$it, the bundled Tor is not started") }
    } catch (e: IllegalArgumentException) {
        WalletLog.error("Tor", e.message ?: "the external proxy is not usable")
        throw e
    }
}
