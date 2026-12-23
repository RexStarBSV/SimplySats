# Device checks: one list for a real phone

This list gathers every check that needs a real phone, in the order a person would walk through it.
(S) marks a check that protects money or keys: do these first. (R) marks a check that the release notes say
is not yet done. Each line is: what to do, then what should happen.

## Before you start

- Use a new wallet and a tiny amount only. Never use your main coins.
- No screenshots with words in them. Do not photograph recovery words.
- Screenshots on a debug build: the app blocks screenshots (FLAG_SECURE). A debug build, and only a debug build, lifts that
  until that task is closed (swipe it from Recents) when it is started with an extra: `adb shell am start -n <package>/io.github.rexstarbsv.simplysats.MainActivity --ez io.github.rexstarbsv.simplysats.ALLOW_SCREENSHOTS true`.
  It is off unless you pass it, and a release build ignores it: release always blocks screenshots. Never put words on a screen you capture.
- Charge the phone. Some checks take minutes (Tor start, a backup, a scan).
- Write down the Android version and the phone model (Settings, About phone).
- Items marked [2 phones] or [computer] need a second phone or a computer.

## New in rc5: walk these first

- [ ] (S) Install rc5 over rc4 with Update, never uninstall. Every wallet is still there and the unlock screen shows 0.1.0-rc5.
- [ ] (S) Test backup file, Choose a file, then press the power key while the picker is open. Turn the screen on and go
  back: the app asks for the PIN or password. The same with the print dialog open.
- [ ] Type into Sweep and into Import from another wallet, turn the phone both ways: the text is still there. Leave to the
  Home screen and come back: the app is locked and the text is gone.
- [ ] Send: Paste on the label line of the recipient field fills it, and an address and a PayMail name can be typed.
- [ ] Watch a wallet: a scanned or pasted XPUB shows in full over several lines.

## New in rc4

These are what changed since rc3. Walk them on a real phone before the full list below; the rc2 items and the full
sections still apply.

- [ ] (S) Install rc4 over rc3 with Update, never uninstall. Every wallet, the address book, notes, frozen coins, the
  language and the network choices are all still there. The unlock screen shows the version.
- [ ] (S) Import from another wallet: standard Electrum or ElectrumSV words that hold a coin are named as Electrum words
  and the coin is found; the same with a seed extension; old Electrum 12 words (or the hex seed) are named as old
  Electrum words.
- [ ] (S) A phrase that reads both ways (BIP 39 and Electrum) with coins under each: both readings are shown, you pick
  one, the review names the reading, and after the sweep the done screen says coins remain under the other reading and
  does not offer to retire the words.
- [ ] Segwit and two-factor Electrum words are refused, each with its own message. With no path typed, all three paths
  are checked and each shows on the result; a typed path checks only that path.
- [ ] Restore screen: typing old Electrum words shows a hint that points to Import from another wallet.
- [ ] (S) Keep apart sweep: the review shows the number of transactions, the total fee and each one's amount and
  destination seal. Turn the radio off mid-send: the done screen says which went and which did not, and Send again
  sends only the rest.
- [ ] Copy an address: the notice says SimplySats takes it off the clipboard after about two minutes, and it does.
- [ ] (S) Send, My wallets: pick another of your own wallets as the destination. The review shows its name and seal,
  the address is a fresh one, and the warning says the two wallets are linked on chain by this payment.
- [ ] Lifecycle: on wallet setup while it saves, the backup word check, Send review and the import screens, rotate,
  press Home and come back, and lock and unlock. Nothing typed that should be kept is lost, secrets are cleared in the
  background, nothing crashes and nothing is saved twice.
- [ ] Printing: the receive card and the recovery sheet open the system print dialog, cancel works, the app is not
  locked behind it, and a saved PDF opens and carries no extra metadata.
- [ ] (S) One lock rule: making or changing the lock shows the minimum before you type (10 digits or 8 characters) and
  refuses less. On an install upgraded from a version with a shorter lock, the old lock still opens the app and the app
  then asks for a new one before going on.
- [ ] Idle lock: with Menu > Auto-lock at 1 minute, leave an unlocked screen alone and the unlock screen appears. A moving
  code on screen or a running scan does not hold it off. Touching the screen resets the wait.
- [ ] Tap-jacking notice: with a screen dimmer or chat bubble app drawing on top, a tap on SimplySats is ignored and the
  notice "Another app is drawing over SimplySats" shows. On Android 12 and newer the overlay is hidden while SimplySats is
  in front and returns when you leave.
- [ ] Android 7-11: select text in Send and tap a button; no overlay notice may appear. Also tap into a filled address field so
  the cursor handle shows, then tap Next; open a menu and tap outside it. On Android 7 (Note 5) and on Android 11, a covered window
  still drops the tap, but the app's own text handles, menus and notices must never trigger the notice.
- [ ] Torch: on every scan screen of a phone with a flash a Light button shows; it lights the torch, and the torch is off
  again after leaving the screen, going to the Home screen and locking. A phone without a flash shows no button.
- [ ] Explorer lookup: Copy full ID on a payment copies the whole id and it leaves the clipboard after about two minutes.
  Open in explorer is absent until an explorer address is set in the menu; with it set and Tor Browser installed, the page
  opens in Tor Browser only; with Tor Browser missing, nothing opens and the address is shown to copy.
- [ ] (S) Receive hold: after a restore or an import whose check was cancelled or could not finish, Home shows the waiting
  text and **Check again**, and no receive address shows on Home, the receive list, the backup and print sheets or as a
  sweep destination. The text and the button do not overlap at the largest font. Check again starts the check; the address
  appears when it ends.
- [ ] Seals: the seal beside an address is at least 48 dp tall and, on the review of a send or a sweep, 96 dp tall, in
  light and dark and at the largest font, and still compares with the paper.
- [ ] (S) Scanner speed [2 phones]: scan an animated code (the offline signer's, or any multi-frame code shown on a second
  phone) and a single dense code; both read, the animated one without long stalls, and a code shown slightly rotated still
  reads.
- [ ] Battery saver: with battery saver on, every scan screen and every moving code shows "Battery saver is on. Scanning
  may be slower." in one line with a button; the line does not cover the camera picture or the code; the button opens the
  battery saver settings (or the phone's settings); with battery saver off the line is gone, also after returning from
  the settings.
- [ ] Manual: More > About and licences > Help opens the manual in the phone's language; a link jumps to its section and
  the back arrow returns; after you unlock, the app opens on Home.

## New in rc2: walk these first

These are what changed since rc1. Walk them on a real phone before the full list below; the full sections still apply.
A debug build reaches the request screens without funds through the gallery:
`adb shell am start -n io.github.rexstarbsv.simplysats/.GalleryActivity --es route home --es state <state> --es theme <light|dark> --es lang en`.

- [ ] (R) Lock the app: switch between PIN and Password. The keyboard matches each time (a letter keyboard for the
  password, the number keypad for the PIN), not the number keypad for both. (issue #1)
- [ ] Request an amount. Type an amount and request it: a green "Requesting" frame shows the amount in large type with
  your rate under it (when a rate is set), the QR stays black on white, and a Clear button is there. It stays until you
  clear it. (issue #4) (gallery `--es state request`)
- [ ] Show to payer. Tap the request QR: a full-screen view opens with only the amount and the QR, in a large green
  frame with a soft outward ripple. Your balance, wallet name, seals and route are **not** on it. Tap anywhere to close,
  and the request is still set underneath. Check it in light and dark, and with the largest font. (gallery
  `--es state request-present`)
- [ ] Large amounts. Set a balance of thousands of BSV and request an amount with all eight decimals (for example
  9999.99999999): the Home balance, the request frame and the show-to-payer view show every digit with no clipping, in
  English and in a grouping language (French or German). (gallery `--es state big` and `--es state big-present`)
- [ ] Pay the request from another wallet [2 phones]. A second BSV wallet that reads a BIP21 `bitcoin:` QR scans the
  show-to-payer code and fills in the same address and amount. (The wire shape is pinned by `PaymentUriInteropTest`.)
- [ ] More menu, Wallet group. More shows a Wallet group at the top: **Switch wallet** opens the wallet picker, and
  **Add or restore a wallet** is there (it was reachable only by tapping the wallet name before).
- [ ] Receive screen. The receive QR is larger, a **Request** button sits under the address above press-and-hold and
  clear of **Go online**, and nothing is clipped on a short screen or in a long language.
- [ ] No-network notice. With the network off, a no-network notice clears on its own within about five seconds, and at
  once when the network comes back. (Home, Network and a restore scan.)
- [ ] Bottom bar. The bottom bar does not squash its buttons on any screen. (issue #2)
- [ ] Wallet list. Every wallet shows its balance in BSV and satoshis; the rate line shows beside it only when a rate
  is set.
- [ ] Seal sheet. Tapping a seal opens the sheet at screen level, never clipped. (issue #3)
- [ ] Unlock screen. The fingerprint control is a full button.
- [ ] Relay bridge. More > the relay-bridge screen names **Sable**, with a short explainer and the repository link.

## 1. Install and first start

- [ ] (S) Install the universal APK as in the install guide; the fingerprint matched first. The app opens; no store is involved.
- [ ] (R) (S) Cold start with the phone offline and Google Play services present: the app opens and no font request is made. [computer] `adb logcat` shows no EmojiCompat request; `dumpsys activity providers` lists no font provider.
- [ ] Update over the installed app with a build signed by the same key: the wallet is still there. A file from another signer is refused. Do not uninstall first.
- [ ] (S) Settings, Apps shows one SimplySats (a second entry with a work badge or lock is a copy in another space). More > About and licences shows the package name `io.github.rexstarbsv.simplysats` (App info does not), the version name and code, the signing certificate SHA-256, the file SHA-256 and the seal, and they match the release page and the sidecar of the universal APK. The "Copy check" line says no sign of a copy was found. There is no banner at the top of Home or Setup. Run this on the Android 7 phone (Note 5: app file `/data/app/<package>-1`, `/data/user/0` a link to `/data/data`) and on the Android 13 phone (Note 20: `~~x/<package>-y`): both must say "no sign of a copy". A debug build also shows the raw values under the About card.
- [ ] (S) Copy check false positives. Install a debug build with `adb install --incremental` on Android 11 or newer, and one install moved to adopted storage if a phone offers it: About says "no sign of a copy" in both (they have unit tests only; the debug line under the card shows the raw folders if it does not).
- [ ] (S) Another user space is a notice, never a refusal. Install the APK in a second user, a Guest user, a work profile (`adb install --user <id> <apk>`) or Samsung Secure Folder. Open it there: a quiet line at the top of every screen says it runs in another user space and who may see that space. There is no red warning. New wallet, Restore from words, Restore from backup file, Sweep, Send and Change cold level all work as in the main user. About's Copy check line names the other space.
- [ ] (S) Cloner (refusal). On a test phone, install a cloner or virtual-space app (a parallel-space or app-clone app) and add SimplySats inside it. Open it: a full-width red warning names the app file, the data folder, the package name or the process, on Home and on Setup, at every start. New wallet, Restore from words, Restore from backup file (it must not ask for the file's password), Sweep, Import from another wallet, Change cold level and Send each refuse with "Nothing was done". An existing wallet there still shows its balance, its words (Backup wallet) and a backup export, and Erase works; Send refuses. Watch a wallet by its xpub still works. The cloner app also needs the test phone's usual rules (radios off, no personal data in it).
- [ ] (S) Not detected, by design: install a build with another package name (a rebuilt app with a changed application id). It shows no warning and can only be told apart by Settings, Apps and the package name in About. Do not call this a failure.
- [ ] Clearing the data. Settings, Apps, SimplySats, Storage, Clear data (or Clear storage): the app starts as new, with no wallets and no PIN or password, and Restore from words (or Restore from backup file) brings a wallet back. The words screen of a new wallet and the Backup wallet screen show the notice that says so.

## 2. Keys and unlock

- [ ] (R) (S) Make a level 1 wallet. Words show once, the gate asks for them, then the PIN or password is set. The words screen cannot be screenshotted or recorded, and is blank in the recent-apps thumbnail.
- [ ] (R) (S) Unlock with the PIN, then with the fingerprint prompt: both open the wallet. A wrong PIN waits longer each time.
- [ ] (R) (S) Restart the phone: the wallet still opens. Re-enrol a fingerprint in Settings: the PIN still opens it.
- [ ] (S) [computer] Lock lost needs two starts. On a debug build with a wallet, change one character inside the `seal` or `salt` value of `vault/lock.json` (`adb shell run-as <package> ...`); whitespace and the fingerprint flag are not sealed and show nothing, then close the app and open it: the start screen says the lock could not be read and to close the app and open it again, with no erase button. Close and open it a second time: the screen offers "Erase it and restore from my words", and its dialog first says plainly that every wallet on the phone is removed, level 1 words included, and that only the paper words or a backup file restore them. Restore the file instead of the second start: the app opens and the next failure starts again at the first screen.
- [ ] (S) Press Home, then return within 2 minutes (still unlocked) and after more than 2 minutes (locked).
- [ ] (S) Lock the device with the power button, then unlock it (fingerprint or the device PIN): the app opens on its own Unlock screen, not where you left it. Try it from Home and from the full-screen payer view, and with a quick press-off-then-unlock. The app re-locks the moment the screen turns off, not only when Android stops it.
- [ ] (S) A wallet made before this build (if one exists): unlock once; the move from level 1 to 2 works, and an app kill between its steps leaves a usable wallet.
- [ ] Switch level 2 to 1 on Android 11 or newer, with a 10 digit PIN and with a password. Level 1 to 2 leaves only `wallet.json` in the wallet folder ([computer], debug build).
- [ ] Paper steps (level 2 spend from paper): toggle flight mode, Wi-Fi, Bluetooth and NFC; the cover appears within about half a second and the words are not drawn. Test a phone without NFC, and Wi-Fi on while in flight mode.
- [ ] Press Home, rotate or lock on each paper step: typed words are gone and a signed unsent payment is dropped. Leaving for quick settings and returning within 5 minutes at the signed step offers the payment again; after 5 minutes it is gone.
- [ ] Screenshot, recent-apps thumbnail and screen recorder on the paper words step are blocked. A long-pressed word pasted elsewhere, and the keyboard's suggestions, show nothing; the 25th word field is a password field.
- [ ] On Android 10 or older: the paper-spend warning shows and the flow works.

## 3. Backup and restore

- [ ] (R) (S) Make a backup file with 2 and with 5 wallets, on a low-memory phone and a normal one, with other apps open. The progress bar runs; the result is "Backup file written and checked" or the plain memory message, never a crash. If the memory message shows on a phone with 4 GB or more, report it.
- [ ] (R) (S) [computer] Copy the file over and run `age -d -o backup.json file.age` with the password, then with the 6 word phrase, then a password with accents typed on the computer. It opens. Wallets with a passphrase have no `seal`; level 2 wallets are `watch`.
- [ ] (S) Open the file with the right password, a wrong one (retry works), a renamed non-age file and a cut-short file. Each gives a plain message. Also open with the phrase typed with a capital letter.
- [ ] (R) (S) Restore on a wiped install: a words wallet (words once, gate, PIN), a 25th word wallet (word typed twice, seal compared with the paper), a watch record, and a level 2 wallet (comes back as level 2). Seals equal the originals; the wallet is not reachable before the gate passes.
- [ ] Export a level 1 wallet that has a 25th word: it finishes. In the opened file no attachment has a QR or an address. A level 2 wallet with a 25th word goes in with its xpub and no seal code.
- [ ] Pick Downloads, the phone's storage, an SD card and a cloud folder: only the first two write without the warning; "Choose another place" removes the empty file the picker made. Name clashes in the tool folder are renamed.
- [ ] Rotate the phone and lock it during the scrypt step: no crash, and the app locks as usual.
- [ ] Save as PDF and print the paper sheet: QR codes scan, seal pictures are sharp, and the sheet fits A4 and Letter. A wallet name in another script shows `?` where a glyph is missing. Export with and without the words sheet. [computer] to open the PDF.
- [ ] Print ID and page seal: print the paper sheet twice (words wallet, then a wallet with a 25th word, and a receive card). Every page of one print shows the same `Print XXXX-XXXX` and its own `page n of m` at the foot, small and grey, clear of the content and about a third of an inch above the bottom edge on A4 and Letter, the blank page of a 25th-word sheet included. The two prints have different IDs. Each page seal differs from the others on the same print. [computer] The seal matches the ID: recompute it from the text `ID|n|m|ref` (Print ID without the hyphen, page, count, the 16 hex characters of the wallet seal code after `ik1`, or `-`) with kind `ss:page` (see the gold file `g11-sheet-page.json`) and compare the picture. A page with its number changed by hand no longer matches. In German and Russian the labels stay `Print`, `page`, `of`.
- [ ] Inkan Checker, page: More > Inkan Checker > Sheet page. Type the Print ID of a printed page (once in lower case with no dash), its page and page count, and `none` for a receive card or the wallet seal code printed on a sheet (**This wallet** fills in the open wallet's code, or `none` for a 25th-word wallet). The seal drawn updates with each character and looks the same as the small seal printed on that page. Change the page number by one: the picture changes. Give a bad ID (with a 0 or an O): a plain message shows and no picture.
- [ ] Seals read clearly at real sizes (48 dp wherever an address seal is drawn, 96 dp on the send review and sweep review, 64 dp and the 72 pt card). At the largest font nothing is clipped on a small phone.
- [ ] Seal detail sheet: tap the seal on Home, in the wallet list, on an address, on Backup wallet, in a send review, in a sweep review and on About. Each sheet names the kind and the cell count, the code, what it was computed from and the data to type. Tap **Open in Inkan Checker** on a wallet seal and on an address seal: the checker opens with the kind and the data filled in and draws the same picture and code. The button is missing during setup and on the seal inside the checker. English and German, largest font.
- [ ] Seal detail sheet on a debug build, for a screenshot: the debug gallery opens the enlarged sheet over Home on sample data, with no wallet to set up. `adb shell am start -n io.github.rexstarbsv.simplysats/.GalleryActivity --es route seal --es theme dark` shows the wallet seal; add `--es state address`, `signer` or `release` for the other kinds, `--es lang de` for German, and `--activity-clear-top` when a second call with other extras does not refresh. `adb exec-out screencap -p > seal.png` saves it. The sheet is the same one a tap on a seal opens.
- [ ] Seal labels on paper: print the sheet of a words wallet, of a wallet with a 25th word and a receive card, on A4 and on Letter, in English and German. Every seal picture has its small grey label beside or under it (wallet seal on the front and the card, address seal on the receive card, page seal at the foot), none overlaps a picture, the QR code or the next line, and it is readable. The receive card prints the full address under the short one. In the Inkan Checker, kind address with the printed address, and Sheet page with the foot of a page, draw the same seals as on the paper; the wallet seal does after Open in Inkan Checker from the seal in the app.

## 4. Receive and scan over Tor

- [ ] (R) Go online. Tor starts, the overlay shows while it starts, the banner sits under the status bar, and the first circuit finishes within the 5 minute bound.
- [ ] (R) No network: switch flight mode on (Wi-Fi and mobile data off), then Go online. The app says "No network connection. Turn on Wi-Fi or mobile data, then try again." within a few seconds, with no 5 minute wait and no "probably blocking Tor" text. Home, Network and a restore scan all show it.
- [ ] (R) Turn the network back on and tap Retry: Tor starts (the overlay shows) and the route comes up.
- [ ] (R) After a failed Tor start (flight mode on while going online), turn the network on and try each retry in turn, restarting nothing in between: Home footer Retry, the Retry under a "No route" notice, More > Network Retry, and on a restore screen Check again. Each starts Tor (the starting panel shows; `adb logcat` has a new "bootstrapping" line) or shows the new reason, and none does nothing. With the app offline, each asks "Go online?".
- [ ] (R) Restore a wallet with many used addresses over Tor. A line under the progress bar reads "Checked N addresses, T" and N and T grow at least every few seconds (the receive and change counts show once both chains began); nothing sits unchanged for minutes. Stay offline / Keep the wallet and check later still work while it runs.
- [ ] (R) Receive a tiny amount. A scan runs when Home appears, when Tor is ready, and from "Retry"; the coin shows. Note how long a pass takes and the memory use on a large wallet.
- [ ] (R) After a restart, a coin below the pack shows with no `blockchain.block.headers` fetch in the second run. [computer] `adb logcat`.
- [ ] (R) "Back to Tor" in the middle of a scan in the non-Tor mode: the sockets close.

### Tor tests through an external proxy

A debug build can use a SOCKS5 proxy you run instead of starting its own Tor. This is for test phones whose radios stay
off, so the built-in Tor, which needs the internet, cannot start. Run a Tor client on the computer, forward its SOCKS port
to the phone with `adb reverse tcp:9055 tcp:9055` (or a tunnel into the machine the phone is plugged into, then
`adb reverse`), and write the proxy into the app's files folder:

```
adb shell "run-as io.github.rexstarbsv.simplysats sh -c 'echo 127.0.0.1:9055 > files/ext_socks.txt'"
```

The file is read at each start of Tor ("Go online"): Tor then reports ready at once, the banner and the route still say
Tor, and every lookup, request and broadcast goes through that proxy with the same per-stream isolation credentials. Only
`127.0.0.1` is accepted; a file that is not `127.0.0.1:<port>` makes Tor unavailable instead of starting the built-in one.
Remove it with `adb shell "run-as io.github.rexstarbsv.simplysats rm files/ext_socks.txt"` and close the app. A release build
has none of this code, and the build checks fail if it is there.

## 5. Send

- [ ] (R) (S) Send a tiny amount at level 1. Note the Argon2id unlock time, the pre-spend pass over Tor and the broadcast to two operators. Progress and outcome cards show; a screen rebuild (rotate) in the middle of a send keeps the state.
- [ ] (S) Send to a PayMail name on a host that offers the peer-to-peer destination (the host is handed the payment); send with a 25th word wallet (the extra field is shown).
- [ ] (S) Pay a PayMail name on a host that offers only the basic destination (no local fake host exists in a recipe, so at unit level `PayMailBasicTest` and `PayMailBasicSendTest` stand in; the debug gallery shows the review with `--es route send --es state paymail-basic`, and `paymail-basic-ticked` with the box ticked): the review shows the address with its seal and the warning card, the button that goes on (Send, Show the request, or the radios step at level 2) stays disabled until "I understand" is ticked, the tick is empty again on the next review, the transaction broadcasts to two operators, and the host sees only the destination request. An answer that is a script other than a plain address is refused with nothing sent.
- [ ] (S) PayMail name on a domain that publishes its host only in a DNS SRV record (a live check: no local fake resolver exists in a recipe, so at unit level `PayMailDnsTest`, `DnsSrvTest` and `PayMailDnsSendTest` stand in). With Tor on, type a made-up alias at `handcash.io` and an amount, for example `nobody-0123456@handcash.io`: the review, or a plain host refusal of that alias, must show that `cloud.handcash.io` was found ("PayMail host found through DNS: cloud.handcash.io" on the review when the host accepts the alias). With Tor off or in the mode that connects without Tor, the same name gives "needs a DNS lookup ... only through Tor" and nothing is sent. A domain that serves its own PayMail document (for example `simply.cash`) is paid with no lookup. Nothing is sent or paid by the check itself: stop at the review.
- [ ] (S) PayMail name on a v3 onion that serves plain http (no recipe host exists, so at unit level `PayMailOnionTest` and `PayMailOnionSendTest` stand in; the opt-in `RegtestPayMailHostTest` scenario onion-plain pays one over a real Tor client): the review says "private Tor address (onion)"; with Tor off the payment is refused with "can be reached only through Tor" and no "Ask without Tor" button appears.
- [ ] (S) Sweep a funded test key: scan a printed WIF QR (compressed and not) and a `6P` key; deny the camera once and the typed path still works. BIP 38 shows its progress note; a wrong passphrase can be retried; a damaged key says so. Airplane mode right after "Sweep" gives "Sent, not yet seen", then "Send again"; leaving the screen forgets the key.
- [ ] (S) Spend from paper with small coins: "you can turn the radios back on" shows only after the signature, and the broadcast waits for Tor.
- [ ] Import a real SimplyCash wallet's words (with and without a passphrase, spaces at an end): per-set results show, "Scan deeper" works, coins of other chains are not touched. Pressing Home during the scan forgets the words.
- [ ] Import from another wallet with Electrum or ElectrumSV words (a funded wallet of each: new style with and without a seed extension, and an old 12-word Electrum 1.x wallet): the Read screen says "Electrum / ElectrumSV words" or "Old Electrum words" and shows no path; the scan finds the coins; Keep apart sends one transaction for each old address; the History notes say "From Electrum import" or "From old Electrum import". A segwit and a two-factor phrase are refused with their own message. A phrase valid as both BIP 39 and Electrum shows both readings and the choice after the scan.

## 6. Network and privacy behaviour

- [ ] (R) (S) Go online, back out of the app, and separately remove it from recent apps: Tor and all traffic stop. [computer] watch with `adb shell` network tools.
- [ ] (R) (S) A valid certificate under a wrong host name is refused over Tor. [computer] needs a test server with a mismatched name.
- [ ] (S) Pinned operators (`electrum.api.sv`, `neptune.api.sv`) connect; a wrong key shows "its certificate does not match the pinned key" and the operator is flagged.
- [ ] Manual check against two real operators from Home: it asks one request per coin address on the second operator's circuit.
- [ ] Home long press: the hold time feels right, and the camera does not open while the finger is still down.

## 7. Languages and screens

- [ ] (R) Open every main screen in German, Russian and French (the long texts): buttons, dialogs, the Home footer and scan steps are not clipped. Scan step text above the camera preview shows in full.
- [ ] Choose each of the eight languages in the menu: the screen redraws at once, the language note ("These translations are new...") shows in that language, and the choice stays after a restart. "Follow the phone" returns to the phone's language. On Android 13 or newer the app is listed in the phone's per-app language screen.
- [ ] Bottom sheets (seal detail, Home QR action) clear the navigation bar; dialogs sit over each screen; no content hides under the status bar.
- [ ] On a 1080x1920 high density phone and a smaller one, pinned buttons stay in view and codes are as large as the room allows.
- [ ] (R) Inkan Checker layout and typing, Galaxy Note5 (1080x1920), the largest font, English and German, light and dark: More > Inkan Checker. The explainer is above the seal, the seal and both codes show without scrolling, and on Sheet page **This wallet** stays pinned at the bottom. Choose kind **No kind (default)** and type `Hello`: each letter changes the seal, and the full text gives `ik1ae63a28a7b3fbae6`. The Kind row lists the 13 reserved kinds, no kind and **Other kind**. With Other kind `acme:invoice@t1` the line under the codes says 72 cells; a kind of 256 characters shows the 255 bytes message and no picture. The keyboard offers no suggestions, and leaving the screen and coming back shows empty fields.

- [ ] Your rate: open the menu, **Your rate**, type USD and 50, type the PIN or password, Save. The balance, the wallet list, a request amount, History rows, an unspent address (More > Addresses > Unspent) and the send review (amount, fee, total) each show a small grey "at your rate (date)" line. Change the language: the date follows the language and the numbers stay in one format (point for decimals, comma for thousands). Remove the rate: every line is gone and nothing else changed.
- [ ] Your rate, locked: set a rate, press Home and wait for the lock, unlock with the fingerprint: no fiat figure shows; in **Your rate** type the PIN or password and tap Show the rate: the figures return. Lock again: they are hidden. Make the lock stronger when A stronger lock asks for it: after the next unlock with the new one the rate is still there.
- [ ] Your rate, looks: in light and dark theme and with the largest font the lines stay readable and wrap rather than cut off; turning the phone keeps the open dialog and what was typed, the PIN or password included, until the dialog is closed or the app locks.

- [ ] Your rate, numbers: set a rate of 1234.5 and look at a balance of several BSV in French, Russian and German: the same format everywhere (comma for thousands, point for decimals); in one language check a very large figure. In every language type 60,5 (refused, with the message "Use a point for decimals") and 60,000.5 (accepted); 60.000 reads as sixty and asks "Did you mean 60,000?".
- [ ] Your rate, wallet list: with a rate set, open the wallet list: each wallet shows its sat balance with the fiat line under it; hide the balance on Home and open the list again: no balance and no fiat line.
- [ ] (R) Setup keeps the screen on: set the screen timeout to 15 seconds, start a new 24 word wallet and wait on the words screen, then on the check, and during a restore scan: the screen stays on. Press Home during the words and return (after unlocking if a lock is set): the first step says that setup was stopped because the app left the screen, and no wallet was made.
- [ ] (R) The screen stays on during Import from another wallet (Scan over Tor), a Sweep waiting to be seen, and the Tor start panel: set the timeout to 15 seconds and wait; nothing is wiped. With the phone language set to Arabic, the app shows English, left to right, with Latin digits.
- [ ] The pinned buttons bar opens at its top at 360 x 640 dp and the largest font (Send to a PayMail host that refuses Tor, Sweep review, secret print): the first line of the warning is visible, a fade shows there is more below. On Android 7 to 9 with on-screen keys in the light theme the Back, Home and Recents icons can be seen. TalkBack on the Tor start panel reaches only the panel.
- [ ] (R) Wallet list, Language, the damaged-wallets list and the lost-lock erase dialog on a small phone (360 x 640 dp) and in landscape: each scrolls to its last row. In the erase dialog the ERASE field is the first thing shown and the Erase button can be reached.
- [ ] (R) Font size at the maximum, unit sats, a balance of 8 or more digits: the balance on Home and History and each History amount wrap onto a second line and show every digit and the unit.
- [ ] (R) Send, recipient field with the keyboard's auto-correction on: type a PayMail name whose first part is close to a dictionary word and press @: the name is not changed and no suggestion strip offers one.
- [ ] (R) Tor panel: on Send press Send and answer Go online, then tap all over the Tor starting panel, including where Send max sits below it: nothing underneath reacts and the amount does not change. With TalkBack on, the screen below is not read out while the panel shows.
- [ ] (R) Camera release: on Android 12 or newer, open a scan from Home and press Cancel: the camera indicator in the status bar goes off within a moment. Then hold a printed address QR in front of the back camera on Home: nothing happens. Repeat after a finished scan and after Back during a scan.
- [ ] (R) Scrolling and pinned buttons, primary device (Galaxy Note5, 1080x1920): in English, German, Russian and French walk Set up a wallet (choose, new options, 25th word, words, check, PIN or password, restore words, restore check, restore file), Sweep (key, review, done), Import, Back up (unlock, words), Print, Backup file (every step), Test a backup, Send (edit, paper steps, signed), Change cold level (every step), Erase, Network, Public key and Unlock. On each: the main button is in view without scrolling, a screen with little text does not scroll, and the text scrolls above the buttons only when it truly does not fit.
- [ ] (R) Scrolling, confirmation device (Galaxy Note20 Ultra): the same walk in German: the buttons sit above the navigation bar, nothing is hidden behind them, and the last line of text can be scrolled clear of them.
- [ ] (R) Scrolling at the largest font and on a 360 x 640 dp screen (emulator or small phone): each screen above in German and Russian: every button can be reached (the buttons area itself scrolls when it is tall, starting at its bottom), no text sits under the buttons, and each warning that stands over a button (sweep fee and online warnings, level change warnings, the paper print notice) is still readable by scrolling up in the buttons area.
- [ ] (R) Scrolling with the keyboard open: on the password, PIN, passphrase, send and erase screens open the keyboard: the field stays in view and the button area stays above the keyboard. Close the keyboard: the layout returns.
- [ ] (R) Brand yellow, light and dark: the launcher icon, the splash tile and the main buttons are the same yellow (EAB300) in both themes, with the dark S centred (nudged left on purpose) and the spark clear of the edge. On Android 13 or newer switch on Themed icons: the S and spark show as one clear shape in the wallpaper colour. The top bar is a slightly deeper yellow, its title readable; amber warnings stay readable and look different from the buttons; text fields and switches show their focus and on state in light theme without a pale yellow line; the printed sheet heading is a dark amber, its icon tile yellow.

## 8. QR and camera

- [ ] (R) Animated QR by camera: read a looping animated code off another phone's screen ([2 phones]). It completes within seconds at the 160 byte frame size, at arm's length, in low light and against a reflective screen.
- [ ] (R) Scan the camera permission prompt: allow, deny, and the back button and rotation in the middle of a scan (collected frames survive rotation, and are dropped by cancel).
- [ ] A printed WIF and `6P` QR code reads with the camera, upright and slightly tilted.

## 9. Update and uninstall

- [ ] (S) Before uninstalling, confirm a backup opens (section 3). Uninstall: the wallet data is gone; a restore from the words or the file brings the wallet back.

## Update and migration check

Run before a beta release is announced (see [Maintaining](maintaining.md#the-upgrade-and-migration-gate)). It proves on a real
phone what the frozen-file tests (`gold/g12-upgrade`) prove on the JVM: an update keeps the wallet, the lock, the balance, the
history and the settings, and Android refuses a downgrade and an install signed with another key.

Rules: a test phone only, with a test wallet and a test network, through the computer it is plugged into. Airplane mode on, Wi-Fi,
Bluetooth, NFC and location off before the job and again after it. Never read a contact, a photo, an account, a Wi-Fi name or
the list of other apps. The script `tools/upgrade-check/upgrade-check.sh` reads only this app's package record, this app's own
screen text (searched for fixed words such as `Unlock` and `Proven`) and this app's own log lines (tags `Tor`, `Fingerprint`
and crash lines of its own process).

### Build the three files with a throwaway key

Use the rehearsal flow of [Release signing](release-signing.md), unpinned, in a clone that is deleted afterwards. The throwaway key
is not the release key and is never put in `releases/`.

1. `keytool -genkeypair -keystore <folder outside any clone>/throwaway.jks -alias t -keyalg RSA -keysize 3072 -validity 30 -dname "CN=throwaway"`
   and the same again as `other.jks` for the third file.
2. Make a clone at the commit under test. Build A there with the version as it is (for example `0.1.0-rc1`, versionCode 1): pass 1
   without a key, then pass 2 with the four `SIMPLYSATS_*` variables for `throwaway.jks`, exactly as in the steps of
   [Release signing](release-signing.md); do not pin the certificate, and give `tools/release-files.py` `--unpinned`
   if you run it. Keep the signed `simplysats-universal.apk` as `A.apk`.
3. In the same clone change only `versionCode` (to 2) and `versionName` (to `0.1.0-rc2`) in `app/build.gradle.kts`, commit it in the
   clone, tag it, and build and sign B with the **same** `throwaway.jks`. Keep it as `B.apk`. `VersionCodeOrderTest` accepts this
   because the code is higher than the last line of `releases/version-codes.txt`.
4. Build C the same way with versionCode 3 and `other.jks`. Keep it as `C.apk`.
5. Delete the clone, the keystores and every build folder when the check is done.

### Prepare the phone (the only step that needs a network)

The run itself needs no network: the phone stays in airplane mode with Wi-Fi, Bluetooth, NFC and location off, and the checks look
for words that show offline (the unlock screen, the wallet name, History) while you compare the balance by eye. A balance is
proven only after a scan, and a scan needs a network, so the wallet is prepared first:

1. Install A on a clean test phone yourself (`adb install A.apk`; nothing in this procedure uninstalls anything).
2. Create a test wallet on a test network or regtest, fund it with a tiny amount and let one scan prove it. Funding and the scan
   need a brief network window: use it only when the person running the checks allows it, for those steps alone, then switch every radio off
   again. Alternatively restore a prepared test wallet from its words offline and let a regtest node reach the app through
   `adb reverse` with the radios still off (prove that isolation first).
3. Set one network choice and tap Keep these choices, make a backup file, and note the name, the proven balance and the History rows.

### Run it

`tools/upgrade-check/upgrade-check.sh -s <serial> -b B.apk -w <wallet name> -a A.apk -k C.apk -o <folder>`, on the computer the phone
is plugged into. Before anything is run it shows the phone's model and asks you to type it, refuses unless airplane mode is on
and Wi-Fi, Bluetooth and location are off (and you confirm NFC), refuses unless the package is installed, and works on
`io.github.rexstarbsv.simplysats` only. It never uninstalls, clears data, takes a screenshot or reads any window that is not
SimplySats in front. It asks you to unlock, enter two wrong PINs and note the balance, then installs B with `adb install -r`
and checks after the update:

- [ ] (S) The package is at the higher versionCode and the app opens on the unlock screen, not on Setup.
- [ ] (S) The PIN opens the wallet; the wallet name, the proven balance and the History rows are what they were; no "damaged", "newer
  version" or "were reset" notice shows (the script checks these words; the rest is by eye).
- [ ] (S) The throttle counter is kept: two wrong PINs before the update, and the app still counts from two after it (by eye).
- [ ] The language, the unit and the network choices are as set, and Keep these choices is not asked for.
- [ ] (S) The backup made in A opens in B (right password) and restores the same wallet, with the same seal, on a second test phone.
- [ ] (S) A new backup made in B opens.
- [ ] (S) Downgrade: `adb install -r A.apk` (no `-d`) is refused with `INSTALL_FAILED_VERSION_DOWNGRADE` and the phone stays at B.
- [ ] (S) Another signature: `adb install -r C.apk` is refused with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`; B and its wallet are untouched.
- [ ] The log has no crash line for the package, and the radios are still off at the end.

What a person sees. Installing from a file manager over a build signed by another key: the system installer says the app was not
installed because it conflicts with an existing package, or that the update is not compatible with the one installed. Installing a
lower versionCode: "App not installed" (or "newer version already installed"). In both cases nothing changed and the wallet
is intact. The wrong answer is to uninstall first: that erases every wallet on the phone. Keep the recovery words and a tested
backup, and ask for help (see [Updating](../guide/install.md#updating)).

Record the result (Android version, phone, the three version codes, pass or fail per line) in the table below. A failure of any
(S) line stops the release.

## Open points

- Level 3 with a real signer (pairing, frame size, `profile_id`, signer refusals, and a move from level 1 or 2 to level 3
  with fresh-words pairing): level 3 is off in release builds, so these need a debug build and a compatible signer.
- After flight mode is switched on, record the `wifi_on` and `bluetooth_on` values on an API 24 phone and on the newest
  phone. Record the two numbers as the result.
- A phone whose maker does not keep `wifi_on` or `bluetooth_on`: no pass or fail is defined beyond "the flow stops".

## Record

| Item | Pass or fail | Android version | Phone model | Note |
|---|---|---|---|---|
| Go online over the built-in Tor; four online and offline cycles in about four minutes; restore from words over Tor | Pass | 14 (emulator, x86_64) | Android emulator Shot34 | Tor ready in about 33 s; no circuit-pool refusal in the log; the restore of a public 12-word test wallet finished in about 10 minutes with no deadline cut. Not a phone. |
| Connect without Tor: warning, banner on every screen, Back to Tor closes direct sockets | Pass | 14 (emulator, x86_64) | Android emulator Shot34 | The confirmation names the IP address; one direct connection to an operator on port 50002 while online; none 2 s after Back to Tor. Pinning mismatch and PayMail prompt not tried. |
|  |  |  |  |  |

## Reading a long transaction over Tor (needs a test phone)

`TorElectrumTransport.exchangeStream` reads a reply of up to 64 MB a byte at a time from a buffered stream and sets the socket
timeout only when a read can block. Measure on a test phone, with a 16 MB and a 32 MB transaction through Tor: the time to read
it (it must end within the idle timeout of 20 s without a byte and the 21 minute total), the CPU, and the heap. If a byte at a
time is too slow, read in blocks.
