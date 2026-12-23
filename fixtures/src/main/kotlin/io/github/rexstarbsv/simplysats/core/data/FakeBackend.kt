// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.data

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.ExtendedFormat
import io.github.rexstarbsv.simplysats.core.Secp256k1
import io.github.rexstarbsv.simplysats.core.model.AddressEntry
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.Chain
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.GapStatus
import io.github.rexstarbsv.simplysats.core.model.HistoryRow
import io.github.rexstarbsv.simplysats.core.model.ProofState
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.model.QuoteOutput
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import java.math.BigInteger

/**
 * Fixture data behind every data interface. No keys, no derivation, no network, nothing stored.
 * Addresses and ids are hashes of the wallet fingerprint, so they look real but are not.
 */
class FakeBackend(
    private val seals: SealProvider = InkanSealProvider(),
    private val wordList: SampleWordList = SampleWordList(),
    private val clock: () -> Long = System::currentTimeMillis,
    seededWallets: Int = 0,
    private val lock: AppLock? = null,
    private val external: (() -> List<WalletInfo>)? = null,
) : WalletRepository, BackupGate, BackupSource, AddressBook, HistorySource, SendPlanner, SecretSource {

    private class Entry(
        var info: WalletInfo,
        val words: List<String>?,
        val fingerprint: String,
        val seed: Int,
        var cursor: Int,
        var changeCursor: Int,
        val xpub: String,
        /** The wallet's OWN 25th word, as the real pending record keeps it, for [wordsMatchOwnPassphrase]. */
        val passphrase: String? = null,
    )

    private val b58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private val entries = LinkedHashMap<String, Entry>()
    private var current: String? = null
    private var previous: String? = null
    private var counter = 0
    private var route = RouteState.TOR
    var startOverride: StartResult? = null

    /** Hooks the debug gallery sets to show a state of the scan; tests leave them alone. */
    var balanceOverride: Balance? = null

    /** Stands for a saved history that cannot be read now: no balance, no addresses, no rows, no plan (as the app's scan does). */
    var historyUnavailable = false
    var gapOverride: GapStatus? = null
    var rowStates: ((Int) -> ProofState)? = null

    init {
        repeat(seededWallets) {
            val level = if (it == 1) ColdLevel.TWO else ColdLevel.ONE
            val w = beginNew(NewWalletRequest(level, 24, null, null))
            verify(w.id, entries.getValue(w.id).words!!, null)
        }
    }

    private fun fingerprint(words: List<String>, passphrase: String?) =
        sha256("acct:" + words.joinToString(" ") + "|" + (passphrase ?: "")).hex()

    /** A sample account public key for fixture wallets: a real curve point from a fixture hash, or the key inside a valid xpub. */
    private fun samplePubKey(fp: String, xpub: String?): ByteArray {
        xpub?.let { x -> runCatching { return ExtendedFormat.parseXpub(x).pubKey } }
        val k = BigInteger(1, sha256("sample-account:$fp")).mod(Secp256k1.N.subtract(BigInteger.ONE)).add(BigInteger.ONE)
        return Secp256k1.pubKey(k)
    }

    private fun randomish(text: String, length: Int, prefix: String): String {
        val sb = StringBuilder(prefix)
        var round = 0
        while (sb.length < length) {
            for (b in sha256("$text:$round")) {
                if (sb.length < length) sb.append(b58[(b.toInt() and 0xFF) % b58.length])
            }
            round++
        }
        return sb.toString()
    }

    private fun fixtureAddress(text: String): String =
        Address.p2pkh(Secp256k1.pubKey(BigInteger(1, sha256(text)).mod(Secp256k1.N.subtract(BigInteger.ONE)).add(BigInteger.ONE)), 0x00)

    private fun address(e: Entry, chain: Chain, index: Int) = fixtureAddress("addr:${e.fingerprint}:${chain.index}:$index")

    private fun entry(id: String): Entry = lookup(id) ?: throw NoSuchElementException(id)

    private val fixtureEntries = HashMap<String, Entry>()

    /** A wallet that lives elsewhere (the vault) gets fixture addresses, history and quotes keyed by its seal. */
    private fun lookup(id: String): Entry? = entries[id] ?: fixtureEntries[id]
        ?: external?.invoke()?.firstOrNull { it.id == id }?.let { info ->
            val fp = info.seal.anchor
            Entry(info, null, fp, (sha256(fp)[0].toInt() and 0x3F) + 1, 4, 2, randomish("xpub:$fp", 111, "xpub"))
                .also { fixtureEntries[id] = it }
        }

    private fun create(level: ColdLevel, words: List<String>?, fp: String, passphrase: String?, passed: Boolean, watch: Boolean, xpub: String?): WalletInfo {
        counter++
        val id = "w$counter"
        val info = WalletInfo(
            id = id,
            title = "Wallet $counter",
            level = level,
            seal = seals.wallet(samplePubKey(fp, xpub)),
            watchOnly = watch,
            backupPassed = passed,
            wordCount = words?.size ?: 0,
            hasPassphrase = !passphrase.isNullOrEmpty(),
            createdMillis = clock(),
        )
        val keep = if (level == ColdLevel.ONE || !passed) words else null
        entries[id] = Entry(info, keep, fp, counter, 4, 2, xpub ?: randomish("xpub:$fp", 111, "xpub"), passphrase)
        previous = current
        current = id
        return info
    }

    override fun start(): StartResult {
        startOverride?.let { return it }
        discardUnpassed()
        return if (entries.isEmpty()) StartResult.FirstRun else StartResult.Ready
    }

    override fun wallets(): List<WalletInfo> = entries.values.map { it.info }
    override fun currentId(): String? = current
    override fun selectChecked(id: String, secret: String): UnlockResult { select(id); return UnlockResult.Ok }
    override fun renameChecked(id: String, title: String, secret: String): UnlockResult { rename(id, title); return UnlockResult.Ok }
    override fun select(id: String) { if (id in entries) current = id }
    override fun route(): RouteState = route

    override fun retryRoute() {
        route = if (route == RouteState.NONE) RouteState.TOR_STARTING else RouteState.TOR
    }

    fun setRoute(r: RouteState) { route = r }

    /** The debug gallery shows a level 3 wallet that has a signer. */
    fun markSigner(id: String) { entries[id]?.let { it.info = it.info.copy(signer = true) } }

    override fun beginNew(request: NewWalletRequest): WalletInfo {
        if (request.diceOnly) {
            require(io.github.rexstarbsv.simplysats.core.DiceEntropy.cleanRolls(request.diceEntropy.orEmpty()).length >=
                io.github.rexstarbsv.simplysats.core.DiceOnly.minRolls(request.wordCount)) { "too few rolls" }
        }
        val dice = request.diceEntropy?.let { sha256(it)[0].toInt() and 0xFF } ?: 0
        val seed = counter * 7 + 3 + dice
        val words = (0 until request.wordCount).map { wordList.wordAt(seed + it * 13) }
        return create(request.level, words, fingerprint(words, request.passphrase), request.passphrase, false, false, null)
    }

    override fun previewRestore(words: List<String>, passphrase: String?): Seal? =
        seals.wallet(samplePubKey(fingerprint(words.map { it.trim().lowercase() }, passphrase), null))

    /** The fixture holds no wallets of its own to clash with, so a restore here is never a duplicate. */
    override fun alreadyHolds(words: List<String>, passphrase: String?): Boolean = false

    override fun commitRestore(words: List<String>, passphrase: String?, level: ColdLevel): WalletInfo {
        val clean = words.map { it.trim().lowercase() }
        return create(level, clean, fingerprint(clean, passphrase), passphrase, true, false, null)
    }

    override fun beginFromFile(words: List<String>, passphrase: String?, level: ColdLevel, name: String): WalletInfo? {
        val clean = words.map { it.trim().lowercase() }
        val w = create(level, clean, fingerprint(clean, passphrase), passphrase, false, false, null)
        rename(w.id, name)
        return entries.getValue(w.id).info
    }

    override fun addWatch(xpub: String): WalletInfo? {
        val t = xpub.trim()
        if (!t.startsWith("xpub") || t.length < 20 || !t.all { it in b58 }) return null
        return create(ColdLevel.THREE, null, t, null, true, true, t)
    }

    override fun addLevelTwo(xpub: String, wordCount: Int, usesPassphrase: Boolean): WalletInfo? {
        val t = xpub.trim()
        if (wordCount !in setOf(12, 15, 18, 21, 24) || !t.startsWith("xpub") || t.length < 20 || !t.all { it in b58 }) return null
        val w = create(ColdLevel.TWO, null, t, null, true, false, t)
        val e = entries.getValue(w.id)
        e.info = e.info.copy(wordCount = wordCount, hasPassphrase = usesPassphrase)
        return e.info
    }

    override fun rename(id: String, title: String) {
        val e = entries[id] ?: return
        if (title.isNotBlank()) e.info = e.info.copy(title = title.trim())
    }

    override fun mayHoldKeys(): Boolean = true

    override fun commit(id: String, secret: String?): CommitResult {
        val e = entries[id] ?: return CommitResult.Failed
        if (!e.info.backupPassed) return CommitResult.Failed
        if (e.info.level == ColdLevel.ONE && lock != null) {
            when (val r = lock.verify(secret.orEmpty())) {
                UnlockResult.Ok -> {
                    val kind = lock.kind
                    if (kind != null && !io.github.rexstarbsv.simplysats.core.lock.LockRules.meets(kind, secret.orEmpty())) {
                        return CommitResult.LockTooWeak
                    }
                }
                UnlockResult.Wrong -> return CommitResult.WrongSecret
                is UnlockResult.Throttled -> return CommitResult.Throttled(r.waitSeconds)
                is UnlockResult.CannotOpen -> return CommitResult.CannotOpen(r.problem)
                UnlockResult.NotVerified -> return CommitResult.Failed
            }
        }
        return CommitResult.Saved(e.info)
    }

    override fun erase(id: String, secret: String): UnlockResult {
        val r = lock?.verify(secret) ?: UnlockResult.Ok
        if (r != UnlockResult.Ok) return r
        entries.remove(id)
        if (current == id) current = entries.keys.firstOrNull()
        return UnlockResult.Ok
    }

    override fun reveal(walletId: String, secret: String): RevealResult {
        val l = lock ?: return RevealResult.Unavailable
        return when (val r = l.verify(secret)) {
            UnlockResult.Ok -> entries[walletId]?.takeIf { it.info.level == ColdLevel.ONE }?.words
                ?.let { RevealResult.Words(it) } ?: RevealResult.Unavailable
            UnlockResult.Wrong -> RevealResult.Wrong
            is UnlockResult.Throttled -> RevealResult.Throttled(r.waitSeconds)
            is UnlockResult.CannotOpen -> RevealResult.CannotOpen(r.problem)
            UnlockResult.NotVerified -> RevealResult.Unavailable
        }
    }

    override fun discardUnpassed() {
        val drop = entries.values.filter { !it.info.backupPassed }.map { it.info.id }
        drop.forEach { entries.remove(it) }
        if (current in drop) current = previous?.takeIf { it in entries } ?: entries.keys.firstOrNull()
    }

    override fun verify(walletId: String, words: List<String>, passphrase: String?): Boolean {
        val e = entries[walletId] ?: return false
        val typed = words.map { it.trim().lowercase() }
        if (fingerprint(typed, passphrase) != e.fingerprint) return false
        e.info = e.info.copy(backupPassed = true)
        return true
    }

    /** The typed words judged with the wallet's own 25th word, so a wrong 25th word is not called wrong words. */
    override fun wordsMatchOwnPassphrase(walletId: String, words: List<String>): Boolean {
        val e = entries[walletId] ?: return false
        return fingerprint(words.map { it.trim().lowercase() }, e.passphrase) == e.fingerprint
    }

    override fun words(walletId: String): List<String>? {
        val e = entries[walletId] ?: return null
        return if (e.info.level == ColdLevel.ONE || !e.info.backupPassed) e.words else null
    }

    override fun pathLine(walletId: String): String = "m/44'/0'/0'"

    override fun list(walletId: String, chain: Chain): List<AddressEntry> {
        if (historyUnavailable) return emptyList()
        val e = entry(walletId)
        val cursor = if (chain == Chain.RECEIVE) e.cursor else e.changeCursor
        val last = if (chain == Chain.RECEIVE) cursor + 4 else cursor + 3
        return (0..last).map { i ->
            val (state, balance) = when {
                i > cursor || i >= (if (chain == Chain.RECEIVE) 4 else 2) -> ProofState.UNUSED to 0L
                chain == Chain.RECEIVE && i == 0 -> ProofState.PROVEN to 0L
                chain == Chain.RECEIVE && i == 1 -> ProofState.PROVEN to 5_000_000L + e.seed * 1000L
                chain == Chain.RECEIVE && i == 2 -> ProofState.REPORTED to 180_000L
                chain == Chain.RECEIVE -> ProofState.PROVEN to 7_345_678L
                i == 0 -> ProofState.PROVEN to 0L
                else -> ProofState.PROVEN to 1_200_000L
            }
            val a = address(e, chain, i)
            AddressEntry(chain, i, a, state, balance, seals.address(a), i > cursor)
        }
    }

    override fun receiveAddress(walletId: String): AddressEntry? {
        val e = lookup(walletId) ?: return null
        if (!e.info.backupPassed || historyUnavailable || gapOverride?.waiting == true) return null
        return list(walletId, Chain.RECEIVE).first { it.index == e.cursor }
    }

    override fun gap(walletId: String): GapStatus {
        gapOverride?.let { return it }
        val e = entry(walletId)
        val out = e.cursor - 3
        val limit = io.github.rexstarbsv.simplysats.core.Keygen.GAP_LIMIT
        return GapStatus(out, limit - out, limit, warn = out >= io.github.rexstarbsv.simplysats.core.ledger.ReceiveGuard.WARN_AT && out < limit)
    }

    override fun nextAddress(walletId: String): AddressEntry? {
        val e = lookup(walletId) ?: return null
        if (!e.info.backupPassed || historyUnavailable || gap(walletId).remaining <= 0) return null
        e.cursor++
        return receiveAddress(walletId)
    }

    override fun outstanding(walletId: String): List<AddressEntry> {
        val e = lookup(walletId) ?: return emptyList()
        if (gapOverride?.stopped == true) {
            return (0 until io.github.rexstarbsv.simplysats.core.Keygen.GAP_LIMIT).map { i ->
                val a = address(e, Chain.RECEIVE, i)
                AddressEntry(Chain.RECEIVE, i, a, ProofState.UNUSED, 0L, seals.address(a), false)
            }
        }
        val from = maxOf(0, e.cursor - gap(walletId).unusedOut + 1)
        return list(walletId, Chain.RECEIVE).filter { it.index in from..e.cursor }
    }

    override fun xpub(walletId: String): String = entry(walletId).xpub

    fun accountXprv(walletId: String): String? {
        val e = entry(walletId)
        return if (e.info.holdsWords) randomish("xprv:${e.fingerprint}", 111, "xprv") else null
    }

    override fun available(walletId: String): Boolean = entries[walletId]?.let { it.info.holdsWords && it.words != null } == true

    override fun open(walletId: String, secret: String, passphrase: String): SecretOutcome {
        if (!available(walletId)) return SecretOutcome.Unavailable
        val l = lock ?: return SecretOutcome.Unavailable
        when (val r = l.verify(secret)) {
            UnlockResult.Ok -> Unit
            UnlockResult.Wrong -> return SecretOutcome.Wrong
            is UnlockResult.Throttled -> return SecretOutcome.Throttled(r.waitSeconds)
            is UnlockResult.CannotOpen -> return SecretOutcome.CannotOpen(r.problem)
            UnlockResult.NotVerified -> return SecretOutcome.Unavailable
        }
        val e = entry(walletId)
        val words = e.words ?: return SecretOutcome.Unavailable
        if (fingerprint(words, passphrase.ifEmpty { null }) != e.fingerprint) return SecretOutcome.WrongPassphrase
        return SecretOutcome.Opened(OpenedSecrets(words.joinToString(" ").toCharArray(), accountXprv(walletId)!!.toCharArray()))
    }

    override fun balance(id: String): Balance? {
        if (historyUnavailable) return null
        balanceOverride?.let { return it }
        val all = Chain.values().flatMap { list(id, it) }
        return Balance(
            all.filter { it.state == ProofState.PROVEN }.sumOf { it.balance },
            all.filter { it.state == ProofState.REPORTED }.sumOf { it.balance },
        )
    }

    override fun page(walletId: String, offset: Int, limit: Int): List<HistoryRow> {
        if (historyUnavailable) return emptyList()
        val e = entry(walletId)
        val now = clock()
        return (offset until minOf(offset + limit, 45)).map { i ->
            val magnitude = 150_000L + 31_337L * i
            HistoryRow(
                txid = sha256("tx:${e.fingerprint}:$i").hex(),
                timeMillis = now - 20 * 60_000L - i * 41L * 3_600_000L,
                delta = if (i % 3 == 1) -magnitude else magnitude,
                state = rowStates?.invoke(i) ?: if (i < 2) ProofState.REPORTED else ProofState.PROVEN,
                height = if (i < 2) null else 850_000 - i * 140,
                seen = i >= 2,
            )
        }
    }

    private fun feeWithChange() = 113L
    private fun feeNoChange() = 96L

    /** Fixtures: `@invalid.test` is no PayMail host, `@tor.test` turns Tor away, `@script.test` gives an output that is not an address, `@basic.test` offers only the basic destination (the host is not told). */
    override fun preparePayMail(walletId: String, handle: String, sats: Long, direct: Boolean, feePerKb: Long): Prepared {
        if (historyUnavailable) return Prepared.HistoryUnavailable
        if (handle.endsWith("@invalid.test")) return Prepared.PayMailRefused(io.github.rexstarbsv.simplysats.core.paymail.PayMailProblem.NOT_PAYMAIL)
        if (handle.endsWith("@tor.test") && !direct) return Prepared.PayMailTorRefused
        val ready = prepare(walletId, fixtureAddress("paymail:$handle"), sats, feePerKb) as? Prepared.Ready ?: return prepare(walletId, fixtureAddress("paymail:$handle"), sats, feePerKb)
        val q = ready.quote
        val outputs = if (handle.endsWith("@script.test")) {
            q.outputs.map { QuoteOutput("", it.sats, null, "6a0b68656c6c6f20776f726c64") }
        } else q.outputs
        return Prepared.Ready(q.copy(outputs = outputs, payMail = handle, hostNotTold = handle.endsWith("@basic.test")))
    }

    override fun maxSendable(walletId: String, feePerKb: Long): Long = maxOf(0L, (balance(walletId)?.proven ?: 0L) - feeNoChange())

    override fun prepare(walletId: String, address: String, sats: Long?, feePerKb: Long): Prepared {
        val proven = balance(walletId)?.proven ?: return Prepared.HistoryUnavailable
        val amount = sats ?: maxSendable(walletId, feePerKb)
        if (amount <= 0) return Prepared.Insufficient(proven, sats ?: 0)
        if (amount < io.github.rexstarbsv.simplysats.core.TxBuilder.DUST_SATS) return Prepared.Dust(io.github.rexstarbsv.simplysats.core.TxBuilder.DUST_SATS)
        val dest = QuoteOutput(address, amount, seals.address(address))
        if (amount + feeNoChange() == proven) return Prepared.Ready(Quote(listOf(dest), feeNoChange(), null))
        val change = proven - amount - feeWithChange()
        if (change <= 0) return Prepared.Insufficient(proven, amount)
        val e = entry(walletId)
        val changeAddress = address(e, Chain.CHANGE, e.changeCursor)
        return Prepared.Ready(Quote(listOf(dest), feeWithChange(), QuoteOutput(changeAddress, change, seals.address(changeAddress))))
    }

    override fun requestFrames(quote: Quote): List<String> {
        val body = quote.outputs.joinToString(";") { it.address + "=" + it.sats } +
            "|fee=" + quote.fee + "|change=" + (quote.change?.sats ?: 0) +
            "|inputs=" + sha256(quote.outputs.first().address).hex().repeat(5)
        return io.github.rexstarbsv.simplysats.core.signer.AnimatedQr.frames(body.toByteArray(Charsets.UTF_8), 120)
    }

    override fun acceptResponse(walletId: String, quote: Quote, response: ByteArray): SendResult =
        SendResult.Sent(sha256("sent:${quote.outputs.first().address}:${quote.fee}").hex(), judged = true)

    override fun send(walletId: String, quote: Quote, secret: String, passphrase: String): SendResult {
        if (quote.hostNotTold && !quote.hostNotToldTicked) return SendResult.HostNotToldNotTicked
        // a signer's answer (level 3) carries no secret
        when (val r = if (secret.isEmpty()) UnlockResult.Ok else lock?.verify(secret) ?: UnlockResult.Ok) {
            UnlockResult.Ok -> {}
            UnlockResult.Wrong -> return SendResult.WrongSecret
            is UnlockResult.Throttled -> return SendResult.Throttled(r.waitSeconds)
            is UnlockResult.CannotOpen -> return SendResult.CannotOpen(r.problem)
            UnlockResult.NotVerified -> return SendResult.WrongSecret
        }
        return SendResult.Sent(sha256("sent:${quote.outputs.first().address}:${quote.fee}").hex(), judged = true)
    }

}
