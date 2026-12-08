// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.UserManager
import io.github.rexstarbsv.simplysats.core.guard.CopyFacts
import io.github.rexstarbsv.simplysats.core.guard.CopyGuard
import io.github.rexstarbsv.simplysats.core.guard.CopyVerdict
import java.io.File

/**
 * Reads the app's own surroundings, with no permission and no look at any other app, and judges them
 * ([CopyGuard]). A value that cannot be read is passed on as null, which the judgement treats as a mismatch where it matters.
 */
fun readCopyVerdict(context: Context, expectedPackage: String): CopyVerdict = CopyGuard.judge(readCopyFacts(context, expectedPackage))

fun readCopyFacts(context: Context, expectedPackage: String): CopyFacts {
    val info = runCatching { context.applicationInfo }.getOrNull()
    val uid = Process.myUid()
    return CopyFacts(
        expectedPackage = expectedPackage,
        userId = uid / PER_USER_RANGE,
        isSystemUser = runCatching { (context.getSystemService(Context.USER_SERVICE) as UserManager).isSystemUser }.getOrNull(),
        contextPackage = runCatching { context.packageName }.getOrNull(),
        infoPackage = info?.packageName,
        filesDir = runCatching { context.filesDir.canonicalPath }.getOrNull(),
        dataDir = runCatching { info?.dataDir?.let { File(it).canonicalPath } }.getOrNull(),
        sourceDir = info?.sourceDir,
        processName = processName(),
        infoUid = info?.uid ?: -1,
        processUid = uid,
    )
}

private fun processName(): String? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return runCatching { Application.getProcessName() }.getOrNull()
    return runCatching { File("/proc/self/cmdline").readBytes().takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8) }
        .getOrNull()?.takeIf { it.isNotEmpty() }
}

/** The range of user ids in Android's uids: the user id is the uid divided by it. */
private const val PER_USER_RANGE = 100_000
