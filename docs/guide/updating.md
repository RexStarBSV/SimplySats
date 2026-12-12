# Updating and migrating

What to do when a new beta of SimplySats arrives, and what the app does with what an older version left on your phone.

## Quick steps

1. **Keep your recovery words** (and the 25th word if you use one) and a **backup file you have opened once**. The update is not your backup.
2. **Download** the new APK only from the [releases page](https://github.com/RexStarBSV/SimplySats/releases) and **check it** (its SHA-256 against `SHA256SUMS`, the seal, the certificate) as in [Installing](install.md#check-the-file-before-you-install).
3. **Install it over the old app.** Open the APK and tap Update. **Do not uninstall and do not clear data first** - both erase every wallet on the phone.
4. **Open the app** and enter your PIN or password. Your wallets, PIN or password, network choices, language and fiat rate are still there.
5. If Android says the app was not installed, or that it conflicts with the existing app, the file is from a different signer or is older. Do not uninstall to force it: re-download from the releases page and check it again.

The rest of this page explains each step and what the app does with data an older version left.

## Before you update

1. **Keep your words.** The recovery words on paper (and the 25th word, if you use one) are the only thing that always restores
   a wallet. Do not throw them away because an update "worked last time".
2. Have a **backup file** that you have opened once ([Backups](backups.md)). If you have none, make one now.
3. Download the new release only from the release page, and check it as in [Installing](install.md#check-the-file-before-you-install).

## Install over the old one

Open the new APK and install it over the old app. **Do not uninstall first, and do not clear the app's data**: both erase every
wallet on the phone and the PIN or password with it. Your wallets, the PIN or password, the wrong-try counter, your network
choices, your language and your fiat rate stay.

Android takes the update only if it is signed with the same certificate as the installed app and its version code is higher. If it
says the app was not installed, or that it conflicts with the existing app, nothing has changed: the file is from another signer
or is an older version. Do not uninstall to get past it. Re-download from the release page and check the fingerprint again.

## After the update

1. Open the app. It asks for your PIN or password as before. A wrong-PIN wait that was running is still running.
2. Check the wallet name and the **Proven** balance on Home. The app keeps its header chain and checks your coins against it, as before
   the update. A coin shows as Proven only while the block that proves it is still held. See [Your balance](balance.md).
3. Coins that were held before the update stay held ([My coins are held](held-coins.md)). Do not release them because the app was updated.
4. If the app says that the saved history of a wallet was damaged, it rebuilds it by a fresh scan. Nothing is lost: the words and the
   wallet are separate from that history.
5. If the app says your saved server choices were reset, open More > Network, look at the choices and tap **Keep these choices**.
6. If it says a file was written by a newer version, update the app: it never changes a file it cannot read.

## What the app does with old backups

- A backup file made by an older beta opens in a newer one. The format of the file has a version; every version released so far
  opens, and the newer beta reads the same password and the same words as the old.
- A backup file made without the optional parts that newer betas add (paper pages, or the word count of a level 2 wallet) still
  restores. A level 2 wallet from such a file comes back watching only, with a note, and you set its word count with Change cold level.
- A backup file from a **newer** beta than the app you have is refused with a plain message ("made by a newer version of SimplySats"). Update the app
  and open it again. Nothing is written to your phone by the refusal.
- A file that is cut short or changed is refused, never opened as a smaller wallet. Open the original, or restore from your words.

## If something does not look right

Do not erase and do not uninstall. Write down what the screen says, keep your words and backup file, and see
[Troubleshooting](troubleshooting.md). Restoring from your words or a backup file on a fresh install always works, and it works
the same on every version.

## Finding new versions

SimplySats never checks for updates on its own. It makes no request to find a newer version, and nothing in the app
runs in the background to look. You find new versions yourself:

- On the repository's releases page (https://github.com/RexStarBSV/SimplySats/releases), use Watch > Custom > Releases
  to get a message from GitHub when a release is published.
- Subscribe to the releases Atom feed, `https://github.com/RexStarBSV/SimplySats/releases.atom`, in a feed reader.
- In the app, open More > About and tap **Check for a newer version**. The app asks first, then opens the releases page in
  your phone's browser. The browser is not covered by the app's Tor setting, and the site sees your connection. The app
  itself sends nothing. You can also copy the link instead; only the web address is copied.
- Read the release notes and announcements.

To verify a new file before you install it, check the SHA-256 against the `SHA256SUMS` file on the release page, check
the seal with the [web verifier](https://rexstarbsv.github.io/Inkan/web/inkan-verify.html) in any browser (it needs no
account, and no copy of SimplySats), or with the Inkan Checker inside a copy you already trust, and check that the
certificate fingerprint is the one pinned in the release.

Keep your recovery words safe, and install the new version over the old one. Only an APK signed with the same key will
install over the old app; if Android refuses, stop and check the file again.
