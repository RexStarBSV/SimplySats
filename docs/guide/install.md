# Installing SimplySats

SimplySats is installed from a file you download, not from an app store. This page walks you through it. Take it slowly:
a few minutes of checking now protects your coins later.

## Which file

The release page offers two APK files (an APK is an Android app file):

- `simplysats-universal.apk`: **this is the one for phones.** It holds the app for both common phone chip types in one
  file. (The chip type is called its ABI, the way the app's machine code is laid out: arm64-v8a is newer phones,
  armeabi-v7a is older ones. You do not need to know which you have.)
- `simplysats-emulator-x86_64.apk`: **only for Android emulators on a computer. Never put it on a phone.**

## Where it comes from

Download from the repository's GitHub release page (https://github.com/RexStarBSV/SimplySats/releases), and only there. Versions are named exactly as written on the page,
with no `v` in front: `0.1.0-rc1` is a release candidate (a prerelease), and `0.1.0` comes later.

SimplySats is **never on Google Play**, and never in any other app store. A store listing with this name is not ours.

## Check the file before you install

Do this on a computer, before the file goes near your phone. Each release page lists:

- a `SHA256SUMS` file (the expected fingerprint of each APK),
- the signing certificate fingerprint (in `signing-certificate.sha256.txt` and on the page),
- the release seal: a full code starting `ik1` (followed by 64 hex digits), with a sidecar file and a picture. The sidecar also
  holds a shorter form of the code and the picture is smaller still. Both are only labels to recognise a file by, never a check.

Compute the fingerprint of your download and compare it with the page. The values below are examples only, not real:

```
sha256sum simplysats-universal.apk
EXAMPLE-0000000000000000000000000000000000000000000000000000000000000000  simplysats-universal.apk
```

The full seal code must match the release page. The signing certificate is checked with a command on the computer:

```
apksigner verify --print-certs simplysats-universal.apk
```

`apksigner` is part of the Android SDK build-tools and is usually not on the PATH. The line `Signer #1 certificate SHA-256
digest` must equal the line in `releases/signing-certificate.sha256.txt` in the repository at the release's tag. That file
is the one value kept apart from the release page, and it does not change between releases, so someone who can replace the
files on the release page cannot also change it. If anything differs, do not install. Get the file again, and if it still
differs, ask for help. Nobody from this project will ever ask for your recovery words, your keys or your PIN.

If you already run a copy of SimplySats you trust, its [Inkan Checker](inkan-checker.md) can recompute the release seal, as can the [web verifier](https://rexstarbsv.github.io/Inkan/web/inkan-verify.html) in a browser: choose
the kind `code` and type the 64 lower-case hex digits of the APK's SHA-256 as text. The full code must equal the one on the
release page. A copy that has been tampered with could show a wrong answer, so the check on the computer is the strong one.

The exact steps for Linux, macOS and Windows, and how the seal works, are in
[Install and verify](../../README.md#install-and-verify) and
[Verifying a release](../reference/build-and-release.md#verifying-a-release).

## After installing: one SimplySats, and a copy cannot vouch for itself

Android never lets two apps share a package name, and SimplySats is `io.github.rexstarbsv.simplysats`. The package name
is shown in More > About and licences, in the app itself. (Android's own App info page does not show it on a stock Pixel
or Samsung phone, so do not look for it there. App info shows the app's name, its version and its storage.)

In Settings, then Apps, look for SimplySats. One entry without a badge is normal. A second entry that has a work badge or a lock
icon is a copy installed in another space (a work profile or Secure Folder): it is a separate app with its own wallets,
and the main one is the one without the badge. A copy running inside a cloner or virtual-space app does not appear in
Settings, Apps at all (only the cloner does); the app's own check, below, is what catches that.

More > About and licences shows the package name, the version name and code, the signing certificate's SHA-256, the SHA-256
of the installed app file and its seal (the full `ik1` code and the picture, computed on the phone from the installed file
in the same way as the release seal), laid out so you can compare each with the release page and with the sidecar and image
released beside the APK you installed (the universal APK, not the emulator one). **The seal on screen is only meaningful
together with checking the APK before you install it.** A copy of the app, or a changed app, can show any numbers it likes:
**a copy cannot vouch for itself.** The check that matters is the certificate fingerprint of the APK on a computer, before
installing (the steps above).

The app also looks at its own surroundings, with no extra permission and without looking at any other app. Two things can
come of it:

- **A notice, nothing refused.** If the app runs in another user space of the phone (a second user, Guest, a work profile,
  Samsung Secure Folder, a dual app), it says so in a quiet line on every screen, and says who may see that space. A genuine
  single install there works as usual. Ending or resetting a Guest session, or removing a work profile or a user, erases
  every wallet in it. For the most private use, set wallets up in the phone's main user.
- **A warning, with refusals.** If it runs inside a cloner or virtual-space app, or its package name, data folder, app file,
  process or owner is not what a normal install has, it shows a full-width warning on every start and refuses to create a
  wallet, restore from words or from a backup file, take words or keys, or spend. A wallet already there can still be shown
  (Backup wallet), backed up and erased, and watching by xpub still works: that is the way out. Install the app from the
  release page in the main user, then restore there.

What this can and cannot see is in the [security model](security-model.md) ("A copy of the app").

## Allow the install, once

Android blocks apps that do not come from a store until you allow it. The menu names differ between Android versions
and phone makers, but the idea is the same:

1. Move the file to the phone and open it from the browser's downloads or from your file manager.
2. Android will say installing from this source is blocked. Choose **Settings**, and allow installs from that one app
   (the browser or the file manager).
3. Go back and tap **Install**.
4. After it installs, go back to the same setting and **turn the permission off again**.

## Play Protect and "unknown app" prompts

Android may say the app is from an unknown developer, or Google Play Protect may offer to scan it or warn that it has
not seen the app. This is expected: it only means the app is not from a store. It does not mean the file is bad, and it
does not mean the file is good. Your check against the release page is what tells you that. If you did the check, you
can choose to install anyway.

## First start

Open the app and choose **Set up a wallet**: make a new wallet, or restore one from your words or a backup file.
**Back up before you receive anything.** The app will not show a receive address until you prove your backup. See
[Backups](backups.md) and [Getting started](getting-started.md#the-first-time-you-open-the-app).

## Updating

Download the new release, check it as above, and install it over the old one. Your wallets stay. Android only accepts
an update signed with the same certificate as the installed app, so a file from anyone else will be refused.

If Android refuses an update, **do not uninstall first.** Uninstalling removes every wallet and the PIN or password from
the phone. Check that your recovery words are on paper and that you have a backup file you have tested, then ask for
help. The same goes for Settings > Apps > SimplySats > Storage > Clear data: it erases everything too. The steps for each
new beta are in [Updating and migrating](updating.md).

## Uninstalling

Uninstalling the app, or clearing its data (Settings > Apps > SimplySats > Storage > Clear data or Clear storage),
removes every wallet's keys and data from that phone, and the PIN or password with them. Installing the app again gives
an empty app. Your recovery words, or a backup file, restore everything (for a level 2 wallet the file holds no words: only the paper can spend; a 25th word is never in the file), but only if you still have them. Make sure
your backup is good before you uninstall or clear anything. See [Backups](backups.md).

## Release candidates

Builds named `-rc` (for example `0.1.0-rc1`) are for testers. Use small amounts only, and keep your words safe, until
the final `0.1.0` is out.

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
the seal with the [web verifier](https://rexstarbsv.github.io/Inkan/web/inkan-verify.html) in any browser (or with the
Inkan Checker inside a copy of SimplySats you already trust), and check that the certificate fingerprint is the one
pinned in the release.

Keep your recovery words safe, and install the new version over the old one. Only an APK signed with the same key will
install over the old app; if Android refuses, stop and check the file again.

