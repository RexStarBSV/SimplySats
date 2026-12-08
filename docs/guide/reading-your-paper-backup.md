# Reading your paper backup

This page explains every mark on the sheet that SimplySats prints (More > Print backup sheet), and how to tell a
duplicate, a separate print, a mixed set or a changed page apart. Sheets printed from the PDFs stored inside an encrypted
backup file carry no Print ID or page seal, so these checks do not apply to them. For how to print and store the sheet, see
[Backups](backups.md).

**The sheet is not your backup. Your recovery words are.** Nothing printed on the sheet is needed to restore, and
nothing on it (except the words, if you chose the opt-in words sheet) can spend your coins.

## What each part of the sheet is

| On the sheet | What it is |
|---|---|
| Wallet name and wallet seal (a small picture and a code that starts with `ik1`) | Identifies the wallet. It is made from the wallet's public key and not its chain code, so it is the same on every print of this wallet, today or in ten years, and it does not prove that two devices derive the same addresses: compare an address as well. It is not printed for a wallet with a 25th word. |
| Path line and path (`m/44'/0'/0'`) | Tells any wallet how to open the words. It never changes. |
| Date | The day the wallet was made (front), or the day the words sheet was printed. |
| Word boxes | Numbered empty boxes, one per word. You write the words by hand. |
| Watch-only card | A QR code of the wallet's public key. It shows every payment, and cannot spend. |
| Receive card | A deposit address as a QR code, with the address in small type and its own address seal. |
| A small grey line beside every seal picture (the seal label) | Says what kind of seal it is, how many cells it draws with, what it was computed from and where in the app to recreate it. It is in English on every sheet, in every language. |
| Print ID (`Print XXXX-XXXX`) at the foot of every page | A short mark made fresh each time you print. All pages of one print carry the same one. A new print, even of the same wallet, gets a different one. It is not a secret and it is not needed to restore. |
| `page n of m` next to the Print ID | Which page this is, out of how many in this print. A blank spacer page counts. |
| Page seal (a small picture at the foot, left of the Print ID) | A picture made from the Print ID, the page number, the page count and the wallet seal code. Change any of them and the picture changes. A wallet with a 25th word, and a receive card, print no wallet seal, so their page seals are made without it. |

The words `Print`, `page` and `of` are in English on every sheet, in every language, so a page can be checked the same
way anywhere.

## How to read a set of sheets

| What you find | What it means |
|---|---|
| Same wallet seal and same Print ID on two sheets (for a wallet with a 25th word, which prints no seal, the same Print ID) | Two copies of the same print: a duplicate. |
| Same wallet seal, different Print IDs | Two separate prints of the same wallet. This is normal; the IDs differ on purpose. |
| Different wallet seals | Different wallets. |
| Pages of one print with page numbers missing, or two different Print IDs in one pile | Pages from different prints have been mixed, or a page is missing. |
| A page whose seal picture does not match its printed Print ID and page number | Its marks were changed. Do not trust it. The seal does not cover what the page prints: check an address by its own address seal. |
| A page from another print of the same wallet | It matches its own seal. What shows it is its different Print ID. |

## What you can check today

- **The text.** Every page of a pile shows the same Print ID, the numbers run from 1 to m with none missing, and m is the
  same on all of them.
- **The wallet seal.** Compare the picture and the code on the sheet with the seal the app shows for the wallet (More >
  Backup wallet). A wallet with a 25th word has no seal on its sheet.
- **A page against its twin.** If you hold two copies of the same print, put the same page of each side by side: the
  page seal pictures must look identical.
- **A page against the rule.** The seal of a page is fixed by a published rule: the Inkan seal of kind `ss:page`
  over the text `ID|n|m|ref`: the 8 characters of the Print ID without the hyphen, the page number, the page count, and
  the 16 characters of the wallet seal code after `ik1`. Page 2 of 3 of print `7K3Q-M2XW` with a wallet code `ik1` followed
  by `0123456789abcdef` is `7K3QM2XW|2|3|0123456789abcdef`. A page that prints the wallet seal code can be recomputed from
  what it prints by anyone with the Inkan software, and the picture compared. A receive card and the sheet of a wallet with
  a 25th word print no wallet seal, so a single `-` is used in its place and the page needs only its own Print ID and
  page numbers. The test vectors, with the picture hashes, are in `gold/g11-sheet-page.json` and the
  rule is in [keys and paths](../reference/keys-and-paths.md).

## Recreate any seal on the sheet

Every seal picture has a small grey label beside it. All three can be recreated in the app (More > Inkan Checker), and the
screen must draw the same picture and the same code.

| Seal | What the label says | What to type |
|---|---|---|
| Wallet seal (the wallet's identity, on the front and on the watch-only card) | Inkan v3, kind `account`, 48 cells, data: the account public key, 66 hex | Choose kind **account**. The data is not printed on paper: in the app tap the wallet seal (Home or Backup wallet) and the sheet shows the 66 characters and a button, **Open in Inkan Checker**, that fills the checker in. Type it as text, with the binary box unticked. |
| Address seal (on every receive card) | Inkan v3, kind `address`, 72 cells, data: the address printed here | Choose kind **address** and type the address printed on the card, under the QR code. |
| Page seal (at the foot of every page) | Inkan v3, kind `ss:page`, 48 cells, data `ID\|n\|m\|ref` | Choose **Sheet page** and type what the foot of the page prints, see below. |

## How to check a page with the app

The sheet prints the page seal as a picture, not as a code, so you compare pictures.

1. Open the menu, tap **More**, then **Inkan Checker**, and choose **Sheet page**.
2. Type the Print ID from the foot of the page (lower case and a missing dash are fine), the page number and the number of
   pages from `page n of m`, and the wallet seal code printed on the sheet. For a receive card, and for a wallet with a
   25th word, type `none` (or tap **This wallet** when that wallet is open: it fills in the right one).
3. The screen draws the seal for those four values as you type. Put your page beside the screen: the pictures must look
   the same. Tap the picture to see it large.

If the picture differs, one of the printed marks was changed, or the page is not from that print. If it matches, the page
is consistent with its own printed Print ID and page numbers, and nothing more: see below. The screen is described in
[Inkan Checker](inkan-checker.md).

## What a page seal does not prove

- It shows that a page is consistent with its own printed Print ID and page number. It does not show who printed it.
- It does not hide that someone made a copy. A photocopy or a photo of a sheet is a perfect duplicate: same wallet seal,
  same Print ID, same page seals. Nothing printed can prevent that.
- Someone who reads the Print ID and page number on a page can recompute a matching seal for a page they invent. The
  seal catches a page whose marks were changed by accident or by hand, and it ties the pages of one print together. It
  is not a signature. It is made from the Print ID, the page numbers and the wallet seal code only, so it does not cover
  what the page prints (the word boxes, the xpub QR code, the receive address): check an address by its own address seal.
- A copy of the watch-only card cannot spend, but it shows every payment of the wallet, past and future, to whoever holds it.
  Keep it private, and destroy copies you no longer need.

## Pictures of a real sheet

Annotated pictures of a printed sheet will be added to this page.

## Next

- [Inkan Checker](inkan-checker.md)
- [Backups](backups.md)
- [Spend from paper](spend-from-paper.md)
- [Restore](restore.md)
