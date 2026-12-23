// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.upgrade

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.FAST_KDF
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.NOW
import io.github.rexstarbsv.simplysats.core.PHRASE_12
import io.github.rexstarbsv.simplysats.core.PHRASE_12_B
import io.github.rexstarbsv.simplysats.core.PHRASE_24
import io.github.rexstarbsv.simplysats.core.TestChain
import io.github.rexstarbsv.simplysats.core.VaultRig
import io.github.rexstarbsv.simplysats.core.backup.Age
import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.ThrottleState
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.FiatRate
import io.github.rexstarbsv.simplysats.core.net.FileNetworkStore
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.SealedThrottleStore
import io.github.rexstarbsv.simplysats.core.vault.VaultAddressBook
import io.github.rexstarbsv.simplysats.core.vault.VaultBackup
import io.github.rexstarbsv.simplysats.core.vault.VaultFrozenCoins
import io.github.rexstarbsv.simplysats.core.vault.VaultTxNotes
import io.github.rexstarbsv.simplysats.core.vm.BackupExportViewModel
import io.github.rexstarbsv.simplysats.core.vm.ExportPhase
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Authoring only: makes gold/g12-upgrade/rc4-device.json and rc4-backup.age once, from the writers of the code as it is now,
 * when UPGRADE_WRITE_GOLD=1 and the files are not there. Nothing is typed by hand: the vault, the sealed stores and the backup
 * export are the real ones. The build never writes gold, and a file that exists is never replaced.
 */
class Rc4FixtureMakerTest {
    private val rnd = SecureRandom()

    private fun fast(plain: ByteArray, pw: ByteArray): ByteArray =
        Age.encryptFixed(plain, pw, 10, Age.Fixed(ByteArray(16).also { rnd.nextBytes(it) }, ByteArray(16).also { rnd.nextBytes(it) }, ByteArray(16).also { rnd.nextBytes(it) }))

    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    @Test
    fun makeTheRc4FixtureWhenAsked() {
        if (System.getenv("UPGRADE_WRITE_GOLD") != "1") return
        if (Rc1Fixture.deviceFile(Rc4Fixture.DEVICE).exists() || Rc1Fixture.backupFile(Rc4Fixture.BACKUP).exists()) return
        val rig = VaultRig(kdf = FAST_KDF)
        val seal = DeviceSeal(rig.keys)
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }.also { it.backupVault = VaultBackup(rig.vault, rig.seals) }
        assertNull(services.lock.setSecret(LockKind.PIN, Rc1Fixture.PIN))

        fun add(name: String, words: String, level: ColdLevel): String {
            val w = services.wallets.commitRestore(words.split(" "), null, level)
            services.wallets.commit(w.id, Rc1Fixture.PIN)
            services.wallets.rename(w.id, name)
            return w.id
        }
        val idA = add("Everyday", PHRASE_12, ColdLevel.ONE)
        val idB = add("Paper", PHRASE_24, ColdLevel.TWO)
        val w = services.wallets.addWatch(Keygen.account(PHRASE_12_B, "").xpub())!!
        services.wallets.commit(w.id, Rc1Fixture.PIN)
        services.wallets.rename(w.id, "Watch")
        val idC = w.id
        rig.vault.setCurrentId(idA)
        val rate = FiatRate("USD", java.math.BigDecimal("48.12345678"), java.time.LocalDate.of(2026, 12, 5))
        assertEquals(io.github.rexstarbsv.simplysats.core.vault.VaultOutcome.Done(Unit), rig.vault.writeFiat(Rc1Fixture.PIN, rate))

        val book = VaultAddressBook(rig.files, seal) { NOW }
        val notes = VaultTxNotes(rig.files, seal) { NOW }
        val frozen = VaultFrozenCoins(rig.files, seal) { NOW }
        book.save(Rc4Fixture.addressBook)
        notes.save(Rc4Fixture.txNotes)
        frozen.save(idA, Rc4Fixture.frozen)

        val vm = BackupExportViewModel(services, addressBook = book, txNotes = notes, frozen = frozen, encrypt = ::fast)
        vm.unlock(Rc1Fixture.PIN); vm.setSaveTool(false); vm.continueFromSelect(); vm.submitTyped(Rc1Fixture.FILE_PASSWORD, Rc1Fixture.FILE_PASSWORD)
        assertEquals(ExportPhase.LOCATION, vm.state.phase)
        vm.locationChosen("com.android.externalstorage.documents")
        val backup = vm.fileBytes()!!.copyOf()
        vm.check(backup)
        assertEquals(ExportPhase.DONE, vm.state.phase)

        FileNetworkStore(rig.files, seal).save(Rc1Fixture.network)
        val ledger = LedgerStore(rig.files, seal)
        ledger.save(idA, Rc4Fixture.ledgerState())
        ledger.save(idB, Rc1Fixture.ledgerState().copy(knownReceive = 1, cursor = 2, coins = emptyList(), txs = emptyList(), pending = emptyList(), reporters = emptyMap()))
        val tstore = SealedThrottleStore(rig.files, seal, Rc1Fixture.noLegacy, { NOW }, { NOW }, { Rc1Fixture.BOOT })
        tstore.save(ThrottleState(Rc1Fixture.THROTTLE_FAILS, Rc1Fixture.THROTTLE_DELAY_MS, NOW, NOW, Rc1Fixture.BOOT))

        val chain = TestChain(Chain.REGTEST.startStore())
        repeat(3) { chain.mine(emptyList()) }
        rig.files.write("headers/regtest", BlockHeader.joined(chain.store.headersFrom(chain.store.checkpointHeight + 1)))

        val metas = rig.vault.list().wallets.associateBy { it.id }
        val all = rig.files.map.filterKeys { it != "headers/regtest" }.toSortedMap()
        val text = all.filter { String(it.value, Charsets.UTF_8).toByteArray(Charsets.UTF_8).contentEquals(it.value) }.mapValues { String(it.value, Charsets.UTF_8) }
        val binary = all.filterKeys { it !in text }.mapValues { Hex.encode(it.value) }
        val sb = StringBuilder("{\n")
        sb.append("  \"header\": {\"set\": \"G12 upgrade, rc4 shape\", \"source\": \"own, MIT\", \"date\": \"2026-12-18\", ")
        sb.append("\"produced\": \"Rc4FixtureMakerTest with UPGRADE_WRITE_GOLD=1, once, from the writers of the rc4 candidate (branch rc4-prep-1217, base commit d53bc9dc, before the rc4 tag): the vault, the sealed stores and the backup export, nothing typed by hand\", ")
        sb.append("\"note\": \"test Keystore keys and public test words. Never fund them. Lock cost is the smallest the reader accepts, so the tests stay quick. Beside the rc1 contents it holds the address book, the transaction notes, the frozen coins and a scan state with Keep apart records (rsv, out, lap), a held coin and the restore flag.\"},\n")
        sb.append("  \"pin\": ${q(Rc1Fixture.PIN)},\n  \"file_password\": ${q(Rc1Fixture.FILE_PASSWORD)},\n")
        sb.append("  \"throttle\": {\"fails\": ${Rc1Fixture.THROTTLE_FAILS}, \"delay_ms\": ${Rc1Fixture.THROTTLE_DELAY_MS}, \"start\": $NOW, \"boot\": ${q(Rc1Fixture.BOOT)}},\n")
        sb.append("  \"fiat\": {\"code\": \"USD\", \"rate\": \"48.12345678\", \"date\": \"2026-12-05\"},\n")
        sb.append("  \"headers\": {\"network\": \"regtest\", \"tip_height\": ${chain.store.tipHeight}, \"tip_hash\": ${q(Hex.encode(chain.store.tip.hash()))}},\n")
        sb.append("  \"current\": ${q(idA)},\n")
        sb.append("  \"wallets\": [\n")
        sb.append(listOf(idA to PHRASE_12, idB to PHRASE_24, idC to null).joinToString(",\n") { (id, words) ->
            val m = metas.getValue(id)
            "    {\"id\": ${q(id)}, \"name\": ${q(m.name)}, \"level\": ${m.level.number}, \"watch_only\": ${m.watchOnly}, \"xpub\": ${q(m.xpub)}, \"words\": ${if (words == null) "null" else q(words)}, \"word_count\": ${m.wordCount}, \"uses_25th_word\": ${m.uses25thWord}}"
        })
        sb.append("\n  ],\n  \"keystore_keys\": {\n")
        sb.append(rig.keys.keys.toSortedMap().entries.joinToString(",\n") { "    ${q(it.key)}: ${q(Hex.encode(it.value.encoded))}" })
        sb.append("\n  },\n  \"hex_files\": {\n")
        sb.append((binary + ("headers/regtest" to Hex.encode(rig.files.map.getValue("headers/regtest")))).toSortedMap().entries.joinToString(",\n") { "    ${q(it.key)}: ${q(it.value)}" })
        sb.append("\n  },\n  \"files\": {\n")
        sb.append(text.entries.joinToString(",\n") { "    ${q(it.key)}: ${q(it.value)}" })
        sb.append("\n  }\n}\n")
        Rc1Fixture.dir().mkdirs()
        Rc1Fixture.deviceFile(Rc4Fixture.DEVICE).writeText(sb.toString(), Charsets.UTF_8)
        Rc1Fixture.backupFile(Rc4Fixture.BACKUP).writeBytes(backup)
    }
}
