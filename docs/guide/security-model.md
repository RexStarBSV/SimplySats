# Security model

This page says plainly what SimplySats protects you against, and what it cannot. No wallet protects against
everything. Knowing the limits helps you choose the right level and habits.

## The foundation: the words

Everything rests on your recovery words (and the 25th word, if you chose one).

- Anyone who has them can take everything, from any wallet, anywhere. Keep them offline, on paper or metal, out of
  sight.
- If you lose them and the phone, the coins are gone. Nobody, including the authors of SimplySats, can recover them.
- The app never sends your words anywhere, never stores the 25th word, never shows the words except on the backup
  screens, and never puts them on the clipboard.

## What SimplySats defends against

| Threat | Defence |
|---|---|
| A server lies about a payment to you | Only payments with a proof that folds to a header the phone checked itself count as Proven. Reported amounts are never spent. |
| A server offers a fake or weaker chain | Every header is checked for proof of work, linkage, difficulty and time. The chain with the most work wins. A block from one source is taken at once, with no second source and no blocks on top, so a fake block costs one real block of work: wait for several blocks on a large amount. The app ships a checkpoint and a ladder of hashes from the genesis block. |
| A server invents payments to push your addresses out of reach of a restore | Only proven payments move the address limit. Invented payments move nothing. |
| A server says a spent coin is unspent | A second, independent operator is asked about every coin before you sign. If it disagrees or does not know, nothing is signed, unless you set the minimum of independent sources to 1: then a spend no second source could answer for needs your tick for that payment. A coin it says is spent is always refused. |
| A server hides a deposit during a restore from words or from a backup file | Two operators are asked about every address. One that left out what the other reported is named. A wallet added by its xpub (watch only) is first read by one operator per address, so a server that leaves a deposit out is not named. |
| Your addresses are tied to you | Tor by default; lookups one address at a time as script hashes; addresses spread across operators in batches on separate circuits; the xpub never leaves the phone. |
| A PayMail host on a private Tor address (onion) is reached in the clear | An onion is asked only through Tor, never directly and never by a clearnet fallback; plain http is accepted only for a v3 onion whose every listed address is that same onion, since Tor already encrypts and authenticates that link. Any other host needs https. The review says the host is a private Tor address. |
| A DNS answer sends a PayMail payment to someone else's host | The SRV lookup is made only through Tor and only after the domain's own address gave no PayMail document. The host it names must be the domain itself or under it, on port 443; every address that host lists must stay on it or under it; the review names the host, beside the address and its seal. A resolver that lies is limited to hosts under the domain, and the host's certificate must be valid for that name. The resolver still chooses among the domain's own hosts and its answer is not DNSSEC-validated, so the "found through DNS" line in the review is yours to check. |
| The payment is changed after you review it | The signed payment is compared with the review byte for byte, then checked again (scripts, signatures, fee caps) before it leaves. |
| A swapped address (clipboard malware, a wrong QR code) | Address seals on Home, the review, the paper sheet and, where level 3 exists, the offline signer. Compare them. |
| A typo in the words or the 25th word | The backup check before the first receive; the seal shown before a restore goes online; every spend checks the typed words open this wallet. |
| A coin lost to the restore limit | The app never shows an address a restore could miss. No override. |
| A stolen phone (level 1) | The words are sealed under your PIN or password with Argon2id and a key in the phone's secure hardware; every guess needs that hardware; growing waits after wrong tries. A copy of the files is useless on another device. This holds only where the phone has real secure hardware. On an emulator or a phone without it, the key is kept in software and a short PIN can be guessed off the phone: use a password, or level 2. |
| A phone left open or opened by fingerprint | The fingerprint opens the screens only. Saving a wallet, making another wallet the current one and renaming one each ask for the typed PIN or password, so a stranger cannot plant an xpub that takes the next deposit. An old PIN that is a sequence or a common one stays until it is changed; a new one is refused. |
| A stolen phone (levels 2 and 3) | The phone holds no keys. A finder who gets past the lock sees balances, addresses, your payment history, the xpub (and can make a backup file that holds it) and the servers you chose. No key, so no spending. |
| Someone who looks through the phone's files for your history and use | The scan state (coins, payments, times), the network choices and the unlock counters are sealed in fixed-size records under a key in the phone's secure hardware, so the files show none of it and a copy of them is useless on another device. See "What stays visible" below for what is left. |
| Cloud backup or phone-to-phone transfer leaking your data | All app data is excluded from Android backup and device transfer. The other side of this: a new phone starts empty, and the words or a backup file are the only way back. |
| Screenshots and screen recording of secrets | Secret screens block screenshots, recording and the recent-apps thumbnail. |
| Another app drawing over the screen to make you tap the wrong thing | Touches that arrive while another window covers SimplySats are ignored, with a notice. On Android 12 and newer other apps' overlay windows are also hidden while it is open. See below. |
| Keyboard learning | Fields for words, passwords and keys ask the keyboard to turn off suggestions, learning, autofill and copy and paste. A keyboard that ignores the request can still keep what you type. |
| Other apps recording sound the app plays | Audio capture is turned off for the app. |
| A tampered app file | Release hashes and release seals; reproducible builds; About shows the installed file's hash and seal. |
| Telemetry | There is none. Logs hold no key, word, address or amount. |

## Wrong PIN or password

The first 4 wrong tries cost nothing. From the 5th, the app makes you wait before the next try: 1 second, then the
wait doubles with each further wrong try, up to 5 minutes.

| Wrong try | Wait before the next try |
|---|---|
| 1 to 4 | none |
| 5 | 1 second |
| 6 | 2 seconds |
| 7 | 4 seconds |
| 8 | 8 seconds |
| 9 | 16 seconds |
| 10 | 32 seconds |
| 11 | about 1 minute |
| 12 | about 2 minutes |
| 13 | about 4 minutes |
| 14 and every one after | 5 minutes |

- Nothing is ever wiped and there is no lockout for good. The wait only slows guessing.
- Changing the phone's clock does not shorten or lengthen the wait. After a restart the wait carries on and is never
  longer than the one the last wrong try started.
- The count survives closing the app and restarting the phone. A correct PIN or password clears it.
- The same rule covers every place that asks for your PIN or password: unlock, send, print, the backup file, changing
  the level and showing the words.

## When the app locks itself

The app locks when you leave it, when the screen goes off (also while the system file picker or print dialog is open), and when it sits in front, unlocked, without a touch or a key press for the idle time. The idle time is 5 minutes unless you change it: menu > Auto-lock, with 1, 2, 5, 10 or 15 minutes. There is no "never". The timer restarts on every real touch or key press, in any screen, dialog or menu. What the screen draws does not count: a QR code that keeps moving on a screen, or a camera that keeps scanning, does not keep the app open.

The idle lock is the same lock as leaving the app: every screen is cleared, anything held in memory for spending is wiped, and work that was still running cannot reopen the app.

One exception: the app does not lock in the middle of a payment being sent or broadcast, a sweep or import being sent, or a backup file or PDF being written. The lock waits until that work ends, then locks at once. The wait is capped: if the work is still running 5 minutes after the idle time is up, the app locks anyway.

While a screen that keeps the display awake for a paper step is shown (the signed payment, the restore scan), the idle time is at least 15 minutes, even if you chose less. It is never switched off.

Typing in a field counts as use, including on the keyboard. Actions of an accessibility service that make no touch or key press are not counted.

## What SimplySats cannot do

**A source can hide a coin or a spend.** Proofs show that a payment happened. Nothing can prove that a payment did
*not* happen. If every server SimplySats asks hides the same coin, the app cannot know it exists. Asking two
independent operators makes this much harder; it does not make it impossible. If operators are secretly the same
company, that cannot be seen.

**No proof of "unspent" exists.** That a coin is still unspent rests on what the servers say. A node refuses a payment
that spends a coin already spent, so the worst case is a refused payment, not a loss. A refused payment can hold its coins until it is settled: see
[My coins are held](held-coins.md).

**Clearing the data or uninstalling.** Settings > Apps > SimplySats > Storage > Clear data (or Clear storage), and
Uninstall, erase every wallet and your PIN or password from the phone. Only the words, or a backup file, bring a wallet
back (for a level 2 wallet the file holds no words: only the paper can spend; a 25th word is never in the file). The app says so on the words screen of a new wallet and on the Backup wallet screen.

**Permissions.** The app asks Android for three: `INTERNET` (to reach Tor and the servers, and only after you go online), `CAMERA` (to scan
QR codes, asked when you first scan) and `ACCESS_NETWORK_STATE` (a normal permission that lets it ask the phone whether any network is
connected, so that "No network connection" is told apart from "this network blocks Tor"). The last one reads whether a network is
there and nothing else: it does not read the network's name or address, it sends nothing, and it does not start the network. The
fingerprint library adds the two biometric permissions it needs, and androidx.core adds `io.github.rexstarbsv.simplysats.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (a signature permission of the androidx.core library that guards the app's own receivers). It also uses the normal permission `HIDE_OVERLAY_WINDOWS` (no prompt): on Android 12 and newer it asks the phone to hide other apps' overlay windows while SimplySats is open. The app also looks only for the two Tor Browser package names (a package query, not a permission) to tell whether Tor Browser is installed; it cannot see any other app. The release build fails if any other permission appears.

**A copy of the app.** Android never lets two apps share a package name, so a second SimplySats is one of three things.
- *A copy in another space of the phone, or the real app running inside a cloner or virtual-space app.* The app looks at its
  own surroundings, using no permission, and tells the two apart. **Another user space** (a second user, Guest, a work
  profile, Samsung Secure Folder, a dual app, a phone with no primary user) gives a quiet notice that says who may see
  that space, and refuses nothing: a genuine single install there works as usual. **A cloner or virtual-space host** is
  judged by the package name the app sees, the real folders of its data and its app file (Android installs an app under
  `/data/app/`, in a folder named for the package, and keeps its data under `/data/user/<id>/<package>`), the name of its
  process and the owner Android records. When any of these is off it shows a full-width warning that names the reason, and
  it refuses to create a wallet, restore from words or from a backup file, take words or keys, or spend, in the screens and
  again in the services under them. Watching a wallet by xpub stays possible, and so does the way out: a wallet already there
  can still show its words (Backup wallet), be backed up and be erased. A work profile that merely exists on the phone does
  not count: the copy in the main space is judged on its own surroundings.
- *A lookalike with another package name.* The app cannot see it. Finding other apps would need the permission to list
  every app on the phone (`QUERY_ALL_PACKAGES`), which SimplySats does not ask for, because that permission would let it
  see what else you have installed. Your defence is outside the app: check the APK's certificate fingerprint on a
  computer before installing, and make sure Settings, Apps shows one SimplySats, and More > About and licences shows the
  package name `io.github.rexstarbsv.simplysats`.
- *A tampered build of the real package.* It can lie about itself, and so can its warning. The same check of the file
  before installing is the answer.

A copy that is clean on every signal is not proof of anything: the check is a safety net for honest mistakes (an app
installed in the wrong space, a cloner), not a defence against an attacker who rebuilds the app.

**A compromised phone.** If malware controls your phone:

- at **level 1**, it can wait for you to type your PIN and spend everything. Level 1 is not cold;
- at **level 2**, it can read the words while you type them, when the wallet is made and for a paper spend. That is why
  the app advises moving the rest to new words after a paper spend. For a colder start, make the words on another device
  and add the xpub with **Watch a wallet**, type the words once when you make it level 2, compare the first receive address
  with the other device and make one small paper spend;
- at **level 3** (not in this release), it cannot sign. It can show you a false address on the phone, but the signer shows the real outputs
  with their seals. Always read the payment on the signer.

**Screen readers and accessibility tools.** An app with accessibility access can read the screen, including the words
on the backup screen. The app marks those screens as sensitive where Android allows it. Do not grant such access to apps
you do not trust.

**The clipboard.** Other apps can read it. What the app copies is marked private and is cleared after about two minutes, but not before another app or a clipboard history has had the chance to read it. Copying an address or the xpub is your choice and the app warns about the
xpub. Words and keys can never be copied.

**Screenshots taken another way.** A camera pointed at the screen, or a person looking over your shoulder, is not
stopped by anything in the app.

**Printing.** The printer, the print service and the spooler may keep a copy of a printed page. The standard sheet holds
no words; the opt-in words sheet warns about this.

**Timing.** An operator can try to link your batches of lookups by timing. Random pauses reduce that; they do not remove
it.

**Your own server or bridge.** A server you add is trusted like any other source: it can hide things but not forge a
proof.

**Old phones.** Level 1 keeps spendable keys on the phone, so it needs the stronger key protection in Android 11 and newer. Older versions lack it, and older phones often lack a secure chip. Level 1 is refused there; a paper spend is allowed
after a warning.

**Seals are for people.** A seal is a notice, never the only check before money moves. The app compares full values
wherever it compares anything itself.

**A tampered app can lie about itself.** The hash and seal shown in About come from the app. Check the downloaded file
on a computer before installing.

## Another app drawing over the screen

An app with the "display over other apps" permission can put a window over SimplySats, for example to make a button look
like something else. SimplySats ignores any touch that arrives while another window covers it, in every screen, dialog,
menu and sheet, and shows "Another app is drawing over SimplySats. Close it to continue." (at most once every few
seconds). Close the other app and carry on.

On Android 12 and newer SimplySats also asks the phone to hide other apps' overlay windows while it is in front. Screen
dimmers, blue-light filters and chat bubbles are therefore hidden while SimplySats is open and come back when you leave
it. On Android 11 and older only the ignoring of touches applies. Overlays cannot be hidden there, so a screen dimmer or
blue-light filter app makes SimplySats ignore taps until that app is turned off.

Accessibility services (screen readers, switch access and the like) are not overlay windows and are not affected: they
keep working, and they can still read the screen, as described under "What SimplySats cannot do".

## What stays visible on the phone

Sealing hides what is inside the app's files. It does not hide that the app exists or is used. Anyone who holds the unlocked
phone, or a tool that reads the phone's storage, can see the following without any key:

- **That SimplySats is installed**, and when it was installed and last updated. Android keeps this in the package list and
  shows it in settings.
- **Usage statistics.** Android's own usage and battery pages show when the app was opened, for how long, and how much data
  it used. The app cannot switch these off. Network use shows that the app talked to something, not to whom: lookups go over
  Tor unless you turn that off, and a network operator can still see that Tor is in use.
- **Tor's own files.** The Tor library keeps `tor-cache` and `tor-state` in the app's private storage, unsealed. Their times
  show when the app was last online, and the state holds the entry relays Tor chose.
- **That the app has data.** Its private folder exists and has a size. A phone that has never made a wallet has a smaller
  folder than one that has.
- **File names and sizes.** The names are fixed words and random ids, never your wallet names. They show how many wallets
  there are (one folder each), which have words on the phone (a level 1 wallet has a `seed_state.json`, a level 2 or 3
  wallet does not), which level 3 wallets were paired with a signer (`signer.json`), whether the lock is a PIN or a password,
  how large the saved header chain is, and roughly how much history each wallet has: the scan state is padded to a size step
  (64 KiB, then four times larger each step, up to 16 MiB), so a small wallet and an empty one look the same, and a wallet with many
  thousands of payments shows as a larger step. The network, throttle and fiat records have one size each whatever they hold.
- **File times.** Each file carries the time it was last written. The scan state shows when the wallet was last scanned. The
  network record shows when its choices last changed. The unlock record is written when an unlock follows a wrong try, not at
  every unlock, so a failed unlock leaves a time.
- **The app language** you chose, kept as a plain preference.
- **Backups you made.** A backup file, a PDF or a printed sheet is a file or a page that you put somewhere. Its name, size,
  place and time are visible there, and a backup left in Downloads or in a synced folder is visible to the apps and the
  services that read that place. The file's content is sealed with its password; the file's existence is not.
- **Downloads and clipboard.** The APK you installed from stays in Downloads until you delete it. Whatever you copied (an
  address, the xpub) is cleared from the clipboard after about two minutes, but it can still sit in the keyboard's or the system's clipboard history. Backup files, PDFs and the
  simplysats-decrypt folder stay after Erase and after you uninstall the app; delete them yourself.
- **Play Protect.** A phone with Google services may check a sideloaded APK and, where you allow it, send it to Google. This is
  Android's check, not the app's, and the app cannot switch it off.
- **Header blocks.** The saved header chain and the older blocks kept for a restore hint at the age of a wallet's coins.
- **Old copies on flash.** When a file was rewritten (the move from plain to sealed files on an update, and every later
  save), the phone's storage may keep the old blocks until it reuses them. Deleting a file does not erase them. This is a
  property of flash storage and of the phone's encryption, not something the app can reach. A phone that has never run an
  earlier build holds no plain copies.

A phone with root access, or an unlocked bootloader, is open to whoever holds it: the app's own folder can be read, and the
lock is a screen, not a wall. The sealing of these records is not a defence against code that runs as the app (root,
malware with root, a forensic tool that can use the app's own Keystore key). That attacker can open these records. They are sealed
against someone who reads the files, a copy of the files, or a backup of the phone's storage.

The unlock counters are sealed under a Keystore key that needs no PIN, because the app must read them before you type one. The
fiat rate is sealed under the lock key instead, so it opens only with the PIN or password.

## Good habits

- Test your restore before you put savings in: make a wallet, receive a small amount, erase it, restore from the words.
- Keep savings at level 2 (level 3 is not in this release). Keep level 1 for spending money.
- After a spend from paper, consider moving the rest to new words.
- Compare address seals for large payments, on both screens.
- Keep the app updated, and verify each download.

## Next

- [Troubleshooting and FAQ](troubleshooting.md)
- [Lookups, spreading and circuits](../reference/lookups-and-privacy.md) (technical)
