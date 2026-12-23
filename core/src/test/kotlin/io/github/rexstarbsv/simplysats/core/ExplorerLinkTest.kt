// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.explorer.ExplorerLink
import io.github.rexstarbsv.simplysats.core.explorer.ExplorerLink.Problem
import io.github.rexstarbsv.simplysats.core.explorer.ExplorerSettings
import io.github.rexstarbsv.simplysats.core.explorer.MemoryExplorerStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExplorerLinkTest {
    private val txid = "ab".repeat(32)
    private val onion = "a".repeat(56) + ".onion"

    @Test
    fun goodTemplatesPass() {
        assertNull(ExplorerLink.check("https://explorer.example/tx/{txid}"))
        assertNull(ExplorerLink.check("https://explorer.example:8443/tx?id={txid}&x=1"))
        assertNull(ExplorerLink.check("HTTPS://Explorer.Example/{txid}"))
        assertNull(ExplorerLink.check("http://$onion/tx/{txid}"))
        assertNull(ExplorerLink.check("https://$onion/tx/{txid}"))
    }

    @Test
    fun schemeMustBeHttpsOrOnion() {
        assertEquals(Problem.NOT_HTTPS_OR_ONION, ExplorerLink.check("http://explorer.example/tx/{txid}"))
        assertEquals(Problem.NOT_HTTPS_OR_ONION, ExplorerLink.check("ftp://explorer.example/tx/{txid}"))
        assertEquals(Problem.NOT_HTTPS_OR_ONION, ExplorerLink.check("explorer.example/tx/{txid}"))
        assertEquals(Problem.NOT_HTTPS_OR_ONION, ExplorerLink.check("javascript:alert({txid})"))
        assertEquals(Problem.EMPTY, ExplorerLink.check(""))
    }

    @Test
    fun txidMustAppearOnceAfterTheHost() {
        assertEquals(Problem.NO_TXID, ExplorerLink.check("https://explorer.example/tx/"))
        assertEquals(Problem.TXID_REPEATED, ExplorerLink.check("https://explorer.example/{txid}/{txid}"))
        assertEquals(Problem.TXID_IN_HOST, ExplorerLink.check("https://{txid}.example/tx"))
        assertEquals(Problem.TXID_IN_HOST, ExplorerLink.check("https://explorer.example{txid}"))
    }

    @Test
    fun otherPlaceholdersAndOddAddressesAreRefused() {
        assertEquals(Problem.OTHER_PLACEHOLDER, ExplorerLink.check("https://explorer.example/{address}/{txid}"))
        assertEquals(Problem.OTHER_PLACEHOLDER, ExplorerLink.check("https://explorer.example/tx/{height}"))
        assertEquals(Problem.OTHER_PLACEHOLDER, ExplorerLink.check("https://explorer.example/{txid}}"))
        assertEquals(Problem.BAD_CHARACTERS, ExplorerLink.check("https://explorer.example/tx/ {txid}"))
        assertEquals(Problem.BAD_CHARACTERS, ExplorerLink.check("https://explorer.example/tx/{txid}\n"))
        assertEquals(Problem.BAD_HOST, ExplorerLink.check("https://user@explorer.example/tx/{txid}"))
        assertEquals(Problem.BAD_HOST, ExplorerLink.check("https://explorer.example:abc/tx/{txid}"))
        assertEquals(Problem.BAD_HOST, ExplorerLink.check("https:///tx/{txid}"))
        assertEquals(Problem.BAD_HOST, ExplorerLink.check("https://[::1]/tx/{txid}"))
        assertEquals(Problem.TOO_LONG, ExplorerLink.check("https://explorer.example/" + "a".repeat(300) + "{txid}"))
    }

    @Test
    fun buildFillsInOnlyAFullTxid() {
        assertEquals("https://explorer.example/tx/$txid", ExplorerLink.build("https://explorer.example/tx/{txid}", txid))
        assertEquals("http://$onion/t?id=$txid", ExplorerLink.build("http://$onion/t?id={txid}", txid))
        assertNull(ExplorerLink.build("https://explorer.example/tx/{txid}", txid.take(16)))
        assertNull(ExplorerLink.build("https://explorer.example/tx/{txid}", txid.uppercase()))
        assertNull(ExplorerLink.build("https://explorer.example/tx/{txid}", "$txid/../x"))
        assertNull(ExplorerLink.build("http://explorer.example/tx/{txid}", txid))
    }

    @Test
    fun hostIsShownForAGoodTemplateOnly() {
        assertEquals("explorer.example", ExplorerLink.hostOf("https://Explorer.example:8443/tx/{txid}"))
        assertNull(ExplorerLink.hostOf("https://explorer.example/tx/"))
    }

    @Test
    fun offByDefaultAndNothingIsBuiltUntilTurnedOn() {
        val store = MemoryExplorerStore()
        val s = ExplorerSettings(store)
        assertFalse(s.enabled)
        assertEquals("", s.template)
        assertNull(s.linkFor(txid))
        assertNull(ExplorerSettings(MemoryExplorerStore(enabled = true, template = "")).linkFor(txid))
        assertFalse(ExplorerSettings(MemoryExplorerStore(enabled = true, template = "http://x.example/{txid}")).enabled)
    }

    @Test
    fun aBadTemplateChangesNothingAndAGoodOneTurnsItOn() {
        val store = MemoryExplorerStore()
        val s = ExplorerSettings(store)
        assertEquals(Problem.NOT_HTTPS_OR_ONION, s.turnOn("explorer.example/tx/"))
        assertFalse(store.enabled)
        assertEquals("", store.template)
        assertNull(s.turnOn("  https://explorer.example/tx/{txid}  "))
        assertTrue(s.enabled)
        assertEquals("https://explorer.example/tx/$txid", s.linkFor(txid))
        s.turnOff()
        assertFalse(s.enabled)
        assertNull(s.linkFor(txid))
        assertEquals("https://explorer.example/tx/{txid}", s.template)
    }

    @Test
    fun aBaseAddressGetsTheSlashAndTheTransactionId() {
        val id = "a".repeat(64)
        for (raw in listOf("https://whatsonchain.com/tx/", "https://whatsonchain.com/tx", " https://whatsonchain.com/tx/ ")) {
            assertEquals("https://whatsonchain.com/tx/{txid}", io.github.rexstarbsv.simplysats.core.explorer.ExplorerLink.normalize(raw))
            val settings = io.github.rexstarbsv.simplysats.core.explorer.ExplorerSettings(io.github.rexstarbsv.simplysats.core.explorer.MemoryExplorerStore())
            assertEquals(null, settings.turnOn(raw))
            assertEquals("https://whatsonchain.com/tx/$id", settings.linkFor(id))
        }
        assertEquals("https://site.example/?tx={txid}".replace("{txid}", ""), io.github.rexstarbsv.simplysats.core.explorer.ExplorerLink.normalize("https://site.example/?tx=").removeSuffix("{txid}"))
        assertEquals("https://explorer.example/tx/{txid}", io.github.rexstarbsv.simplysats.core.explorer.ExplorerLink.normalize("https://explorer.example/tx/{txid}"))
        assertEquals(io.github.rexstarbsv.simplysats.core.explorer.ExplorerLink.Problem.NOT_HTTPS_OR_ONION, io.github.rexstarbsv.simplysats.core.explorer.ExplorerSettings(io.github.rexstarbsv.simplysats.core.explorer.MemoryExplorerStore()).turnOn("http://example.com/tx/"))
        assertEquals(null, io.github.rexstarbsv.simplysats.core.explorer.ExplorerSettings(io.github.rexstarbsv.simplysats.core.explorer.MemoryExplorerStore()).turnOn("http://abcdefghijklmnop.onion/tx"))
    }

    @Test
    fun aPastedPageAddressWithATransactionIdGetsThatIdAsTheSlotNotASecondOne() {
        val id = "ab".repeat(32)
        assertEquals("https://whatsonchain.com/tx/{txid}", ExplorerLink.normalize("https://whatsonchain.com/tx/$id"))
        assertEquals("https://whatsonchain.com/tx/{txid}", ExplorerLink.normalize("https://whatsonchain.com/tx/$id/"))
        assertEquals("https://site.example/?tx={txid}", ExplorerLink.normalize("https://site.example/?tx=$id"))
        val s = ExplorerSettings(MemoryExplorerStore())
        assertNull(s.turnOn("https://whatsonchain.com/tx/$id"))
        assertEquals("https://whatsonchain.com/tx/${"c".repeat(64)}", s.linkFor("c".repeat(64)))
    }

    @Test
    fun anAddressThatStillHoldsATransactionIdAnywhereIsRefused() {
        val id = "ab".repeat(32)
        for (raw in listOf("https://whatsonchain.com/tx/$id?tab=1", "https://whatsonchain.com/tx/$id#x", "https://whatsonchain.com/tx/$id/details")) {
            assertEquals(Problem.HAS_ID, ExplorerSettings(MemoryExplorerStore()).turnOn(raw), raw)
        }
    }
}
