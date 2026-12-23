// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.lock.LockAction
import io.github.rexstarbsv.simplysats.core.lock.LockError
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.LockRules
import io.github.rexstarbsv.simplysats.core.lock.MemoryThrottleStore
import io.github.rexstarbsv.simplysats.core.lock.SessionLock
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LockTest {
    // ── the floors ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun pinFloorIsTenDigitsForEveryWallet() {
        assertEquals(LockError.PIN_TOO_SHORT, LockRules.check(LockKind.PIN, "12345"))
        assertEquals(LockError.PIN_TOO_SHORT, LockRules.check(LockKind.PIN, ""))
        // the old 6-digit floor of a watch-only wallet is gone
        assertEquals(LockError.PIN_TOO_SHORT, LockRules.check(LockKind.PIN, "135790"))
        assertEquals(LockError.PIN_TOO_SHORT, LockRules.check(LockKind.PIN, "428163"))
        assertEquals(LockError.PIN_TOO_SHORT, LockRules.check(LockKind.PIN, "135790246"))
        assertNull(LockRules.check(LockKind.PIN, "1357902468"))
        assertEquals(10, LockRules.MIN_PIN_DIGITS)
    }

    @Test
    fun aPinThatIsASequenceOrCommonIsRefused() {
        for (p in listOf("123456", "654321", "000000", "121212", "1234567890", "0000000000", "111111", "123123", "123456789")) {
            assertTrue(LockRules.check(LockKind.PIN, p) != null, p)
        }
        assertNull(LockRules.check(LockKind.PIN, "4281639075"))
    }

    @Test
    fun pinIsDigitsOnly() {
        assertEquals(LockError.PIN_NOT_DIGITS, LockRules.check(LockKind.PIN, "12345a"))
        assertEquals(LockError.PIN_NOT_DIGITS, LockRules.check(LockKind.PIN, "123 456"))
        // full-width and Arabic-Indic digits are digits to Unicode, and not to a PIN pad
        assertEquals(LockError.PIN_NOT_DIGITS, LockRules.check(LockKind.PIN, "１２３４５６"))
        assertEquals(LockError.PIN_NOT_DIGITS, LockRules.check(LockKind.PIN, "١٢٣٤٥٦"))
    }

    @Test
    fun passwordFloorIsEightCharacters() {
        assertEquals(LockError.PASSWORD_TOO_SHORT, LockRules.check(LockKind.PASSWORD, "1234567"))
        assertNull(LockRules.check(LockKind.PASSWORD, "plum-tree"))
        assertNull(LockRules.check(LockKind.PASSWORD, "tulip h8"))
        assertNull(LockRules.check(LockKind.PASSWORD, "correct horse"))
        // a password of digits only is held to the PIN floor
        assertEquals(LockError.PASSWORD_DIGITS_TOO_SHORT, LockRules.check(LockKind.PASSWORD, "48291507"))
        // eight characters, counted as characters and not as UTF-16 units: four emoji are four characters
        assertEquals(LockError.PASSWORD_TOO_SHORT, LockRules.check(LockKind.PASSWORD, "😀😀😀😀"))
        assertNull(LockRules.check(LockKind.PASSWORD, "😀🌷🚲🔑🍎🎲🌙🐟"))
    }

    @Test
    fun aNumberPinIsNotAPasswordShortcut() {
        assertEquals(LockError.PASSWORD_TOO_SHORT, LockRules.check(LockKind.PASSWORD, "123456"))
    }

    @Test
    fun veryLongSecretsAreRefused() {
        val long = "tulip harbour 7 ".repeat(9)
        assertEquals(LockError.TOO_LONG, LockRules.check(LockKind.PASSWORD, long.take(LockRules.MAX_CHARS + 1)))
        assertNull(LockRules.check(LockKind.PASSWORD, long.take(LockRules.MAX_CHARS)))
    }

    // ── the fingerprint is never alone ──────────────────────────────────────────────────────────

    @Test
    fun aFreshRunDoesNotAcceptTheFingerprint() {
        val s = SessionLock(fingerprintOn = true)
        assertFalse(s.fingerprintUsable())
        assertFalse(s.fingerprintAccepted())
        assertEquals(SessionLock.Level.LOCKED, s.level)
        assertFalse(s.unlocked)
    }

    @Test
    fun afterTheSecretWasTypedOnceTheFingerprintOpensTheScreensOnly() {
        val s = SessionLock(fingerprintOn = true)
        s.secretAccepted()
        s.relock()
        assertTrue(s.fingerprintUsable())
        assertTrue(s.fingerprintAccepted())
        assertEquals(SessionLock.Level.FINGERPRINT, s.level)
        assertTrue(s.allows(LockAction.VIEW_BALANCE))
        assertTrue(s.allows(LockAction.RECEIVE))
        for (a in listOf(LockAction.SHOW_WORDS, LockAction.ERASE_WALLET, LockAction.CHANGE_LOCK, LockAction.CHANGE_FINGERPRINT, LockAction.SPEND)) {
            assertFalse(s.allows(a), "$a must ask for the typed secret")
            assertTrue(a.needsTypedSecret)
        }
    }

    @Test
    fun evenAfterTypingTheSecretTheSensitiveActionsAskAgain() {
        val s = SessionLock(fingerprintOn = true)
        s.secretAccepted()
        assertEquals(SessionLock.Level.SECRET, s.level)
        assertFalse(s.allows(LockAction.SHOW_WORDS))
        assertFalse(s.allows(LockAction.ERASE_WALLET))
        assertFalse(s.allows(LockAction.CHANGE_LOCK))
    }

    @Test
    fun fiveFailedFingerprintTriesSwitchItOffUntilTheSecretIsTyped() {
        val s = SessionLock(fingerprintOn = true)
        s.secretAccepted(); s.relock()
        repeat(4) { assertFalse(s.fingerprintRejected()) }
        assertTrue(s.fingerprintUsable())
        assertTrue(s.fingerprintRejected())
        assertFalse(s.fingerprintUsable())
        assertFalse(s.fingerprintAccepted())
        assertEquals(SessionLock.Level.LOCKED, s.level)
        s.secretAccepted(); s.relock()
        assertTrue(s.fingerprintUsable())
        assertTrue(s.fingerprintAccepted())
    }

    @Test
    fun theFingerprintOffMeansNoFingerprintEver() {
        val s = SessionLock(fingerprintOn = false)
        s.secretAccepted(); s.relock()
        assertFalse(s.fingerprintUsable())
        assertFalse(s.fingerprintAccepted())
        s.setFingerprintOn(true)
        assertTrue(s.fingerprintAccepted())
    }

    // ── the throttle ────────────────────────────────────────────────────────────────────────────

    @Test
    fun delaysGrowAndAreCapped() {
        assertEquals(List(4) { 0L }, (1..4).map { ThrottlePolicy.delayMs(it) })
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L), (5..8).map { ThrottlePolicy.delayMs(it) })
        assertEquals(ThrottlePolicy.MAX_DELAY_MS, ThrottlePolicy.delayMs(30))
        assertEquals(ThrottlePolicy.MAX_DELAY_MS, ThrottlePolicy.delayMs(10_000))
        assertEquals(5 * 60 * 1000L, ThrottlePolicy.MAX_DELAY_MS)
    }

    @Test
    fun theThrottleOnlyWaitsAndSuccessResetsIt() {
        var now = 1_000_000L
        val t = Throttle(MemoryThrottleStore(), { now })
        repeat(4) { t.recordFailure(); assertEquals(0L, t.blockedMs()) }
        t.recordFailure()
        assertEquals(1_000L, t.blockedMs())
        now += 400
        assertEquals(600L, t.blockedMs())
        now += 700
        assertEquals(0L, t.blockedMs())
        t.recordFailure()
        assertEquals(2_000L, t.blockedMs())
        t.recordSuccess()
        assertEquals(0L, t.blockedMs())
        t.recordFailure()
        assertEquals(0L, t.blockedMs())
    }
}
