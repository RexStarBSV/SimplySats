# Import from SimplyCash

SimplyCash has not been updated since 2020. If you still have BSV in a SimplyCash wallet, **Import from SimplyCash**
moves it into your SimplySats wallet in one confirmation.

It is an import of **coins**, not of a wallet. SimplyCash kept its keys at a different path (`m/44'/145'/0'`), so your
SimplyCash words do not open as a SimplySats wallet. You make a SimplySats wallet with new words, then move the old coins
into it. From then on your SimplySats words restore them.

## No wallet yet

If SimplySats has no wallet yet, tap **Import from SimplyCash** on the first screen. There is one path: the app makes you
a new wallet (new words, the backup check, a lock), and when the backup check is done it opens the import screen for
you. Nothing is imported until you type the old words there. You can step back to the first screen at any point, which
drops the plan to import.

The import screen starts with a plain reminder: "Your SimplyCash words open a different wallet path. They are not your
new SimplySats words. Write down the NEW words you are about to make."

## Before you start

1. Make a SimplySats wallet and finish its backup check (see [Making a wallet](making-a-wallet.md)).
2. Find your SimplyCash backup: the words, or the **recovery string** its backup screen showed (`words:path:passphrase`).
3. Keep the old words until you have seen the coins arrive in the new wallet.

## Steps

1. More > **Import from SimplyCash**.
2. Type into the box one of:
   - the words alone;
   - the recovery string `words:path:passphrase`;
   - the words, with the path and the passphrase in the two optional fields below;
   - an account private key (`xprv...`).
3. Tap **Read**. The app shows how it read your input: "The words were read as: ...", the path, and whether a
   passphrase is used. Check it.
4. **Scan over Tor.** The app goes online (it asks first) and looks for coins under every key set, on circuits kept
   apart from your wallet's own lookups.
5. The result lists each key set with what was **found** and what is **left behind**. Check it.
6. **Sweep into this wallet.** One confirmation moves every proven coin of every key set into your wallet's current
   receive address, shown with its seal.

## After the sweep

When a sweep has moved coins, the done screen shows a card about your old SimplyCash words. They still control any coins
left under SimplyCash paths and on other chains. For BSV they are retired once your new wallet shows the swept coins as
**Proven**. Keep them until then. The app never saves them.

## What the app looks for

SimplyCash changed how it derived keys over its life, so the app tries everything a real SimplyCash wallet could use:

- **Both derivations, always.** SimplyCash versions before 0.0.80 used a non-standard way to derive keys, which gives
  different keys for about 3 wallets in 256. Release 0.0.78 used the standard way for a few days, and 0.0.79 went back,
  so coins can sit under either. The app scans both and merges the results. Each key set is labelled "standard
  derivation" or "SimplyCash before 0.0.80".
- **The account** `m/44'/145'/0'`: receive (chain 0) and change (chain 1) addresses.
- **The handle key** at `m/44'/145'/0'/2/0`, which SimplyCash used for its `@simply.cash` name. Coins sent there are
  found too.
- **Your own path**, if your recovery string names a different one, with its handle key.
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
- [Keys and paths: the SimplyCash import](../reference/keys-and-paths.md#the-simplycash-import) (technical)
