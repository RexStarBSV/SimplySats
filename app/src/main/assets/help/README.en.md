# SimplySats {#top}

Use this manual from the phone: it follows the order in which you will use the app. Tap a link to jump to a related
section, and the back arrow to return to where you were.

## Contents {#contents}

1. [What SimplySats is, and what it is not](#about)
2. [The three cold levels](#levels)
3. [Getting started](#start)
4. [Receiving](#receive)
5. [Sending](#send)
6. [Balance and History](#history)
7. [Backups](#backups)
8. [Restoring and importing](#restore)
9. [Sweeping a paper key](#sweep)
10. [Network and privacy](#privacy)
11. [What the phone verifies, and what it trusts](#verifies)
12. [The Inkan Checker](#inkan)
13. [Safety notes](#safety)
14. [Install, verify and update](#install)
15. [Works with other wallets](#interop)
16. [BRC standards used](#brc)
17. [Differences from SimplyCash](#simplycash)
18. [Languages](#languages)
19. [Reporting a security issue](#security-report)
20. [No warranty, and your responsibility](#warranty)
21. [Credits and licences](#credits)
22. [More documentation](#docs)

## What SimplySats is, and what it is not {#about}

**Beta.** SimplySats is a release candidate for testing. Use small amounts only, keep your recovery words on
paper, and try a restore before you trust it with more.

**Already running an earlier version? Install the new APK OVER the old app and tap Update. Do NOT uninstall it first,
and do NOT clear its data: either one erases every wallet on the phone, and only your recovery words bring them back.**
Steps: [Install, verify and update](#install).

Audits and bug reports are encouraged. Open an issue for a bug. For a security problem, follow
[Reporting a security issue](#security-report) instead of opening a public issue.

**A simple Android wallet for holding BSV in cold storage.** Your backup words restore every coin. The phone can be
watch-only, so it receives and shows the balance while the keys stay on paper or on a separate offline device.
Deposits are proven on the phone against block headers it checks itself. Lookups go over Tor, spread across public
servers run by different operators, and your extended public key (xpub) never leaves the phone.

SimplySats is a maintained fork and redesign of the [SimplyCash wallet](https://github.com/simplycash/simplycashwallet)
(MIT). SimplyCash has not been maintained for more than six years: its last code change was on 2020-08-19 UTC (commit
`773d541` on its main branch; the source says version 0.0.99, its last tagged release is v0.0.98). Its app also depended on its own sync server. SimplySats keeps the
simple shape that made SimplyCash good, rebuilds it natively for Android, and needs no server of its own: it asks
public servers over Tor and proves every deposit on the phone. SimplySats is an independent project. It is not affiliated with or endorsed by
Simply Cash Limited. It began from the MIT-licensed SimplyCash source, whose copyright notice is kept. It is not produced by the Tor Project and carries no guarantee from it. The built-in servers (GorillaPool and
Satoshi.io) are public servers of third parties, with no agreement with this project, and may stop serving at any time. More on the differences: [Differences from SimplyCash](#simplycash).

Free, open source under the MIT licence, BSV only. By RexStarBSV. The licences are in [Credits and licences](#credits).

### What it is {#is}

**It is** a small wallet for keeping BSV safe for years and making plain payments:

- one proven balance, one receive QR code, send, history, sweep ([Receiving](#receive), [Sending](#send), [Balance and History](#history), [Sweeping a paper key](#sweep));
- several wallets per phone, each with its own words, its own backup check and its own seal, so they are never confused;
- 24 BIP 39 words by default (12 as a choice), with an optional 25th word;
- one derivation path for life, `m/44'/0'/0'`, so any BIP 39 tool that takes a custom path can open your coins
  without SimplySats ([Restoring and importing](#restore));
- a backup check before the first receive: you type every word back, and no address appears until they match ([Getting started](#start));
- sweeps of old paper keys (WIF and BIP 38) and a one-way import of coins from other wallets (SimplyCash, other BIP 39 words, Electrum and ElectrumSV, old Electrum 1.x);
- PayMail send;
- an optional rate you type yourself, shown as a second figure beside your amounts (display only; SimplySats never looks up a price);
- an encrypted backup file in the open [age](https://age-encryption.org) format, which any computer opens with the
  bundled decryption tool, and a printable paper backup sheet ([Backups](#backups)).

### What it is not {#is-not}

**It is not:**

- a wallet for tokens or ordinals (outputs of 1 satoshi are never spent, so an ordinal sent to you is not burned as a fee);
- a BRC-100 app wallet: it connects to no apps;
- a PayMail receiver: it has no handle;
- a hardware wallet: a phone kept offline has no secure chip;
- a BCH or BTC wallet. SimplySats supports BSV only: no other networks, address formats, balances, scans or sweeps.

There are no accounts, no email, no analytics, no crash reporter, no announcement or update call, no fee and no paid
activation. Find new versions: More > About, or watch the repository's releases. There is no server of ours, and you do not need to run a node or a server either. See [Network and privacy](#privacy).

## The three cold levels {#levels}

You pick a level for each wallet when you make it. The app names the level of the wallet on screen. A wallet can later move to a colder level without moving coins or changing addresses: More > Change cold level.

- **1. Phone.** The keys are on the phone, sealed under your PIN or password and the phone's secure hardware. Words on paper. Not cold. Anyone who takes over this phone can spend. Simplest to use. Needs Android 11 or newer and a strong lock: a password of 8 or more characters or a PIN of 10 or more digits.
- **2. Paper.** The keys are on paper. The words are made on the phone, shown once and typed back for the backup check, then the phone keeps only the public account key (xpub). This phone cannot spend. To spend you type your words, with every radio off, for one payment. See [Sending from paper](#send-paper).
- **3. Offline signer.** The keys are on a separate offline device running a compatible offline signer. The phone keeps the xpub. Spends are signed on your offline device. A phone kept offline keeps your words away from the internet, but it has no secure chip like a dedicated hardware wallet. Payments go back and forth by animated QR code.

Level 3 is switched off for now: release builds show the choice greyed out and disabled with "Not available yet". Its
documentation stays in this repository so it can be audited alongside its code, see [More documentation](#docs).

Levels 2 and 3 work on Android 7.0 and newer. Level 1 keeps spendable keys on the phone, so it needs the stronger key protection in Android 11 and newer. Older versions lack it, and older phones often lack a secure chip. On a phone with Android 10 or older the app says so when you make or restore a wallet: level 1 is greyed out and level 2 is already chosen. A backup file made on a newer phone still opens there, and its level 2 and watch-only wallets restore; its level 1 wallets are left out, and each can be restored at level 2 by typing its words from paper.

Next: [Getting started](#start).

## Getting started {#start}

### Set up a wallet {#setup}

Setup offers five ways to begin: a new wallet, restore from words, import from another wallet, restore from a backup file, or watch a wallet from its public key. Nothing can receive money until the backup is proven. Choose the level first: [The three cold levels](#levels). To bring in an existing wallet, go to [Restoring and importing](#restore).

### Your words {#words}

The 24 words of a new wallet are shown once, with the path line and a seal. You write them on paper. On a real phone this screen blocks screenshots. The BIP 39 words of a new wallet are always English. A new wallet can also carry an optional 25th word. Write the path line under the words: see [Backups](#backups).

### Prove the backup {#prove}

You type every word back from your paper, in order, before the wallet opens. No address appears until they match. A wrong word or a wrong 25th word signs nothing.

The app says on the words screen of a new wallet and on the Backup wallet screen that clearing its data or uninstalling it erases every wallet: see [Safety notes](#safety).

Next: [Receiving](#receive).

## Receiving {#receive}

### Home {#home}

Home shows the proven balance, the amount that is reported but not yet proven, and your receive address as a QR code. The seal under the code lets you compare the address with the one on paper. Press and hold to scan. The terms are explained in [Balance and History](#history). After you unlock, the app opens on Home.

### Request an amount {#request}

Request an amount puts an amount into the QR code so the payer does not have to type it, or, with Receive any amount ticked, shows a plain address code with no amount. With nothing asked for, the payer chooses the amount.

### Show to payer {#show-payer}

After you request an amount, a full-screen view you turn to the payer: the amount and the QR code only, in a green frame with a soft ripple. Your balance, wallet name, seals and route are not shown. Double-tap to close. For a request with no amount it shows a plain address code in the green frame, and nothing that identifies you.

### The receive card {#receive-card}

The printed receive card shows the full address to hand to a payer, so its address seal can be recreated from the paper. Its Print ID and page seal never carry the wallet seal. See [Backups](#backups).

### While a sweep is waiting {#home-sweep}

While a sweep is not yet confirmed, Home shows no receive address, so that nobody who pays you can be linked to the coins you moved. See [Sweeping a paper key](#sweep).

### After a restore {#home-gap}

When a restore could miss coins because of a run of unused addresses, Home says how many more addresses are left before that point. See [Restoring and importing](#restore).

Next: [Sending](#send).

## Sending {#send}

Send reads `bitcoin:` links and QR codes (BIP 21): they open Send with the address and amount filled in. Payments can go to PayMail handles (send only). Which coins are spent is picked the same way on every device (BRC-221, see [BRC standards used](#brc)). Outputs of 1 satoshi are never spent.

### Check this payment {#check-payment}

Before anything is signed, the review shows who gets paid, the fee, where the change goes and the total leaving the wallet. Before every payment leaves, the signed transaction is compared with what you reviewed, byte for byte (outputs, amounts, change key, fee, coins), and checked again for scripts, signatures and fee caps. Check every address and amount before you send: payments cannot be reversed ([Safety notes](#safety)).

### Coins and fees {#fees}

Before every spend a second, independent operator is asked about each coin; if it says spent or does not know it, nothing is signed (unless you set the minimum of independent sources to 1, where a coin no second source could answer for needs your tick for that payment). The minimum of independent sources is set under Network ([Network and privacy](#privacy)). Only proven coins are spent; reported amounts are never spent ([Balance and History](#history)). The reason a second operator is asked, and what it learns, is in [What the phone verifies, and what it trusts](#verifies).

### Send to my wallets {#send-own}

Send can pick another wallet of this app from a list, so the address never passes through the clipboard. The review names the wallet and shows its seal.

### Sending from paper {#send-paper}

A level 2 wallet cannot spend by itself: you type your words, with every radio off, for one payment. The phone derives the account key from what you typed and compares it with the wallet's. Level 3 spends are signed on your offline device and go back and forth by animated QR code; every signature is checked against the key the phone derives itself, over the transaction the phone built (level 3 is switched off in this release, see [The three cold levels](#levels)).

### PayMail {#paymail}

PayMail send asks the host where to send. PayMail runs over Tor on its own circuit. Without Tor the app asks first, once per payment, and says plainly that the host and your network will see each other. What a PayMail host learns is in [Network and privacy](#privacy), and the standards used are in [BRC standards used](#brc). Receiving by PayMail is not supported: SimplySats has no handle.

Next: [Balance and History](#history).

## Balance and History {#history}

### Proven and Reported {#proven}

A payment counts as **Proven** only when its bytes hash to its transaction id and its Merkle proof folds to the Merkle root of a header the phone holds. Anything else is **Reported**, shown smaller and never spent. See [What the phone verifies, and what it trusts](#verifies).

### History {#history-list}

History lists every payment with its date and amount, marked Proven or Reported. Payments made by a sweep or an import carry a note of their own, such as From paper key or From wallet import, part 3 of 50. A note you write is never replaced. See [Sweeping a paper key](#sweep).

### Offline start {#offline-start}

The last proven balance shows with its age at every start, because each launch is offline ([Network and privacy](#privacy)). The receive address and QR still work.

Next: [Backups](#backups).

## Backups {#backups}

**The words are the backup.** The BIP 39 words (and the 25th word, if you chose one) restore every coin. No feature may
create state the words cannot recover: there are no labels, contacts, notes, handles or extra accounts for a coin to
depend on. Under the words you write one line, the **path line**:

```
BIP39  m/44'/0'/0'  P2PKH  gap 20  BSV
```

With the words and that line, any BIP 39 tool that takes a custom path finds your coins. Note: many Bitcoin (BTC)
wallets also open `m/44'/0'` by default. The coins of this wallet are BSV. To use the words, see [Restoring and importing](#restore).

Extra copies, all optional:

### The paper backup sheet {#paper}

Printed from the app (Print backup sheet). It holds everything except the words: numbered empty boxes to
write them in by hand, the wallet seal and code, the path, the word count, whether a 25th word is used (never the
word itself), and a watch-only card with the xpub QR. The watch-only card lets a phone watch the wallet and compare its seal; it cannot spend. Under each seal a small label says its kind and what it covers, and at the foot are a Print ID, the page number and a page seal. A receive card with an address QR can be added ([Receiving](#receive-card)). **Save as PDF**
writes the same sheet as a file (each save gets a fresh Print ID and page seals), with no words and no private key. Printing the words themselves is an opt-in with a typed
confirmation. The app never saves a page showing your words as an ordinary PDF file that anyone could open; such a
page is kept only inside the encrypted backup file. Every PDF the app does save carries no metadata: no date, no
device, no name or other identifying information. The seals on the page are explained in [The Inkan Checker](#inkan).

### The encrypted backup file {#backup-file}

More > Backup file writes your wallets into one file in the open age format, locked
with a separate backup password (12 or more characters, or a 6-word phrase the app makes). The app writes it, reads it
back and checks every wallet before it says it is done. The file also carries each wallet's backup sheet as a PDF.
**Also save the decryption tool** (ticked by default) writes a `simplysats-decrypt` folder, through the folder picker, with
the age tool for Windows, Linux and macOS, its licence, a short how-to and the hashes, and checks every file it wrote.

**Test backup file** opens a file and shows each wallet with its seal, changing nothing. Setup offers
**Restore from backup file** ([Restoring and importing](#restore)).

The 25th word is never in any file or on any printed sheet.

### Open your backup file without SimplySats {#open-file}

The backup file is a standard age file, so you never need SimplySats to read it. Use the bundled tool (in the
`simplysats-decrypt` folder, if you kept the choice ticked at export; the same files are in the repository under `app/src/main/assets/decrypt/`) or any age
v1 tool:

```
age -d -o backup.json simplysats-backup-2026-12-01.age
```

Type the backup password. It is used in Unicode NFC form, which most keyboards already give. A 6-word phrase from the app
is typed in lower case with one space between the words, exactly as shown. In `backup.json`, `words`
are your BIP 39 words, `has_passphrase` says whether a 25th word is also needed (it is never in the file), `path` is
`m/44'/0'/0'`, and watch-only records hold an `xpub` instead of words. Level 2 and level 3 wallets never keep their words on the phone,
so the backup file holds only their public key, never the words. A level 2 wallet comes back as level 2: you spend by
typing the words from your paper, as before. A level 3 wallet comes back watch-only: you see its addresses and balance,
and to spend you pair your offline signer again, because the pairing is not stored in the backup. Your coins are not
moved either way.

**Warning: the decrypted `backup.json` holds your words. Anyone who reads it can spend your coins. Delete it when you
are done, and never leave it in a cloud folder.**

Per system instructions (Windows, Linux, macOS, including the macOS first-open note) are in the repository guide to backups ([More documentation](#docs)). The backup file format is in the repository too.

### The PDF sheets inside the file {#pdf-inside}

Every backup file also carries each wallet's standard sheet as a PDF (no words, so you can print it again from a computer), in
the optional `attachments` list of `backup.json`. To write the PDFs out as files, from the folder that holds `backup.json`:

```
jq -r '.attachments[] | [.name, .data] | @tsv' backup.json | while IFS=$'\t' read -r n d; do printf %s "$d" | base64 -d > "$n"; done
```

Any JSON viewer works too: each entry has a `name` and its `data` as Base64. If you ticked "Include a printable words sheet" when
you made the file, a `kind: "words"` PDF is there as well. **That PDF is as secret as the words: it shows them, with the private
key. Delete it when you are done.**

### If the data is cleared {#cleared}

**Clearing the app's data, or uninstalling the app, erases every wallet and the unlock (the PIN or password) from the
phone.** On Android that is Settings > Apps > SimplySats > Storage > Clear data (or Clear storage), or Uninstall. Only the
words, or a backup file, bring a wallet back (for a level 2 wallet the file holds no words: only the paper can spend; a 25th word is never in the file). Android's own cloud backup and phone-to-phone transfer carry none of the app's data, by design (every domain is
excluded in the manifest), so a new phone starts empty and is restored from the words or a backup file. See [Restoring and importing](#restore).

Next: [Restoring and importing](#restore).

## Restoring and importing {#restore}

### Restore from words {#restore-words}

Type the words of a wallet you already have, and pick its level and its number of words. With the words and the path line, any BIP 39 tool that takes a custom path can open your coins: your words, the path `m/44'/0'/0'`, ordinary P2PKH addresses, a look-ahead of 20 unused addresses. SimplySats does not search other paths. The words are checked against the wallet's key ([What the phone verifies, and what it trusts](#verifies)).

### Restore from a backup file {#restore-file}

Setup offers Restore from backup file. See [Backups](#backups) for how the file is made and opened, and for what each level comes back as.

**Restoring a file only adds wallets.** It never replaces or erases a wallet that is already on the phone. A wallet of the file that is already here is skipped and keeps its name and level. A different wallet is added next to the ones you have, up to 100 wallets on one phone.

The file's address book and notes are added to yours; where both have the same entry, yours stays. A coin that is frozen in the file is frozen on the phone too, even if you unfroze it after making that file. You can unfreeze it again. An older file does not hold wallets you added later, so make a new backup file after adding one.

A file whose wallets are all on the phone already still brings back its frozen coins, notes and address book: tick nothing and press Restore. This also works when the phone holds 100 wallets.

### Watch a wallet {#watch}

SimplySats can watch any account xpub. A watch-only wallet receives and shows the balance and cannot spend. The paper sheet carries an xpub QR that other watch tools can read ([Backups](#paper)).

### Restore safety {#restore-gap}

A restore never goes more than 20 unused addresses past the last proven payment. When a restore could miss coins because of a run of unused addresses, Home says how many more addresses are left before that point. A restore from words and a restore from a backup file ask two operators about every address and name any operator that left out what another reported; a watch-only xpub does not. A restore is the least private moment: see [Network and privacy](#privacy).

### Import from another wallet {#import-cash}

Your SimplyCash words do not open as a SimplySats wallet, because the path is different. **Import from another wallet**
moves the coins instead: it derives the old keys under both the standard and the pre-0.0.80 derivation, scans over Tor,
shows what it found, and sweeps the BSV into your SimplySats wallet, by default as one transaction per old address, each to its own unused receive address, so the old addresses are never linked on the chain (or in one payment, if you choose). The import is one way. Payments made by an import carry a note such as From wallet import, part 3 of 50 ([Balance and History](#history)). The differences between the two wallets are in [Differences from SimplyCash](#simplycash).

### Electrum seeds {#electrum}

Electrum and ElectrumSV seeds as a restored wallet: detected and explained, not opened (the import from another wallet sweeps their coins in). Other address types or paths, for example BIP 84, do not work either.

Next: [Sweeping a paper key](#sweep).

## Sweeping a paper key {#sweep}

Sweep moves the coins of an old paper key into this wallet. A sweep reads WIF keys (compressed or not) and BIP 38 keys (both kinds), from any wallet, proven coins only. It shows what was found, what is listed but not swept and the fee, and lets you choose Keep apart or One payment. It warns when the paper key was typed into an online phone.

With Keep apart chosen, each old address is swept in its own transaction. The review lists the fee of both choices, then each transaction with its amount, its fee and the fresh address and seal it pays. Nothing on the chain links the old addresses together.

When only some transactions of a sweep went out, the app says how many, and why each of the others did not. Send again is offered only where it can help. The paper or the words stay safe until every transaction is settled.

While a sweep is not yet confirmed, Home shows no receive address ([Receiving](#home-sweep)). The payments carry an automatic note in History, such as From paper key ([Balance and History](#history)). Sweeps use circuits of their own ([Network and privacy](#privacy)).

Next: [Network and privacy](#privacy).

## Network and privacy {#privacy}

### How the phone connects {#connects}

- **Offline at every start.** Each launch is offline: no Tor, no network at all. The last proven balance shows with its
  age, and the receive address and QR still work. Anything that needs the network asks "Go online?" first. Online lasts
  until you close the app.
- **Tor by default.** Tor (Arti, the Tor Project's Rust client) is built into the app. "Connect without Tor" exists
  for when you need it: off at every start, never saved, behind a plain warning, with a banner on every screen while on.
- **The xpub never leaves the phone.** Lookups go one address at a time, as ElectrumX script hashes, never as one
  "here is my wallet" call.
- **Spreading.** Each address is assigned to one operator by a keyed hash, so in routine use no single operator sees
  the whole wallet. Each operator's share is cut into small batches, each on its own Tor circuit. Broadcasts, header
  downloads, sweeps and PayMail use circuits of their own.
- **Block explorer: off, and Tor Browser only.** On a payment you can always **Copy full ID**: the whole transaction id goes
  to the clipboard, marked private, and comes off it again after about two minutes. **Open in explorer** is off until you
  set your own explorer in the menu (**Block explorer**: an address such as `https://whatsonchain.com/tx/` (the app adds the transaction ID), `https://`, or `http://` for a
  `.onion` address). It then hands the page to Tor Browser, and to no other browser, because the app's own Tor cannot
  carry another app's page. If Tor Browser is not installed, nothing opens and the address is shown to copy. The explorer
  learns which transaction you looked at and that you care about it; it can link several lookups in one Tor Browser
  session (use New Identity between lookups), and a lookup soon after a payment suggests you sent or received it. Before it hands the link over, the app checks that the installed Tor Browser is signed with the Tor Project's certificate
  (pinned in the app). If that cannot be confirmed, nothing opens and the address is shown to copy. Nothing contacts an explorer unless you turned it on
  and tapped.
- **No logs that matter.** Logs hold no key, word, address or amount. A transaction id is cut to 8 characters, and error texts are kept as the system gives them.

You choose how many independent sources must check your coins on the Network screen. Public ElectrumX servers are spoken to with protocol 1.4, over Tor.

### What each party learns {#learns}

- **A lookup operator, routine use.** Learns: the addresses assigned to it (with the two built-in operators, about half), in fixed batches of up to 4 per round of a pass, and when they were asked. Does not learn: your IP address, the xpub. How SimplySats closes the gap: Every request goes through Tor, so the operator sees an exit address, not yours. Addresses are asked one at a time as script hashes, never as a wallet. A keyed hash splits them between operators, and each batch uses its own circuit with pauses between batches. Timing can still hint that batches belong together; the pauses reduce this and do not remove it. A transaction is fetched once, on the first group that listed it, so an operator may see that two of its groups belong to one wallet. If an operator cannot give a transaction, the other operator is asked for it and learns its id.
- **The same, during a restore from words or from a backup file.** Learns: every address of the wallet (restore from words and from a backup file ask two operators about each address; a watch-only xpub does not). Does not learn: your IP address, the xpub. How SimplySats closes the gap: Same Tor circuits and batching. Asking two operators is deliberate: one lying operator cannot hide coins. The cost is that each of the two sees the addresses, so a restore is the least private moment. The words stay on the phone.
- **The second operator, before a spend.** Learns: the addresses of the coins about to be spent. Does not learn: your IP address, the xpub. How SimplySats closes the gap: Only the coins being spent are asked, on a circuit of their own. This check is what stops a single operator from feeding you a false coin.
- **A header source.** Learns: that someone downloads headers. Does not learn: your addresses. How SimplySats closes the gap: Headers are public data and carry no address. The request runs on its own Tor circuit, and headers are accepted only by the most-work rule, so a source cannot pass off headers without real proof of work. One block of real work from the first source is enough to extend the chain, so a large payment is worth waiting several blocks for.
- **The broadcast servers.** Learns: one transaction. Does not learn: your IP address. How SimplySats closes the gap: Broadcast uses a fresh Tor circuit, separate from lookups, so a server cannot tie the transaction to the lookups by the circuit. The broadcast servers are the lookup operators, so an operator that also answered your lookups sees which of its addresses are in the transaction and can guess by timing. The transaction itself is public by nature.
- **A PayMail host.** Learns: the amount, the payment, the name of its own user. Does not learn: your IP address, your other addresses. How SimplySats closes the gap: PayMail runs over Tor on its own circuit. Without Tor the app asks first, once per payment, and says plainly that the host and your network will see each other.
- **Your relay bridge, if you add one.** Learns: the transactions you send. Does not learn: your addresses. How SimplySats closes the gap: Off unless you add it. It runs through Tor like every other server. Your own bridge is the only way a server of your choosing sees your sends.
- **Your phone network or Wi-Fi.** Learns: that the phone uses Tor. Does not learn: anything else. How SimplySats closes the gap: Tor hides which servers and what is asked. "Connect without Tor" is off at every start, never saved, and shows a banner on every screen while on.
- **Us.** Learns: nothing. There is no server of ours. How SimplySats closes the gap: There is no account, no analytics and no update check. The About button only hands the releases link to your browser, after asking; the app itself sends nothing. Logs hold no key, word, address or amount.

The detail of lookups, spreading and circuits is in the repository reference ([More documentation](#docs)). What the phone checks for itself: [What the phone verifies, and what it trusts](#verifies).

Next: [What the phone verifies, and what it trusts](#verifies).

## What the phone verifies, and what it trusts {#verifies}

### Verified on the phone {#verified}

- **Block headers.** The app ships a checkpoint and a ladder of hashes from the genesis block, and checks every new
  header for proof of work, linkage, the difficulty rule and the time rules. The chain with the most work wins. A
  server can offer headers, and every header must carry real proof of work, but a header from one source is taken at once: the phone does not wait for a second source or for blocks on top. For a large amount wait for several more blocks before you rely on it.
- **Every deposit.** A payment counts as **Proven** only when its bytes hash to its transaction id and its Merkle proof
  folds to the Merkle root of a header the phone holds. Anything else is **Reported**, shown smaller and never spent. ([Balance and History](#history))
- **Every payment you make**, before it leaves: the signed transaction is compared with what you reviewed, byte for
  byte (outputs, amounts, change key, fee, coins), and checked again for scripts, signatures and fee caps. ([Sending](#check-payment))
- **Level 3 signatures** (level 3 is switched off in this release). Every signature from the offline signer is checked against the key the phone derives itself,
  over the transaction the phone built.
- **The words you type.** At the backup check, at restore and at every paper spend, the phone derives the account key
  from what you typed and compares it with the wallet's. A wrong word or a wrong 25th word signs nothing. ([Prove the backup](#prove))

### Trusted, and how the trust is limited {#trusted}

- **That a coin is still unspent.** Nobody can prove that. Before every spend a second, independent operator is asked
  about each coin; if it says spent or does not know it, nothing is signed (unless you set the minimum of independent sources to 1, where a coin no second source could answer for needs your tick for that payment).
- **That no deposit was hidden.** A server can leave a payment out. A restore from words and a restore from a backup file ask
  two operators about every address and name any operator that left out what another reported; a watch-only xpub does not.
- **The servers' discretion.** A server learns which addresses it is asked about. See [Network and privacy](#learns).

The full list of what the app defends against, and what it cannot, is in the
security model of the repository guide ([More documentation](#docs)).

### Covering the screen with another app {#overlay}

Some apps can draw over other apps, and a hostile one could try to make you tap something other than what you see.
SimplySats ignores every touch that arrives while another window covers it, and says so: "Another app is drawing over
SimplySats. Close it to continue." On Android 12 and newer it also asks the phone to hide other apps' overlay windows
while SimplySats is open (the normal permission HIDE_OVERLAY_WINDOWS, no prompt), so screen dimmers, blue-light filters
and chat bubbles disappear while you use it and return when you leave. Accessibility services are not overlays and are
not affected. On Android 7 to 11, where overlays cannot be hidden, a screen dimmer or blue-light filter app makes
SimplySats ignore taps until that app is turned off.

### Scanning, copying and the receive hold {#scanning}

- **Light.** Scan screens on a phone with a flash have a light button for reading a code in the dark. It goes off when you leave the screen, when the app goes to the background and when it locks.
- **Speed.** The camera size follows the largest code a screen can receive. Animated and Home scans start small and step up if nothing reads, and a steady 30 frames a second is requested. A frame that does not read is tried again turned 90 degrees, and every code the app shows is first checked with the scanner's own reader and drawn again if it would not read.
- **Battery saver.** Battery saver slows the camera: turn it off while scanning a moving code. When it is on, the scan and code screens show a one-line hint with a button that opens the phone's battery saver settings.
- **Seals.** An address seal is drawn at least 48 dp tall beside an address and 96 dp tall on the review of a send or a sweep, so it can be compared with the paper.
- **Clipboard.** Everything the app copies (an address, an xpub, a transaction id, a link) is marked private and comes off the clipboard after about two minutes.
- **Receive hold.** While a restore or import check is unfinished (running, cancelled, failed or deferred), no receive address is shown on Home, in the receive list, on a backup or print sheet, or as a sweep or own-wallet destination. **Check again** on Home starts the check again.

## The Inkan Checker {#inkan}

The Inkan Checker is a live seal checker for seals of the open Inkan seal standard (BRC-145): any kind, and the page seals of paper pages. Type a kind and some data, or a Print ID and page number, and see the seal and code as you type, to compare with a seal on paper or on another screen.

The app draws the wallet, address and release seals with the Inkan standard, and any Inkan checker can verify the seals SimplySats draws. The checker in this app and the Inkan web verifier do the same job. A standalone Inkan Checker app, for checking seals without a wallet, is planned for the Inkan repository at <https://github.com/RexStarBSV/Inkan>. It is not available yet.

The release seal of this app is compared in [Install, verify and update](#install). Printed seals: [Backups](#paper).

## Safety notes {#safety}

- **Clearing the app's data, or uninstalling the app, erases every wallet and the unlock from the phone.** Only your words or a backup file bring a wallet back. See [If the data is cleared](#cleared).
- Nobody from this project will ever ask for your recovery words, your keys or your PIN.
- Lost words cannot be recovered by anyone, and payments cannot be reversed. Check every address and amount before you send, keep the paper backup safe, and test your restore with a small amount before you rely on it.
- At the unlock, each wrong try with your PIN or password waits longer than the one before.
- A decrypted `backup.json` and a words PDF are as secret as the words: delete them when you are done ([Open your backup file](#open-file)).
- Type a paper key only on a phone you trust: the sweep warns when it was typed into an online phone ([Sweeping a paper key](#sweep)).
- The app warns, and refuses to create wallets, take words or keys, or spend, when it finds it runs inside a cloner or a virtual-space app (an existing wallet can still be shown, backed up and erased); in another user space (a second user, a work profile, Secure Folder) it only says so and refuses nothing.
- What the app collects is written in the privacy notice of the repository: nothing.

Related: [No warranty, and your responsibility](#warranty) and [Reporting a security issue](#security-report).

## Install, verify and update {#install}

SimplySats is an Android app (Android 7.0 or newer; level 1 needs Android 11 or newer). It is published on the repository's release page (https://github.com/RexStarBSV/SimplySats/releases) as
`simplysats-universal.apk` (phones: one file for both arm64-v8a and armeabi-v7a) and `simplysats-emulator-x86_64.apk`
(**emulators only, not for phones**). The page lists each APK's SHA-256 and carries its **release seal** from the open Inkan seal standard (BRC-145).

### Before you install {#before-install}

Before you install, on a computer:

1. Download `simplysats-universal.apk`. Use the x86_64 file only inside an emulator.
2. Compute its SHA-256 and compare it with the release page:
   - Linux: `sha256sum <file>.apk`
   - macOS: `shasum -a 256 <file>.apk`
   - Windows: `certutil -hashfile <file>.apk SHA256`
3. Compare the release seal's full `ik1` code (`ik1` and 64 more hex digits). The release carries a sidecar (`<apk>.inkan.json`)
   and the seal image (`<apk>.inkan.png`). The seal is computed from the SHA-256 of the APK. The picture and the shorter
   `short_code` in the sidecar are labels to recognise a file by, never a check: they hold few bits, and someone who can
   grind a changed file could make one that matches. The SHA-256 (step 2) and the full code are the real check. An Inkan
   verifier recomputes the seal from the downloaded file: the [web verifier](https://rexstarbsv.github.io/Inkan/web/inkan-verify.html)
   runs in a browser and needs no account (see [The Inkan Checker](#inkan)).
4. Check the signing certificate: run `apksigner verify --print-certs simplysats-universal.apk` (`apksigner` is in the Android
   SDK build-tools folder, which is usually not on the PATH). The line `Signer #1 certificate SHA-256 digest` must equal
   the line in `releases/signing-certificate.sha256.txt` in this repository at the release's tag. That file is the one value
   that is kept apart from the release page and does not change from one release to the next, so someone who can replace the
   files on the release page cannot also change it. If the file holds no value yet, no release has been signed with the key.

Nobody from this project will ever ask for your recovery words, your keys or your PIN.

One app lock (PIN or password) covers every wallet on the phone. A wallet's optional 25th word and the password of
each backup file are separate secrets of their own.

The lock: one rule for every wallet, watch-only included: a PIN of 10 or more digits or a password of 8 or more characters. A shorter lock from an
older version still opens the app, then the app asks for a new one before going on (the wallet data is untouched). Wrong PIN or password: the first 4 tries are free, then the wait doubles from 1 second up to 5 minutes. Nothing is
ever wiped. The full table is in the security model of the repository guide ([More documentation](#docs)).

The app also locks itself when it sits in front, unlocked, for 5 minutes without a touch or a key press. Menu > Auto-lock sets it to 1, 2, 5, 10 or 15 minutes; there is no "never". A moving QR code or a running scan does not count as use, and a payment being sent or a backup file being written finishes before the lock, for at most 5 more minutes.

### After you install {#after-install}

After installing, More > About and licences shows the package name (it must be
`io.github.rexstarbsv.simplysats`; Android's App info does not show it), the version name and code, the
installed app file's SHA-256, its seal code and seal, the signing certificate's SHA-256 and the source commit. A tampered
app, or a copy of it, can lie about itself, so the strong check is the one on the computer, before you install. The app
also warns, and refuses to create wallets, take words or keys, or spend, when it finds it runs inside a cloner or a
virtual-space app (an existing wallet can still be shown, backed up and erased); in another user space (a second user, a
work profile, Secure Folder) it only says so and refuses nothing. A lookalike with another package name cannot be seen
from inside (the app does not ask for the permission to list other apps), so only the checks above catch that.

Permissions: `INTERNET` (only used after you go online), `CAMERA` (scanning QR codes), `ACCESS_NETWORK_STATE` (a normal permission:
it lets the app ask the phone whether any network is connected, to tell "no network" from "Tor is blocked"; it reads nothing else
and sends nothing) the fingerprint library's biometric permissions and `io.github.rexstarbsv.simplysats.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (a signature permission of the androidx.core library that guards the app's own receivers). It also uses the normal permission `HIDE_OVERLAY_WINDOWS` (no prompt): on Android 12 and newer it asks the phone to hide other apps' overlay windows while SimplySats is open. The app also looks only for the two Tor Browser package names (a package query, not a permission) to tell whether Tor Browser is installed; it cannot see any other app. The release build fails on any other permission.

### Updating {#updating}

Already running an earlier version? Install the new APK OVER the old app and tap Update. Do NOT uninstall it first, and do NOT clear its data: either one erases every wallet on the phone, and only your recovery words bring them back ([Safety notes](#safety)). When a new beta arrives, find it under More > About, or watch the repository's releases. The version, source commit, signing certificate SHA-256 and seal codes (`ik1`) of a release are on its GitHub release page
and, with the following release, in `releases/<version>/`. A tagged tree cannot hold its own hashes.

The seal picture and the short code are labels only; the SHA-256 and the full code are the check. The records of every release (seal files, `SHA256SUMS`, certificate fingerprint) are in the `releases/` folder of the repository.

### Builds {#builds}

The build is reproducible: no build time goes into the APK, dependencies are pinned, and two clean builds of the same commit give the same unsigned APK. The Tor library is built into the app, and a build without a complete Tor library fails; it never makes an app that runs without Tor. The build steps are in the repository (https://github.com/RexStarBSV/SimplySats). `gold/` holds frozen test vectors that every build runs. A change that breaks one fails the build. Changing a gold file needs a dated decision there, or the build fails. `gold/FORMAT-LEDGER.md` lists every format the phone writes. A format version is never redefined; a change is a new version, and every release must still open every old one. The restore constants (`m/44'/0'/0'`, chains 0 and 1, P2PKH, compressed keys, address version `0x00`, gap limit 20) can never be changed.

## Works with other wallets {#interop}

What is known to work, each with where it is described. Nothing here names a particular wallet as able to open SimplySats words: that is claimed only after a hands-on test.

- **Any BIP 39 tool that takes a custom path.** Your words, the path `m/44'/0'/0'`, ordinary P2PKH addresses, a look-ahead of 20 unused addresses. SimplySats does not search other paths. See [Restoring and importing](#restore-words).
- **SimplyCash, one way.** Its coins move into a SimplySats wallet, with both of its derivations scanned. See [Import from another wallet](#import-cash).
- **Electrum and ElectrumSV words, one way.** Words of the standard kind (Electrum 2 and later, ElectrumSV), with their seed extension if they have one, and the old Electrum 1.x words, are read by More > Import from another wallet, and their coins are swept into a SimplySats wallet. Segwit and two-factor Electrum words are not read. A phrase that fits two kinds of wallet is looked up both ways and you pick. See [Import from another wallet](#import-cash).
- **Other BIP 39 wallets, one way.** Their words at `m/44'/0'/0'`, `m/44'/236'/0'`, `m/44'/145'/0'` or a path you type, swept the same way.
- **Paper keys from any wallet.** A sweep reads WIF keys (compressed or not) and BIP 38 keys (both kinds). See [Sweeping a paper key](#sweep).
- **PayMail, sending only.** Payment destinations (BRC-28) and BEEF payments (BRC-70), checked against four public hosts on 2026-12-06 with no payment sent (see [BRC standards used](#brc)). Receiving by PayMail is not supported. See [Sending](#paymail).
- **`bitcoin:` links and QR codes (BIP 21).** They open Send with the address and amount filled in. See [Sending](#send).
- **An offline signer.** Any offline signer that speaks the cold-signer wire format, carried by animated QR (BRC-225). Level 3 is switched off in release builds. See [The three cold levels](#levels).
- **Watch-only.** The paper sheet carries an xpub QR that other watch tools can read, and SimplySats can watch any account xpub. See [Backups](#paper) and [Watch a wallet](#watch).
- **Public ElectrumX servers.** Protocol 1.4, over Tor. See [Network and privacy](#privacy).
- **Inkan seals (BRC-145).** Any Inkan checker can verify the seals SimplySats draws. See [The Inkan Checker](#inkan).

Known not to work:

- Electrum and ElectrumSV seeds as a restored wallet: detected and explained, not opened (the import from another wallet sweeps their coins in; see [Electrum seeds](#electrum)).
- BRC-100 apps.
- Other address types or paths, for example BIP 84.
- Receiving by PayMail.
- Atomic BEEF (BRC-95).

## BRC standards used {#brc}

A BRC is a Bitcoin Request for Comments: the open specifications of the BSV ecosystem, maintained in the [BRCs repository](https://github.com/bsv-blockchain/BRCs). Statuses reflect the code of this version.

In the status, AUTHORED means the author of this wallet wrote the standard; IMPLEMENTED and PARTIAL say how much of it the code does.

- **BRC-10: Merkle proof standardised format.** Uses the proof shape (index, sibling nodes, target) to check a payment against a block header; the proof is built from the merkle branch an Electrum server sends, and the BRC-10 JSON of an indexer is not read. Status: PARTIAL: the proof shape and check only. Where: `core/.../Tsc.kt`.
- **BRC-28: Paymail Payment Destinations.** Asks a PayMail host where to send, for PayMail send; a host with only the basic destination is paid only to one plain address. Status: PARTIAL: sender side only; one read-only live probe over Tor reached four public hosts (see below), no payment sent. Where: `core/.../paymail/PayMail.kt`.
- **BRC-62: Background Evaluation Extended Format (BEEF) Transactions.** Builds the BEEF handed to a PayMail host; incoming BEEF is not read by the app (the reader exists for tests only). Status: PARTIAL: builds only. Where: `core/.../Beef.kt`, `paymail/PaymentBeef.kt`.
- **BRC-70: Paymail Receive BEEF.** Sends a payment to a PayMail host as BEEF. Status: PARTIAL: sender side only; one read-only live probe over Tor reached four public hosts (see below), no payment sent. Where: `core/.../paymail/PaymentBeef.kt`.
- **BRC-74: BSV Unified Merkle Path (BUMP) Format.** Builds the merkle proofs inside the BEEF and checks each against a header the phone holds before it is sent; the reader exists for tests only. Status: PARTIAL: builds and checks; the app reads none. Where: `core/.../Bump.kt`.
- **BRC-145: Registry-Free Typed Content Anchor with On-Chain Code Provenance.** Draws the wallet, address and release seals (Inkan). Status: AUTHORED; anchor layer IMPLEMENTED, checked against the standard's vectors. Where: `inkan/`, `core/.../data/InkanSeals.kt`.
- **BRC-221: Deterministic, Order-Independent Coin Selection for Privacy Wallets.** Picks which coins to spend, the same way on every device. Status: AUTHORED; IMPLEMENTED, checked against the standard's vectors. Where: `core/.../CoinSelection.kt`.
- **BRC-225: Animated-QR Air-Gap Transport for Arbitrary Payloads.** Carries a send to the offline signer and the signature back. Status: AUTHORED; IMPLEMENTED (draws 160-byte frames, reads any size). Where: `core/.../signer/AnimatedQr.kt`.

PayMail against real hosts: on 2026-12-06 a one-off, opt-in probe ran the production PayMail client over Tor against the public hosts simply.cash, relayx.io, twetch.com and handcash.io, using made-up aliases. It read each host's capability document and SRV record and asked for a payment destination. Three hosts (simply.cash, relayx.io, handcash.io) answered with a clean "not found" or "bad request" for the unknown alias, and the client reported each as a typed refusal; twetch.com served a web page instead of a PayMail document and the lookup ended in a typed refusal. Every request went through Tor with no direct connection. What was not tested live: any signed request, sender validation, public-key lookup, receiving a transaction or BEEF, the success path for an existing alias, redirects (no host redirected, so those rules are covered by unit tests only), onion hosts and TLS failures. No money was sent. Hosts change, so this is a dated observation, not a guarantee that any host will accept a payment. The probe is `LivePayMailProof` in `core/src/test/.../paymail/` and runs only when asked (`SIMPLYSATS_LIVE=1`); it is not part of the normal test run. The second DNS-over-HTTPS resolver (Quad9) answers without a stated length; that path is covered by unit tests, not by a live run.

Not supported, although the specifications exist: BRC-100 (the app wallet interface, see [What it is not](#is-not)), BRC-95 (Atomic BEEF: payments are sent as plain BEEF) and BRC-30 (extended format, removed from the code).

## Differences from SimplyCash {#simplycash}

SimplyCash was a BSV wallet by Simply Cash Limited, published under the MIT licence. It had a short, clear shape: one
balance, one large receive QR, a small menu, and a cold wallet flow between two phones. Its last code change was on
2020-08-19 UTC (commit `773d541`; the source says version 0.0.99, its last tagged release is v0.0.98), more than six years ago, and its stack (Ionic 3, Angular 5,
Cordova Android 8.1) can no longer ship on current Android. It also depended on its own sync server. SimplySats exists
to give that shape a maintained, redesigned home for BSV cold storage. The screens, layout, navigation and flow are
kept. The code is not: SimplySats is written again in Kotlin, and no upstream source file, style sheet, image or string
ships.

- **Maintenance.** SimplyCash (last release line 0.0.99): Last code change 2020-08-19 UTC; last tagged release v0.0.98. SimplySats: Maintained.
- **App stack.** SimplyCash: Ionic 3, Angular 5, Cordova (keys in a web view). SimplySats: Native Kotlin and Jetpack Compose.
- **Chain data.** SimplyCash: Its own sync server; the wallet's xpub was sent to it on connect. SimplySats: Public ElectrumX servers of different operators, over Tor; the xpub never leaves the phone.
- **Balance.** SimplyCash: As reported by the server. SimplySats: Proven on the phone against checked block headers.
- **Network.** SimplyCash: Direct. SimplySats: Offline at every start, Tor by default.
- **Derivation path.** SimplyCash: `m/44'/145'/0'`, free-text path field, a non-standard derivation before 0.0.80. SimplySats: `m/44'/0'/0'` for life, no path field.
- **Backup step.** SimplyCash: Wallet made silently, could receive at once. SimplySats: Every word typed back before the first receive.
- **25th word.** SimplyCash: Stored beside the words. SimplySats: Never stored.
- **Keys at rest.** SimplyCash: Key taken straight from the password, no salt, no integrity check; a constant key when protection was off. SimplySats: Argon2id plus the phone's secure hardware; no "protection off".
- **Cold storage.** SimplyCash: A second phone running the app. SimplySats: Paper (level 2) or a compatible offline signer (level 3).
- **Restore safety.** SimplyCash: No limit on unused addresses. SimplySats: Never more than 20 unused addresses past the last proven payment.
- **Encrypted backup.** SimplyCash: None. SimplySats: An age file, readable on any computer.
- **Paper keys.** SimplyCash: Sweep. SimplySats: Sweep of WIF and BIP 38 (both kinds), proven coins only.
- **PayMail.** SimplyCash: Send and receive (`handle@simply.cash`). SimplySats: Send only, no handle.
- **Removed.** From SimplySats: Merchant (BIP 270) payments, contacts and notes, private key export, social sharing, clipboard quick-send, block explorer links on by default (an optional, off-by-default Open in explorer now exists, see Network and privacy), announcements and update prompts, notifications, the automatic fiat price feed (you can type your own rate instead), iOS.

To bring your SimplyCash coins over, see [Import from another wallet](#import-cash).

Theme: every install starts in Dark. The menu, then Theme, offers Follow the phone, Light and Dark, and the app remembers your choice. Android has a phone-wide dark theme only from Android 10, so on Android 7, 8 and 9 Follow the phone always shows the light theme. Clearing the app's data resets the choice to Dark.

Copy and paste: a long press copies a seal code (the full code), a shown address (the full address), a PayMail name or the code of a payment request (the payment link). A long press on an enlarged seal offers Copy code, Share image and Save image, a PNG named by the short code with no metadata. Paste works in the public fields (xpub, Inkan Checker, address book, PayMail, send address and amounts) and is blocked in recovery words, private keys and passwords. A BSV amount with more than 8 decimal places is refused. A point is the decimal mark; a comma only groups thousands (1,000) and any other comma is refused.

## Languages {#languages}

The app is in English, German, Spanish, French, Japanese, Portuguese, Russian and Chinese (Simplified). The
translations are new, and the app says so. The BIP 39 words of a new wallet are always English. This manual follows the language of the app and falls back to English. To report or fix a translation problem, see the translations page of the repository ([More documentation](#docs)).

## Reporting a security issue {#security-report}

Please report security issues privately, through GitHub's private vulnerability reporting on this repository
(Security, then Report a vulnerability). If you cannot use it, email **SimplySats@protonmail.com** (or the author at
**RexStarBSV@protonmail.com**). Do not open a public issue for a security problem. Include the version or
commit, what you found and how to reproduce it. Never send your words, keys or a backup file that holds real coins.
The repository has a security policy page.

## No warranty, and your responsibility {#warranty}

SimplySats is free software provided as it is, with no warranty of any kind, as the MIT licence says. You are
responsible for your recovery words, your password and your payments. Lost words cannot be recovered by anyone, and
payments cannot be reversed. Check every address and amount before you send, keep the paper backup safe, test your
restore with a small amount before you rely on it, and read what the app does not do in the
security model. The app shows the same notice under More. What the app collects is
written in the privacy notice: nothing. See also [Safety notes](#safety).

## Credits and licences {#credits}

SimplySats is released under the **MIT licence**, with two copyright lines:

```
Copyright (c) 2018 Simply Cash Limited
Copyright (c) 2026 RexStarBSV
```

- **SimplyCash** (MIT, Copyright (c) 2018 Simply Cash Limited): SimplySats is a fork and redesign of it. Screen layout
  and flow based on the Simply Cash wallet. "Simply Cash" and "SimplyCash" are names of their owner, used here only to
  say where the design came from. No upstream brand art, app id or signing key is used.
- **The open Inkan seal standard (BRC-145)**: the Kotlin engine is vendored unchanged under `inkan/` under the Apache
  License 2.0, with its LICENSE and NOTICE. Its conformance vectors are CC0. The Inkan mark is not used.
- **age** v1.2.1 (filippo.io/age, BSD-3-Clause): the bundled decryption tool, built from source, with its licence in
  `app/src/main/assets/decrypt/AGE-LICENSE.txt` and the licences of the Go code compiled into it in `GO-LICENSES.txt`.
- **Arti** (the Tor Project, MIT OR Apache-2.0) and every crate it links, each under its own licence; the list and every
  text are in THIRD-PARTY-NOTICES, made from `tor-shim/Cargo.lock` by `tools/third_party_notices.py`.
- **Bouncy Castle** (MIT-style licence); **AndroidX, Jetpack Compose, CameraX, Kotlin, kotlinx.coroutines, ZXing**
  (Apache-2.0); **desugar_jdk_libs** (GPL-2.0 with the Classpath Exception); **libyuv** inside CameraX (BSD-3-Clause).
- **The BIP 39 English word list**, from python-mnemonic (MIT, Pavol Rusnak), and **the nine other official BIP 39 word
  lists** from bitcoin/bips (MIT), read only by the import from another wallet. **The Electrum 1.x word list** (1626
  words, MIT, Copyright (C) 2011 thomasv@gitorious), from Electrum, read only by that import for old Electrum phrases.
- **hbgnostic/simplycash-recovery** (MIT): the SimplyCash key layout, including the pre-0.0.80 derivation and the
  identity key at `/2/0`, was cross-checked against its write-up and code. No code of it is in SimplySats.

The full list of third-party notices is in NOTICE, the licence texts are in THIRD-PARTY-NOTICES,
and the app carries both files with LICENSE: More > About and licences shows them when you tap the licence and library lines.

## More documentation {#docs}

The repository is at https://github.com/RexStarBSV/SimplySats. Its docs folder holds the full user guide and the technical reference.

- Governance roadmap: who maintains SimplySats today and how control is meant to spread.
- User guide: installing, updating and migrating, getting started, making a wallet, changing a wallet's level, receiving, your balance, sending, my coins are held,
  spend from paper, offline signer (switched off in this release),
  backups, reading your paper backup, Inkan Checker, restore, importing a wallet, sweep a paper key,
  import from another wallet, network,
  languages, security model,
  troubleshooting and FAQ.
- Technical reference: keys and paths, headers,
  proofs and states, lookups and privacy,
  gap rules, spending,
  backup file format, level 3 wire format (switched off in this release),
  storage formats, gold vectors,
  building and releases, maintaining.

Back to the top: [Contents](#contents).
