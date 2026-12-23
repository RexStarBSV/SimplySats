# Import from another wallet

**Import from another wallet** (More > Import from another wallet) moves the BSV of an older wallet into your
SimplySats wallet with one confirmation. You type the old wallet's words, and the app tells you which kind it found:

| Words from | How the app reads them |
|---|---|
| BIP 39 words (SimplyCash, ElectrumSVP, Money Button, Yours, Panda, bWalletX and more) | All three common paths at once: `m/44'/145'/0'` (SimplyCash, both of its derivations), `m/44'/0'/0'` and `m/44'/236'/0'`. If you type a path, only that path |
| Electrum and ElectrumSV (new style) | Electrum's own seed, receive `m/0/i`, change `m/1/i`, ordinary P2PKH addresses |
| Old Electrum 1.x | The 12 old words (or 24), Electrum 1.x keys, uncompressed addresses |

It is an import of **coins**, not of a wallet. The old wallet kept its keys at a different path, or in a different
scheme, so its words do not open as a SimplySats wallet. You make a SimplySats wallet with new words, then move the old
coins into it. From then on your SimplySats words restore them. The old words stay valid, and the import never saves
them.

SimplyCash has not been updated since 2020. If you still have BSV in a SimplyCash wallet, this is how it comes over.
The import used to be called Import from SimplyCash; it is the same screen, with the other wallets added.

## No wallet yet

If SimplySats has no wallet yet, tap **Import from another wallet** on the first screen. There is one path: the app
makes you a new wallet (new words, the backup check, a lock), and when the backup check is done it opens the import
screen for you. Nothing is imported until you type the old words there. You can step back to the first screen at any
point, which drops the plan to import.

The import screen starts with a plain reminder: "Words from another wallet open a different wallet path. They are not
your new SimplySats words. Write down the NEW words you are about to make."

## Before you start

1. Make a SimplySats wallet and finish its backup check (see [Making a wallet](making-a-wallet.md)).
2. Find your old backup: the words, and the passphrase if there is one (for Electrum, the "seed extension"), or for
   SimplyCash the **recovery string** its backup screen showed (`words:path:passphrase`).
3. Keep the old words until you have seen the coins arrive in the new wallet.

## Steps

1. More > **Import from another wallet**.
2. Type into the box one of:
   - the words alone;
   - the recovery string `words:path:passphrase`;
   - the words, with the path and the passphrase in the two optional fields below;
   - an account private key (`xprv...`).

   For BIP 39 words, leave the path empty and the app checks all three common paths in one go: SimplyCash
   `m/44'/145'/0'`, ElectrumSVP and Money Button `m/44'/0'/0'`, and Yours, Panda and bWalletX `m/44'/236'/0'`. The
   result shows what each path holds. To check only one, tap its button or type any other path: then only that path is
   scanned. The path field is not used for Electrum words.
3. Tap **Read**. The app shows how it read your input: "The words were read as: ...", and then each kind they fit:
   "BIP 39 words", "Electrum / ElectrumSV words" or "Old Electrum words". Check it.
4. **Scan over Tor.** The app goes online (it asks first) and looks for coins under every key set, on circuits kept
   apart from your wallet's own lookups.
5. The result lists each key set with what was **found** and what is **left behind**. Check it.
   If coins you expect are missing, tap **Scan deeper**: it looks further past the last used address.
6. **Choose how to move the coins** (shown when the coins sit at more than one old address), then **Sweep into this
   wallet.** One confirmation moves every proven coin of every key set. See "Keep apart or one payment" below.

## Electrum and ElectrumSV words

Electrum and ElectrumSV write recovery words in their own way. The 12 words (Electrum 2 and later, and ElectrumSV) are
turned into keys with Electrum's method, not BIP 39: the receive addresses are at `m/0/0`, `m/0/1` and so on, and the
change addresses at `m/1/0`, `m/1/1` and so on, all ordinary P2PKH addresses. If your Electrum wallet had a **seed
extension** (a passphrase added to the words), type it in the passphrase field: without it the app opens a different,
empty wallet. SimplySats reads the extension the way Electrum does: capital letters and extra spaces do not matter.

Two kinds of Electrum words are **not** read, with a message that says why:

- **Segwit words.** Their coins are not at ordinary addresses.
- **Two-factor words** (2FA). A second key, held by a signing service, is needed to spend.

**Old Electrum 1.x words.** Electrum before version 2.0 (1 March 2015) used 12 words from a different list of 1626 words.
They have no passphrase. The app turns them into the old master key, and the keys below it, and looks for coins at the
uncompressed addresses that wallet used. A 32 or 64 character hex seed, which Electrum 1.x also showed, is read the same
way. If you are not sure which kind you have, type the words: the app says which it found.

**Words that fit two wallets.** A few Electrum phrases also pass the BIP 39 check by chance (about one in sixteen of the
12-word ones), and the other way round. The app then reads the words both ways and shows each reading on the Read
screen. After the scan it lists what each reading holds, and **you pick** the wallet that is yours: only the one you
pick is swept. If only one reading holds coins, it is used without a question, and the review says "Sweeping:" and
which reading it is. Coins under the reading you did not pick stay where they are: the done screen says how much, tells
you to run the import again and pick the other reading, and does not say the words may be retired.

**On the restore screen.** If you type old Electrum words (12 or 24 words of Electrum's old list), or an old Electrum
hex seed, when restoring, the app says so and points to More > Import from another wallet. It does not open them as a
wallet.

**How far it looks.** The scan uses the import's own rule, which is wider than Electrum's defaults (20 receive and 10
change addresses): 30 unused addresses past the last used one on each chain, and **Scan deeper** goes on to 60 and then
100. For old Electrum words each chain is asked for on its own, in groups of at most 100 addresses, and the window moves
out as coins are found: it always reaches the gap past the highest used address, up to 100 addresses on a chain. Coins
found earlier are kept when you scan deeper.

**A coin far past the last used address.** If your old wallet skipped addresses (old Electrum wallets often have gaps),
a coin can sit further out than the scan has looked. If the result is missing coins you expect, tap **Scan deeper**
until the amounts stop changing.

**Passphrase text.** Electrum reads the passphrase (and the words) in its own way: Unicode compatibility form, lower case,
accent marks and other combining characters removed, any white space (including wide and unusual spaces) as one space, and
no space between two Chinese, Japanese or Korean characters. SimplySats reads it the same way, so a passphrase in
Japanese, Chinese, Thai or Devanagari opens the same wallet it did in Electrum.

**History note.** Transactions of an Electrum import carry the History note "From Electrum import" or "From old Electrum
import". A SimplyCash or other BIP 39 import says "From wallet import". Notes written by earlier versions stay as they
were.

## Keep apart or one payment

The review offers two ways to move the coins. The fee of each is shown before you confirm.

- **Keep apart** (the default). The app makes one transaction for each old address and pays each to its own unused
  receive address of your SimplySats wallet: consecutive addresses, never reused, never a change address. The first is
  the address Receive shows now, so it may already have been shown to someone; the others have not. Nothing
  on the chain links your old addresses together, and no two old addresses' coins land together. It costs more in
  fees, because every transaction pays its own fee.
- **One payment.** One transaction with every coin, one output, to your wallet's current receive address. It costs the
  least, but the chain then shows that all those old addresses had one owner.

The review lists every transaction: how much it carries, its fee, what it pays, and the unused address it pays, with
the address's seal, and the total fee and number of transactions. The review shows the whole proven balance the scan
found and, on its own line, what the sweep moves. Then:

- **A group too small for its own fee** (the coins at one old address do not cover the fee of their own transaction)
  is not swept in Keep apart. The review says so and it stays where it is. It is never added to another address's
  transaction. One payment would take it in.
- **One round, all at once.** However many old addresses hold coins (50, 100), Keep apart sends one transaction for
  each of them, all in the one round, each to its own unused receive address, in a row. You do not run the import again
  and wait for a confirmation in between. The review shows the number of transactions and the total fee. A restore from
  your words still finds every coin, because every one of those receive addresses is paid by this batch: no run of 20
  unused addresses is ever left before one that holds a coin (see [Gap rules](../reference/gap-rules.md#sweeps-and-imports)).
  When the choice would mean nothing (all the coins sit at one old address) it is not shown.
- **The addresses are claimed at the confirm.** They are set aside in one step, so the Receive screen never hands one
  of them out; this holds for one transaction too, so a second sweep never pays the same address. If the wallet, or its
  receive addresses, changed after the review, the review is made again and nothing is sent. If no transaction went out
  at all, the addresses are given back, unless the Receive screen has shown an address after them meanwhile: then they
  stay set aside, which costs only gap.
- **Some go, some do not.** Each transaction is independent. If some are accepted and others are not, the screen lists
  the transactions that went and, for each one that did not, why: **refused** (its coins may already have moved, so look
  at your history and the old addresses before you try again; Send again is not offered, it would only be refused
  again), **failed the final check** (nothing of it was sent), **sent but not confirmed** (the answer was lost; Send
  again sends the same transaction) or **no route**. **Send again** sends only the rest; a transaction that went is never
  sent twice. Keep your old words until every transaction is settled. Leaving the screen forgets the keys; then the
  import can be run again for what is left.
- **What a failure does to the addresses.** While the transactions are on their way, and until each is confirmed, the
  Receive screen shows none of their addresses (it says it is waiting for the sweep to confirm if nothing else is free),
  so nobody who pays you can be tied to the coins you moved, and a second sweep started meanwhile is refused for the
  same reason. The address of a transaction that certainly did not go (refused, or failed its check) is let go: **Send
  again** still pays it while the screen is open, and a later import may use it. If a source has not listed a transaction
  yet, or its answer was lost, its address stays held for up to a day. The transactions are sent in address order, and one
  is not even tried if an earlier one is not out and its address would lie more than 20 past the nearest used address:
  it is listed as not tried yet and goes with **Send again**; if refused ones make that impossible, it says it cannot be
  sent and Send again is not offered. If the wallet ever shows 20 unpaid addresses in a row before a paid one, Home says a
  restore could miss the later coins and to receive any payment at the address shown (for instance a small one from
  another of your own wallets through My wallets, or a Request); the wallet's own scans look that much further and still
  find them.
- The transactions go out together. Spacing them out in time is not done, so a watcher of the network can still see
  that they were sent at the same moment by one phone.

## After the sweep

When a sweep has moved every coin it found, the done screen shows a card about your old words. They still
control any coins left under the old wallet's paths and on other chains. For BSV they are retired once your new wallet shows
the swept coins as **Proven**. Keep them until then. The app never saves them.

When coins are still under the old words (addresses too small for their own fee, or
coins not proven yet), the done screen does not say the words may be retired. It says how much is still at how many old
addresses, tells you not to destroy the words yet, and you run the import again for what is left.

## What the app looks for (SimplyCash and other BIP 39 words)

SimplyCash changed how it derived keys over its life, so the app tries everything a real SimplyCash wallet could use:

- **Both derivations, always.** SimplyCash versions before 0.0.80 used a non-standard way to derive keys, which gives
  different keys for about 3 wallets in 256. Release 0.0.78 used the standard way for a few days, and 0.0.79 went back,
  so coins can sit under either. The app scans both and merges the results. Each key set is labelled "standard
  derivation" or "SimplyCash before 0.0.80".
- **The account** at each path scanned: `m/44'/145'/0'`, `m/44'/0'/0'` and `m/44'/236'/0'` when no path is typed, or only
  the typed path. Each has receive (chain 0) and change (chain 1) addresses, and the result shows what each path holds.
- **The handle key** at `m/44'/145'/0'/2/0`, which SimplyCash used for its `@simply.cash` name. Coins sent there are
  found too. Only the SimplyCash account has one.
- **Your own path**, if you type one or your recovery string names one: then it is the only path scanned (with its
  handle key).
- **A gap of 30**: the scan looks 30 unused addresses past the last used one on each chain (wider than SimplySats' own
  20, to match SimplyCash). **Scan deeper** goes on from where it stopped, to 60 and then 100.

## What the app accepts

- Any number of words that is a multiple of 3, from 12 up. SimplyCash's dice and binary input could make 27, 30 or
  more words.
- **Four-letter prefixes.** SimplyCash accepted words shortened to their first four letters. The app completes them
  and says so, on the lists whose words are all different in their first four letters: English, Italian, Portuguese
  and Czech. On the French and Spanish lists, and on the Chinese, Japanese and Korean lists, a shortened word is
  refused.
- **Ten word lists.** The app reads the official BIP 39 lists: English, Chinese (simplified), Chinese (traditional),
  Czech, French, Italian, Japanese, Korean, Portuguese and Spanish. All the words must come from one list; words mixed
  from two lists are refused as an unknown word. Words typed in full width, with composed accents, or separated by the
  Japanese wide space are read as the same words. Chinese words must be separated by a space or a wide space: words
  run together are refused. The passphrase is treated the same way as for English.
- **A word on two lists.** Some words are on more than one list (French and English share about 100, and the two
  Chinese lists share many). The app does not pick a list for you: it tries every list that holds all your words and
  keeps each one whose BIP 39 check passes. The seed is made from the words' text only, so a text that two lists read
  alike is scanned once. If a shortened word completes differently under two lists that both pass, each reading is
  shown and scanned, and its results are labelled with the list. If no list passes the check, you see "The words fail
  the BIP 39 check."
- Your own SimplySats wallet is not affected: it makes and restores English words only.
- The **passphrase exactly as typed**, spaces included. If it has spaces at an end, the app also scans it with those
  spaces removed, and labels the results.
- A path written like `m/44'/145'/0'`. Curly quotes count as `'`. A path of just `m` (the root) and an account key not
  at depth 3 each need an "I understand" tap, because they are unusual.

## Messages you may see

- **Nothing was found.** "The passphrase and the path decide which wallet the words open: check both. Both the standard
  derivation and the old SimplyCash derivation were checked."
- **SimplySats moves BSV only.** Coins on other chains under the same words are not touched. If those words also hold coins of another chain, move those with a wallet for that chain first: after this import they are under words that were typed into an online phone.
- **The iOS 14 note.** "Some SimplyCash users on iOS 14 could not see their full backup screen, so a backup may be
  incomplete." If your words do not find your coins, this may be why.
- **Left behind:** coins not proven here yet, too new, or of 1 satoshi or less. Coins of 1 satoshi or less are never
  spent and never used as a fee.
- **The scan is not finished.** Some key sets could not be read to the end, so coins may be missing. The proven coins
  found so far can be swept. Scan deeper goes on from where it stopped.

## Privacy and safety

- The old words, the path and the passphrase are never saved. They are dropped when you leave the screen or the app
  goes to the background.
- The scan asks two servers per address, like a restore, so those servers learn the old wallet's addresses. They are
  about to be emptied, and they are looked up on circuits that are never shared with your wallet's.
- If the send answer is lost, "Sent, not yet seen" and Send again work as for a [sweep](sweep.md).

## An alternative: a script on your own computer

If you prefer to run a short script on your own computer instead, the open-source tool
[hbgnostic/simplycash-recovery](https://github.com/hbgnostic/simplycash-recovery) (MIT) recovers SimplyCash wallets
under both derivations. As its own README says, only use the copy from its original repository. SimplySats' import was
cross-checked against its write-up of the SimplyCash key layout.

## Next

- [Network and privacy](network.md)
- [Keys and paths: the import from another wallet](../reference/keys-and-paths.md#the-import-from-another-wallet) (technical)
