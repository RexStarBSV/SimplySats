// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.app.TorBrowserOpener
import io.github.rexstarbsv.simplysats.app.TorBrowserOpener.Pick
import io.github.rexstarbsv.simplysats.app.TorBrowserOpener.SignerFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorBrowserPinTest {
    private val rel = "org.torproject.torbrowser"
    private val alpha = "org.torproject.torbrowser_alpha"
    private val relPin = "20061f045e737c67375c17794cfedb436a03cec6bacb7cb9f96642205ca2cec8"
    private val alphaPin = "15f760b41acbe4783e667102c9f67119be2af62fab07763f9d57f01e5e1074e1"
    private val other = "a".repeat(64)

    @Test
    fun theTwoPinsAreTheVerifiedValues() {
        assertEquals(relPin, TorBrowserOpener.PINS[rel])
        assertEquals(alphaPin, TorBrowserOpener.PINS[alpha])
    }

    @Test
    fun matchingSingleSignerIsConfirmed() {
        assertTrue(TorBrowserOpener.confirmed(relPin, SignerFacts(false, listOf(relPin))))
        assertTrue(TorBrowserOpener.confirmed(relPin, SignerFacts(false, listOf(relPin.uppercase()))))
    }

    @Test
    fun anotherCertificateIsRefused() {
        assertFalse(TorBrowserOpener.confirmed(relPin, SignerFacts(false, listOf(other))))
        assertFalse(TorBrowserOpener.confirmed(relPin, SignerFacts(false, listOf(alphaPin))))
    }

    @Test
    fun multipleSignersAreRefusedEvenWithAMatch() {
        assertFalse(TorBrowserOpener.confirmed(relPin, SignerFacts(true, listOf(relPin, other))))
        assertFalse(TorBrowserOpener.confirmed(relPin, SignerFacts(false, listOf(relPin, other))))
        assertFalse(TorBrowserOpener.confirmed(relPin, SignerFacts(true, listOf(relPin))))
        assertFalse(TorBrowserOpener.confirmed(relPin, SignerFacts(false, emptyList())))
    }

    @Test
    fun aRotatedSignerIsConfirmedOnlyWhenItsHistoryLeadsFromThePin() {
        assertTrue(TorBrowserOpener.confirmed(relPin, SignerFacts(false, listOf(other), listOf(relPin, other))))
        assertFalse(TorBrowserOpener.confirmed(relPin, SignerFacts(false, listOf(other), listOf(other))))
    }

    @Test
    fun noSignatureInformationIsRefused() {
        assertFalse(TorBrowserOpener.confirmed(relPin, null))
    }

    @Test
    fun noPackageMeansNotInstalled() {
        assertTrue(TorBrowserOpener.choose({ false }, { error("not read") }) is Pick.NotInstalled)
    }

    @Test
    fun aMatchingPackageIsChosen() {
        val p = TorBrowserOpener.choose({ it == rel }, { SignerFacts(false, listOf(relPin)) })
        assertEquals(rel, (p as Pick.Ok).pkg)
        val a = TorBrowserOpener.choose({ it == alpha }, { SignerFacts(false, listOf(alphaPin)) })
        assertEquals(alpha, (a as Pick.Ok).pkg)
    }

    @Test
    fun eachPackageIsHeldToItsOwnPin() {
        assertTrue(TorBrowserOpener.choose({ it == rel }, { SignerFacts(false, listOf(alphaPin)) }) is Pick.Unconfirmed)
        assertTrue(TorBrowserOpener.choose({ it == alpha }, { SignerFacts(false, listOf(relPin)) }) is Pick.Unconfirmed)
    }

    @Test
    fun mismatchMultipleAndExceptionsAreUnconfirmedNotInstalled() {
        assertTrue(TorBrowserOpener.choose({ it == rel }, { SignerFacts(false, listOf(other)) }) is Pick.Unconfirmed)
        assertTrue(TorBrowserOpener.choose({ it == rel }, { SignerFacts(true, listOf(relPin, other)) }) is Pick.Unconfirmed)
        assertTrue(TorBrowserOpener.choose({ it == rel }, { throw SecurityException("no") }) is Pick.Unconfirmed)
        assertTrue(TorBrowserOpener.choose({ it == rel }, { null }) is Pick.Unconfirmed)
    }

    @Test
    fun aBadReleaseDoesNotHideAGoodAlphaButNeverTheReverseWithoutAMatch() {
        val p = TorBrowserOpener.choose({ true }, { pkg -> if (pkg == rel) SignerFacts(false, listOf(other)) else SignerFacts(false, listOf(alphaPin)) })
        assertEquals(alpha, (p as Pick.Ok).pkg)
    }
}

class TorBrowserPinSourceTest {
    private val main = java.io.File("src/main/kotlin/io/github/rexstarbsv/simplysats")

    @Test
    fun signatureIsReadTheRightWayForEachApiLevel() {
        val t = java.io.File(main, "app/TorBrowserOpener.kt").readText()
        assertTrue(t.contains("Build.VERSION.SDK_INT >= 28"))
        assertTrue(t.contains("PackageManager.GET_SIGNING_CERTIFICATES"))
        assertTrue(t.contains("hasMultipleSigners()"))
        assertTrue(t.contains("PackageManager.GET_SIGNATURES"))
        assertTrue(t.indexOf("GET_SIGNING_CERTIFICATES") < t.indexOf("GET_SIGNATURES"))
    }

    @Test
    fun historyScreenShowsTheUnconfirmedTextWithCopyAddress() {
        val h = java.io.File(main, "ui/HistoryScreen.kt").readText()
        assertTrue(h.contains("TorBrowserOpener.Result.UNCONFIRMED"))
        assertTrue(h.contains("R.string.explorer_unconfirmed"))
        assertTrue(h.contains("R.string.explorer_copy_address"))
    }
}
