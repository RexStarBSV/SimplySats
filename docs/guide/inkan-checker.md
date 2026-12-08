# Inkan Checker

Open the menu, tap **More**, then **Inkan Checker**. The screen computes an Inkan seal from what you type and draws it, so you can
compare it with a seal on paper or on another screen and spot a mismatch. The seal and its code update with every
character you type.

**A match shows that two seals are consistent with each other. It does not prove who made them or that they are authentic.**

The screen never uses the network and writes nothing to storage or to the clipboard. What you type is forgotten when you leave it.
The fields ask the keyboard not to suggest or learn. Do not type a secret here: a seal is made from public text only.

## Open it from a seal

Tap any small seal in the app (Home, the wallet list, the addresses, the backup screens, a send or sweep review, About) to see it
large. The sheet names its kind and cell count (for example `account`, 48 cells), its short code and full anchor, what it was
computed from, and the data to type in the checker to recreate it: the wallet's 66-character public account key for a wallet
seal, the address for an address seal, the signer's public key, or the file's SHA-256 for the app seal. A wallet seal's data is
public: it cannot spend, and it holds no chain code, so no address can be derived from it. The same sheet has **Open in Inkan
Checker**, which opens the checker with that kind and data filled in, as text (the binary box stays unticked), so the seal the
screen draws is the one you tapped. The button is not shown during setup or unlock, where the checker is closed, and not on a seal the checker itself drew.

## Any Inkan seal

The seal of any text under any kind, as the open Inkan standard (BRC-145) defines it.

- **Kind.** Tap the row to choose one of the kinds the standard reserves (`identity`, `account`, `address`, `vault`, `signer`,
  `contract`, `code`, `report`, `collection`, `backup`, `custom/24`, `custom/48`, `custom/72`, or no kind), **Sheet page** (which switches to the Sheet page mode below), or
  **Other kind** and type your own. A kind is any text up to 255 bytes, written `[namespace:]name`. Ending it with `@t1`, `@t2` or `@t3` draws the
  seal with 72, 48 or 24 cells; without one it is `@t2`, 48 cells.
- **Data.** The text to seal. Every character counts, spaces too. To seal binary data, tick **The data is binary, typed as hex**
  and type hex digits (spaces between them are ignored).
- The result shows the picture, the short code (`ik1` and 16 hex digits) and the full code (`ik1` and 64 hex digits). Tap the
  picture to see it large. The picture and the short code are labels to compare by eye. For anything that matters, compare the full
  code.

Example: kind **No kind (default)** and data `Hello` give `ik1ae63a28a7b3fbae6`. The kind and the data are both normalised as the
standard says (NFC), so a character typed as one code point or as two gives the same seal.

## Sheet page

The seal printed at the foot of each page of a SimplySats sheet (see [Reading your paper backup](reading-your-paper-backup.md)).
Choose **Sheet page** and fill in:

- **Print ID.** The `XXXX-XXXX` after `Print` at the foot of the page. Lower case and a missing dash are fine.
- **Page** and **Pages in all.** The `page n of m` next to it.
- **Wallet seal code, or none.** The `ik1` code of the wallet seal printed on the sheet. **This wallet** fills in the open
  wallet's code. A receive card, and a wallet with a 25th word, print no wallet seal: type `none`, or tap **This wallet**, which
  types `none` for such a wallet.

The checker builds the text the seal is made from, so you never type it. The values to try are in `gold/g11-sheet-page.json`: each
entry lists a Print ID, a page, the page count, the wallet code and the short code the screen must show. If the picture
on your page differs from the one the screen draws for the numbers printed on that page, the page was changed or is not from that
print.

## What it refuses

It draws nothing and says why.

| Message | Why |
|---|---|
| **The kind is longer than 255 bytes.** | The standard allows at most 255 bytes, counted after normalising. |
| **This is not valid UTF-8 text.** | Text that cannot be encoded is refused, never silently changed. |
| **This has the character *U+0378*, which this phone's Unicode tables do not know.** | A code point that this phone leaves unassigned could be normalised differently by another device, so it is refused. |
| **Hex needs an even number of digits.** | Two digits make one byte. |
| **Hex has only the digits 0 to 9 and a to f.** | Any other character is not hex. |
| **A Print ID is 8 letters and digits, such as ABCD-2345, with no 0, 1, I or O.** | The Print ID alphabet leaves those four out, so a printed ID cannot be misread. |
| **The page and the pages in all are whole numbers, and the page is at most the pages in all.** | Page numbers start at 1. |
| **Type the wallet seal code (ik1 and 16 hex digits) or none.** | Only a short seal code, or `none`, can be part of a page seal. |

## Next

- [Reading your paper backup](reading-your-paper-backup.md)
- [Keys, derivation and paths](../reference/keys-and-paths.md)
- [Installing SimplySats](install.md)

## A standalone checker

A standalone Inkan Checker app, for checking seals without any wallet, is planned for the Inkan repository at
<https://github.com/RexStarBSV/Inkan>. It is not available yet. Until it is, use the checker in this app, or the Inkan web
verifier (<https://rexstarbsv.github.io/Inkan/web/inkan-verify.html>), which runs in a browser and needs no account.
