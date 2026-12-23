// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.lock.LockError
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePolicy
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.vault.LevelGate
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VaultTest {
    private val pin = "4829150731"
    private val pass = "correct horse battery"

    private fun VaultRig.ready(secret: String = pin, kind: LockKind = LockKind.PIN): VaultRig {
        assertIs<VaultOutcome.Done<Unit>>(vault.setLock(kind, secret))
        return this
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> VaultOutcome<T>.done(): T {
        if (this !is VaultOutcome.Done<*>) kotlin.test.fail("expected Done, got $this")
        return value as T
    }

    private fun VaultRig.addOne(words: String = PHRASE_24, passphrase: String = "", name: String = "One", secret: String = pin) =
        vault.addWithSeed(vault.newId(), words, passphrase, name, secret).done()

    // ── the lock ────────────────────────────────────────────────────────────────────────────────

    @Test
    fun lockFloorsAreEnforcedWhereTheLockIsMade() {
        val r = VaultRig()
        assertEquals(LockError.PIN_TOO_SHORT, (r.vault.setLock(LockKind.PIN, "12345") as VaultOutcome.Invalid).error)
        assertEquals(LockError.PASSWORD_TOO_SHORT, (r.vault.setLock(LockKind.PASSWORD, "1234567") as VaultOutcome.Invalid).error)
        assertFalse(r.vault.lockIsSet)
        assertNull(r.lock.setSecret(LockKind.PIN, "1357902468"))
        assertTrue(r.lock.isSet)
        assertEquals(LockKind.PIN, r.lock.kind)
    }

    @Test
    fun theLockCanBeSetOnlyOnce() {
        val r = VaultRig().ready()
        assertEquals(VaultOutcome.Refused(Refusal.LOCK_EXISTS), r.vault.setLock(LockKind.PIN, "4281639075"))
        assertIs<VaultOutcome.Done<Unit>>(r.vault.verify(pin))
    }

    @Test
    fun aCorrectSecretOpensAndAWrongOneDoesNot() {
        val r = VaultRig().ready()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.verify(pin))
        assertEquals(VaultOutcome.WrongSecret, r.vault.verify("482916"))
        assertEquals(VaultOutcome.WrongSecret, r.vault.verify(""))
        assertEquals(VaultOutcome.WrongSecret, r.vault.verify(pass))
    }

    @Test
    fun changingThePinOrPasswordKeepsEveryWalletOpenAndTouchesNoWalletFile() {
        val r = VaultRig().ready()
        val a = r.addOne()
        val before = r.files.under("wallets/")
        assertEquals(VaultOutcome.WrongSecret, r.vault.changeLock("000000", LockKind.PASSWORD, pass))
        assertEquals(LockError.PASSWORD_TOO_SHORT, (r.vault.changeLock(pin, LockKind.PASSWORD, "short") as VaultOutcome.Invalid).error)
        assertIs<VaultOutcome.Done<Unit>>(r.vault.changeLock(pin, LockKind.PASSWORD, pass))
        assertEquals(LockKind.PASSWORD, r.vault.lockKind())
        assertEquals(before, r.files.under("wallets/"))
        assertEquals(VaultOutcome.WrongSecret, r.vault.verify(pin))
        assertEquals(PHRASE_24.split(" "), r.vault.reveal(a.id, pass).done())
        assertIs<VaultOutcome.WrongSecret>(r.vault.reveal(a.id, pin))
    }

    @Test
    fun theSecretIsNeverOnDisk() {
        val r = VaultRig().ready(pass, LockKind.PASSWORD)
        r.addOne(secret = pass)
        for ((path, bytes) in r.files.map) {
            val text = String(bytes, Charsets.ISO_8859_1)
            assertFalse(pass in text, path)
        }
    }

    // ── a wrong secret costs time and nothing else ─────────────────────────────────────────────

    @Test
    fun manyWrongSecretsThrottleButNeverWipe() {
        val r = VaultRig().ready()
        val a = r.addOne()
        val filesBefore = r.files.snapshot()
        val keysBefore = r.keys.keys.toMap()
        var throttled = 0
        repeat(40) {
            val out = r.vault.verify("11111$it")
            if (out is VaultOutcome.Throttled) throttled++ else assertEquals(VaultOutcome.WrongSecret, out)
            r.now += 100
        }
        assertTrue(throttled > 0, "delays must have started")
        assertEquals(filesBefore, r.files.snapshot(), "no file may change or go because of wrong secrets")
        assertEquals(keysBefore, r.keys.keys.toMap(), "no key may go because of wrong secrets")
        // far later, the right secret still opens everything
        r.now += 10 * 60 * 1000
        assertIs<VaultOutcome.Done<Unit>>(r.vault.verify(pin))
        assertEquals(PHRASE_24.split(" "), r.vault.reveal(a.id, pin).done())
        assertEquals(0L, ThrottlePolicy.delayMs(1))
    }

    @Test
    fun theDelaysGrowThenTheRightSecretWorksAfterTheWait() {
        val r = VaultRig().ready()
        repeat(4) { assertEquals(VaultOutcome.WrongSecret, r.vault.verify("000000")) }
        assertEquals(1, assertIs<VaultOutcome.Throttled>(r.vault.verify("000000")).waitSeconds)   // the fifth wrong one starts the delay
        val t1 = assertIs<VaultOutcome.Throttled>(r.vault.verify(pin))      // even the right one waits
        assertEquals(1, t1.waitSeconds)
        r.now += 1_000
        assertEquals(2, assertIs<VaultOutcome.Throttled>(r.vault.verify("000000")).waitSeconds)
        val t2 = assertIs<VaultOutcome.Throttled>(r.vault.verify(pin))
        assertEquals(2, t2.waitSeconds)
        r.now += 2_000
        assertIs<VaultOutcome.Done<Unit>>(r.vault.verify(pin))
        // success clears the count
        assertEquals(VaultOutcome.WrongSecret, r.vault.verify("000000"))
        assertEquals(VaultOutcome.WrongSecret, r.vault.verify("000000"))
    }

    @Test
    fun theThrottleSurvivesARestartOfTheApp() {
        val r = VaultRig().ready()
        repeat(5) { r.vault.verify("000000") }
        val again = r.restart()
        assertIs<VaultOutcome.Throttled>(again.vault.verify(pin))
    }

    @Test
    fun everyActionThatTakesASecretIsThrottledTheSame() {
        val r = VaultRig().ready()
        val a = r.addOne()
        repeat(5) { r.vault.verify("000000") }
        assertIs<VaultOutcome.Throttled>(r.vault.reveal(a.id, pin))
        assertIs<VaultOutcome.Throttled>(r.vault.erase(a.id, pin))
        assertIs<VaultOutcome.Throttled>(r.vault.changeLock(pin, LockKind.PIN, "6428135079"))
        assertIs<VaultOutcome.Throttled>(r.vault.setFingerprint(pin, true))
        assertIs<VaultOutcome.Throttled>(r.vault.addWithSeed(r.vault.newId(), PHRASE_12, "", "Two", pin))
        assertNotNull(r.vault.meta(a.id))
    }

    @Test
    fun theAppLockSaysThrottledWithSecondsAndNeverWipes() {
        val r = VaultRig().ready()
        repeat(5) { r.lock.verify("000000") }
        val t = assertIs<UnlockResult.Throttled>(r.lock.verify(pin))
        assertEquals(1, t.waitSeconds)
        assertTrue(r.vault.lockIsSet)
    }

    // ── the words are behind the secret ─────────────────────────────────────────────────────────

    @Test
    fun theWordsComeOutOnlyForTheTypedSecret() {
        val r = VaultRig().ready()
        val a = r.addOne()
        assertEquals(PHRASE_24.split(" "), r.vault.reveal(a.id, pin).done())
        assertEquals(VaultOutcome.WrongSecret, r.vault.reveal(a.id, "000000"))
        assertEquals(VaultOutcome.Refused(Refusal.NOT_FOUND), r.vault.reveal("nope", pin))
    }

    @Test
    fun wordsAreNotInAnyFileInTheClear() {
        val r = VaultRig().ready()
        r.addOne()
        for ((path, bytes) in r.files.map) {
            val text = String(bytes, Charsets.ISO_8859_1)
            for (w in listOf("legal", "winner", "thank", "sausage")) assertFalse(w in text, "$w in $path")
        }
        // one fixed size for the sealed words, whatever the word count
        val b = r.addOne(PHRASE_12, name = "Two")
        val sizes = r.files.map.filterKeys { it.endsWith("seed_state.json") }.values.map { it.size }
        assertEquals(2, sizes.size)
        assertEquals(sizes[0], sizes[1], "12 and 24 words must give files of one size")
        assertNotNull(b)
    }

    @Test
    fun aWalletCannotBeOpenedWithoutItsKeystoreKey() {
        val r = VaultRig().ready()
        val a = r.addOne()
        r.keys.delete(Vault.WALLET_ALIAS_PREFIX + a.id)
        assertEquals(VaultOutcome.Refused(Refusal.KEY_UNAVAILABLE), r.vault.reveal(a.id, pin), "a lost wallet key is said so, not \"not found\"")
        assertTrue(r.vault.list().damagedIds.contains(a.id))
        // a lost key for one wallet leaves the lock and any other wallet alone
        assertIs<VaultOutcome.Done<Unit>>(r.vault.verify(pin))
    }

    @Test
    fun aCopiedWalletFolderWithoutTheKeystoreKeyIsUseless() {
        val r = VaultRig().ready()
        val a = r.addOne()
        val other = VaultRig()
        other.files.map.putAll(r.files.map)      // the files, and not the keys
        assertTrue(other.vault.list().wallets.isEmpty())
        assertEquals(listOf(a.id), other.vault.list().damagedIds)
        assertEquals(VaultOutcome.Refused(Refusal.KEY_UNAVAILABLE), other.vault.verify(pin))
    }

    @Test
    fun theKeystoreKeysAreNotTheOnlyLock() {
        // the files and the keys of the phone, but not the PIN: nothing opens
        val r = VaultRig().ready()
        val a = r.addOne()
        val thief = r.restart()
        assertEquals(VaultOutcome.WrongSecret, thief.vault.reveal(a.id, "000000"))
        assertEquals(VaultOutcome.WrongSecret, thief.vault.reveal(a.id, "123456"))
    }

    // ── 25th word ───────────────────────────────────────────────────────────────────────────────

    @Test
    fun theTwentyFifthWordIsNeverOnDiskInAnyForm() {
        val word = "Zebra-Umbrella-25th-Ünï"
        val r = VaultRig().ready()
        val a = r.addOne(passphrase = word)
        assertTrue(a.uses25thWord)

        val needles = listOf(
            word, word.lowercase(), java.text.Normalizer.normalize(word, java.text.Normalizer.Form.NFKD),
        ).map { it.toByteArray(Charsets.UTF_8) } + listOf(
            Hex.encode(word.toByteArray(Charsets.UTF_8)).toByteArray(), Base64Std.encode(word.toByteArray(Charsets.UTF_8)).toByteArray(),
        )
        fun scan(label: String, bytes: ByteArray) {
            for (n in needles) assertFalse(indexOf(bytes, n) >= 0, "25th word found in $label")
        }
        // 1. every stored byte
        for ((path, bytes) in r.files.map) scan(path, bytes)
        // 2. every layer of every file once it is opened: the words, and the metadata
        val words = r.vault.reveal(a.id, pin).done().joinToString(" ")
        scan("revealed words", words.toByteArray())
        scan("xpub text", a.xpub.toByteArray())
        val meta = r.vault.meta(a.id)!!
        scan("meta", (meta.name + meta.xpub + Hex.encode(meta.accountPub)).toByteArray())
        // 3. the one bit that is kept
        assertTrue(meta.uses25thWord)
        assertFalse(r.vault.meta(r.addOne(PHRASE_12, name = "No word").id)!!.uses25thWord)
    }

    @Test
    fun theTwentyFifthWordIsAskedEveryTimeAndATypoSignsNothing() {
        val r = VaultRig().ready()
        val a = r.addOne(passphrase = "river")
        var ran = false
        val bad = r.vault.withAccount(a.id, pin, "rivet") { ran = true }
        assertEquals(VaultOutcome.Refused(Refusal.WRONG_25TH_WORD), bad)
        assertFalse(ran, "nothing may run with a wrong 25th word")
        assertEquals(VaultOutcome.Refused(Refusal.WRONG_25TH_WORD), r.vault.withAccount(a.id, pin, "") { ran = true })
        assertFalse(ran)
        val xpub = r.vault.withAccount(a.id, pin, "river") { it.xpub() }.done()
        assertEquals(a.xpub, xpub)
    }

    @Test
    fun theGateComparesTheAccountKeyWithTheStoredWallet() {
        val r = VaultRig().ready()
        val a = r.addOne(passphrase = "river")
        assertTrue(r.vault.wordsMatch(a.id, PHRASE_24, "river"))
        assertFalse(r.vault.wordsMatch(a.id, PHRASE_24, "rivet"))
        assertFalse(r.vault.wordsMatch(a.id, PHRASE_24, ""))
        assertFalse(r.vault.wordsMatch(a.id, PHRASE_12, "river"))
        // one wrong word, two swapped words
        val w = PHRASE_24.split(" ").toMutableList()
        val swapped = w.toMutableList().also { val t = it[0]; it[0] = it[1]; it[1] = t }
        assertFalse(r.vault.wordsMatch(a.id, swapped.joinToString(" "), "river"))
        w[3] = "zoo"
        assertFalse(r.vault.wordsMatch(a.id, w.joinToString(" "), "river"))
    }

    @Test
    fun theAccountIsAtTheFixedPath() {
        val r = VaultRig().ready()
        val a = r.addOne(PHRASE_12)
        assertEquals(Keygen.account(PHRASE_12).xpub(), a.xpub)
        assertContentEquals(Keygen.account(PHRASE_12).pubKey, a.accountPub)
        assertEquals("m/44'/0'/0'", Keygen.PATH)
    }

    // ── level gating ────────────────────────────────────────────────────────────────────────────

    @Test
    fun levelOneIsRefusedBeforeAndroid11AndOpenFromIt() {
        assertFalse(LevelGate.mayHoldKeys(24))
        assertFalse(LevelGate.mayHoldKeys(29))
        assertTrue(LevelGate.mayHoldKeys(30))
        assertTrue(LevelGate.mayHoldKeys(34))
        assertEquals(30, LevelGate.MIN_SDK_FOR_KEYS)
        for (sdk in listOf(24, 25, 26, 28, 29)) {
            val r = VaultRig(sdk = sdk).ready()
            val out = r.vault.addWithSeed(r.vault.newId(), PHRASE_24, "", "No", pin)
            assertEquals(VaultOutcome.Refused(Refusal.NEEDS_NEWER_ANDROID), out, "API $sdk")
            assertTrue(r.files.map.keys.none { it.startsWith("wallets/") }, "nothing may be written on API $sdk")
            assertTrue(r.keys.keys.keys.none { it.startsWith(Vault.WALLET_ALIAS_PREFIX) })
        }
        for (sdk in listOf(30, 31, 33, 34, 35)) {
            val r = VaultRig(sdk = sdk).ready()
            val out = r.vault.addWithSeed(r.vault.newId(), PHRASE_24, "", "Yes", pin)
            assertIs<VaultOutcome.Done<*>>(out, "API $sdk")
        }
    }

    @Test
    fun levelsTwoAndThreeStayOpenOnTheOldestPhones() {
        for (sdk in listOf(24, 29)) {
            val r = VaultRig(sdk = sdk).ready()
            assertTrue(LevelGate.allows(ColdLevel.TWO, sdk))
            assertTrue(LevelGate.allows(ColdLevel.THREE, sdk))
            assertFalse(LevelGate.allows(ColdLevel.ONE, sdk))
            val two = r.vault.addWithoutSeed(r.vault.newId(), PHRASE_12, "", "Paper").done()
            assertEquals(ColdLevel.TWO, two.level)
            val xpub = Keygen.account(PHRASE_24).xpub()
            val watch = r.vault.addWatch(r.vault.newId(), xpub, "Watch").done()
            assertTrue(watch.watchOnly)
            assertEquals(ColdLevel.THREE, watch.level)
        }
    }

    @Test
    fun aLevelTwoWalletKeepsNoSeedAtAll() {
        val r = VaultRig().ready()
        val two = r.vault.addWithoutSeed(r.vault.newId(), PHRASE_12, "", "Paper").done()
        assertTrue(r.files.map.keys.none { it.endsWith("seed_state.json") })
        assertEquals(VaultOutcome.Refused(Refusal.NOT_LEVEL_ONE), r.vault.reveal(two.id, pin))
        for (bytes in r.files.map.values) assertFalse("abandon" in String(bytes, Charsets.ISO_8859_1))
    }

    @Test
    fun watchOnlyTakesOnlyAnAccountXpub() {
        val r = VaultRig().ready()
        val acct = Keygen.account(PHRASE_12)
        assertEquals(VaultOutcome.Refused(Refusal.BAD_XPUB), r.vault.addWatch(r.vault.newId(), "nope", "x"))
        assertEquals(VaultOutcome.Refused(Refusal.BAD_XPUB), r.vault.addWatch(r.vault.newId(), acct.xprv(), "x"))
        val master = Bip32.fromSeed(Bip39.seed(PHRASE_12))
        assertEquals(VaultOutcome.Refused(Refusal.BAD_XPUB), r.vault.addWatch(r.vault.newId(), master.xpub(), "x"))
        assertIs<VaultOutcome.Done<*>>(r.vault.addWatch(r.vault.newId(), acct.xpub(), "x"))
        assertEquals(VaultOutcome.Refused(Refusal.DUPLICATE), r.vault.addWatch(r.vault.newId(), acct.xpub(), "again"))
    }

    // ── several wallets ─────────────────────────────────────────────────────────────────────────

    @Test
    fun walletsAreIsolatedOnAddRenameAndErase() {
        val r = VaultRig().ready()
        val a = r.addOne(PHRASE_24, name = "A")
        val aFiles = r.files.under("wallets/${a.id}/")
        val keyA = r.keys.get(Vault.WALLET_ALIAS_PREFIX + a.id)!!.encoded.toList()
        assertEquals(2, aFiles.size)
        val b = r.addOne(PHRASE_12, name = "B")
        // adding B touched nothing of A
        assertEquals(aFiles, r.files.under("wallets/${a.id}/"))
        assertEquals(keyA, r.keys.get(Vault.WALLET_ALIAS_PREFIX + a.id)!!.encoded.toList())

        // renaming A touches only A's metadata file
        val bBefore = r.files.under("wallets/${b.id}/")
        val aSeedBefore = r.files.under("wallets/${a.id}/seed_state.json")
        assertEquals("A2", r.vault.rename(a.id, "A2").done().name)
        assertEquals(bBefore, r.files.under("wallets/${b.id}/"))
        assertEquals(aSeedBefore, r.files.under("wallets/${a.id}/seed_state.json"))
        assertEquals(keyA, r.keys.get(Vault.WALLET_ALIAS_PREFIX + a.id)!!.encoded.toList())
        assertEquals("B", r.vault.meta(b.id)!!.name)

        // erasing A removes A's folder and key and nothing of B's
        val lockBefore = r.files.under("lock.json")
        assertIs<VaultOutcome.Done<Unit>>(r.vault.erase(a.id, pin))
        assertTrue(r.files.under("wallets/${a.id}/").isEmpty())
        assertNull(r.keys.get(Vault.WALLET_ALIAS_PREFIX + a.id))
        assertEquals(bBefore, r.files.under("wallets/${b.id}/"))
        assertNotNull(r.keys.get(Vault.WALLET_ALIAS_PREFIX + b.id))
        assertEquals(lockBefore, r.files.under("lock.json"))
        assertEquals(PHRASE_12.split(" "), r.vault.reveal(b.id, pin).done())
        assertEquals(listOf(b.id), r.vault.list().wallets.map { it.id })
    }

    @Test
    fun eachWalletHasItsOwnKeyAndItsOwnWrappedDataKey() {
        val r = VaultRig().ready()
        val a = r.addOne(PHRASE_24)
        val b = r.addOne(PHRASE_12)
        assertTrue(
            r.keys.get(Vault.WALLET_ALIAS_PREFIX + a.id)!!.encoded.toList() !=
                r.keys.get(Vault.WALLET_ALIAS_PREFIX + b.id)!!.encoded.toList(),
        )
        val sa = String(r.files.read("wallets/${a.id}/seed_state.json")!!)
        val sb = String(r.files.read("wallets/${b.id}/seed_state.json")!!)
        fun field(s: String, k: String) = Regex("\"$k\":\"([0-9a-f]+)\"").find(s)!!.groupValues[1]
        assertTrue(field(sa, "wrappedDek") != field(sb, "wrappedDek"))
        assertTrue(field(sa, "pwSalt") != field(sb, "pwSalt"))
        assertTrue(field(sa, "seedIv") != field(sb, "seedIv"))
        // a wallet's envelope cannot be moved into another wallet's folder
        r.files.map["wallets/${b.id}/wallet.json"] = r.files.map.getValue("wallets/${a.id}/wallet.json")
        assertEquals(listOf(a.id), r.vault.list().wallets.map { it.id })
        assertEquals(listOf(b.id), r.vault.list().damagedIds)
    }

    @Test
    fun theSameWalletCannotBeAddedTwice() {
        val r = VaultRig().ready()
        r.addOne(PHRASE_24, name = "A")
        assertEquals(VaultOutcome.Refused(Refusal.DUPLICATE), r.vault.addWithSeed(r.vault.newId(), PHRASE_24, "", "Again", pin))
        // the same words with a 25th word are another wallet
        assertIs<VaultOutcome.Done<*>>(r.vault.addWithSeed(r.vault.newId(), PHRASE_24, "river", "With word", pin))
        assertEquals(2, r.vault.list().wallets.size)
    }

    @Test
    fun aFailedAddLeavesNothingBehind() {
        val r = VaultRig().ready()
        val files = r.files.snapshot()
        val keys = r.keys.keys.keys.toSet()
        assertEquals(VaultOutcome.WrongSecret, r.vault.addWithSeed(r.vault.newId(), PHRASE_24, "", "x", "000000"))
        assertEquals(VaultOutcome.Refused(Refusal.BAD_WORDS), r.vault.addWithSeed(r.vault.newId(), "not words", "", "x", pin))
        assertEquals(VaultOutcome.Refused(Refusal.BAD_NAME), r.vault.addWithSeed(r.vault.newId(), PHRASE_24, "", "  ", pin))
        assertEquals(files, r.files.snapshot())
        assertEquals(keys, r.keys.keys.keys.toSet())
    }

    @Test
    fun eraseAlwaysNeedsTheTypedSecret() {
        val r = VaultRig().ready()
        val a = r.addOne()
        val w = r.vault.addWatch(r.vault.newId(), Keygen.account(PHRASE_12).xpub(), "Watch").done()
        for (id in listOf(a.id, w.id)) {
            assertEquals(VaultOutcome.WrongSecret, r.vault.erase(id, "000000"))
            assertNotNull(r.vault.meta(id))
        }
        assertEquals(VaultOutcome.Refused(Refusal.NOT_FOUND), r.vault.erase("missing", pin))
        assertIs<VaultOutcome.Done<Unit>>(r.vault.erase(w.id, pin))
        assertNull(r.vault.meta(w.id))
    }

    @Test
    fun theCurrentWalletIsRemembered() {
        val r = VaultRig().ready()
        val a = r.addOne(PHRASE_24)
        val b = r.addOne(PHRASE_12)
        r.vault.setCurrentId(b.id)
        assertEquals(b.id, r.restart().vault.currentId())
        assertIs<VaultOutcome.Done<Unit>>(r.vault.erase(b.id, pin))
        assertNull(r.vault.currentId())
        assertEquals(a.id, r.vault.list().wallets.single().id)
    }

    // ── formats are checked, never guessed ──────────────────────────────────────────────────────

    @Test
    fun aFileOfAnUnknownVersionIsRefusedAndLeftAlone() {
        val r = VaultRig().ready()
        val a = r.addOne()
        val lock = String(r.files.read("lock.json")!!)
        r.files.map["lock.json"] = lock.replace("\"v\":2", "\"v\":3").toByteArray()
        assertEquals(VaultOutcome.Refused(Refusal.NEWER_FORMAT), r.vault.verify(pin))
        assertEquals(lock.replace("\"v\":2", "\"v\":3"), String(r.files.read("lock.json")!!))
        r.files.map["lock.json"] = lock.toByteArray()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.verify(pin))

        val meta = String(r.files.read("wallets/${a.id}/wallet.json")!!)
        r.files.map["wallets/${a.id}/wallet.json"] = meta.replace("\"v\":2", "\"v\":3").toByteArray()
        assertEquals(listOf(a.id), r.vault.list().damagedIds)
        assertTrue(r.vault.list().wallets.isEmpty())

        r.files.map["wallets/${a.id}/wallet.json"] = meta.toByteArray()
        val seed = String(r.files.read("wallets/${a.id}/seed_state.json")!!)
        r.files.map["wallets/${a.id}/seed_state.json"] = seed.replace("\"v\":2", "\"v\":3").toByteArray()
        assertEquals(VaultOutcome.Refused(Refusal.NEWER_FORMAT), r.vault.reveal(a.id, pin))
        r.files.map["wallets/${a.id}/seed_state.json"] = seed.toByteArray()
        assertEquals(PHRASE_24.split(" "), r.vault.reveal(a.id, pin).done())
    }

    @Test
    fun aTamperedKdfCostIsRefusedBeforeAnyWork() {
        val r = VaultRig().ready()
        val lock = String(r.files.read("lock.json")!!)
        val huge = Regex("\"mem\":\\d+").replace(lock, "\"mem\":2000000000")
        r.files.map["lock.json"] = huge.toByteArray()
        assertEquals(VaultOutcome.Refused(Refusal.DAMAGED), r.vault.verify(pin))
        val tiny = Regex("\"mem\":\\d+").replace(lock, "\"mem\":8")
        r.files.map["lock.json"] = tiny.toByteArray()
        assertEquals(VaultOutcome.Refused(Refusal.DAMAGED), r.vault.verify(pin))
    }

    @Test
    fun aTamperedLockIsDamageAndNeverAWrongSecret() {
        val r = VaultRig().ready()
        val lock = String(r.files.read("lock.json")!!)
        r.files.map["lock.json"] = Regex("\"salt\":\"([0-9a-f]{2})").replace(lock) { m ->
            "\"salt\":\"" + (if (m.groupValues[1] == "00") "01" else "00")
        }.toByteArray()
        repeat(6) { assertEquals(VaultOutcome.Refused(Refusal.DAMAGED), r.vault.verify(pin)) }
        assertEquals(0, r.throttleStore.fails(), "damage is not a wrong try and starts no wait")
        assertEquals(io.github.rexstarbsv.simplysats.core.vault.LockHealth.CANNOT_OPEN, r.vault.lockHealth())
    }
}

private fun indexOf(hay: ByteArray, needle: ByteArray): Int {
    outer@ for (i in 0..hay.size - needle.size) {
        for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
        return i
    }
    return -1
}
