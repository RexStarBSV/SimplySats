// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import javax.crypto.KeyGenerator
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The sealed metadata files (2026-10-07). The Keystore key is stood in for by an ordinary one. */
class SealedFileTest {
    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val accounts = """[{"id":"a1","label":"Daily","xpub":"xpub6...","network":"main"}]""".toByteArray()

    @Test fun a_file_round_trips_and_holds_nothing_readable() {
        val k = key()
        val sealed = SealedFile.seal(k, "accounts.json", accounts)
        assertContentEquals(accounts, SealedFile.open(k, "accounts.json", sealed))
        assertFalse(String(sealed.ct, Charsets.ISO_8859_1).contains("xpub"))
        assertFalse(String(sealed.ct, Charsets.ISO_8859_1).contains("Daily"))
    }

    @Test fun one_files_envelope_does_not_open_as_another() {
        val k = key()
        val sealed = SealedFile.seal(k, "accounts.json", accounts)
        assertFailsWith<Exception> { SealedFile.open(k, "backends.json", sealed) }
    }

    @Test fun another_key_or_a_changed_byte_does_not_open() {
        val sealed = SealedFile.seal(key(), "backends.json", accounts)
        assertFailsWith<Exception> { SealedFile.open(key(), "backends.json", sealed) }
        val k = key()
        val good = SealedFile.seal(k, "backends.json", accounts)
        val flipped = good.ct.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFailsWith<Exception> { SealedFile.open(k, "backends.json", SealedFile.Sealed(good.iv, flipped)) }
    }

    @Test fun each_seal_takes_a_fresh_iv() {
        val k = key()
        val a = SealedFile.seal(k, "accounts.json", accounts)
        val b = SealedFile.seal(k, "accounts.json", accounts)
        assertFalse(a.iv.contentEquals(b.iv))
    }

    @Test fun a_file_is_read_by_its_shape() {
        assertEquals(SealedFile.Kind.PLAINTEXT, SealedFile.kindOf(isArray = true, declaredVersion = null))
        assertEquals(SealedFile.Kind.PLAINTEXT, SealedFile.kindOf(false, 1))      // a format-1 object file
        assertEquals(SealedFile.Kind.SEALED, SealedFile.kindOf(false, 2))
        assertEquals(SealedFile.Kind.FROM_THE_FUTURE, SealedFile.kindOf(false, 3))
        for (v in listOf(null, 0, -1)) assertEquals(SealedFile.Kind.UNKNOWN, SealedFile.kindOf(false, v))
    }

    @Test fun a_save_writes_over_only_what_will_never_open_and_refuses_what_might() {
        val S = SealedFile.FileState.values().associateWith { SealedFile.writePlan(it) }
        assertEquals(SealedFile.WritePlan.WRITE, S[SealedFile.FileState.ABSENT])
        assertEquals(SealedFile.WritePlan.WRITE, S[SealedFile.FileState.OPENED])
        assertEquals(SealedFile.WritePlan.WRITE, S[SealedFile.FileState.PLAINTEXT])
        assertEquals(SealedFile.WritePlan.SET_ASIDE_THEN_WRITE, S[SealedFile.FileState.UNREADABLE])
        // A passing Keystore or disk error, or a newer build's file: never written over.
        assertEquals(SealedFile.WritePlan.REFUSE, S[SealedFile.FileState.UNAVAILABLE])
        assertEquals(SealedFile.WritePlan.REFUSE, S[SealedFile.FileState.FROM_THE_FUTURE])
    }

    @Test fun empty_means_known_empty() {
        assertTrue(SealedFile.knownEmpty(SealedFile.FileState.ABSENT, 0, 0))
        assertTrue(SealedFile.knownEmpty(SealedFile.FileState.OPENED, 0, 0))
        assertTrue(SealedFile.knownEmpty(SealedFile.FileState.PLAINTEXT, 0, 0))
        assertFalse(SealedFile.knownEmpty(SealedFile.FileState.OPENED, 1, 0))
        assertFalse(SealedFile.knownEmpty(SealedFile.FileState.OPENED, 0, 1))    // all entries junk
        for (s in listOf(SealedFile.FileState.UNAVAILABLE, SealedFile.FileState.UNREADABLE,
                         SealedFile.FileState.FROM_THE_FUTURE))
            assertFalse(SealedFile.knownEmpty(s, 0, 0))
    }

    @Test fun only_a_failed_authentication_is_a_permanent_failure() {
        val sealed = SealedFile.seal(key(), "accounts.json", accounts)
        val wrongKey = runCatching { SealedFile.open(key(), "accounts.json", sealed) }.exceptionOrNull()!!
        assertTrue(SealedFile.isPermanentOpenFailure(wrongKey))
        assertFalse(SealedFile.isPermanentOpenFailure(java.security.KeyStoreException("busy")))
        assertFalse(SealedFile.isPermanentOpenFailure(IllegalStateException("the files key is not available")))
        assertFalse(SealedFile.isPermanentOpenFailure(java.io.IOException("disk")))
    }
}
