// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import com.sun.management.HotSpotDiagnosticMXBean
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.vm.SendOutcome
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import java.io.File
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * "A memory check finds no seed after a spend" (spec). A whole Spend from paper runs against fakes, then the test JVM's
 * heap is dumped (reachable objects, after a full collection) and searched, byte for byte, for what must not be there:
 * the phrase (UTF-8 and UTF-16, whole and in parts), the 25th word, the seed, the entropy, the master and account
 * private keys, the signing keys and the account xprv text.
 *
 * The patterns are held XOR-masked, so the test's own copies do not match, and the words are typed from the masked
 * bytes into char arrays, so they are never a String in this test either.
 *
 * What the check cannot see, and what the code documents: garbage the collector has not taken yet (the dump is of live
 * objects), the Strings the Android text field hands over for each single word typed (one word of the English list,
 * which the word list itself holds, and the 25th word as typed), and a 25th word that is not plain ASCII, which BIP 39
 * normalisation turns into a String ([io.github.rexstarbsv.simplysats.core.send.PaperKeys]). None of those is in this
 * test: the words are arrays from the first call and the 25th word is ASCII.
 */
class PaperMemoryTest {
    private fun dumpFile(): File {
        val dir = File(System.getenv("TMPDIR") ?: System.getProperty("java.io.tmpdir"))
        return File(dir, "simplysats-heap-${System.nanoTime()}.hprof")
    }

    private fun dump(file: File) {
        System.gc()
        val bean = ManagementFactory.newPlatformMXBeanProxy(
            ManagementFactory.getPlatformMBeanServer(), "com.sun.management:type=HotSpotDiagnostic", HotSpotDiagnosticMXBean::class.java,
        )
        bean.dumpHeap(file.absolutePath, true)
    }

    private lateinit var kept: PaperVmRig

    /** The whole spend; returns what to search for. Nothing of it stays in a local of the caller. */
    private fun spend(): List<Pair<String, ByteArray>> {
        val r = PaperVmRig()
        kept = r
        r.review()
        r.vm.paperNext()
        r.typeWords()
        r.vm.signPaper()
        assertEquals(SendPhase.SIGNED, r.vm.state.phase, "error ${r.vm.state.error}")
        r.radios.set(wifi = true)
        r.net.route = RouteState.TOR
        r.vm.broadcastPaper()
        assertEquals(SendOutcome.SENT, r.vm.state.outcome)
        return r.patterns
    }

    @Test
    fun `no seed, entropy, key or word is in the heap after a full spend from paper`() {
        val patterns = spend()
        // the wallet, the view model and the rig are still alive: only secrets that are still referenced would show
        val file = dumpFile()
        try {
            dump(file)
            val found = HeapSearch.find(file, patterns)
            assertTrue(found.isEmpty(), "found in the heap after the spend: $found")
        } finally {
            file.delete()
        }
        assertTrue(!file.exists(), "the dump is deleted")
        kept.close()
    }

    @Test
    fun `the search does find a secret that is held, so a clean result means something`() {
        val r = PaperVmRig()
        val file = dumpFile()
        try {
            // a leak made on purpose: the seed in a live array, the phrase in a String, the 25th word in a char array
            val seed = Bip39.seed(String(r.wordArrays().joinToString(" ") { String(it) }.toCharArray()), String(r.passChars()))
            val phrase = r.wordArrays().joinToString(" ") { String(it) }
            val pass = r.passChars()
            dump(file)
            val found = HeapSearch.find(file, r.patterns)
            assertTrue("the seed" in found, "seed not found: $found")
            assertTrue("the phrase" in found, "phrase not found: $found")
            assertTrue("the 25th word as UTF-16" in found, "25th word as chars not found: $found")
            assertTrue(seed.size == 64 && phrase.isNotEmpty() && pass.isNotEmpty())
        } finally {
            file.delete()
            r.close()
        }
    }
}
