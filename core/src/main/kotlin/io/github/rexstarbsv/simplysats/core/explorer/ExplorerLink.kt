// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.explorer

/**
 * The block explorer address the user sets: a web address with one `{txid}` in it. Nothing here touches the network;
 * it only checks a template and fills in a transaction id.
 *
 * Accepted: `https://` for any host, or `http://` only for a `.onion` host (Tor itself encrypts that). The `{txid}`
 * must appear exactly once, after the host, and no other `{` or `}` may appear.
 */
object ExplorerLink {
    const val TOKEN = "{txid}"
    const val MAX_LENGTH = 300

    enum class Problem { EMPTY, TOO_LONG, BAD_CHARACTERS, NOT_HTTPS_OR_ONION, BAD_HOST, NO_TXID, TXID_REPEATED, OTHER_PLACEHOLDER, TXID_IN_HOST, HAS_ID }

    private val HOST = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*$")
    private val PORT = Regex("^[0-9]{1,5}$")
    private val TXID = Regex("^[0-9a-f]{64}$")
    private val HEX64 = Regex("[0-9a-fA-F]{64}")
    private val TRAILING_ID = Regex("(?<=[/=])[0-9a-fA-F]{64}/?$")

    /**
     * What the user typed, made into a template: an address that already holds `{txid}` is kept as it is; a plain base address
     * (https://site/tx/ or https://site/tx) gets a `/` if it needs one and then `{txid}`, so the lookup appends the id itself.
     */
    fun normalize(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty() || t.any { it == '{' || it == '}' }) return t
        // a pasted page address that already ends in a transaction ID: that ID becomes the slot, so no second one is added
        TRAILING_ID.find(t)?.let { return t.substring(0, it.range.first) + TOKEN }
        val sep = if (t.endsWith("/") || t.endsWith("=") || t.endsWith("?")) "" else "/"
        return t + sep + TOKEN
    }

    /** True for a full transaction id: 64 lowercase hex digits. */
    fun isTxid(s: String): Boolean = TXID.matches(s)

    /** Why [template] cannot be used, or null if it can. Surrounding spaces are not allowed; trim before checking. */
    fun check(template: String): Problem? {
        if (template.isEmpty()) return Problem.EMPTY
        if (template.length > MAX_LENGTH) return Problem.TOO_LONG
        if (HEX64.containsMatchIn(template.replace(TOKEN, ""))) return Problem.HAS_ID
        if (template.any { it.code <= 0x20 || it.code >= 0x7f || it == '\\' || it == '"' || it == '<' || it == '>' }) return Problem.BAD_CHARACTERS
        val lower = template.lowercase()
        val scheme = when {
            lower.startsWith("https://") -> "https://"
            lower.startsWith("http://") -> "http://"
            else -> return Problem.NOT_HTTPS_OR_ONION
        }
        val rest = template.substring(scheme.length)
        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, authorityEnd).lowercase()
        val first = template.indexOf(TOKEN)
        if (first < 0) {
            if (template.any { it == '{' || it == '}' }) return Problem.OTHER_PLACEHOLDER
            return Problem.NO_TXID
        }
        if (template.indexOf(TOKEN, first + TOKEN.length) >= 0) return Problem.TXID_REPEATED
        if (template.replace(TOKEN, "").any { it == '{' || it == '}' }) return Problem.OTHER_PLACEHOLDER
        if (first < scheme.length + authorityEnd) return Problem.TXID_IN_HOST
        if ('@' in authority) return Problem.BAD_HOST
        val colon = authority.lastIndexOf(':')
        val host = if (colon >= 0) authority.substring(0, colon) else authority
        if (colon >= 0 && !PORT.matches(authority.substring(colon + 1))) return Problem.BAD_HOST
        if (!HOST.matches(host)) return Problem.BAD_HOST
        if (scheme == "http://" && !host.endsWith(".onion")) return Problem.NOT_HTTPS_OR_ONION
        return null
    }

    /** The address to open for [txid], or null if the template is unusable or [txid] is not a full transaction id. */
    fun build(template: String, txid: String): String? {
        if (check(template) != null || !isTxid(txid)) return null
        return template.replace(TOKEN, txid)
    }

    /** The host of a template that passed [check], for showing in the settings menu. */
    fun hostOf(template: String): String? {
        if (check(template) != null) return null
        val rest = template.substring(template.indexOf("://") + 3)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
        return rest.substring(0, end).lowercase().substringBefore(':')
    }
}

/** Where the explorer choice is kept so it survives a restart. */
interface ExplorerStore {
    fun loadEnabled(): Boolean
    fun loadTemplate(): String
    fun save(enabled: Boolean, template: String)
}

class MemoryExplorerStore(var enabled: Boolean = false, var template: String = "") : ExplorerStore {
    override fun loadEnabled() = enabled
    override fun loadTemplate() = template
    override fun save(enabled: Boolean, template: String) { this.enabled = enabled; this.template = template }
}

/**
 * The explorer setting: OFF until the user turns it on with a template that passes [ExplorerLink.check]. A link is
 * offered only while it is on, and a stored template that no longer passes counts as off.
 */
class ExplorerSettings(private val store: ExplorerStore) {
    val enabled: Boolean get() = store.loadEnabled() && ExplorerLink.check(store.loadTemplate()) == null
    val template: String get() = store.loadTemplate()

    /** Keep [raw] (spaces dropped, the transaction id added when it was left out) and turn the lookup on. A bad address changes nothing and is named. */
    fun turnOn(raw: String): ExplorerLink.Problem? {
        val t = ExplorerLink.normalize(raw)
        ExplorerLink.check(t)?.let { return it }
        store.save(true, t)
        return null
    }

    /** Turn the lookup off; the template is kept so turning it on again is one tap. */
    fun turnOff() = store.save(false, store.loadTemplate())

    /** The address to open for [txid], or null when the lookup is off or nothing can be built. */
    fun linkFor(txid: String): String? = if (enabled) ExplorerLink.build(store.loadTemplate(), txid) else null
}
