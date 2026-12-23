# Pairing an offline signer (level 3)

Level 3 is switched off in this release. The setup choice is shown greyed out. This page documents how it works so it can be audited.

At level 3 the words live on a separate device that never goes online and runs a compatible offline signer. The phone
never sees the words. It keeps the public account key, shows your balance, builds payments, and passes them to the
signer and back by animated QR code: a QR code that changes several times a second, carrying a long message in pieces
(BRC-225).

A phone kept offline keeps your words away from the internet, but it has no secure chip like a dedicated hardware
wallet. The signer is only as safe as the device it runs on and how you keep it.

## Where level 3 is available

Level 3 is on in debug builds and off in release builds (one build switch, `LEVEL3_ENABLED`). While it is off:

- the level picker draws level 3 greyed out and disabled, with "Not available yet" and no description;
- **Restore with an offline signer** is not drawn, and the signer entry in More is not reachable;
- the scan strip on Home does not take a signer code;
- a level 3 wallet already on the phone opens as a watch-only wallet: the title says "Level 3: watch only" and a note says
  that pairing with an offline signer is not available in this version. The wallet shows its balance and receives, and
  cannot spend. Its enrolment file is left alone, so turning the switch on again finds the signer.

## Pairing (enrolment)

You pair once per wallet. New wallets and restores use the same steps. Start from Setup with **New wallet** at level 3,
or **Restore with an offline signer** if the signer already holds the words. Pairing takes two camera exchanges and three
guided steps. Each step on the phone is headed "Step n of 3", with a drawing, one line naming what to tap on the signer,
and help lines. Pairing needs no network.

1. **Name the wallet.** Letters, digits and punctuation only, up to 40 characters. The signer shows the same name.
2. **Step 1 of 3, Show the invite.** The phone shows an animated QR code, the invite (version 2). It already carries the
   key check challenge: a short text the signer will sign to prove that it holds the same seed it is about to export.
   The phone says: "On the signer: tap Scan the phone's code, then hold its camera over this code." The signer shows **Step 1 of 2: read the phone's code**; tap
   **Scan the phone's code** there and read the code. The signer makes the words, or opens the ones it already holds. This phone
   never sees them. When the signer has read it, tap **The signer has read it**. If it did not read it, **Show the invite
   again** makes a new code with a new challenge.
3. **Step 2 of 3, Scan the signer's code.** The phone says: "On the signer: tap Make the code and unlock twice when
   asked. Then hold this phone 15 to 25 cm over the signer's screen." The signer unlocks once to make the export and once
   more (with the 25th word typed again, if there is one) to sign the challenge, and shows **one** combined code: the
   export with the wallet's public key and its own identity, and the signed key check. Scan all of its frames, in any
   order. The phone checks, together, the signer's signature on the export, that the key is the account key at
   `m/44'/0'/0'`, that the code answers this invite, and that the key check was signed by the key the phone works out
   itself. When the last frame is read, the phone moves to the seals by itself.
4. **Step 3 of 3, Compare the seals.** Two seals appear, on the phone and on the signer:
   - the **device seal**, from the signer's identity key;
   - the **wallet seal**, from the wallet's public account key.

   Both must look the same and read the same code on both screens. Tick both boxes only if they match, then tap **The
   seals match, go on**. If either differs, stop: this is not the signer or the wallet you expect.
5. **Lock and save.** Only now is the wallet made. It is saved with the app lock, and Home shows the first receive
   address.

Help lines on the scan screens:

- If the screen shines back, tilt the phone a little.
- Keep the two devices 15 to 25 cm apart.
- Hold the phone by its sides, so your fingers do not cover the camera or the code.
- The frames can be read in any order, and a frame read twice does no harm.

The frames are 160 bytes each, which is what a phone camera read every time within seconds on the first device test.

### The key check

The key check proves that the signer's unlock opens the same seed as the export, **before any address is shown**. A typo
in the 25th word on the signer would otherwise give the phone a wallet the signer can never sign for. It is signed as a
message, never a transaction, so it can never spend.

If the key check does not match: "The two unlocks did not open the same seed. No wallet was made and nothing was saved.
Check the words, and the 25th word if there is one, on the signer, then start again." Check the words and the 25th word
on the signer, then tap **Start again**.

If a part of the code cannot be read, the phone stays on the scan step and says which part: "The export in the code did
not check:", "The key check in the code could not be read:" or "That is not the code expected here:", with the reason.
Nothing is saved. See the [wire format](../reference/signer-wire-format.md#2-cold-signer-export-keycheck-v2-signer-to-phone).

## Sending

1. Fill in the payment and tap **Review and send to the signer**. The app goes online, picks proven coins, asks a
   second server about each, and shows the review with every output and seal, the fee and the change.
2. **Show the request.** The phone shows the payment as an animated QR code with a frame counter ("Frame 3 of 12").
   Scan it with the signer.
3. **Approve on the signer.** The signer reads the transaction itself, proves every input amount from the earlier
   transactions the phone sent with the request, shows every output with its address seal and the fee, and calls an
   output change only when it pays a key the signer works out itself. Compare the address seals with the phone.
4. **Scan the signer's answer.** Tap **Scan the signer's answer** and hold the phone to the signer's animated code
   until every frame is read.
5. **The phone checks the answer.** One signature for each coin and no more, each from the key the phone works out
   for that coin, each valid for exactly the payment you reviewed. Then the same final checks as level 1, and it sends.

If the answer does not match: "The signer's answer does not match this payment. Nothing was signed or sent, and you
can scan another answer."

The review stays good for 30 minutes. The phone never holds a key, so there is no PIN step and no radio rule for the
phone at level 3.

### Coins that cannot go in a request

The request carries every earlier transaction a coin came from, so the signer can prove its amount. Very large earlier
transactions make the QR loop very long, so:

- A coin whose earlier transaction is over 4,000 bytes is left out. The review names it and spends the others.
- A request is kept to 150 frames (under two minutes of looping). A payment that needs more is refused: send less, or from
  fewer coins.
- After the app restarts, the phone may not hold the earlier transactions until a check has run. The review then says
  so: refresh the wallet to bring them back.

## Moving a wallet to or from level 3

A wallet can change level without new words: see [Changing a wallet's level](change-level.md#moves-to-and-from-level-3).

## If you lose the phone

The phone holds no keys. Install SimplySats on a new phone and pair the signer again (Restore with an offline signer).
The signer's keys do not change.

## If you lose the signer

Restore the same words on another compatible offline signer, then pair it with **Restore with an offline signer**. Or
restore the words in SimplySats at level 1 or level 2.

## Watch a wallet

**Watch a wallet** (type, paste or scan an xpub) makes a watch-only wallet with no signer behind it. It shows the balance and
addresses but cannot send. A level 3 wallet restored from a backup file is the same: pair the signer again to spend. A signer cannot
be paired over a watch-only wallet of the same account on this phone, so erase the watch-only copy first.

## Next

- [Level 3 wire format](../reference/signer-wire-format.md) (technical)
