# Restore

You can bring a wallet back in four ways. All start from Setup (on first run, or with **Add or restore a wallet** in
the wallet list).

**Restoring never moves your coins: it only shows them.** For every case (a different path, an Electrum phrase, a wrong
25th word, the same words on two phones), see [Importing a wallet from its words](importing-a-wallet.md).

## Restore from words

Use this for a SimplySats wallet, or any wallet made with BIP 39 words at the path `m/44'/0'/0'`.

1. Tap **Restore from words**.
2. Choose the level: **level 1** (the phone keeps the words; Android 11 or newer) or **level 2** (paper; the phone
   forgets the words once the wallet is set up). For level 2 every radio must be off while you type.
   On Android 10 or older a card says that level 1 is not possible there, and level 2 is already chosen.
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

Wait for the check to finish before you receive. No receive address is shown until it has: the check goes through the addresses in order, and a new address is only safe to give out once every earlier one has been checked, so that it is not one that was already used. This holds too for a wallet kept with **Keep the wallet and check later**: Home shows no receive address until that check has completed, and offers **Check again** if it was cancelled or failed.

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
for watching only, the app says so, and **More > Change cold level** (to level 2) asks for both. A level 3 wallet comes
back watch-only: you see its addresses and balance, and to spend you pair your offline signer again, because the
pairing is not stored in the backup. Your coins are not moved either way.

The lock step asks for **the PIN or password you unlock SimplySats with, not the backup file's password**. When you tap
**Save the wallets**, the screen shows "Saving wallet 7 of 20" with a progress bar until the last wallet is saved; each
wallet takes a moment because the lock is checked for each one. Keep the app open until it ends. Wallets that this phone
already holds and you left unticked, or that turn out to be there already, are skipped and counted at the end.
If the restore is stopped before the end (you left the app, or the lock came), the next screen says "k of n wallets were restored":
open the file again for the rest. The address book, notes and frozen coins of the file are added by that second run.

**The wallets already on the phone stay.** A restore only adds wallets; it never replaces or erases one. See
[What happens to the wallets already on the phone](backups.md#what-happens-to-the-wallets-already-on-the-phone).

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

If the start says "The wallet storage could not be read. Check that the phone has free space, then try again.", nothing has
been changed or erased. Free some space, tap Retry, and if that does not help, restart the phone. With this message the app never offers
to erase anything. If the message stays after several restarts, the last resort is to clear the
app's data in Android's settings and restore. **Clearing the data erases every wallet on this phone**, so do it only when you
hold the words of every wallet (and any 25th word), or a backup file you can open.

## Your paper may carry a Print ID

A printed sheet shows `Print XXXX-XXXX, page n of m` and a small page seal at the foot of each page. They tell your
copies and pages apart (see [Backups](backups.md)). They are not a secret and you never type them: the restore uses only
your words (and your 25th word).

## How many wallets fit

SimplySats holds up to 100 wallets on one phone, and one backup file holds up to 100. When you restore a file, the app
tells you how many places are left before it writes anything, and you choose which wallets of the file to bring in.
Wallets that are already on the phone are not counted as new. A phone that already has more than 100 keeps every wallet
working; only adding another is stopped.

A file whose wallets are all on the phone already still brings back its frozen coins, notes and address book: tick nothing and press Restore. This also works when the phone holds 100 wallets.

A wallet that has a 25th word cannot be recognised as already here from the file alone, so it counts as a new one and takes a
place.

## Next

- [Sweep a paper key](sweep.md)
- [Import from another wallet](import-from-another-wallet.md)
