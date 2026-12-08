// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.release.ReleaseSeal
import java.io.File
import java.security.MessageDigest

/** What the installed APK file is, computed on the device from the file itself. A tampered app can lie about this. */
class ApkIdentity(
    val sha256: String,
    val seal: Seal,
    val certDigest: String?,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
)

fun readApkIdentity(context: Context): ApkIdentity {
    val release = ReleaseSeal.of(File(context.applicationInfo.sourceDir))
    val info = versionInfo(context)
    return ApkIdentity(release.sha256, release.seal, signingCertDigest(context), context.packageName, info.first, info.second)
}

@Suppress("DEPRECATION")
private fun versionInfo(context: Context): Pair<String, Long> {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    return info.versionName.orEmpty() to code
}

@Suppress("DEPRECATION")
private fun signingCertDigest(context: Context): String? {
    val pm = context.packageManager
    val cert = if (Build.VERSION.SDK_INT >= 28) {
        val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        info.signingInfo?.apkContentsSigners?.firstOrNull()
    } else {
        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
    }
    return cert?.let { Hex.encode(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }
}
