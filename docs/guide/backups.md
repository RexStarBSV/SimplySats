# Backups

**Your recovery words are your backup.** Everything else on this page is an extra copy or a convenience. If you keep
only one thing safe, keep the words (and the 25th word, if you chose one).

## What the words restore, and what they do not

The words restore everything that is money:

- every coin at every receive and change address;
- the wallet's public account key, so every address the app ever showed;
- the wallet seal (it is computed from the account key).

They do not restore things no coin depends on: the app lock and the fingerprint setting, theme, language and unit, the
network settings, the pairing with an offline signer (pair again), and the history cache (fetched and proven again).
SimplySats has no labels, contacts, notes or handles, so nothing of value sits outside the words.

## Clearing the data or uninstalling erases everything

**Clearing the app's data, or uninstalling the app, erases every wallet and your unlock (the PIN or password) from the
phone.** On Android: Settings > Apps > SimplySats > Storage > **Clear data** (some phones say **Clear storage**), or
**Uninstall**. Nothing is kept anywhere else. Only your recovery words (and the 25th word, if you chose one), or a backup
file and its backup password, bring a wallet back (for a level 2 wallet the file holds no words: only the paper can spend; a 25th word is never in the file), and the PIN or password is simply set again.

The same happens when you end or reset a Guest session, or remove a work profile or a user, that holds the app: every wallet in it is erased.

The app shows this as a short notice on the words screen of a new wallet and on the Backup wallet screen. It is the
same reason the app excludes all its data from Android's cloud backup and from phone-to-phone transfer: nothing of
value may sit where you cannot see it. A new phone starts empty, and you restore from the words or a backup file.

## The words and the path line

Write the words in order, by hand. Under them, write the **path line**:

```
BIP39  m/44'/0'/0'  P2PKH  gap 20  BSV
```

That line tells any wallet how to open the words: the BIP 39 standard, the account path `m/44'/0'/0'`, ordinary
addresses (P2PKH), a restore that looks 20 unused addresses ahead, on BSV. With the words and this line you can recover
your coins in any BIP 39 tool or wallet that lets you set a custom path, with no SimplySats, no file and no server.

**A caution.** Many Bitcoin (BTC) wallets also use `m/44'/0'` by default. Your words typed into one would show the
same keys on another chain. The coins of this wallet are BSV.

To see the words again later: More > Backup wallet, then your PIN or password. The screen blocks screenshots and
cannot copy. Level 2 and level 3 wallets show the path line and seal only, and say where the words are (on your paper,
or on your offline signer). The 25th word is never shown: the phone does not have it.

### Keep the paper safe

- Store it away from the phone, safe from fire and water. A metal plate lasts longer than paper.
- Never photograph it, type it into a computer, or store it in a cloud folder or a password manager online.
- Keep the 25th word apart from the words.
- Anyone who reads your words (and your 25th word, if any) can take everything.

## The paper backup sheet

More > Print backup sheet (also on the Backup wallet screen) prints a clean, black-on-white sheet through Android's
print system. It fits A4 and US Letter and copies cleanly onto metal-plate templates. **It holds everything except the
words.**

**Front:**

- numbered empty boxes for your 24 (or 12) words, which you fill in by hand;
- the wallet seal and its code;
- the path `m/44'/0'/0'` and the word count;
- "passphrase used: yes" or "no" (never the passphrase itself);
- the wallet name and the date it was made;
- plain restore steps that work with any standard wallet.

**Back: the watch-only card.** The xpub as a QR code, with the wallet seal. Anyone who scans it can see every payment
of the wallet, past and future, but cannot spend.

**Receive card (optional):** a deposit address as a QR code with its address seal. The Address screen also prints one
on its own (Print receive card). The card prints the address in full in small type, with the short form (the first and last 4 characters,
easy to imitate) in large type: before you send a large amount to an address, compare its seal in the app, picture and code.
Every seal on the sheet has a small grey label that says what it is and how to recreate it in the Inkan Checker, see
[Reading your paper backup](reading-your-paper-backup.md).

The sheet itself never contains a word or a private key. Scan its QR codes with the phone once before you trust a
printed sheet. Watch-only wallets print only the watch-only card.

The printed sheet and the PDF are in the app's language when every character of the translated sheet texts fits the PDF
writer's alphabet (German, Spanish, French and Portuguese do); otherwise (Japanese, Russian and Chinese) the sheet and
the PDF are in English, and the Print and Save as PDF screens say so in one line. The PDF sheets inside a backup file
follow the same rule.

### The Print ID and the page seal

Every page you print, or save as a PDF with Save as PDF, is marked at its foot, in small grey type, with a **Print ID** and a **page seal**. The PDF sheets stored inside an encrypted backup file are not marked: they are stored copies, so a sheet you print from one of them has no Print ID or page seal.

```
Print 7K3Q-M2XW, page 2 of 3
```

- The **Print ID** is made fresh each time you print. All pages of one print share it. Two prints of the same wallet get
  different IDs on purpose, so you can tell your copies apart, and a page of an old print from a page of a new one.
- **page n of m** says how many pages the print has, so a missing or extra page shows.
- The **page seal** is a small picture made from the Print ID, the page number and count, and the wallet seal code (its rule, a short text for the Inkan seal kind `ss:page`, is in [reading your paper backup](reading-your-paper-backup.md)). A page
  whose Print ID or page number was changed no longer matches its seal. A page taken from another print of the same
  wallet does match its own seal; what shows the swap is its different Print ID. The seal on a wallet with a 25th word, and
  on a receive card, is made without the wallet seal code, because those pages print no wallet seal.
- The words `Print`, `page` and `of` are in English on every sheet, in every language.
- For a plain explanation of every mark and how to tell a duplicate or a changed page, see [Reading your paper backup](reading-your-paper-backup.md).
- **The Print ID is not a secret and is not needed to restore.** The app does not store it anywhere. Your recovery words
  restore everything without it. It is only a mark on the paper.

### Wallets with a 25th word

Two extra rules protect a wallet with a 25th word, because the words plus a seal code, or the words plus the xpub, would
let someone test guesses of the 25th word offline:

- **No seal is printed**, neither the picture nor the code. The sheet says why. (The address seal on a receive card is
  still printed: it comes from the address, not from the wallet key.)
- **The watch-only card prints as its own page**, headed **"Keep this card apart from your recovery words"**, never on
  the back of the words sheet. A blank page sits between them, so two-sided printing cannot put them on one sheet.
- **The encrypted backup file never holds the card.** Its words and the card would sit in one place, so a wallet with a
  25th word has only the empty front page as its PDF sheet in the file (see below).

### Save as PDF

The standard sheet (the one without words) can also be saved as a PDF file: **Save as PDF**, then choose a place.

- The app warns if the place belongs to a cloud service.
- Remember that the watch-only card's QR code shows every payment to whoever sees the PDF. It cannot spend.
- The PDF carries no metadata at all: no author, no title, no program name, no dates, no hidden ids. Apart from the Print ID and
  page seals at the foot of each page, which are new on every save, the same sheet gives the same file.

### Printing the words (opt-in)

Most people should write the words by hand. For those who want them printed, the app can print a variant with the
words in the boxes and a QR code of the account's private key (an xprv of `m/44'/0'/0'`, marked in the error colour as
able to spend everything).

- It is off by default and takes the whole walk every time: a plain warning, type **PRINT SECRET**, your PIN or
  password (never the fingerprint), the 25th word again if the wallet has one, a notice, then the print dialog.
- **The 25th word is never printed.**
- The printer, the print service and the print spooler may keep a copy. Anyone who sees the sheet can take everything.
- **Do not choose Save as PDF** in the print dialog. A saved PDF would keep the words and the key as a file anyone could open.
  The app never saves the words sheet as an ordinary PDF; the only file that can carry it is the encrypted backup file,
  and only if you tick it there. Every PDF the app does save carries no metadata: no date, no device, no name or other
  identifying information.
- The sheet is dropped from memory when the print dialog closes, and when the screen goes off while it is open: the app
  locks and the print has to be started again. Destroy any test print.

## The encrypted backup file

More > **Backup file** writes a second copy of your wallets into one file, locked with a **backup password**. It does
not replace the words on paper. It is a convenience: one file that restores every level 1 wallet and the view of every other, readable on any computer. For a level 2 wallet the file holds no words, so only the paper can spend, and a 25th word is never in the file.

The file uses the open **age** format (age-encryption.org), so it opens without SimplySats, with the bundled decryption
tool or any age tool. Inside is a small, documented record per wallet. See [the format](../backup-format.md).

### Making one

1. **Type your app PIN or password.** The fingerprint is not enough here, because the file will hold your words.
2. **Choose the wallets.** All are ticked by default.
   - A level 2 or level 3 wallet keeps no words on this phone, so it goes in as a record without words. A level 2
     record holds the wallet's xpub, its word count and whether it uses a 25th word (never the words or the 25th word
     itself), and comes back as **level 2**: you spend from paper by typing the words. A level 3 wallet comes back
     **watch-only**: you see its addresses and balance, and to spend you pair your offline signer again, because the
     pairing is not stored in the backup. Your coins are not moved either way.
   - A level 1 wallet with words and a 25th word goes in **without** the 25th word, without its seal code, and without its
     watch-only card, its receive card or any address: its PDF sheet in the file is the empty front page alone. The words
     are in the same file, and the card or a seal beside them would let whoever opens the file test guesses of the 25th word.
   - A level 2 wallet with a 25th word goes in with its xpub, so with every address, but without the 25th word and
     without its seal code.
   - Tick **the printed words sheet** if you want each wallet's words sheet PDF inside the encrypted file. Each
     wallet's standard sheet (no words) is always included as a PDF.
3. **Choose a backup password.** It is separate from your app PIN or password. Nobody can reset it.
   - Type 12 or more characters, twice. The app refuses a password that is one character repeated, a simple sequence or
     repeating pattern, or one of the most common passwords.
   - Or tap **Make a phrase of 6 words for me**: the app shows 6 words once; write them down and type them back.
   - Letters are used in Unicode NFC form. Most keyboards already type that.
   - The 6 word phrase is typed exactly as shown: lower case, one space between the words. The app asks for that form when
     you type it back, because the `age` tool on a computer takes it as typed. (The app itself also tries the lower-case,
     single-spaced form when you open a file.)
4. **The file is made.** This takes several seconds and needs 256 MiB of memory on purpose, so that guessing the
   password is slow. A phone without enough memory says so plainly and writes nothing.
5. **Choose where to save it.** The app never uploads anything. If you pick a place that belongs to another app or a
   cloud service, it warns you first: the file is locked, but anyone who gets it can try to guess the password offline.
   The phone's own storage and Downloads stay on the phone.
6. **Checked.** The app reads the file back, decrypts it and compares every wallet with the phone. Only then does it
   say **"Backup file written and checked"**. If anything differs, it says "Do not rely on it. Delete it and make a new
   one."
7. **Also save the decryption tool** (a choice on the wallet list, ticked by default). Once the file is checked, the app
   asks for a folder (the system folder picker; the same warning if it belongs to a cloud service) and writes a
   `simplysats-decrypt` folder there with the age tool for Windows, Linux and macOS, its licences, a short how-to
   (`HOW-TO-OPEN.txt`) and the tools' SHA-256 hashes (`SHA256SUMS`). It then reads every file back and checks it against
   its hash. If a file does not match, it says so and deletes what it wrote; your backup file is not affected. Keep the
   folder with the file, so you can open it in ten years without looking for software. You can also skip it and take the
   tool from the repository (`app/src/main/assets/decrypt/`).

Keep the backup password apart from the file. Anyone who has both can spend your coins.

### Testing a backup file

More > **Test backup file**: pick a file, type its password, and see every wallet in it with its name, level, kind,
word count and seal, and whether the same wallet is on this phone. Nothing on the phone changes. Do this now and then,
and after copying the file somewhere new.

A wallet with a 25th word shows "seal hidden: 25th word wallet", and the app cannot tell whether it is on this phone.

A level 2 record says what it will restore. With its word count and 25th word answer it reads "This record restores a
level 2 wallet with 12 words and no 25th word. You spend from paper by typing the words." (or "... and a 25th word"). A
level 2 record from an older file has neither, and reads "This level 2 record does not say how many words the wallet has
or whether it uses a 25th word, so it restores watching only." A level 2 record whose word count or 25th word answer is not
valid shows "This wallet cannot be restored", cannot be ticked, and the other wallets in the file still can be.

### Restoring from a backup file

Setup > **Restore from backup file**: pick the file, type its password, and tick the wallets to restore. Wallets
already on this phone start unticked. Each wallet's seal is shown before anything is restored. In an app that finds it runs
as a cloner copy (see [Installing SimplySats](install.md)) the file is not opened at all, so its password and words never
reach it; open the file in the real app.

- A **words** record shows its words once (write them on paper as a fresh copy), then goes through the usual backup
  check: you type them back. A record with a 25th word asks for the 25th word twice. **Nothing can confirm that word**:
  the paper of a wallet with a 25th word has no seal, and a wrong word opens a different, empty wallet. The app shows the
  first receive address of the wallet you typed and its address seal. Compare them with the receive card you printed, or
  check the balance before you rely on the wallet. (Restoring from words with a 25th word shows the same screen.)
- A **level 2** record becomes a level 2 wallet with its name, its word count and its 25th word answer. Nothing is typed
  and no radio check applies, because no word is involved. Its xpub, its seal and its first addresses are the file's. To
  spend, use Send as for any level 2 wallet: the app shows that many word fields, and the 25th word field only if the
  record says one is used, and checks what you type against the xpub.
- A level 2 record from **an older file** has no word count or 25th word answer. It becomes a watch-only wallet, and the
  app says so after the restore: "Saved for watching only: <name>. The file does not say how many words each wallet has or
  whether it uses a 25th word. To spend from paper, open More, then Change cold level, and answer both." In More,
  **Change cold level** offers level 2 for such a wallet, asks for the word count and the 25th word answer, then your PIN
  or password.
- A **level 3** record (level 3 is not in this release) and any watch record becomes a watch-only wallet with its name. To spend from a level 3 wallet, pair
  the signer again.
- Restoring a level 1 wallet needs Android 11 or newer. **On an older phone** (a file made on a new phone, opened on one with
  Android 10 or older) the file still opens and shows every wallet. A card says that the level 1 wallets cannot be restored
  there; they stay unticked, and the level 2 and watch-only ones restore as usual. To have a level 1 wallet of the file on that
  phone, choose **Restore from words**, pick level 2 and type its words from paper. The file itself is not changed.
- No network call is made while restoring from the file. Each wallet that is saved is kept with its restore check pending: the first time the app is online, two operators are asked about every address, as for a restore from words, and Home says when it is done.

### What happens to the wallets already on the phone

**Nothing is lost: restoring a file only adds wallets.** It never replaces or erases a wallet that is already on the phone,
whether the file was made on this phone or on another one. Say the phone holds five wallets:

| The file holds | After the restore |
|---|---|
| The same five wallets | Still your five, with no copies. Each is skipped and keeps its name and level, also if the file has another name for it. |
| Five different wallets | Ten wallets: your five and the five from the file |
| Some of each | Your five, plus the ones that are new |
| A wallet that is damaged on the phone | Not counted as already here: its copy from the file is added next to it, and the damaged one stays until you erase it |

The app tells you at the end how many were restored and how many were already on this phone. New wallets open with the PIN
or password you already use for SimplySats. One phone holds up to 100 wallets, see
[How many wallets fit](restore.md#how-many-wallets-fit).

A restore also brings in the file's lists:

- **Address book and notes** are added to yours. Where both have the same entry, yours stays.
- **Frozen coins**: a coin that is frozen in the file is frozen on the phone too, even if you unfroze it after making that
  file. No coin moves, and you can unfreeze it again.

These lists come back even when every wallet of the file is already on the phone: tick nothing and press Restore. This also
works when the phone holds 100 wallets.

**A backup file is a picture of one moment.** It does not hold wallets you added later. After you add a wallet, by hand or
from another file, make a new backup file that holds them all.

## Opening the file on a computer

You never need SimplySats to read your backup file. Use the decryption tool saved with it (the `simplysats-decrypt`
folder, if you kept the choice ticked at export; it also has a `HOW-TO-OPEN.txt`) or any age v1 tool. The tool is age v1.2.1, built reproducibly from its published source.

| Your computer | File in `simplysats-decrypt` |
|---|---|
| Windows (64-bit) | `age-windows-amd64.exe` |
| Linux on a usual PC | `age-linux-amd64` |
| Linux on ARM (for example a Raspberry Pi 4 or 5) | `age-linux-arm64` |
| macOS with Apple Silicon (M1 and later) | `age-darwin-arm64` |
| macOS with an Intel processor | `age-darwin-amd64` |

**First check the tool** against the hashes in `SHA256SUMS` (they are also in the repository at
`app/src/main/assets/decrypt/SHA256SUMS`):

- Windows: `certutil -hashfile age-windows-amd64.exe SHA256`
- Linux: `sha256sum -c SHA256SUMS --ignore-missing`
- macOS: `shasum -a 256 age-darwin-arm64`

Then, in a terminal, in the folder that holds the tool and the backup:

**Windows** (PowerShell or Command Prompt):

```
.\age-windows-amd64.exe -d -o backup.json simplysats-backup-2026-12-01.age
```

Windows may say "Windows protected your PC" because the tool is not signed by a known publisher. Choose More info, then
Run anyway, only after the hash matched.

**Linux:**

```
chmod +x age-linux-amd64
./age-linux-amd64 -d -o backup.json simplysats-backup-2026-12-01.age
```

**macOS:**

```
chmod +x age-darwin-arm64
xattr -d com.apple.quarantine age-darwin-arm64
./age-darwin-arm64 -d -o backup.json simplysats-backup-2026-12-01.age
```

The first time, macOS may refuse to open the tool because it is not from an identified developer. The `xattr` line
above removes that mark from this one file. Without it, macOS shows a message the first time you run the tool; open
System Settings, then Privacy and Security, and choose **Open Anyway** for it, then run it again.

Type the backup password when asked. If you made it with the app's 6 word phrase, type the phrase in lower case with one
space between the words, exactly as the app showed it. If you already have age installed (for example from your system's package
manager), plain `age -d -o backup.json <file>` does the same.

### What is inside

`backup.json` is plain text. For each wallet:

- `words`: your BIP 39 words, in order;
- `has_passphrase`: `true` if a 25th word is also needed. It is never in the file;
- `path`: always `m/44'/0'/0'`;
- `xpub`: for watch-only records, the public account key;
- `word_count` and `has_passphrase` on a level 2 record: how many words the paper has and whether a 25th word is also
  needed (the words and the 25th word are not in the file);
- `name`, `cold_level`, `seal` (the wallet seal code, absent for any wallet with a 25th word; a level 2 wallet with a 25th word keeps its xpub, and so every address, in the file) and `created`;
- the attached PDFs of the backup sheets, in base64.

**Warning: the decrypted `backup.json` holds your words. Anyone who reads it can spend your coins. Delete it when you
are done, and never leave it in a cloud folder.**

## Moving up to another wallet

Your words work in any wallet that restores BIP 39 words at `m/44'/0'/0'` on BSV. Type the same words (and the 25th
word) there and the same coins appear. SimplySats does nothing special for this and exports no file for it. Use it if
you ever want features SimplySats leaves out, such as app connections or tokens.

## Next

- [Restore](restore.md)
- [Backup file format](../backup-format.md) (technical)
