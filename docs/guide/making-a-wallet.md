# Making a wallet

This page walks through **New wallet**: the number of words, dice, the 25th word, writing the words down, the backup
check, and the app lock. For level 3 the words are made on the offline signer instead; see
[Pairing an offline signer](offline-signer.md).

## 1. Choose the level

Pick level 1 (phone) or level 2 (paper). See [Choosing a level](getting-started.md#choosing-a-level).

- On Android 10 and older, a card above the choice says this phone cannot hold a level 1 wallet. Level 1 is greyed out and
  level 2 is already chosen. **Watch a wallet** on the first screen works too.
- Level 2 is set up with **every radio off**: switch on flight mode, and check that Wi-Fi, Bluetooth and NFC are off.
  While a radio is on, the screens that show or take words are covered and wait. SimplySats never switches a radio
  itself. Its radio check does not look at a cable (see [Wired connections](spend-from-paper.md#wired-connections)): unplug every cable and dock first, because a phone on a wired network can be online with
  every radio off.

## 2. 24 words or 12

- **24 words** (the default) hold 256 bits of randomness.
- **12 words** hold 128 bits. That is still far beyond what any computer can guess.

Either is a standard BIP 39 phrase from the English word list. The last word includes a checksum, so most typing
mistakes are caught.

## 3. Dice (optional)

Tap the info button next to **Dice** in setup for a short page with everything below.

The phone's random number generator is already good. Dice are optional.

### Mixed with the phone (default)

Your rolls are mixed with the phone's own randomness: HMAC-SHA512, with the phone's random bytes as the key and the SHA-256 of your rolls as the message.

The result is at least as strong as the stronger of the two. Bad dice, a few rolls or a typo cannot make it weaker than the phone alone. Any number of rolls is accepted.

### Dice only

The words come from your rolls alone: the SHA-256 of the roll digits, nothing else mixed in. So the words can be rebuilt in other software and checked.

Each fair roll adds about 2.58 bits. 99 rolls reach 256 bits (24 words) and 50 rolls reach 128 bits (12 words). The app refuses fewer.

### What can go wrong with dice only

A worn or cheap die that favours some faces gives less strength than it seems. Use a real, sharp-edged die, or several, and more rolls than the minimum.

Rolls you write down, say aloud, film or type into anything else are as secret as the words. Anyone who learns them learns the words.

Patterns typed by hand instead of real rolls, for example 123456 repeated, are weak. The app cannot tell real rolls from made-up ones.

### Check the words yourself

Rebuild the words offline: type your rolls as digits only (no spaces, no line break), take the SHA-256 of that text (for example printf %s 'YOUR ROLLS' | sha256sum), keep the first 64 hex characters (24 words) or 32 (12 words) as the BIP 39 entropy, and turn it into words with the English word list.

If unsure, use "Mixed with the phone".

### More detail

- **The margin.** Even a die that lands on one face 30 percent of the time still gives about 2.5 bits per roll, so the
  minimum covers rounded, cheap dice. 128 bits is beyond any computer, now or in any foreseeable future.
- **No base 6 conversion.** Some tools turn rolls into a number in base 6, and a bug there can lose randomness.
  SimplySats hashes the digits instead, so no conversion can go wrong.
- **Only digits 1 to 6 count.** Anything else you type is ignored. Watch the roll counter (for example "57 of 99
  rolls") to be sure every roll was taken.
- **Do** use a real die. A casino die, or rolling in a cup, is better still.
- **Do** roll in private, where no camera can see.
- **Do** destroy any written record of the rolls once the wallet is made.

## 4. The 25th word (optional)

A 25th word (the BIP 39 passphrase) is an extra word or phrase you choose. The same recovery words with a different
25th word open a **different wallet**.

- It is off by default. Most people leave it off.
- It is **never stored** on the phone, in any form. The phone keeps only one bit: "this wallet has a 25th word".
- **If you lose it, the coins are gone**, even with all the other words. Nobody can reset it.
- Write it down, and keep it apart from the words.
- Choose a long one. Anyone who has your words can try guesses of the 25th word offline, so a short one protects little.
- A space at the start or end is part of the word. The app warns you if you type one.
- You type it again at the backup check, at every spend from the phone or from paper, when printing the words, and
  when restoring. Each time, the app checks that it opens this wallet. A wrong 25th word signs nothing and opens no
  empty wallet by mistake.

## 5. Write the words down

The words are shown **once**, in numbered rows, on a screen that blocks screenshots and screen recording. They cannot
be copied. Under them is the **path line**:

```
BIP39  m/44'/0'/0'  P2PKH  gap 20  BSV
```

and the **wallet seal** with its short code. Write the words in order, the path line, and the seal code next to them.
(A wallet with a 25th word has no seal to write next to the words: its seal is made from the 25th word, and words plus that
code would let someone test 25th-word guesses. The app shows no seal for it and the printed sheet leaves it off. Write the 25th
word on paper too, apart from the words.)

A tool on the phone that reads the screen for accessibility may still see the words. Close any such app first.

Then tap **I wrote them down**.

## 6. Prove the backup

Type every word, in order, from your paper. Suggestions appear as you type. If the wallet has a 25th word, type it
again. The app works out the wallet's key from what you typed and compares it with the new wallet's.

- There is no skip, no "later" and no sample of a few words.
- Leaving the screen keeps the wallet closed. A wallet that has not passed this check is never saved.
- **No receive address appears before this check passes.** For a wallet made on this phone, that way no coin can arrive
  at a wallet whose words were never proven.

For level 2, the phone forgets the words as soon as the check passes, and keeps only the public account key. You can
turn the radios back on after that.

At level 2 the words were still made on this phone and typed back into it, through the phone's keyboard, with every radio
off. A keyboard or system part that keeps what is typed could have seen them. For a colder start, make the words on
another device, add the xpub with **Watch a wallet**, and then use **Change cold level** to make the wallet level 2
([Changing a wallet's level](change-level.md)). The phone asks you to type the words once, with every radio off, and
checks that they give the xpub you added, chain code included. Then compare the first receive address with the one on
the device that made the words, and make one small paper spend, before you put savings there.

## 7. Lock the app

The first wallet sets the **app lock**: a PIN or a password. It is asked when the app opens, before words are shown,
before a wallet is erased, and before every spend from the phone.

One rule for every wallet, watch-only included: **a PIN of 10 or more digits, or a password of 8 or more characters.** The
setup screens say so before you type.

If you used an older version with a shorter PIN (a 6-digit one on a watch-only wallet, say), that PIN still opens the app
once. Right after it, the app asks for a new PIN or password that meets the rule. Your wallets are not touched. If you
cancel, the app locks again, and you are asked again at the next unlock.

- **A forgotten PIN or password is not a loss of coins.** Restore the wallet from your words.
- **Wrong tries:** the first 4 cost nothing. After that the app makes you wait, starting at 1 second and doubling, up
  to 5 minutes, and the wait survives a restart. **The app never wipes itself after wrong tries.**
- Every guess needs this phone's secure hardware (a key in the Android Keystore), so a copy of the files cannot be
  attacked on another computer.

### Fingerprint, as an add-on only

Where the phone has secure hardware and a strong fingerprint enrolled, you can also unlock with your fingerprint. It
**only opens the screens**. The PIN or password is still asked after every restart of the app, after 5 failed
fingerprint tries, and always before words are shown, a wallet is erased, or a payment is signed.
A new fingerprint enrolled on the phone switches the add-on off until you turn it on again with your PIN or password.

## Several wallets

You can add more wallets with **Add or restore a wallet** in the wallet list. Each wallet has its own words, its own
backup check before its first receive, and its own seal. The wallet list shows every wallet's seal, so two wallets are
never confused. One app lock covers them all.

## If you came from SimplyCash

If you chose **Import from another wallet** on the first screen, you make the wallet exactly as on this page. The words you
write down in step 5 are the NEW SimplySats words, not your SimplyCash words (those use a different path,
`m/44'/145'/0'`). When the backup check in step 6 is done, the app opens the import screen. See
[Import from another wallet](import-from-another-wallet.md).

## Erasing a wallet

More > Erase this wallet removes the wallet from this phone. You type **ERASE** and your PIN or password. Without the
words on paper, any coins in it are gone for good. Uninstalling the app removes every wallet's keys from the phone in the
same way.

## Next

- [Receiving](receiving.md)
- [Backups](backups.md)
