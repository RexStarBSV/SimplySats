// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendPlanner
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.send.PaperSignResult
import io.github.rexstarbsv.simplysats.core.send.PaperSpender
import java.util.concurrent.CountDownLatch

/**
 * The fixture planner with answers a gallery entry can script: what [prepare] and [send] say, and whether they hang (so the
 * working states stay on screen). Debug only; nothing here signs or sends.
 */
class GallerySend(private val inner: SendPlanner) : SendPlanner by inner {
    @Volatile var prepared: Prepared? = null
    @Volatile var result: SendResult? = null
    @Volatile var hangPrepare = false
    @Volatile var hangSend = false

    private val forever = CountDownLatch(1)

    override fun prepare(walletId: String, address: String, sats: Long?, feePerKb: Long): Prepared {
        if (hangPrepare) forever.await()
        return prepared ?: inner.prepare(walletId, address, sats, feePerKb)
    }

    override fun preparePayMail(walletId: String, handle: String, sats: Long, direct: Boolean, feePerKb: Long): Prepared {
        if (hangPrepare) forever.await()
        return prepared ?: inner.preparePayMail(walletId, handle, sats, direct, feePerKb)
    }

    override fun send(walletId: String, quote: Quote, secret: String, passphrase: String): SendResult {
        if (hangSend) forever.await()
        return result ?: inner.send(walletId, quote, secret, passphrase)
    }

    /** Level 3: the frames of the request on screen, and what the signer's answer ends in. */
    @Volatile var frames: List<String>? = null
    @Volatile var answer: SendResult? = null

    override fun requestFrames(quote: Quote): List<String> = frames ?: inner.requestFrames(quote)

    override fun acceptResponse(walletId: String, quote: Quote, response: ByteArray): SendResult {
        if (hangSend) forever.await()
        return answer ?: inner.acceptResponse(walletId, quote, response)
    }
}

/** The level 2 signer, scripted: what signing and sending answer, and whether signing hangs. Debug only; it signs and sends nothing. */
class GalleryPaper : PaperSpender {
    @Volatile var signResult: PaperSignResult = PaperSignResult.Signed("ab".repeat(32))
    @Volatile var sendResult: SendResult = SendResult.Sent("ab".repeat(32), judged = true)
    @Volatile var hang = false
    @Volatile private var held = false
    private val forever = CountDownLatch(1)

    override fun sign(walletId: String, quote: Quote, words: CharArray, passphrase: CharArray): PaperSignResult {
        words.fill('\u0000')
        passphrase.fill('\u0000')
        if (hang) forever.await()
        held = signResult is PaperSignResult.Signed
        return signResult
    }

    override fun hasSigned(walletId: String) = held
    override fun broadcast(walletId: String): SendResult = sendResult.also { held = false }
    override fun discard(walletId: String) { held = false }
}
