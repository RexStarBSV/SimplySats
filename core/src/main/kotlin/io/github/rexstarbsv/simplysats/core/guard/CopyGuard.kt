// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.guard

/**
 * Why a running app is judged to run somewhere other than a normal install. [refuses] says how it counts: the signals of
 * a cloner or a virtual-space host refuse; living in another user space only gives a notice, because a genuine single
 * install runs there too (a second user, Guest, a work profile, Secure Folder, a phone with no primary user).
 */
enum class CopyWhy(val refuses: Boolean) {
    /** The app runs in a user space other than the phone's first one: a work profile, a second user, Secure Folder, a dual app. Notice only. */
    OTHER_SPACE(false),

    /** The package name the app sees is not the expected one. */
    PACKAGE_NAME(true),

    /** The app's data folder is not where Android keeps the data of this package for this user. */
    DATA_FOLDER(true),

    /** The app file is not in the folder where Android installs this package. A cloner or a virtual-space host loads it from its own. */
    APP_FILE(true),

    /** The process the app runs in is not named after the package: another app's process hosts it. */
    PROCESS(true),

    /** The owner Android records for the app is not the user id the process runs as. */
    OWNER(true),
}

/**
 * The answer of [CopyGuard.judge]. [refuses]: a cloner signal fired, so nothing is created, no words or keys are taken and
 * nothing is spent. [noticeOnly]: the only finding is another user space, which is shown and refuses nothing.
 */
class CopyVerdict(val reasons: Set<CopyWhy>) {
    val refuses: Boolean get() = reasons.any { it.refuses }
    val noticeOnly: Boolean get() = reasons.isNotEmpty() && !refuses
    val clear: Boolean get() = reasons.isEmpty()

    /** The reason named first on screen: the most telling one. */
    val first: CopyWhy? get() = CopyWhy.values().firstOrNull { it in reasons }

    override fun toString(): String = "CopyVerdict($reasons)"

    companion object {
        val CLEAR = CopyVerdict(emptySet())
    }
}

/** The one place the refusal is decided: every entry point and the service layer ask it. */
class CopyGate(private val verdict: () -> CopyVerdict) {
    val refuses: Boolean get() = verdict().refuses

    /** The service layer's last line: throws when the app is a cloner copy, so a path that forgot to ask fails loud. */
    fun require() {
        if (refuses) throw CopyRefused()
    }
}

class CopyRefused : IllegalStateException("This copy of the app runs in an unusual place: nothing was done.")

/**
 * What the Android adapter read about the running app. Plain values, so a JVM test can pin every case. A null is a value
 * that could not be read.
 */
class CopyFacts(
    /** The package name of this app as built (its application id). */
    val expectedPackage: String,
    /** The Android user the process runs as: its uid divided by 100000. */
    val userId: Int,
    /** UserManager.isSystemUser, null when it could not be asked. */
    val isSystemUser: Boolean?,
    /** The package name of the context and of its application info, as the app sees them. */
    val contextPackage: String?,
    val infoPackage: String?,
    /** The canonical paths of the files folder and the data folder. */
    val filesDir: String?,
    val dataDir: String?,
    /** The path of the installed app file (the application info's source directory). */
    val sourceDir: String?,
    /** The name of the process, null when it could not be read. */
    val processName: String?,
    val infoUid: Int,
    val processUid: Int,
)

/**
 * Whether this running app is a copy, or runs in a place a normal install does not. A lookalike app with another package
 * name is not seen from inside: that would need the permission to list every package, which is not requested. What is
 * judged here is the app's own surroundings:
 *
 * - [CopyWhy.OTHER_SPACE] (a notice, never a refusal): the process user is not user 0, or UserManager says it is not the
 *   system user. Covers a work profile, a second user, Guest, Samsung Secure Folder and the dual-app spaces of phone makers.
 *   Not judged: whether such a space merely exists on the phone.
 * - [CopyWhy.PACKAGE_NAME]: the context or the application info names another package.
 * - [CopyWhy.DATA_FOLDER]: the files or data folder is outside `/data/user/<id>/<package>`, `/data/data/<package>` (user 0) or the
 *   same folder on adopted storage (`/mnt/expand/<volume>/user/<id>/<package>`).
 * - [CopyWhy.APP_FILE]: the app file is not under `/data/app/` (or `/mnt/expand/<volume>/app/`), or its folder is not
 *   named for the package.
 * - [CopyWhy.PROCESS]: the process name is not the package name.
 * - [CopyWhy.OWNER]: the application info's uid is not the process uid.
 *
 * Each signal stands alone: a verdict names every signal that fired. A value that could not be read counts as a mismatch for
 * the package, the folders and the app file (fail closed), and is ignored for the process name and UserManager, which a stock
 * phone may refuse to give.
 */
object CopyGuard {
    fun judge(f: CopyFacts): CopyVerdict {
        val why = LinkedHashSet<CopyWhy>()
        if (f.userId != 0 || f.isSystemUser == false) why += CopyWhy.OTHER_SPACE
        if (f.contextPackage != f.expectedPackage || f.infoPackage != f.expectedPackage) why += CopyWhy.PACKAGE_NAME
        if (!dataFolderOk(f.filesDir, f) || !dataFolderOk(f.dataDir, f)) why += CopyWhy.DATA_FOLDER
        if (!appFileOk(f.sourceDir, f.expectedPackage)) why += CopyWhy.APP_FILE
        if (f.processName != null && f.processName != f.expectedPackage) why += CopyWhy.PROCESS
        if (f.infoUid != f.processUid) why += CopyWhy.OWNER
        return if (why.isEmpty()) CopyVerdict.CLEAR else CopyVerdict(why)
    }

    private fun under(path: String, base: String) = path == base || path.startsWith("$base/")

    private fun dataFolderOk(path: String?, f: CopyFacts): Boolean {
        if (path == null) return false
        val pkg = f.expectedPackage
        val id = f.userId
        if (under(path, "/data/user/$id/$pkg")) return true
        if (id == 0 && under(path, "/data/data/$pkg")) return true
        return Regex("/mnt/expand/[0-9A-Za-z-]+/user/$id/${Regex.escape(pkg)}(/.*)?").matches(path)
    }

    private fun appFileOk(path: String?, pkg: String): Boolean {
        if (path == null) return false
        val inInstallRoot = path.startsWith("/data/app/") || Regex("/mnt/expand/[0-9A-Za-z-]+/app/.*").matches(path)
        if (!inInstallRoot || path.contains("/../") || path.contains("/./")) return false
        val folder = path.substringBeforeLast('/', "").substringAfterLast('/')
        return folder == pkg || folder.startsWith("$pkg-")
    }
}
