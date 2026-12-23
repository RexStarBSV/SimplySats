# Sending

Open the menu and tap **Send**. The steps are the same at every level up to the review. What happens after the review
depends on where the keys are.

## Fill in the payment

- **Where the money goes:** a BSV address, a `bitcoin:` link, or a PayMail name such as `name@example.com`. Paste or
  type it. To pay another of your own SimplySats wallets, tap **My wallets** instead: the app works out that wallet's
  next receive address itself, so the address never passes through the clipboard, and the review names the
  destination by its wallet name and seal. The app warns first that paying one of your wallets from another ties the
  two together on the public record, for good.
- **Amount:** in BSV or sats (switch with the unit). Type a point for decimals, for example 0.5. A comma is never a
  decimal point; it is a thousands mark and is taken only when well formed (1,000 or 12,345,678.5). Any other comma
  ("Use a point for decimals, for example 0.5. A comma can only group thousands, as in 1,000.") is refused, so an amount is never misread. **Send max** sends every
  proven coin, minus the fee.
- Only **proven** coins are spent. Reported and immature amounts are never used, and neither are coins of 1 satoshi.
- A payment smaller than 546 satoshis is refused: the network does not carry it.

Tap **Send**. If the app is offline it asks **Go online?** first.

## The review

Before anything is signed, the app:

1. picks the coins and works out the fee;
2. fixes the payment exactly as it will be shown to you;
3. asks a **second, independent server** whether each of those coins is still unspent.

Then the review, **Check this payment**, shows:

- every output: the address you pay, its amount, and its address seal;
- the fee;
- the change coming back to you, with its address seal;
- when the leftover was too small to be a change output, a line saying it goes to the fee;
- the total leaving the wallet.

Compare the address seal with the one the payee shows you, if you can.

### The second-source check

The server that told the phone about a coin cannot be the only one who says it is still unspent. So before you can
sign, another operator is asked about every coin in the payment.

- If it says a coin is spent, or does not know it: **nothing is signed** (at the default minimum of 2 sources; see below for 1). The coin goes back to Reported until a fresh
  check proves it again. You see "A second source says a coin for this payment is already spent, or does not know it."
- If no second server answers: "Cannot check now. ... Nothing was signed." Try again later.

If the minimum number of independent sources is set to 1 and no second source can be reached, the review says
"Checked by one source only", and you tick a box to go on for that one payment. See
[Network](network.md#minimum-independent-sources).

A review is good for 5 minutes at level 1 (30 minutes at levels 2 and 3, so you have time to fetch your paper or your
signer). After that, or if the coins changed, the app asks you to check again.

## Level 1: sign on the phone

After the review, type your PIN or password (and the 25th word, if the wallet has one). The fingerprint is never
enough to spend. Then the phone:

1. signs exactly the coins and outputs you reviewed;
2. compares the signed payment with the review: every output, every amount, the change key, the fee and the coins. Any
   difference stops it, and nothing is sent;
3. checks the signed bytes once more (scripts, signatures, fee caps);
4. sends it to two different operators, each over a fresh Tor circuit, and to your relay bridge if you added one.

## Level 2: spend from paper

The review is the same. Then you turn every radio off, type your words, and the phone signs and forgets them. See
[Spend from paper](spend-from-paper.md).

## Level 3: sign on the offline signer

Level 3 is switched off in this release. The setup choice is shown greyed out. This section documents how it works so it can be audited.

The review is the same. Then **Show the request**: the phone shows the payment as a moving QR code. Your signer scans
it, shows you the real payment, and you approve there. Then **Scan the signer's answer**. The phone checks every
signature against the payment you reviewed before anything is sent. See [Offline signer](offline-signer.md#sending).

## After sending

| You see | What it means | What to do |
|---|---|---|
| **Sent. Not seen by a source yet.** | The payment was handed to the network. It shows in History as Reported until a server reports it. | Nothing. |
| **It may have gone out.** | An answer was lost on the way, or the servers only said they already knew the payment (and the recipient's host did not confirm this exact payment), so it may or may not be on the network. | See below and [My coins are held](held-coins.md). |
| **The network refused this payment, but the source that refused it has seen the signed payment, so it may still go through.** | A node refused it, and it may still be mined. Its coins stay held and count as spent. | Do not pay this again. See [My coins are held](held-coins.md). |
| **The payment could not be sent. Nothing was spent.** | No server took it. | Try again when online. |
| **The phone's own check of the signed payment refused it.** | The final check found a difference. Nothing was sent. | Report it: this should not happen. |

### If it may have gone out

The coins of that payment count as spent until a check settles it, and they are not given up because time passes.
Do **not** send the same payment again: it could pay twice. A refusal by a source that has seen the payment is held the
same way, because the payment can still be mined. The hold ends when a check finds the payment in a block.

Home offers **Release these coins** for this case. Use it only if you are sure the payment never left (for example
the recipient confirms nothing arrived after a long wait). If it did go out and you release the coins, a new payment from
them will be refused or will pay twice. Release frees every held payment of the wallet. The whole story, with what ends a
hold, is in [My coins are held](held-coins.md).

## Paying a PayMail name

SimplySats can **send** to a PayMail name. It has no PayMail name of its own and cannot receive by PayMail.

1. The app asks the name's host, over Tor, where to pay this amount. You must type an amount: Send max is not offered
   for a PayMail name.
2. The review shows: **"Claimed by the host: *name*. The host chose these outputs. The name does not prove who is
   paid."** Then every output the host chose, with its address seal.
3. If the host asks you to pay a script that is not an address, the review shows it as "Not an address" and asks you
   a second time. Pay it only if you trust the host and know why it asks.
4. After signing, the payment goes to the host, and the app also broadcasts it through its own servers, so the
   payment does not depend on the host. (A host that offers only the basic destination is not told: see below.)

Things the host can answer:

| The host answered | What it means |
|---|---|
| **The recipient's host refused this payment and SimplySats did not broadcast it, but the host has seen the signed payment, so it may still go through.** | The coins stay held. Do not pay this again. See [My coins are held](held-coins.md). If it later appears in History, it was paid. |
| **Sent, not confirmed by the recipient's host.** | The payment went out through the wallet's own route, but the host did not confirm it. If the recipient does not see it, show them the transaction id. |
| **The private Tor address (onion) did not answer.** | Nothing was sent. Try again later; an onion host may be offline. |
| **This PayMail domain publishes its host in a way that needs a DNS lookup. SimplySats makes that lookup only through Tor. Turn Tor on and try again.** | Nothing was sent. Turn Tor on (or go back to Tor from the mode that connects without it) and try again. See the next section. |
| **This PayMail domain publishes its host in a way that needs a DNS lookup, and the lookup did not work. Nothing was sent. Try again later.** | Nothing was sent. Neither DNS resolver gave a usable answer. Try again later. |
| **The DNS lookup pointed this PayMail name at a host outside its own domain, or at a port or a name that is not accepted, so it was refused. Nothing was sent.** | Nothing was sent and the host was never contacted. A host named in DNS must be the domain itself or under it, on port 443. If the name is right, ask the recipient for another way to pay. |
| **This PayMail host does not accept connections over Tor.** | The host refused the connection, or answered 403 or 451. A site that only serves a web page is not this: it is reported as not a PayMail address. You can choose **Ask without Tor, this once**. The host then sees your phone's network address, for this one payment only. The next payment goes over Tor again. |

### A PayMail name whose host is published in DNS

Some domains do not serve their PayMail document at their own address. They publish the host in a DNS SRV record
instead: `handcash.io` points to `cloud.handcash.io` that way, and its own address serves a web page.

- SimplySats first asks the domain's own address, as for any PayMail name. Only when that gives no PayMail document (a
  404 or 410, a web page, an answer that is not JSON, an answer over the size limit, or a name Tor cannot resolve) does
  it look up the SRV record `_bsvalias._tcp.<domain>`. A domain that answers with a PayMail document is never looked up.
- The lookup goes only through Tor, by DNS over HTTPS, to `dns.quad9.net` first, then to
  `cloudflare-dns.com`; the second is asked only when the first could not be reached, was too slow, or gave an answer that
  was not valid. A resolver whose reply states no length (Quad9's does not) is read to the end of its connection, within the same size and time limits; a reply cut short is not valid. The system's resolver is never used and nothing goes out on the
  DNS port. With Tor off or in the mode that connects without Tor, no lookup is made and you are told so. A payment asked
  without Tor this once makes no lookup either, and gets the ordinary answer for the domain's own address.
- The host the record names must be the domain itself or a host under it (`cloud.handcash.io` for `handcash.io`), on port
  443, and a plain host name. Every record in the answer is checked first and the choice (lowest priority, then weight) is
  made among those that pass, so the same answer always gives the same result. If none passes (it points elsewhere, to
  another port, or to no service) the lookup is refused: DNS alone
  cannot send a payment to another party's host. Every address that host lists must stay on it or under it.
- The review adds **"PayMail host found through DNS: *cloud.handcash.io*"** beside the destination address and its seal.
  Check the seal against what the recipient shows, as for any PayMail payment.
- Nothing is remembered between payments: each review makes its own lookup.

### A PayMail name on a private Tor address (onion)

A PayMail name can also end in a private Tor address, a v3 onion of 56 letters and digits followed by `.onion`, for
example when a self-hosted wallet serves its PayMail behind a hidden service. Such a host is reached only through Tor.

- The review adds the line **"The host is a private Tor address (onion). The connection to it is its own encrypted
  tunnel through Tor."** The destination address and its seal, and every other check, are those of any PayMail payment.
- The onion is asked over plain http on port 80 first. That is not a clearnet exception: inside Tor the link to an onion
  is encrypted from your phone to the onion service, and it is the only place where plain http is accepted. Every
  address the host lists must name that same onion. A clearnet host is still https only, and a clearnet host that lists
  an http address is refused. Plain http is accepted for a v3 onion because the onion address itself authenticates and
  encrypts the link. This is SimplySats's own rule for PayMail; it is not taken from a published standard.
- Tor is required. With Tor off, or in the mode that connects without Tor, an onion is never asked and nothing falls
  back to the clearnet: "A private Tor address (onion) can be reached only through Tor. Turn Tor on and try again.
  Nothing was sent, and it is never asked without Tor." The "Ask without Tor, this once" choice is never offered for an
  onion.
- An onion that does not answer (offline, too slow, or Tor cannot find it) gives "The private Tor address (onion) did
  not answer. It may be offline, or Tor could not find it. Nothing was sent." It is never reported as a host that
  refuses Tor.
- A redirect from an onion is never followed. The size and time limits are those of any host.

### A host that offers only the basic destination

Some PayMail hosts (simply.cash is one) offer only the basic payment destination and none of the peer-to-peer
capabilities. SimplySats can pay those too, as a fallback: a host that offers the peer-to-peer destination is always
paid the peer-to-peer way, as above.

- The app asks the host once, over Tor like any other PayMail request, for where to pay. What the host
  receives is the alias in the web address and a request body of a placeholder sender handle
  (`anonymous@invalid.invalid`, because the wallet has no PayMail handle) and the time. Nothing about the wallet, and
  no amount or signature. It does not look up a public key or ask the host to verify one.
- The answer is used only if it is one plain address: a standard pay-to-address output (25 bytes), or a mainnet address
  from which the wallet builds that output itself. Any other script, data output, no output, several outputs, a test
  network address, or an answer carrying an amount of its own is refused with "The host's answer is not one plain
  address, so SimplySats will not pay it. Nothing was sent."
- **The host is not told about this payment.** The app makes no hand-over call and builds no BEEF. The wallet pays the
  address as an ordinary payment, with the same coin choice, fee, second-operator check, signing, byte-for-byte check
  and broadcast to two operators as any send. The recipient's wallet can only see it once it reaches the chain.
- The review shows the usual PayMail claim, the address with its seal (compare it with what the recipient shows), and a
  warning card: the host is not told, the recipient's wallet sees it only on the chain, and a wrong or misspelled name
  cannot be undone. **The button that goes on stays disabled until you tick "I understand"** (**Send** on the review at level 1, **Show the request** at level 3, **The radios are off, continue** at level 2). The tick is asked again for every
  such payment and every host, and starts empty on each review.
- At level 3, a signer answer scanned from Home for such a payment first brings back the review and its tick; the frame
  scanned at that moment is not counted, and the answer is scanned again after the tick.
- The "ask without Tor, this once" choice works the same for these hosts.

The app refuses a host that wants to send you elsewhere (another site, not https unless it is the onion's own plain http, too many redirects), that asks for
more than 10 outputs, outputs below 546 satoshis, or outputs that do not add up to exactly your amount.

At level 3, the offline signer cannot check that an address belongs to a PayMail name. Compare the address seal on the
phone with the one on the signer.

## Scan from Home

Press and hold the space below the address on Home to open the camera. The permission is asked only then, and you can
always type instead. What the code is decides what opens:

| The code is | What happens |
|---|---|
| A BSV address, or a `bitcoin:` link with a BSV address (and an optional amount) | Send opens with the address, and the amount of a link, filled in. You still review and confirm everything. |
| A paper key (WIF, or BIP 38) | Sweep opens with the key filled in. See [Sweep a paper key](sweep.md). |
| A frame of a level 3 signer's answer, while a payment waits for it (level 3 switched on only) | Send opens at the signer's answer and counts the frame. Scan the rest of the frames there. See [Offline signer](offline-signer.md#sending). |
| A signer frame, and no payment is waiting | "This is a frame of a signer answer, but no payment is waiting for one. Start the payment first, then scan the answer." Nothing is done. |
| Anything else (a wrong address, a PayMail name, an xpub, a web link) | "This is not a BSV address, a payment link, a paper key or a signer answer. Nothing was done." With level 3 switched off: "This is not a BSV address, a payment link or a paper key. Nothing was done." |

An address is accepted only when its checksum is right. A payment still waits for a signer answer for 30 minutes, and
only while the app has not been closed.

## Fees

SimplySats pays one fixed rate (500 satoshis per 1,000 bytes) and asks no server what the fee should be. A fee above
50 satoshis per byte, or above 0.1 BSV on one payment, is always refused. The review warns when the fee is 10 percent of
the amount or more.

## Next

- [Spend from paper](spend-from-paper.md)
- [Offline signer](offline-signer.md)
- [Spending, exactly](../reference/spending.md) (technical)
