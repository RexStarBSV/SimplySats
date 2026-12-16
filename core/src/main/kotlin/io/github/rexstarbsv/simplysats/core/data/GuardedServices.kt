// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.data

import io.github.rexstarbsv.simplysats.core.guard.CopyGate
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.send.PaperSignResult
import io.github.rexstarbsv.simplysats.core.send.PaperSpender
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import io.github.rexstarbsv.simplysats.core.sweep.SweepNetwork
import io.github.rexstarbsv.simplysats.core.sweep.SweepSession

/*
 * The service layer's last line against a cloner copy ([CopyGate]): every call that makes a wallet, takes words, signs or
 * sends throws when the gate refuses. The view models ask the same gate first and show a plain message; these throw, so a
 * screen that forgets to ask still fails loud and closed. Reading, watching, backing up and erasing are not wrapped.
 */

class GuardedWallets(private val inner: WalletRepository, private val gate: CopyGate) : WalletRepository by inner {
    override fun beginNew(request: NewWalletRequest): WalletInfo { gate.require(); return inner.beginNew(request) }
    override fun previewRestore(words: List<String>, passphrase: String?): Seal? { gate.require(); return inner.previewRestore(words, passphrase) }
    override fun alreadyHolds(words: List<String>, passphrase: String?): Boolean { gate.require(); return inner.alreadyHolds(words, passphrase) }
    override fun commitRestore(words: List<String>, passphrase: String?, level: ColdLevel): WalletInfo { gate.require(); return inner.commitRestore(words, passphrase, level) }
    override fun beginFromFile(words: List<String>, passphrase: String?, level: ColdLevel, name: String): WalletInfo? { gate.require(); return inner.beginFromFile(words, passphrase, level, name) }
    override fun addSigner(xpub: String, signer: SignerEnrolment, name: String): WalletInfo? { gate.require(); return inner.addSigner(xpub, signer, name) }
    override fun changeLevel(id: String, change: LevelChange, secret: String): LevelChangeResult { gate.require(); return inner.changeLevel(id, change, secret) }
}

class GuardedSend(private val inner: SendPlanner, private val gate: CopyGate) : SendPlanner by inner {
    override fun send(walletId: String, quote: Quote, secret: String, passphrase: String): SendResult { gate.require(); return inner.send(walletId, quote, secret, passphrase) }
    override fun acceptResponse(walletId: String, quote: Quote, response: ByteArray): SendResult { gate.require(); return inner.acceptResponse(walletId, quote, response) }
}

class GuardedPaper(private val inner: PaperSpender, private val gate: CopyGate) : PaperSpender by inner {
    override fun sign(walletId: String, quote: Quote, words: CharArray, passphrase: CharArray): PaperSignResult {
        if (gate.refuses) {
            words.fill('\u0000')
            passphrase.fill('\u0000')
            gate.require()
        }
        return inner.sign(walletId, quote, words, passphrase)
    }

    override fun broadcast(walletId: String): SendResult { gate.require(); return inner.broadcast(walletId) }
}

class GuardedSweepNetwork(private val inner: SweepNetwork, private val gate: CopyGate) : SweepNetwork by inner {
    override fun open(): SweepSession { gate.require(); return inner.open() }
}
