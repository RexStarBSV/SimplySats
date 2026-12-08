// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import kotlin.test.Test
import kotlin.test.assertEquals

class PassphraseKdfTest {
    @Test
    fun passphrase_kdf_matches_reference_argon2id() {
        val text = this::class.java.getResourceAsStream("/vectors.json")!!.readBytes().toString(Charsets.UTF_8)
        @Suppress("UNCHECKED_CAST")
        val k = JsonReader.parseObject(text)["kdf"] as Map<String, Any?>
        val key = PassphraseKdf.deriveKey(
            k["passphrase"] as String,
            (k["salt_utf8"] as String).toByteArray(Charsets.UTF_8),
            (k["memory_kib"] as Number).toInt(),
            (k["iterations"] as Number).toInt(),
            (k["parallelism"] as Number).toInt())
        assertEquals(k["key_hex"], Hex.encode(key))
    }
}
