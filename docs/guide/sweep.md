# Sweep a paper key

An old paper wallet holds one private key, printed or written as text and often as a QR code. **Sweep** moves every
proven coin from such a key into your SimplySats wallet in one payment. The key is used once and never saved.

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
   receives, and your wallet's **current receive address** with its seal. Coins listed but not swept are shown with the
   reason (not in a block yet, not proven here, too new, 1 satoshi or less).
7. **Sweep.** The phone builds one payment with all proven coins into your address, signs it, checks the signed bytes,
   and sends it to two different servers.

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
- A sweep uses your current receive address and does not move the address limit. Your words restore the swept coins,
  because they now sit on your own wallet's path.
- A sweep works at every level. At level 2 and 3 your wallet's own keys are not involved: only the paper key signs.
- A test network key is refused with the reason.

## Next

- [Import from SimplyCash](import-from-simplycash.md)
