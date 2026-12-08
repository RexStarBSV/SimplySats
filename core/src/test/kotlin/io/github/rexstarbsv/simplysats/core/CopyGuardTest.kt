// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.guard.CopyFacts
import io.github.rexstarbsv.simplysats.core.guard.CopyGuard
import io.github.rexstarbsv.simplysats.core.guard.CopyVerdict
import io.github.rexstarbsv.simplysats.core.guard.CopyWhy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CopyGuardTest {
    private val pkg = "io.github.rexstarbsv.simplysats"

    private fun facts(
        userId: Int = 0,
        isSystemUser: Boolean? = true,
        contextPackage: String? = pkg,
        infoPackage: String? = pkg,
        filesDir: String? = "/data/user/0/$pkg/files",
        dataDir: String? = "/data/user/0/$pkg",
        sourceDir: String? = "/data/app/~~Ab12Cd==/$pkg-Xy34Zz==/base.apk",
        processName: String? = pkg,
        infoUid: Int = 10234,
        processUid: Int = 10234,
    ) = CopyFacts(pkg, userId, isSystemUser, contextPackage, infoPackage, filesDir, dataDir, sourceDir, processName, infoUid, processUid)

    private fun why(f: CopyFacts) = CopyGuard.judge(f).reasons

    @Test
    fun aNormalInstallIsClear() {
        assertSame(CopyVerdict.CLEAR, CopyGuard.judge(facts()))
        assertTrue(CopyGuard.judge(facts()).clear)
        assertFalse(CopyGuard.judge(facts()).refuses)
    }

    @Test
    fun theLayoutsOfAndroid7To14AreClear() {
        for (source in listOf(
            "/data/app/$pkg-1/base.apk", "/data/app/$pkg-Wx9Hq1Gk3Lm==/base.apk", "/data/app/~~r4nd0m==/$pkg-Zz==/base.apk",
            "/mnt/expand/1234-abcd/app/$pkg-1/base.apk",
        )) assertEquals(emptySet(), why(facts(sourceDir = source)), source)
        for ((files, data) in listOf(
            "/data/data/$pkg/files" to "/data/data/$pkg",
            "/data/user/0/$pkg/files" to "/data/user/0/$pkg",
            "/mnt/expand/1234-abcd/user/0/$pkg/files" to "/mnt/expand/1234-abcd/user/0/$pkg",
        )) assertEquals(emptySet(), why(facts(filesDir = files, dataDir = data)), files)
        assertEquals(emptySet(), why(facts(isSystemUser = null, processName = null)))
    }

    @Test
    fun otherSpaceAlone() {
        for (id in listOf(10, 95, 150)) {
            val f = facts(userId = id, filesDir = "/data/user/$id/$pkg/files", dataDir = "/data/user/$id/$pkg", infoUid = id * 100000 + 10234, processUid = id * 100000 + 10234)
            assertEquals(setOf(CopyWhy.OTHER_SPACE), why(f), "user $id")
        }
        assertEquals(setOf(CopyWhy.OTHER_SPACE), why(facts(isSystemUser = false)))
    }

    @Test
    fun anotherSpaceIsOnlyANotice() {
        val v = CopyGuard.judge(facts(userId = 150, filesDir = "/data/user/150/$pkg/files", dataDir = "/data/user/150/$pkg"))
        assertEquals(setOf(CopyWhy.OTHER_SPACE), v.reasons)
        assertTrue(v.noticeOnly)
        assertFalse(v.refuses)
        assertFalse(v.clear)
        assertFalse(CopyWhy.OTHER_SPACE.refuses)
        for (w in CopyWhy.values().filter { it != CopyWhy.OTHER_SPACE }) assertTrue(w.refuses, w.name)
    }

    @Test
    fun anotherSpaceWithAClonerSignalRefuses() {
        val v = CopyGuard.judge(facts(userId = 10, filesDir = "/data/user/10/$pkg/files", dataDir = "/data/user/10/$pkg", processName = "x"))
        assertEquals(setOf(CopyWhy.OTHER_SPACE, CopyWhy.PROCESS), v.reasons)
        assertTrue(v.refuses)
        assertFalse(v.noticeOnly)
    }

    @Test
    fun packageNameAlone() {
        assertEquals(setOf(CopyWhy.PACKAGE_NAME), why(facts(contextPackage = "com.example.host")))
        assertEquals(setOf(CopyWhy.PACKAGE_NAME), why(facts(infoPackage = "com.example.host")))
        assertEquals(setOf(CopyWhy.PACKAGE_NAME), why(facts(contextPackage = null)))
        assertEquals(setOf(CopyWhy.PACKAGE_NAME), why(facts(infoPackage = "$pkg.clone")))
    }

    @Test
    fun dataFolderAlone() {
        val host = "/data/user/0/com.example.host"
        assertEquals(setOf(CopyWhy.DATA_FOLDER), why(facts(filesDir = "$host/virtual/data/user/0/$pkg/files")))
        assertEquals(setOf(CopyWhy.DATA_FOLDER), why(facts(dataDir = "$host/virtual/data/user/0/$pkg")))
        assertEquals(setOf(CopyWhy.DATA_FOLDER), why(facts(filesDir = "/data/user/0/${pkg}x/files")))
        assertEquals(setOf(CopyWhy.DATA_FOLDER), why(facts(filesDir = "/data/user/10/$pkg/files")))
        assertEquals(setOf(CopyWhy.DATA_FOLDER), why(facts(dataDir = "/sdcard/$pkg")))
        assertEquals(setOf(CopyWhy.DATA_FOLDER), why(facts(filesDir = null)))
        assertEquals(setOf(CopyWhy.DATA_FOLDER), why(facts(dataDir = null)))
    }

    @Test
    fun appFileAlone() {
        assertEquals(setOf(CopyWhy.APP_FILE), why(facts(sourceDir = "/data/user/0/com.example.host/virtual/data/app/$pkg/base.apk")))
        assertEquals(setOf(CopyWhy.APP_FILE), why(facts(sourceDir = "/data/app/~~r4nd==/com.example.host-Zz==/base.apk")))
        assertEquals(setOf(CopyWhy.APP_FILE), why(facts(sourceDir = "/data/app/${pkg}x-1/base.apk")))
        assertEquals(setOf(CopyWhy.APP_FILE), why(facts(sourceDir = "/data/app/../x/$pkg-1/base.apk")))
        assertEquals(setOf(CopyWhy.APP_FILE), why(facts(sourceDir = "/system/app/$pkg/base.apk")))
        assertEquals(setOf(CopyWhy.APP_FILE), why(facts(sourceDir = null)))
    }

    @Test
    fun processAlone() {
        assertEquals(setOf(CopyWhy.PROCESS), why(facts(processName = "com.example.host:p1")))
        assertEquals(setOf(CopyWhy.PROCESS), why(facts(processName = "$pkg:remote")))
    }

    @Test
    fun ownerAlone() {
        assertEquals(setOf(CopyWhy.OWNER), why(facts(infoUid = 10999)))
    }

    @Test
    fun signalsCombine() {
        val cloner = facts(
            contextPackage = "com.example.host", filesDir = "/data/user/0/com.example.host/virtual/files",
            dataDir = "/data/user/0/com.example.host/virtual", sourceDir = "/data/user/0/com.example.host/virtual/app/base.apk",
            processName = "com.example.host:p1",
        )
        val v = CopyGuard.judge(cloner)
        assertEquals(setOf(CopyWhy.PACKAGE_NAME, CopyWhy.DATA_FOLDER, CopyWhy.APP_FILE, CopyWhy.PROCESS), v.reasons)
        assertTrue(v.refuses)
        assertFalse(v.noticeOnly)
        assertEquals(CopyWhy.PACKAGE_NAME, v.first)
        val secure = CopyGuard.judge(facts(userId = 150, filesDir = "/data/user/150/$pkg/files", dataDir = "/data/user/150/$pkg", processName = "x"))
        assertEquals(setOf(CopyWhy.OTHER_SPACE, CopyWhy.PROCESS), secure.reasons)
        assertEquals(CopyWhy.OTHER_SPACE, secure.first)
        assertTrue(secure.refuses)
    }

    @Test
    fun theVerdictNeverHoldsTheObservedNames() {
        val v = CopyGuard.judge(facts(contextPackage = "com.example.secret.host", processName = "com.example.secret.host:p"))
        assertFalse(v.toString().contains("example"))
    }
}
