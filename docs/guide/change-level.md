# Changing a wallet's level

A wallet can move between level 1 and level 2 without making a new wallet. Open the wallet's menu (the three
dots, then **More**) and choose **Change cold level**. The moves to and from level 3 (an offline signer holds the words)
are described at the end of this page; level 3 is switched off in release builds.

Both levels use the same words and the same path, so the wallet's public key, its seal and every address stay the
same. **No coin moves.** Only what the phone keeps changes.

## Level 1 to level 2 (colder)

1. The screen says exactly what will happen. Read it, then continue.
2. Type **every** word again, in order, and the 25th word if the wallet uses one. The phone checks that they give
   this wallet's public key. If one word is wrong, nothing changes.
3. Type your PIN or password. The fingerprint is not accepted here.
4. The phone deletes the stored words and seed, reads its files back to check they are gone, and deletes the Keystore key
   that locked them. Only after that does the wallet become level 2. If the phone cannot prove the words are gone, the
   level stays as it was and you are told. If the phone is switched off or fails half way, it finishes the job when the
   app next starts: a wallet that no longer holds its words becomes level 2.

Afterwards the words and their key are deleted from the phone, which holds only the wallet's public key. To spend you type
the words from your paper, as for any level 2 wallet (see [Spend from paper](spend-from-paper.md)). Flash memory can keep
old blocks that deleting a file does not reach, so a wallet made before this version may leave an old copy of its
words in a form that only this phone's hardware and your PIN could open. The deleted key is what makes a copy made by
this version unreadable.

Words that were once kept on an everyday phone are not fully cold. The screen says so. If the savings matter, make
fresh words on a device that never goes online and move the coins to a new wallet. (With level 3 switched on, a button on
the review leads to that move: see [fresh words](#level-1-or-2-to-level-3-with-fresh-words-recommended).)

## Level 2 to level 1 (warmer)

This is offered only on Android 11 and newer. The screen warns first: **this makes the wallet warm: anyone who takes
over this phone can spend.**

1. Read the review and continue.
2. Check the word count and the 25th word the screen shows; the phone may have recorded them wrongly, and you can change
   them. Then type every word again (and the 25th word). The phone checks that they give this wallet's public key, and
   records the true word count and 25th word from what you typed.
3. Type your PIN or password. A level 1 wallet needs a password of 8 or more characters or a PIN of 10 or more digits.
   If your lock is weaker, the phone asks you to choose a stronger one first (the same step as when you make a level 1
   wallet). The new lock replaces the old one for every wallet.
4. The phone stores the words under the lock and the wallet becomes level 1.

## Words typed here

On every screen where you type words, the phone reads its radios about twice a second. If a radio comes on, what you typed
is wiped and the screen asks you to turn every radio off and type the words again. If the phone does not know how many
words the wallet has, or whether it uses a 25th word, you say which, as on your paper.

## What it does not do

- It does not move coins, change addresses or change the wallet's seal.
- It does not touch the paper backup. Keep the paper.
- It does not remove words from a backup file or a printed sheet you made earlier.

## Moves to and from level 3

Level 3 is switched off in this release. The setup choice is shown greyed out. This section documents how it works so it can be audited.

These moves exist only in a build with level 3 switched on (debug builds). In a release build the Change cold level row
offers only 1 to 2 and 2 to 1, and a level 3 wallet has no row. A level 3 wallet that has no signer paired (it opens
watch only) has no level 3 move either. See [Pairing an offline signer](offline-signer.md).

Level 3 uses the same words and the same path as the other levels, so the wallet's public key, its seal and every
address stay the same, and **no coin moves** in the same-words moves. Every move ends at a typed PIN or password, never the
fingerprint.

### Level 1 or 2 to level 3, with the same words

Offered as **Level 3 with the same words**: "Load the same words into your offline signer and pair it. Not as cold as
fresh words."

1. Read the review. It warns that the words were on an everyday phone (level 1) or typed on one (level 2), so this is not
   as cold as fresh words made on the signer. A button, **Use fresh words on the signer instead**, takes you to the
   fresh-words move below.
2. Load the same words (and the 25th word) into the offline signer, then pair it as for a new level 3 wallet: the three
   steps of [Pairing an offline signer](offline-signer.md). The seal the signer's code shows must be this wallet's. If
   it is not, the scan step stays and says: "That signer holds other words. Load this wallet's words into it and try
   again."
3. Type your PIN or password.
4. The phone checks again, itself, that the signer's key check matches this wallet's public key. If the signer did not
   prove that it holds this wallet's words, or was paired with another wallet's key, nothing changes and you go back to
   pairing. Otherwise a level 1 wallet's stored words are deleted, read back to check they are gone, and the key that
   locked them is deleted; the enrolment is saved, then the wallet becomes level 3. A level 2 wallet had no stored words.

Afterwards the phone holds only the public key and spends go through the signer.

### Level 1 or 2 to level 3, with fresh words (recommended)

Fresh words made on the signer have never been on an everyday phone.

1. The screen explains the steps. Tap **Pair a new level 3 wallet**. It opens Setup, where you make a new level 3 wallet.
2. When the new wallet is made, the phone selects the old one and opens Send, filled in with the new wallet's receive address
   and "send everything". It is the normal send for that level, with its usual review and unlock: a level 1 send with the
   PIN or password, or the paper spend of level 2 with the words typed.
3. The old wallet is marked **move pending** and shows a banner: "This wallet's coins are moving to your new level 3
   wallet. Keep this wallet until the payment has confirmed and its balance shows 0." The mark survives a restart.
4. When nothing is proven, reported or immature any more (the balance shows 0), the banner says so and offers **Erase this
   wallet** or **Keep for watching only**. Keeping asks for your PIN or password; a level 1 wallet's words and their key
   are deleted from the phone first, with the same read-back. The wallet stays listed, can no longer spend, has no level
   move left, and can still be erased.

If you leave Setup without finishing, or the app locks before the new wallet is made, the move is forgotten, so a later,
unrelated wallet is never pre-filled with "send everything". The offer is made only if the new wallet is a level 3 wallet
with a signer, a different wallet from the old one, and the old one is a spendable level 1 or 2 wallet.

### Level 3 to level 2

The phone already holds only the public key, so nothing is deleted.

1. The screen says so. The phone does not know how many words a level 3 wallet has, or whether it uses a 25th word, and
   a paper spend needs both, so you choose the word count (12, 15, 18, 21 or 24) and whether there is a 25th word.
2. Type your PIN or password.
3. The enrolment is removed and the wallet becomes level 2: spend from paper. The screen says that the signer still holds
   the words.

A **watch-only wallet with no signer** has the same move, with one more step: no signer ever proved the words, so you
type every word, and the 25th word if you use one, with every radio off. The phone checks that they give this wallet's
xpub, key and chain code, and refuses anything else. The word count and the 25th word are the ones you typed. Then your
PIN or password, and the wallet becomes level 2 with the same xpub and addresses. A level 2 record from an older
[backup file](backups.md#restoring-from-a-backup-file) restores this way too. There is no signer to mention. This is
offered even when level 3 is switched off. Before you put savings in such a wallet, compare its first receive address
with the device that made the words and make one small paper spend. A wallet kept for watching only after a move has no level move left.

### Level 3 to level 1 (warmer)

Offered only on Android 11 and newer, with the same warning as 2 to 1: **this makes the wallet warm: anyone who takes over
this phone can spend.**

1. Choose the word count and the 25th word, as above.
2. Type every word again (and the 25th word), with every radio off. The phone checks that they give this wallet's public
   key. If one word is wrong, nothing changes.
3. Type your PIN or password. The level 1 lock floor applies (a password of 8 or more characters or a PIN of 10 or more
   digits); a weaker lock goes through the same Strengthen step as 2 to 1.
4. The phone stores the words under the lock, removes the enrolment, and the wallet becomes level 1.

### If you press Lock again during a change

"Lock again" pressed while a lock change is already being applied does not stop it: the change still completes, because the
new secret was typed twice and checked. The app stays locked either way.

### If something fails half way

The words are deleted only after the new state is sealed in memory, and the phone repairs an unfinished move when the app
next starts: a level 1 record with no words becomes level 2, and a level 2 record never keeps words or their key.
