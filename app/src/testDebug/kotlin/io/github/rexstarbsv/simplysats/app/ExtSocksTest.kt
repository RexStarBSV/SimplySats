// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ExtSocksTest {
    private fun dir() = java.nio.file.Files.createTempDirectory("extsocks").toFile().also { it.deleteOnExit() }

    @Test
    fun aLoopbackLineGivesItsPort() {
        assertEquals(9055, ExtSocks.parse("127.0.0.1:9055\n"))
        assertEquals(1, ExtSocks.parse(" 127.0.0.1:1 "))
    }

    @Test
    fun anythingElseIsRefused() {
        for (bad in listOf("", "9055", "127.0.0.1", "127.0.0.1:", "127.0.0.1:0", "127.0.0.1:65536", "127.0.0.1:x", "10.0.0.5:9055", "localhost:9055", "example.com:9055")) {
            try { ExtSocks.parse(bad); fail("accepted: $bad") } catch (e: IllegalArgumentException) { }
        }
    }

    @Test
    fun noFileMeansNoProxyAndABadFileThrows() {
        val d = dir()
        assertNull(ExtSocks.read(d))
        File(d, ExtSocks.FILE).writeText("not a proxy")
        try { ExtSocks.read(d); fail("accepted") } catch (e: IllegalArgumentException) { }
        File(d, ExtSocks.FILE).writeText("127.0.0.1:9055\n")
        assertEquals(9055, ExtSocks.read(d))
    }

    @Test
    fun torIsReadyAtOnceOnTheExternalProxyWithACredential() = runBlocking {
        val previous = TorService.externalProxy
        try {
            TorService.externalProxy = ExternalProxy { 9055 }
            val tor = TorService("unused")
            assertEquals(TorService.State.Ready(9055), tor.start())
            assertTrue(tor.torReady)
            val proxy = tor.proxy()
            assertNotNull(proxy)
            assertEquals(9055, proxy!!.port)
            assertTrue(proxy.secret.isNotEmpty())
            assertEquals(TorService.State.Ready(9055), tor.start())
        } finally {
            TorService.externalProxy = previous
        }
    }

    @Test
    fun anUnusableSettingMakesTorUnavailableAndNeverStartsTheBundledOne() = runBlocking {
        val previous = TorService.externalProxy
        try {
            TorService.externalProxy = ExternalProxy { throw IllegalArgumentException("bad line") }
            val tor = TorService("unused")
            assertEquals(TorService.State.Unavailable("bad line"), tor.start())
            assertFalse(tor.torReady)
            assertNull(tor.proxy())
        } finally {
            TorService.externalProxy = previous
        }
    }
}
