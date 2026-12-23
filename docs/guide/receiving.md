# Receiving

## Your receive address

Home shows your current receive address as a large QR code, with its **address seal** and short code beside it. Give
the QR code or the address to whoever pays you. A BSV address looks like `1LqBGSKuX5yYUonjxT5qGfpUsXKYYWeabA`.

- The address stays the same until it is paid. Then Home moves on to the next one by itself.
- Receiving works offline. The address comes from what is stored on the phone, so you can show it with no network.
- While the restore check of a wallet is still running, no address is shown, and Home says so. This includes a wallet you kept with **Keep the wallet and check later**: it shows no address until that check has completed. Wait for it to finish: it checks addresses in order, and a new address is only safe to give out once every earlier one has been checked. If the check is cancelled, fails or needs two servers that did not answer, Home keeps saying so, with **Check again**, which runs the check once more; an unattended refresh does not repeat it. The address appears as soon as a check completes. While it is held, a backup sheet is made without a receive card, every sweep and every import into it is refused with the same reason, One payment mode included, transfers between your wallets into it are refused too, and New address and the Receive list do not go past the withheld address.
- No address is shown until the wallet has passed its backup check. See
  [Making a wallet](making-a-wallet.md#6-prove-the-backup).

Tap the QR code for:

- **Copy**: copies the address. The copy is marked private and clears from the clipboard after about two minutes, but other apps can read the clipboard until then, so paste it soon.
- **Request an amount**: makes a QR code that also carries an amount. Tick **Receive any amount** to ask for no amount at all: the full-screen view then shows only "Pay me" above a QR code that holds just `bitcoin:` and your current unused receive address, with no amount, rate, address text, seal or wallet name. It follows the same rotation as the home code, and the box is remembered for your next request.
- **New address**: moves to the next unused address, within the limit below.

More > Addresses lists every address on the **Receive** and **Change** tabs, with its state (Proven, Reported,
Unused), and the coins on the **Unspent** tab. Tap an address to see it large, with its seal, a QR code, Copy, and
**Print receive card**. **Check with a second source** on the same screen asks a second server whether each coin is
still unspent; see [Network and privacy](network.md#check-with-a-second-source).

An address of another chain looks like a BSV address. A payment sent here from another chain will not show in this wallet,
and the same words opened in a wallet for that chain recover it. Check the chain before you give out an address.

## Seals: check an address by eye

An address seal is a small picture and a short code (`ik1` and 16 hex characters), computed from the address text
with the open Inkan seal standard (BRC-145). The same address gives the same seal on every device that follows the
standard.

Use it to catch a swapped address. If malware changed what you copied, or a QR code was replaced, the seal changes too.
Compare the seal on your phone with the one on the other screen: the payer's device, your offline signer, or your
printed receive card. Always read the short code as well as looking at the picture: the picture is a quick look and the code
is the real check.

Tap any seal to see it large, with its kind, its short code, the full 64-character anchor, what it was computed from,
and how to compare. For a large amount, compare the full anchor too.

A seal is a notice for a person. It is never the only check before money moves.

## The limit on unused addresses

When you restore a wallet from its words, the restore looks at addresses in order and stops after it has seen 20
unused addresses in a row. A coin sent to an address further out would not be found. SimplySats makes sure that cannot
happen to you:

- It never shows a receive address more than 20 past the last address that received a **proven** payment.
- At **15** unused addresses given out, Home warns: "5 more before a restore could miss a payment."
- At **20**, **New address** stops. The app lists the 20 addresses that are out and not yet paid, and explains why.
  Reuse one of them. Each of those is safe: a restore finds it.
- **There is no override.** An override would create a coin your words could not find.

Only **proven** payments move the limit. A server can report payments that do not exist, so a reported payment never
opens more addresses. Once a payment is proven, the limit moves on.

If a payment to the address on screen has been seen but not yet proven, Home says the address may already have been
used. You can wait for the proof, or tap New address.

If a proven coin is ever found further out than the limit (for example sent to an old address by someone who skipped
ahead), Home says so: "Proven coins found beyond the restore window", with how many. Send each one to your own current address, and your words
will find it again.

## Change

When you pay someone, what is left comes back to a **change address** of your own wallet. SimplySats always picks the
lowest unused change address, within the same limit, so change can never land where a restore would miss it. If no
safe change address is free (for example while many payments wait for confirmation), the app plans nothing and asks you
to try again after a check.

## Coins of 1 satoshi

A payment of 1 satoshi (sometimes used for tokens and ordinals) is received like any other, but it is never spent and
never used to pay a fee. SimplySats does not handle tokens. Move the words to a wallet that does if you need them.

## Next

- [Your balance](balance.md)
- [Gap rules, exactly](../reference/gap-rules.md) (technical)
