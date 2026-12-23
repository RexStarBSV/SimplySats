// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.security.MessageDigest

/**
 * Opens an explorer address in Tor Browser and nowhere else. The app's own Tor is a loopback proxy for the app's
 * own traffic and cannot carry another app's page, so the only way to open a page over Tor is to hand it to an app
 * that is Tor itself. The intent names the Tor Browser package, so Android never offers or falls back to the phone's
 * normal browser. Before it is opened, the signing certificate of the installed package must be the Tor Project's
 * ([PINS]); a package with another signer, several signers or an unreadable signature is not opened. When Tor Browser is
 * not installed or cannot be confirmed, [open] says which and the caller shows the address to copy.
 */
object TorBrowserOpener {
    /** The Tor Project's Android browser: the release build, then the alpha build. */
    val PACKAGES = listOf("org.torproject.torbrowser", "org.torproject.torbrowser_alpha")

    /**
     * SHA-256 of the signing certificate of each package, lower-case hex. Each value was read with apksigner from the official
     * Tor Browser for Android APK (signature verified against the Tor Browser Developers key) and matched with the Guardian
     * Project F-Droid repository: see docs/guide/network.md.
     */
    val PINS: Map<String, String> = mapOf(
        "org.torproject.torbrowser" to "20061f045e737c67375c17794cfedb436a03cec6bacb7cb9f96642205ca2cec8",
        "org.torproject.torbrowser_alpha" to "15f760b41acbe4783e667102c9f67119be2af62fab07763f9d57f01e5e1074e1",
    )

    /** What the installed package's signature says: [multiple] signers, the [current] certificates' digests, and the [history] of earlier ones after a key rotation. */
    class SignerFacts(val multiple: Boolean, val current: List<String>, val history: List<String> = emptyList())

    /** True only for exactly one current signer that is [pin], or whose rotation history leads from [pin]. Anything else is false. */
    fun confirmed(pin: String, facts: SignerFacts?): Boolean {
        if (facts == null || facts.multiple || facts.current.size != 1) return false
        val want = pin.lowercase()
        return facts.current[0].lowercase() == want || facts.history.any { it.lowercase() == want }
    }

    sealed class Pick {
        object NotInstalled : Pick()
        object Unconfirmed : Pick()
        class Ok(val pkg: String) : Pick()
    }

    /** The first of [PACKAGES] that is installed and confirmed. An installed package that cannot be confirmed is never passed over silently: it yields [Pick.Unconfirmed] unless a later one is confirmed. */
    fun choose(installed: (String) -> Boolean, facts: (String) -> SignerFacts?): Pick {
        var unconfirmed = false
        for (pkg in PACKAGES) {
            if (!installed(pkg)) continue
            val pin = PINS[pkg]
            val f = try { facts(pkg) } catch (_: Exception) { null }
            if (pin != null && confirmed(pin, f)) return Pick.Ok(pkg)
            unconfirmed = true
        }
        return if (unconfirmed) Pick.Unconfirmed else Pick.NotInstalled
    }

    /** The first of [PACKAGES] that [installed] says is there, or null. */
    fun pick(installed: (String) -> Boolean): String? = PACKAGES.firstOrNull(installed)

    private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Suppress("DEPRECATION")
    private fun readFacts(pm: PackageManager, pkg: String): SignerFacts? {
        if (Build.VERSION.SDK_INT >= 28) {
            val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return null
            val current = info.apkContentsSigners?.map { sha256Hex(it.toByteArray()) } ?: return null
            val history = if (info.hasMultipleSigners()) emptyList() else info.signingCertificateHistory?.map { sha256Hex(it.toByteArray()) } ?: emptyList()
            return SignerFacts(info.hasMultipleSigners(), current, history)
        }
        val sigs = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures ?: return null
        return SignerFacts(sigs.size > 1, sigs.map { sha256Hex(it.toByteArray()) })
    }

    fun check(context: Context): Pick {
        val pm = context.packageManager
        return choose(
            { pkg -> try { pm.getPackageInfo(pkg, 0); true } catch (_: Exception) { false } },
            { pkg -> readFacts(pm, pkg) },
        )
    }

    enum class Result { OPENED, NOT_INSTALLED, UNCONFIRMED, FAILED }

    /** The check and the start are two steps; the gap between them is accepted (replacing the app in that instant is not practical). [Result.OPENED] only if a confirmed Tor Browser was started with [url]. Never starts any other app. */
    fun open(context: Context, url: String): Result {
        val pkg = when (val p = check(context)) {
            Pick.NotInstalled -> return Result.NOT_INSTALLED
            Pick.Unconfirmed -> return Result.UNCONFIRMED
            is Pick.Ok -> p.pkg
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            Result.OPENED
        } catch (_: Exception) {
            Result.FAILED
        }
    }
}
