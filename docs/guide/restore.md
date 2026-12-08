# Restore

You can bring a wallet back in four ways. All start from Setup (on first run, or with **Add or restore a wallet** in
the wallet list).

## Restore from words

Use this for a SimplySats wallet, or any wallet made with BIP 39 words at the path `m/44'/0'/0'`.

1. Tap **Restore from words**.
2. Choose the level: **level 1** (the phone keeps the words; Android 11 or newer) or **level 2** (paper; the phone
   forgets the words once the wallet is set up). For level 2 every radio must be off while you type.
3. Choose 24, 21, 18, 15 or 12 words, and type them in order. Suggestions appear as you type. The checksum of what
   you typed is checked for every length; a phrase that fails it says so and nothing goes further.
4. If the wallet has a 25th word, switch on **This wallet has a 25th word** and type it twice.
5. **Compare the seal.** Before any network call, the app shows the wallet seal and code from what you typed. Compare
   them with your paper. If they do not match, go back: a wrong word that still passes the checksum, or a wrong 25th
   word, gives a different seal at once. Your typed words are kept so you can fix one. **A wallet with a 25th word has no
   seal on its paper**, so nothing can confirm the word: the app shows the first receive address of the wallet you typed and
   its address seal instead. Compare them with the receive card you printed, or check the balance before you rely on the
   wallet.
6. **The restore check.** The app goes online (it asks first) and looks through the wallet's history with **two
   separate operators for every address**, until it has seen 20 unused addresses in a row on each chain. On this one
   occasion, finding every coin matters more than privacy, so both operators see every address.
7. Set or enter the app lock. Home opens.

While it runs, a line under the progress bar says how many addresses have been checked and how long the check has run
(for example "Checked 340 addresses, 4 min"), with the receive and change counts once both have begun. The numbers are the
check's own counts and update every two seconds. Over Tor a wallet with many used addresses can take about ten minutes.

If the check could not read everything, you can **Check again**, or **Keep the wallet and check later**. Then the
restore check runs by itself the next time the app is online, and Home tells you when it is done.

If the two operators disagree (one left out a payment the other reported), the app names the operator that left it out,
and everything that is proven counts.

This two-operator check belongs to **Restore from words** and to **Restore from a backup file**: both ask two operators. A
wallet added with **Watch a wallet** (an xpub) is read by one operator per address in its first check, so a server that leaves
a deposit out is not named. Before every spend, a second operator is still asked about the coins being spent.

### Word counts

New SimplySats wallets have 24 words (the default) or 12. **Restore from words** takes 12, 15, 18, 21 or 24 words,
the five lengths BIP 39 defines, so a wallet made by other software with a 15, 18 or 21 word phrase restores here too.
The wallet then keeps the number of words you typed. A backup file's records may hold the same five lengths.

## Restore from a backup file

Setup > **Restore from backup file**. See [Backups: restoring from a backup file](backups.md#restoring-from-a-backup-file).

A level 2 wallet in the file comes back as **level 2**, with the word count and the 25th word answer the file holds, so
you can spend from paper right away: the paper spend shows that many word fields. Nothing is typed to restore it, because
the file never holds the words. A level 2 record from an older file has no word count or 25th word answer: it comes back
for watching only, the app says so, and **More > Change cold level** (to level 2) asks for both. A level 3 record comes
back for watching only.

## Restore with an offline signer

Level 3 is switched off in this release. The setup choice is shown greyed out. This section documents how it works so it can be audited. The button is not drawn in a release build.

Setup > **Restore with an offline signer**, if your words are already on a compatible offline signer. The phone never
sees the words. See [Pairing an offline signer](offline-signer.md).

## Watch a wallet

Setup > **Watch a wallet**, then type or paste an xpub, or tap **Scan with the camera** and scan its QR code. The camera
asks for permission only when you tap Scan, and you can always type instead. The scanned text lands in the field and is
checked when you tap Next. The phone shows the balance and addresses of that wallet but cannot spend; Home says "This
phone cannot spend."

## A new phone

The coins were never on the phone. On a new phone, install SimplySats and restore each wallet the same way. Level 3 (not in
this release): pair the signer again. If the old phone was stolen and it held a level 1 wallet, move the coins to a new wallet with new
words anyway: the thief still has to break your lock and the phone's secure hardware, but there is no reason to give
them time.

## When the phone cannot open its stored data

If the phone's secure storage loses its keys (after some system updates, a reset of the secure hardware, or damaged
files), the app says plainly: "This phone can no longer open the stored keys. This is not a wrong PIN. Your words on
paper restore the wallet."

If it is the app lock itself that cannot be read, the first start says only that the lock could not be read just now, that
nothing has been changed or erased, and to close the app completely and open it again. There is no erase button then. If
the same thing happens at a second, separate start, the app offers **Erase it and restore from my words**.

Before you press it, find the words of **every** wallet on the phone, or a backup file. Erasing removes every wallet stored
on this phone, at every level, watch-only wallets and wallets whose words are on paper included, and for a level 1 wallet
it deletes the words from the phone. It may ask for your PIN or password if a wallet can still be read. Nothing on the
chain is touched; your words, or a backup file, bring every coin back (for a level 2 wallet the file holds no words: only the paper can spend; a 25th word is never in the file).

## Your paper may carry a Print ID

A printed sheet shows `Print XXXX-XXXX, page n of m` and a small page seal at the foot of each page. They tell your
copies and pages apart (see [Backups](backups.md)). They are not a secret and you never type them: the restore uses only
your words (and your 25th word).

## Next

- [Sweep a paper key](sweep.md)
- [Import from SimplyCash](import-from-simplycash.md)
