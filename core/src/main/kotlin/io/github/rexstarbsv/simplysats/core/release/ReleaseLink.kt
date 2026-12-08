// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.release

/** The one fixed address of the releases page. Change it here only. The app never fetches it itself. */
const val RELEASES_URL = "https://github.com/RexStarBSV/SimplySats/releases"

enum class ReleaseChannel { BETA, STABLE }

/** What the user chose in the confirmation dialog. */
enum class ReleaseChoice { OPEN, COPY_LINK, CANCEL }

/** What the screen must do. There is no network action: the browser or the clipboard does the rest. */
sealed class ReleaseAction {
    data class View(val url: String) : ReleaseAction()
    data class CopyText(val text: String) : ReleaseAction()
    object None : ReleaseAction()
}

object ReleaseLink {
    private const val HOST_PREFIX = "https://github.com/RexStarBSV/SimplySats/releases"

    /** Only the https scheme, that exact host and that path prefix. */
    fun mayOpen(url: String): Boolean =
        url == HOST_PREFIX || (url.startsWith("$HOST_PREFIX/") && url.none { it == ' ' || it == '\\' || it == '@' })

    fun channel(versionName: String): ReleaseChannel =
        if (Regex("(^|[-.])rc\\d*").containsMatchIn(versionName.lowercase())) ReleaseChannel.BETA else ReleaseChannel.STABLE

    fun actionFor(choice: ReleaseChoice, url: String = RELEASES_URL): ReleaseAction = when (choice) {
        ReleaseChoice.OPEN -> if (mayOpen(url)) ReleaseAction.View(url) else ReleaseAction.None
        ReleaseChoice.COPY_LINK -> ReleaseAction.CopyText(url)
        ReleaseChoice.CANCEL -> ReleaseAction.None
    }
}

/** What About shows for updates: the version, its channel and the button. */
data class AboutRelease(val version: String, val channel: ReleaseChannel, val hasCheckButton: Boolean = true) {
    companion object {
        fun of(versionName: String) = AboutRelease(versionName, ReleaseLink.channel(versionName))
    }
}
