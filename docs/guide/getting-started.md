# Getting started

SimplySats is a wallet for BSV that you keep for a long time. It is built around one idea: **your recovery words
restore everything**. If the phone is lost, broken or stolen, the words bring every coin back, on a new phone or in any
other wallet that reads standard BIP 39 words (most of them need the derivation path typed in: see the README).

This page explains what you need, how to choose a cold level, and what happens the first time you open the app.

## What you need

- An Android phone with Android 7.0 or newer. For a wallet that keeps its keys on the phone (level 1) you need
  Android 11 or newer.
- Paper and a pen, for your recovery words. A metal plate is even better for a long-term copy.
- Somewhere safe to keep that paper, away from the phone.
- For level 3 only (not in this release): a second device running a compatible offline signer.

Install the app from the repository's release page and check the file first. See
[Install and verify](../../README.md#install-and-verify).
For a step-by-step walk-through, see [Installing SimplySats](install.md).

## Choosing a level

"Cold" means the keys are kept away from anything that is online. The colder, the safer, and the more steps a payment
takes. You choose a level for each wallet. You can have several wallets on one phone, at different levels.

### Level 1: phone

The words are stored on the phone, locked with your PIN or password and the phone's secure hardware.

- **Good for:** spending money, small amounts, everyday use.
- **The honest truth:** this is not cold. Anyone who takes over this phone can spend.
- **What it needs:** Android 11 or newer, and a strong lock: a password of 8 or more characters, or a PIN of 10 or
  more digits. On an older phone the app says so and greys level 1 out. A short PIN stops a thief at the screen, not someone who can break into the phone's software.

### Level 2: paper

The words live on paper only. The phone keeps the public account key, so it can show addresses and the balance, but it
cannot spend.

- **Good for:** savings you rarely touch, without buying another device.
- **The honest truth:** this phone cannot spend. To spend you type your words, with every radio off, and the phone
  signs one payment and forgets the words. After that, the words have been typed on an everyday phone. The words
  are also made on this phone at setup, shown once and typed back for the backup check, with every radio off. If that is
  too warm for you, make the words on another device, add the xpub here with **Watch a wallet**, then use **Change cold
  level** to make it level 2. The phone has you type the words once, with every radio off, to prove they give that xpub.
  Compare the first receive address with the one on the other device and make one small paper spend before you put
  savings there. See [Changing a wallet's level](change-level.md).
- **What it needs:** Android 7.0 or newer. On Android 10 or older the app warns you that the phone lacks the stronger
  key protection of newer versions before you type words into it.

### Level 3: offline signer

Level 3 is switched off in this release. The setup choice is shown greyed out. This section documents how it works so it can be audited. In a release build the level 3 row is greyed out and disabled, with "Not available yet" and no description.

The words live on a separate device that never goes online and runs a compatible offline signer. The phone builds each
payment and shows it to the signer as a moving QR code. The signer shows you the real payment, you approve there, and
the phone scans the answer and sends it.

- **Good for:** larger savings.
- **The honest truth:** spends are signed on your offline device. A phone kept offline keeps your words away from the internet, but it has no secure chip like a dedicated hardware wallet.
- **What it needs:** a second device with a compatible offline signer.

### Which one?

| If you... | Choose |
|---|---|
| want to spend from the phone and keep small amounts | Level 1 |
| want savings that this phone cannot spend, and have nothing else | Level 2 |
| have a separate offline device for signing | Level 3 (not in this release) |

Not sure? Start with a small amount at level 1 to learn the app, and keep savings in a level 2 wallet (level 3 is not in this release).

## The first time you open the app

1. The start screen shows the SimplySats icon, then **Set up a wallet**. Pick one:
   - **New wallet**: make new words.
   - **Restore from words**: type the words of a wallet you already have.
   - **Watch a wallet**: follow a wallet by its xpub. This phone cannot spend from it.
   - **Restore with an offline signer**: enrol a signer that already holds the words. Not shown while level 3 is switched
     off.
   - **Restore from backup file**: open a backup file made by SimplySats.
2. For a new wallet, choose the level, 24 or 12 words, and optionally dice and a 25th word. See
   [Making a wallet](making-a-wallet.md).
3. Write the words on paper. They are shown once.
4. **Prove the backup.** Type every word back, in order. Nothing can receive money until they match.
5. Set the app lock (PIN or password).
6. Home opens with your first receive address.

Keep in mind from the start: **clearing the app's data (Settings > Apps > SimplySats > Storage > Clear data) or uninstalling
the app erases every wallet and the PIN or password.** Only the words, or a backup file, bring a wallet back (for a level 2 wallet the file holds no words: only the paper can spend; a 25th word is never in the file). See
[Backups](backups.md#clearing-the-data-or-uninstalling-erases-everything).

## The Home screen

After you unlock, the app opens on Home.

- **Title bar:** the wallet's name and seal, a History button and the menu.
- **Balance:** the large number is the **proven** balance. Smaller lines beneath show amounts reported but not yet
  proven. Tap the balance to hide it. See [Your balance](balance.md).
- **The honest line**, always under the balance, says what this wallet can do:
  - level 1: "Not cold. Anyone who takes over this phone can spend."
  - level 2: "This phone cannot spend. To spend you type your words."
  - level 3: "Spends are signed on your offline device. A phone kept offline keeps your words away from the internet, but it has no secure chip like a dedicated hardware wallet."
  - a wallet added by xpub, or a level 3 wallet with no signer paired: "This phone cannot spend."
  - a level 3 wallet on a release build, where level 3 is switched off: the title says "Level 3: watch only" and a note says
    that pairing with an offline signer is not available in this version and that the wallet is open to watch only.
- **Scan strip:** the empty space below the address. Press and hold it to open the camera (it asks for permission only
  then). A BSV address or a `bitcoin:` link opens Send filled in. A paper key (WIF or BIP 38) opens Sweep. A frame of a
  level 3 signer's answer opens the waiting payment (only while level 3 is switched on; otherwise the app does not take a
  signer frame). Anything else is not acted on, and the app says it is not a BSV address, a payment link, a paper key or a
  signer answer (with level 3 off: "not a BSV address, a payment link or a paper key"). See [Sending](sending.md#scan-from-home).
- **Receive QR code:** your current receive address, with its seal and short code. Tap it to copy the address, request
  an amount or get a new address. See [Receiving](receiving.md).
- **Footer:** the network state ("Offline", "Tor", "Direct, without Tor") with **Go online** or **Go offline**.

The menu holds Send, Unit (BSV or sats), Protection, Theme, Language, Your rate (optional) and **More**. Every install starts in Dark; Theme offers Follow the phone, Light and Dark, and the app remembers the choice. Android has a phone-wide dark theme only from Android 10, so on Android 7, 8 and 9 Follow the phone always shows the light theme. Clearing the app's data resets the choice to Dark. More holds Backup wallet, Print
backup sheet, Backup file, Test backup file, Addresses, XPUB, Sweep, Import from another wallet, the Inkan Checker, the cold wallet guide, the
disclaimer, Network, Change cold level (when the wallet can move), About and licences, and Erase this wallet. The Offline
signer row (level 3) is not shown in this release.

## SimplySats is offline when it starts

Every time you open the app it is offline. It shows the last proven balance and how old it is, and your receive address
still works. When you do something that needs the network (send, refresh, sweep, restore, import), the app asks
**Go online?** first. It then connects through Tor and stays online until you close the app. See
[Network and privacy](network.md).

## Next

- [Making a wallet](making-a-wallet.md)
- [Backups](backups.md): do this before you put real savings in.
