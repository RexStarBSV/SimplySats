// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import io.github.rexstarbsv.simplysats.core.tor.ActiveLink
import io.github.rexstarbsv.simplysats.core.tor.NetworkPresence
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorStopDuringStartTest {

    /** A native layer whose start blocks until a stop reaches it, as the shim's bootstrap does. */
    private class Fake(private val cancelCode: Int = TorNative.ERR_CANCELLED, private val loseFirstStop: Boolean = false) : TorBackend {
        val entered = CountDownLatch(1)
        private val cancel = AtomicBoolean(false)
        val stops = AtomicInteger()
        @Volatile var running = false
        override fun load() = true
        override fun nativeStart(stateDir: String): Int {
            entered.countDown()
            // The shim clears its cancel flag at the start of nativeStart: a stop signalled before that is lost.
            if (loseFirstStop) { val wait = System.nanoTime() + TimeUnit.SECONDS.toNanos(5); while (stops.get() == 0 && System.nanoTime() < wait) Thread.sleep(5); Thread.sleep(100) }
            cancel.set(false)
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (!cancel.get()) {
                if (System.nanoTime() > end) { running = true; return 9050 }
                Thread.sleep(5)
            }
            return cancelCode
        }
        override fun nativeStop() { stops.incrementAndGet(); cancel.set(true); running = false }
        override fun nativeIsRunning() = running
        override fun nativePort() = if (running) 9050 else -1
        override fun nativeSecret(): String? = if (running) "s" else null
    }

    private fun service(f: Fake): TorService {
        TorService.externalProxy = null
        return TorService("unused", NetworkPresence { ActiveLink(true) }, f)
    }

    @Test
    fun aStopDuringAStartReachesTheNativeSideAtOnceAndEndsStopped() = runBlocking {
        val f = Fake()
        val tor = service(f)
        val start = async(Dispatchers.Default) { tor.start() }
        assertTrue(f.entered.await(5, TimeUnit.SECONDS))
        withTimeout(5_000) { tor.stop() }
        assertEquals(TorService.State.Stopped, withTimeout(5_000) { start.await() })
        assertEquals(TorService.State.Stopped, tor.state.value)
        assertFalse(tor.torReady)
        assertFalse(f.running)
    }

    @Test
    fun aStartThatTheNativeSideFinishedDespiteTheStopIsNotLeftRunning() = runBlocking {
        val g = Fake(cancelCode = 9050)
        val tor = service(g)
        val start = async(Dispatchers.Default) { tor.start() }
        assertTrue(g.entered.await(5, TimeUnit.SECONDS))
        withTimeout(5_000) { tor.stop() }
        assertEquals(TorService.State.Stopped, withTimeout(5_000) { start.await() })
        assertEquals(TorService.State.Stopped, tor.state.value)
        assertFalse(g.running)
        assertTrue(g.stops.get() >= 1)
    }

    @Test
    fun aStopSettlesTheStateOnlyAfterTheStartHasLetGo() = runBlocking {
        val f = Fake()
        val tor = service(f)
        val start = async(Dispatchers.Default) { tor.start() }
        assertTrue(f.entered.await(5, TimeUnit.SECONDS))
        assertEquals(TorService.State.Starting, tor.state.value)
        tor.stop()
        start.await()
        assertEquals(TorService.State.Stopped, tor.state.value)
    }

    @Test
    fun aStopSignalledBeforeTheNativeSideClearsItsCancelFlagIsSignalledAgain() = runBlocking {
        val f = Fake(loseFirstStop = true)
        val tor = service(f)
        val start = async(Dispatchers.Default) { tor.start() }
        assertTrue(f.entered.await(5, TimeUnit.SECONDS))
        withTimeout(8_000) { tor.stop() }
        assertEquals(TorService.State.Stopped, withTimeout(5_000) { start.await() })
        assertTrue(f.stops.get() >= 2)
    }
}
