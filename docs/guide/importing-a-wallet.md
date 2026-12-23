# Importing a wallet from its words

**Restoring or importing a wallet never moves your coins.** Your coins are not in the app and not in the words. They sit
on the chain, at addresses that your words can work out. Typing the words into SimplySats only lets the app work out the
same addresses and look at them. It makes no payment, so it costs no fee and puts nothing new on the chain.

The only thing that moves coins is a payment you make yourself: Send, Sweep, Import from another wallet, or Send to one of
your wallets. Each of these asks you first, shows a review, and costs a network fee.

## At a glance

| What you bring | Does anything move? | What SimplySats does |
|---|---|---|
| SimplySats words (12, 15, 18, 21 or 24), no 25th word | No | Opens the wallet at `m/44'/0'/0'` and shows its coins |
| The same words and the right 25th word | No | Same wallet as before |
| The same words, wrong or missing 25th word | No | Opens a different, empty wallet. Your coins are untouched |
| Words from another wallet, same path `m/44'/0'/0'` | No | Shows the coins at ordinary addresses of that path |
| Words from another wallet, a different path | No | Opens an empty wallet. The coins stay where they are. To move them, use Import (it checks the three common paths, or the one you type) |
| Electrum or ElectrumSV words | No | Not restored as a wallet. Recognised with an explanation. **Import from another wallet** reads them and sweeps their coins in |
| Words in another language, or cut to four letters | No | Refused with an explanation. Type the English words in full |
| A watch-only key (xpub) | No | Shows the balance and addresses. Cannot spend |
| A backup file (level 1) | No | Needs you to type the words back, then opens the wallet |
| A backup file (level 2) | No | Comes back as level 2, spend from paper |
| A backup file (level 3 or watch-only) | No | Comes back watch-only. Pair your signer again to spend |
| The same words on a second phone | No | Both phones show the same addresses and coins |

## What the app does when you restore

1. You type the words (and the 25th word, if there is one). The app checks the words and shows a **seal** before any
   network call, so you can compare it with your paper.
2. The app works out the wallet's public keys and addresses from the words. Nothing is sent anywhere.
3. It goes online (it asks first) and looks up each address with two separate operators. These are lookups. The app
   reads, it does not write. Nothing is signed and nothing is broadcast.
4. When the lookups end, Home shows the coins it found.

## Which wallet your words open

SimplySats has one derivation path and one kind of address, for life:

- Path `m/44'/0'/0'`, with receive addresses on chain 0 and change addresses on chain 1.
- Ordinary P2PKH addresses.

The words alone do not say which path a wallet used. Two wallets can turn the same words into different addresses, and
each set of addresses is a different wallet. If the other wallet used another path, SimplySats shows an empty wallet. The
coins are not lost and not damaged: they are still at the other wallet's addresses, and the other wallet (or Import, below)
can still reach them.

**SimplySats does not search other paths for you.** It opens `m/44'/0'/0'` and nothing else. If the balance is zero and
you expected coins, the path is the first thing to check.

## The 25th word

The 25th word is part of the wallet. A different 25th word, or none when there should be one, opens a different wallet
that is empty. Nothing is lost: type the right one and the original wallet is there. See the notes on the 25th word in
[Restore](restore.md).

Because no word list can tell you a 25th word is wrong, a wallet with a 25th word has no seal to compare. The app shows
the first receive address and its seal instead. Compare them with your receive card.

## Each case, in short

### SimplySats words, level 1 or level 2

Pick the level first. **Level 1** keeps the words on the phone (Android 11 or newer). **Level 2** forgets the words once
the wallet is saved, and you spend from paper. In both cases the same words give the same addresses, so the same coins
show. Moving between levels later also moves nothing: see [Changing a wallet's level](change-level.md).

Level 3 (an offline signer) is switched off in this release. Its restore button is not drawn.

Word counts: 12, 15, 18, 21 or 24. Each is checked against its own checksum. A wallet restored with 15 words stays a
15 word wallet.

### Words from another wallet

If the other wallet used BIP 39 words at `m/44'/0'/0'` with ordinary addresses, SimplySats shows the same coins. Many
Bitcoin (BTC) wallets use this path too, so the same words open the same keys on that chain. These coins are BSV.

If the other wallet used another path, you see an empty wallet. To bring the coins over, use **More > Import from
another wallet**. It checks the three common paths (`m/44'/145'/0'`, `m/44'/0'/0'` and `m/44'/236'/0'`) in one go and shows what each
holds, or only a path you type, and the words in a recovery string `words:path:passphrase`. It looks, shows what it found, and then you choose to sweep it into your wallet.
That sweep is a payment, with a fee. See [Import from another wallet](import-from-another-wallet.md).

Coins on a script other than an ordinary address are not read.

### Electrum and ElectrumSV words

These are a different standard from BIP 39. A restore does not open them as a SimplySats wallet: the app recognises them
and says so. To bring their coins over, make a SimplySats wallet and use **More > Import from another wallet**. It reads
Electrum and ElectrumSV words (Electrum's own seed, with its seed extension as the passphrase) and old Electrum 1.x words,
then sweeps their coins into your wallet. That sweep is a payment, with a fee. Segwit and two-factor Electrum words are
not read. See [Import from another wallet](import-from-another-wallet.md#electrum-and-electrumsv-words).

A small share of Electrum phrases (about one in sixteen of the 12-word ones) also pass the BIP 39 check by chance. For
those, SimplySats opens a valid BIP 39 wallet that is empty, and it is not your Electrum wallet. If your wallet is empty and
the words came from Electrum, this is why.

### Words in another language, or cut to four letters

The restore reads the English word list only. Type each English word in full. The import from another wallet reads all ten official
lists and four-letter forms; the restore does not.

### A phrase with a typo

The app tells you the check digit fails. It may list a change or a swap that would also make the phrase valid. Compare
every word with your paper before you trust any of them. Nothing is created.

### A watch-only key (xpub)

**Watch a wallet** takes an account xpub (typed, pasted or scanned). The app shows the balance and addresses and cannot
spend ("This phone cannot spend."). It accepts a public key at account depth: any account number, not only `0'`. It reads
that key's addresses, ordinary P2PKH. An xprv is refused here (use Import), and a single private key is not a phrase.

### A backup file

Setup > **Restore from backup file**. The file never holds a 25th word.

- **Level 1**: the file's words are shown once, you type them back, and the wallet opens as level 1.
- **Level 2**: comes back as level 2 with its word count and 25th word answer, so you can spend from paper. A level 2
  record from an older file has no such answer and comes back watch-only, until you set it in **More > Change cold level**.
- **Level 3** (switched off here) and **watch-only**: come back watch-only. To spend from level 3 you pair the signer again.

No coins move. The file holds public keys and, for level 1, the words, not coins. See
[Backups](backups.md#restoring-from-a-backup-file).

### The paper sheet

SimplySats has no camera restore from words, and no SeedQR. You read the words from the sheet and type them. The
sheet's path line, `BIP39  m/44'/0'/0'  P2PKH  gap 20  BSV`, tells another wallet how to open the same words.

### The same phrase on two phones

Both phones work out the same addresses from the same words, so both show the same wallet. Importing on the second phone
creates nothing on the chain and cannot conflict with the first. A payment made on one phone shows on the other after it
next looks up the wallet. Before a spend, the app asks a second operator about the coins it chose, so a coin the other
phone already spent is caught and not signed.

Each phone keeps its own place in the receive list, so two phones may show the same receive address until they sync. That
does no harm, but reusing an address is less private.

## How far the app looks (the gap)

A restore looks at addresses one after another. It stops when it has seen **20 unused addresses in a row** after the last
used one, on the receive chain and on the change chain separately.

- Coins at an address within that reach show up.
- Coins at an address beyond it do not show on a restore. They are not lost: the keys still exist. If the app finds proven
  coins past the reach on a wallet you already have, it tells you and asks you to move them by sending them to your own
  address.
- The app also stops itself from giving out more than 20 addresses past the last proven payment, so a later restore never
  misses coins this app received.

The import from another wallet is wider: 30, with **Scan deeper** to 60 and 100.

## New addresses

Restoring never uses up addresses. After the lookups, Home shows the first receive address that has no payment on record.
Pressing **New address** moves to the next one. Change goes to the lowest change address with no history, and you never
choose it. A new address is a different place to receive, not a new wallet.

## Moving coins on purpose

Only a payment you make moves coins, and it costs a fee. The ways are:

- **Send**, to any address.
- **Send to one of your wallets**: pick **My wallets** on the Send screen. It links the two wallets on the public chain, for
  good, and the app tells you so first.
- **Sweep** (More > Sweep): empties a paper key (WIF or BIP 38) into your current receive address.
- **Import from another wallet** (More > Import from another wallet): scans other key sets, then sweeps them in.

## What is not supported

- Reading wallets at other derivation paths from a restore. Only `m/44'/0'/0'`.
- Electrum, ElectrumSV and other non-BIP 39 phrases as a restored wallet (the import from another wallet sweeps Electrum and old Electrum words in).
- Word lists other than English, and four-letter forms, in a restore.
- Restoring from a SeedQR or a camera scan of the words.
- Scripts other than ordinary P2PKH addresses.

## Next

- [Restore](restore.md)
- [Backups](backups.md)
- [Import from another wallet](import-from-another-wallet.md)
- [Sweep a paper key](sweep.md)
