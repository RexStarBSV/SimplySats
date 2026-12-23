# Sweep a paper key

An old paper wallet holds one private key, printed or written as text and often as a QR code. **Sweep** moves every
proven coin from such a key into your SimplySats wallet. The key is used once and never saved.

SimplySats reads:

- **WIF** keys (they start with `5`, `K` or `L` on mainnet), with or without the compression flag;
- **BIP 38** keys, which are locked with a passphrase (they start with `6P`), of both kinds: the plain kind and the
  "EC-multiplied" kind made by some paper wallet generators.

## Steps

1. More > **Sweep**.
2. **Scan with the camera** or type the key. The camera asks for permission when you first use it; you can always type
   instead. You can also press and hold the space below the address on Home and scan the key there: a WIF or BIP 38 key
   opens Sweep with the key filled in. See [Sending](sending.md#scan-from-home).
3. A BIP 38 key asks for its passphrase. Opening it takes a few seconds on purpose. A wrong passphrase says "Wrong
   passphrase. The key itself is not damaged." A key that fails its own check says it is damaged.
4. **Look up.** The app goes online (it asks first) and asks every server it knows about the key's address, over Tor,
   on circuits kept apart from your wallet's own lookups. A WIF key with no compression flag has two addresses, and
   both are looked up.
5. **Every coin is proven** against the phone's headers, as for your own wallet. Only proven coins are swept.
6. **Review:** the paper address(es), the proven amount, "Read by *N* of *M* sources", the fee, what your wallet
   receives, and the **receive address** with its seal. Coins listed but not swept are shown with the reason (not in a
   block yet, not proven here, too new, 1 satoshi or less).
7. **Sweep.** The phone builds the payment, signs it, checks the signed bytes, and sends it to two different servers.

## Keep apart or one payment

A key with a compression flag has one address, and its sweep is one transaction into your current receive address. A WIF
key with no compression flag has two addresses, and when both hold coins the review offers a choice (the same as for
[Import from another wallet](import-from-another-wallet.md#keep-apart-or-one-payment)):

- **Keep apart** (the default): one transaction for each paper address, each to its own unused receive address of your
  wallet (the first is the one Receive shows now, so it may already have been shown to someone), so the two paper
  addresses are not linked on the chain. It pays two fees.
- **One payment**: one transaction with every coin, one output, to your current receive address. It pays one fee.

The review shows the total fee for each choice, the number of transactions, and for each the amount and the address
with its seal. The review shows the whole proven balance the scan found and, on its own line, what the sweep moves.
A group that cannot cover its own fee is not swept in Keep apart and is reported.

If some transactions go and others do not, the screen says which went and, for each one that did not, why: **refused**
(its coins may already have moved, so look at your history and the old addresses before you try again; Send again is not
offered for a refusal, it would only be refused again), **failed the final check** (nothing of it was sent), **sent but
not confirmed** (the answer was lost; Send again sends the same transaction, and a source that has it already ends it) or
**no route** (Send again once the route is back) or **not tried yet** (an earlier transaction is not out, see below). **Send
again** sends only the transactions that did not go, to the same addresses.

Keep apart is always one round: every paper address that can pay its own fee gets its transaction at once. The address of
a transaction that is on its way is held back: the Receive screen shows none of those addresses until they confirm (it says it
is waiting for the sweep to confirm if nothing else is free), and a second sweep started meanwhile is refused for that reason.
The address of a transaction that certainly did not go is let go. The transactions are sent in address order and one is not tried while an earlier one is not out and its
address would lie more than 20 past the nearest used address, so a failure never leaves 20 unused addresses in a row
before a coin and a restore from your words finds every swept coin.

If anything is still at the paper key's addresses when the sweep is done (an address too small for its own fee, or
coins not proven yet), the done screen says how much and at how many addresses, and tells you not to destroy the paper
yet. Sweep again with the same paper when that is ready.

## What to know

- **The paper key was typed into an online phone.** For the BSV it holds, that is acceptable only because the key is emptied at once. Do not
  reuse that paper wallet. The app says so on the review. The sweep moves BSV only: If this key or these words also hold coins of another chain, move those with a wallet for that chain first: after this they are under a key that was typed into an online phone.
- **Keep the paper until this amount shows as Proven in your wallet.** "The sweep was sent" means the servers answered, not
  that the payment is in a block. If the sweep was sent and one server only said it already knew the payment, or only
  one server took it, the app says "Sent, not yet seen" and **Send again** asks again. A server that just refused the
  payment is not believed when it serves the same bytes back.
- "No coins found at this key by *N* of *M* sources." The app never says "this key is empty" on one server's word.
- A server can hide a coin but cannot invent one: whatever a server lists must be proven before it counts. Asking every
  server means a coin hidden by one is found by another.
- Coins too small to pay the fee are refused, with the numbers.
- If the answer to the send is lost: "Sent, not yet seen." The key stays in memory while you stay on the screen, so
  **Send again** can retry the very same payment (it first asks the servers whether two of them already have it). Leaving the
  screen forgets the key.
- A one-payment sweep uses your current receive address and does not move it. A Keep apart sweep, even of one
  transaction, sets aside its receive addresses, and the Receive screen moves on past them, so a second sweep never pays
  the same address. The addresses may reach past the 20-address limit, because every one of them is paid by that sweep
  (the rule is in [Gap rules](../reference/gap-rules.md#sweeps-and-imports)). If nothing went out, the addresses are given
  back, except when the Receive screen has shown an address after them in the meantime: then they stay set aside, which
  costs only gap. Your words restore the swept coins either way, because they sit on your own wallet's path.
- A sweep works at every level. At level 2 and 3 your wallet's own keys are not involved: only the paper key signs.
- A test network key is refused with the reason.

## Next

- [Import from another wallet](import-from-another-wallet.md)
