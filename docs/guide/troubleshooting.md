# Troubleshooting and FAQ

## Troubleshooting

**Home shows no receive address while a restore check is unfinished.** This is on purpose, for a wallet restored from words or from a backup file whose restore check has not completed. The check goes through addresses in order, and a new address is only safe to give out once every earlier one has been checked, so that it is not one that was already used. Wait for the check to finish; the address appears by itself. If it was cancelled, failed or could not get two servers to answer, tap **Check again**.

**"Go online?" keeps appearing.** SimplySats starts offline every time. Agree once and it stays online until you close
the app.

**Tor takes long to start.** The first start can take a minute or more on a slow network. If it never connects, your
network may block Tor. You can try **Connect without Tor** in More > Network, after reading its warning.

**"No network connection. Turn on Wi-Fi or mobile data, then try again."** The phone has no network that reaches the Internet:
flight mode is on, or Wi-Fi and mobile data are off. SimplySats checks this before it starts Tor and says so at once, with no
wait. Turn on Wi-Fi or mobile data, then tap Retry (or Go online). The app never turns a radio on by itself.

**"Tor could not connect. This network is probably blocking Tor."** The phone has a network, but Tor gave up after 5 minutes. Try mobile data
instead of Wi-Fi, or the reverse, then tap Retry.

**"No route: nothing was checked."** The app is offline or Tor is not running. Tap Go online, or Retry.

**The restore takes a long time.** Over Tor, a restore of a wallet with many used addresses can take about ten minutes. The
screen shows "Checked N addresses" and the time so far, updated every two seconds. While the count grows, nothing is wrong. You
can still choose **Keep the wallet and check later**.

**Retry or "Check again" after Tor failed.** Each one starts Tor again, shows the "private route is starting" panel while it
works, and then either carries on or shows the reason Tor failed this time. This holds on Home (the footer Retry and the
Retry under a notice), on More > Network (Retry appears when Tor failed) and on the restore screen (**Check again**). When
the app is offline, the same buttons ask "Go online?" first.

**"Cannot verify now."** No header source answered. The balance shown is the last proven one. Try again later.

**"Check this phone's clock."** The phone's date and time are far off. Set them to automatic in the phone's settings.

**"Set this phone's date and time accurately, then retry."** The phone's clock is so far behind real time (more than
about two months) that the app cannot check for new blocks: the chain looks impossibly tall for the date the phone
thinks it is. Nothing is wrong with your coins or the network. Open the phone's settings, set the date and time
correctly (automatic is best), then tap Retry. This is the one clock problem that stops new headers; a clock that is
only a little off just shows the advisory above and keeps working.

**"The last check read and proved everything except what is listed below."** An address with too many transactions, or a
transaction longer than the app reads, was set aside, and the lines under the notice say which and why. The rest of the
wallet is read and proven as usual, and coins at the set-aside places are not counted. Coins you had there before are shown
as held, with the date they were last proven. The check tries again each time; an address that is crowded is read through
its unspent coins, and one that is only left out to keep the check short is read next time.

**"The last check could not read everything."** A server did not answer for every address. The app shows the last
complete result rather than a partial one. Retry later.

**My payment shows as Reported, not Proven.** It may not be in a block yet (blocks come about every ten minutes), or the
phone may not have the newest headers. Wait, then refresh.

**"Cannot check now" when I send.** The second server did not answer, so nothing was signed. Try again later. See
[Minimum independent sources](network.md#minimum-independent-sources) if you run your own server.

**One of the two built-in operators is down.** At the default setting a restore, the check before each spend, a
broadcast and every complete balance check need both operators, so while one is unreachable you see "Cannot check now" or
"The last check could not read everything", and no new deposit shows. Your coins are safe and your words still restore
them in any other wallet. Ways out: wait; or More > Network > Minimum independent sources > **1** (a restore and the check
before a spend then rest on one source, which could hide a coin or a spend, and new deposits still do not show while
the other operator is down); or add servers of your own and use only them. If the cause is an operator refusing Tor,
**Connect without Tor** can work, at the cost of showing your network address. See [Network and privacy](network.md).

**"A second source says a coin for this payment is already spent, or does not know it."** Nothing was signed. The coin is checked again at
the next check. If it really was spent elsewhere (for example, the same words are in another wallet), the balance will
correct itself.

**"No more new addresses"** You have 20 addresses out that were never paid. Reuse one of them; the app lists them.
See [Receiving](receiving.md#the-limit-on-unused-addresses).

**"It may have gone out."** Do not send again. Wait for the next check, and read
[My coins are held](held-coins.md): what holds the coins, what ends it, and when Release is safe.

**The radios list in Spend from paper never clears.** Turn on flight mode, then turn Wi-Fi, Bluetooth and NFC off in
the quick settings panel. Some phones keep Wi-Fi or Bluetooth on in flight mode; turn them off by hand.

**The offline signer will not read the request.** (Level 3 is not in this release.) Hold the phone steady at arm's length, turn the brightness up, and
avoid reflections. A request is at most 150 frames; a coin with a very large earlier transaction is left out.

**"This phone does not have enough memory to make the backup file."** Close other apps and try again. The backup
password's protection needs 256 MiB on purpose and is never lowered.

**"That is not the right backup password, or the start of the file is damaged."** Check the letters, and the form of accented letters: the password is used
in Unicode NFC form. A 6-word phrase forgives case and spacing.

**"This phone can no longer open the stored keys."** The phone's secure storage lost its keys. It is not a wrong PIN.
Erase and restore from your words, but first find the words of every wallet on the phone: erasing removes all of them.
If it is the app lock that cannot be read, you are offered the erase only at a second start. See
[Restore](restore.md#when-the-phone-cannot-open-its-stored-data).

**I forgot my PIN or password.** First make sure you have the words of every wallet on the phone, or a backup file. Then erase the app's data (or reinstall) and restore each wallet from its words. The PIN or
password protects the phone, not the coins.

**My wallets are gone after I cleared the app's data or uninstalled the app.** Clearing the data (Settings > Apps >
SimplySats > Storage > Clear data or Clear storage) or uninstalling erases every wallet and the PIN or password from the
phone, and nothing can undo it. Install the app again if needed, choose **Restore from words** (or **Restore from backup
file**) and set a new PIN or password. If you have neither the words nor a backup file, the coins cannot be recovered. A level 2 wallet's file holds no words, so only its paper can spend, and a 25th word is never in the file.
See [Backups](backups.md#clearing-the-data-or-uninstalling-erases-everything).

**The app says it runs in another user space, or as a copy.** There are two messages.
- A quiet line saying the app runs in another user space (a second user, Guest, a work profile, Secure Folder, a dual app)
  is only a notice. Nothing is refused: the wallet works as usual. It tells you who may see that space. Ending or resetting a Guest session, or removing a work profile or a user, erases every wallet in it. For the most
  private use, install the app in the phone's main user and restore your words there.
- A red warning that the app runs in an unusual place and may not be the real app means it found signs of a cloner or a
  virtual-space app. The app then refuses to create a wallet, restore from words or from a backup file (it does not even
  ask for the backup password), take words or keys, or spend. It does not trap you: a wallet already there still shows its
  balance, its words (More > Backup wallet) and a backup file (More > Backup file), and Erase works; Watch a wallet still
  works. So: show the words or make a backup file, install SimplySats from the release page in the main user (not inside
  a cloner), and restore there. A backup file is not opened at all in such a copy, so its words and password never reach it, and that includes the
  watch-only wallets in the file: open the file in the real app.

**My SimplyCash or Electrum words show an empty wallet, or the restore will not open them.** Do not restore them as a
SimplySats wallet: the path or the scheme is different. Use
[Import from another wallet](import-from-another-wallet.md). If the import is missing coins you expect, tap **Scan
deeper**: a coin far past the last used address (old Electrum wallets often have gaps) needs it.

**Scanning a moving code is slow.** Battery saver slows the camera. Turn it off while scanning a moving code; when it is on, the scan and code screens say so and have a button to the phone's battery saver settings.

**The camera does not open.** Allow the camera when asked, or in the phone's app settings. You can always type a key or
xpub instead.

## FAQ

**Is SimplySats free?** Yes. No fee, no paid activation, no subscription. It is open source under the MIT licence.

**Does SimplySats run a server?** No. It asks public servers of independent operators over Tor, and proves deposits on
the phone. You do not need to run a node or a server.

**Which coins does it support?** BSV only. No BCH, no BTC, no tokens.

**Can I use my words in another wallet?** Yes. Any wallet that restores BIP 39 words at `m/44'/0'/0'` on BSV shows the
same coins. Bring the 25th word too, if you have one.

**Why `m/44'/0'/0'`?** It is the plain BIP 44 path with coin type 0, which BSV wallets that kept Bitcoin's original
numbering use. It is fixed for the life of the app, so every backup ever made keeps working.

**Can I restore a 15, 18 or 21-word phrase?** Yes. Restore from words takes 12, 15, 18, 21 or 24 words and checks the
BIP 39 checksum of each. New SimplySats wallets are 24 words (the default) or 12. A phrase of another length can still
be swept in with Import from another wallet if it was a SimplyCash wallet.

**Can I see my coins on a block explorer?** Only if you ask for it. Opening a normal explorer link would send your IP
address to a website outside Tor, so the lookup is off until you set an explorer of your choice (menu > **Block
explorer**), and then it opens only in Tor Browser. See [Block explorer](network.md#block-explorer-off-by-default). Without it you can
tap a payment in History, **Copy full ID**, and look it up yourself.

**Does SimplySats show a price in dollars or euros?** Not automatically. SimplySats never looks up a price, because a
price feed would be a call to a third party. You can type your own rate in the menu (**Your rate**: pick a currency or name your
own unit, and type what 1 BSV is worth to you), and the app then shows a second figure beside your amounts, labelled as your rate
with the date you entered it. It is your own number, not a market price. See [Your own rate](balance.md#your-own-rate).

**Does SimplySats send notifications?** No. It syncs only while it is open and online.

**Can I export a private key?** No. Your words are the export. The opt-in printed words sheet carries the account key as
a QR code, on paper only.

**Can I have more than one wallet?** Yes, each with its own words, backup check and seal. One app lock covers them.

**What happens if I uninstall the app?** Every wallet's keys on this phone are removed. Your words restore everything.

**Why must I type all my words before I can receive?** So no coin ever arrives in a wallet whose backup was never proven.

**Why does the app refuse level 1 on my phone?** Level 1 keeps spendable keys on the phone, so it needs the stronger key
protection in Android 11 and newer. Your phone runs Android 10 or older, which lacks it. A level 2 wallet (and any watch-only wallet) holds no keys, so it is still offered.
Level 1 is greyed out on such a phone, and a card says why. A backup file from a newer phone opens there too, without its level 1
wallets: see [Backups](backups.md).

**Is a seal a security check?** It is a notice for you. Compare seals to catch a swapped address or a wrong wallet, but
never rely on a seal alone.

**Who is RexStarBSV?** The author and maintainer of SimplySats, publishing under that name.

**Where do I report a bug or a security problem?** Bugs: an issue on the repository. Security problems: privately, see
[Reporting a security issue](../../README.md#reporting-a-security-issue).
