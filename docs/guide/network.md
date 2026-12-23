# Network and privacy

SimplySats talks to the network as little as it can, through Tor by default, and only after you agree. This page
explains the network settings (More > Network) and what each server can learn.

On the Network page, **Minimum independent sources**, **Your own servers** and **Add your own relay bridge** are each one row with its state under the name; tap **Show** to open it. A row opens by itself when it has a problem or something to answer.

## Offline at every start

Every time SimplySats starts, it is **offline**: Tor is not started and nothing connects.

- Home shows the last proven balance with its age ("Offline. Last checked 3 hours ago.").
- Your receive address and QR code still work, from what is stored.
- Making a backup file, testing one, pairing an offline signer and printing need no network.
- **Send, sweep, import, restore and refresh ask "Go online?" first.** The app then starts Tor and stays online until
  you close it.
- The footer shows **Go online** and **Go offline**. Going offline stops Tor.
- Closing the app (the last screen finished, or the app removed from recent apps) goes offline at once: every open
  connection is cut, a scan under way ends where it is, and Tor stops.
- While Tor starts, a panel says so, with **Stay offline** to cancel.
- While a restore runs, the screen shows the addresses checked so far and the time ("Checked 340 addresses, 4 min"). They come
  from the scan itself and update every two seconds.
- If Tor fails to start, **Retry** (Home footer, More > Network) and **Check again** (restore) start Tor again. They show the
  starting panel, then either go on or show why Tor failed.

## Tor

Tor hides your phone's network address from the servers SimplySats asks, and hides which servers you ask from your
phone network. SimplySats carries its own Tor (Arti, the Tor Project's Rust client). You do not need any other app.

- Your phone network or Wi-Fi sees only that the phone uses Tor.
- If Tor cannot connect, nothing is sent another way. The app says there is no route.
- The app asks the phone whether any network is connected (the `ACCESS_NETWORK_STATE` permission, which reads nothing else and
  sends nothing) before it starts Tor, and again if Tor fails. With none, it says "No network connection. Turn on Wi-Fi or mobile
  data, then try again." at once. With one, and Tor still failing after 5 minutes, it says the network is probably blocking Tor.
- The local Tor port on the phone answers only to SimplySats, with a secret that changes at every start.

## Connect without Tor

Some networks block Tor. **Connect without Tor** (More > Network) lets the app reach the servers directly.

- It is **off at every start** and is never saved: closing the app turns it off.
- Turning it on shows a warning: "The servers will see this phone's IP address and can link its addresses together. The
  phone also looks up each server's name itself and sends it in the clear when it connects, so this phone's network and
  its DNS provider will see the name of every server and PayMail host you ask. This lasts until you close the app."
- While it is on, a banner sits on every screen, with **Back to Tor**.
- **Back to Tor** and **Go offline** cut every connection that was opened without Tor, in the middle of a scan too. A
  connection opened without Tor never sends another request once the app is back on Tor.

A PayMail host that refuses Tor is a separate case: the app can ask it directly for one payment only, with your consent.
The warning there says the same about names: the host sees the phone's network address, and this phone's network and its
DNS provider see the host's name. See [Sending](sending.md#paying-a-paymail-name).

## Who SimplySats asks

SimplySats has no server of its own. It asks public servers that follow the ElectrumX protocol, run by different
**operators** (companies or people). It counts operators, not servers, because two servers run by one operator are
not two independent opinions.

### Built-in lookup and broadcast servers

| Operator | Servers |
|---|---|
| GorillaPool | `electrumx.gorillapool.io` |
| Satoshi.io | `sv.satoshi.io`, `sv2.satoshi.io`, `sv3.satoshi.io`, `sv.electrumr.sv`, `sv2.electrumr.sv`, and `electrum.api.sv`, `neptune.api.sv` (reached with pinned keys) |

These are the operators whose servers passed every check over Tor with a valid certificate: the right chain tip, old
headers, address history, transactions that hash to their ids, and proofs that fold. A third operator is added when one
qualifies. The list is checked again before each release.

### Header sources

Block headers come from an ElectrumX server (`sv.electrumr.sv`, run by Satoshi.io) and a public Anvil node
(`anvil.sendbsv.com`), plus your relay bridge if you add one. A header source can only offer headers: every header is
checked on the phone, and the chain with the most work wins. **Use only my servers** leaves the built-in lookup servers
out; it does not leave out these header sources, which are still asked for headers and learn that this phone is online
and how far its chain has reached.

A coin older than the headers the app ships needs a block of older headers to be proven. That block is asked of the
operator that served the coin's proof, on the same circuit as the proof (that operator already knows the block height, so
it learns nothing new). Only when it cannot give the block are the header sources asked, each request on a circuit of its
own. A block that was checked against the shipped hashes is kept in the app's private storage, so it is asked for once
and not at every start. The kept blocks are public chain data, but which ones are kept shows in what ranges your older
coins lie: the app keeps at most 64. They belong to the network, not to a wallet, so erasing a wallet does not remove
them; removing the app's data does.

## What each server learns

- **In routine use**, each address is asked of one operator only, chosen by a hash keyed with a secret of your wallet.
  The same address always goes to the same operator, so a new operator does not learn it on every check. With the two
  built-in operators, each sees about half of your addresses.
- Each operator's share is cut into up to 4 batches, each on its own Tor circuit. After one batch ends the app waits a
  random 0.4 to 4 seconds before the next one starts, however long the batch took. An address is always in the same
  batch, so each round of a pass uses up to 4 groups per operator, each its own connection. A pass that widens its search, or defers addresses past the cap, adds rounds on fresh circuits. It can still try to tie them together, by
  timing or by the addresses that come back, so assume that each operator knows about half of your addresses and
  that they belong to one wallet.
- Every connection tells the server it is "electrum/4.5.8", the name and version of Electrum's desktop client, so a
  server does not see "SimplySats" in the name. The app can still be recognised by how it behaves.
- **A restore from words, and a restore from a backup file,** ask two operators about every address. A watch-only xpub does not. Finding every coin matters more than privacy on that one
  occasion, and the screen says so.
- **Before a spend**, the second operator is asked about the coins being spent.
- **A manual check with a second source** (More > Addresses > **Check with a second source**) asks the second operator
  about every coin of the wallet. See below.
- **A paper key sweep** asks every operator about the paper key's address, each on a circuit of its own. **An import**
  asks two per address.
- **Broadcasting** a payment, **headers**, **sweeps**, **PayMail** and the **relay bridge** each use Tor circuits of
  their own. A payment is never sent on a circuit that carried lookups.
- **Your xpub is never sent** to anyone. Servers see script hashes of single addresses (a script hash is a fingerprint
  of an address; a server that indexes the chain can match it back to the address).

## Block explorer, off by default

A payment's details show its full transaction id with **Copy full ID**. The id goes to the clipboard marked private and
comes off it again after about two minutes, like every copy in the app.

**Open in explorer** appears only after you turn it on. Menu > **Block explorer**: type the address of the explorer you
choose, for example `https://whatsonchain.com/tx/`. The app adds a `/` if one is missing and then the transaction id itself.
You may also write `{txid}` once where the id goes, for example `https://explorer.example/tx/{txid}`. It must start with
`https://`, or with `http://` for a `.onion` address; the app refuses other braces, a second `{txid}`, or a `{txid}` inside
the site name. No explorer is built in, so the setting starts empty and off. Saving turns it on; **Turn
off** turns it off again and keeps the address.

What the explorer learns: which transaction you looked at, and that you are interested in it. Nothing contacts it unless
you turned this on and tapped **Open in explorer** on that payment.

Two more things the explorer can use. First, lookups in one Tor Browser session share that site's cookies and circuit, so
the site can link several lookups to each other and to one person or wallet: choose **New Identity** in Tor Browser
between lookups. Second, timing: a lookup soon after a payment suggests that you sent or received it.

How Tor is guaranteed: the app's own Tor only carries the app's own traffic, so it cannot carry a page shown by another
app. The link is therefore handed to Tor Browser (the Tor Project's app), named in the request, and to no other app. The
phone's normal browser is never used, not even as a fallback. Before it hands over the link, SimplySats checks the signing certificate of the installed package: its SHA-256 must be the
Tor Project's pinned value, and the package must have exactly one signer. If Tor Browser is not installed, will not start,
or cannot be confirmed as the Tor Project's, nothing is opened; the address is shown with **Copy address** so you can open it
yourself where you trust the route.

The pinned certificate SHA-256 values (lower-case hex):

- `org.torproject.torbrowser` (release): `20061f045e737c67375c17794cfedb436a03cec6bacb7cb9f96642205ca2cec8`
- `org.torproject.torbrowser_alpha`: `15f760b41acbe4783e667102c9f67119be2af62fab07763f9d57f01e5e1074e1`

How they were established (2026-12-20). Release: the Tor Browser 16.0.4 Android APKs (aarch64, x86_64) from
dist.torproject.org/torbrowser/16.0.4/, each with a good signature (.asc) from the Tor Browser Developers signing key
`EF6E286DDA85EA2A4BA7DE684E2C6E8793298290` (fingerprint as published on support.torproject.org/tbb/how-to-verify-signature/),
then `apksigner verify --print-certs`; and, as a second source, the Guardian Project F-Droid repository: its index lists the
same signer for 16.0.4 and 15.0.26, and its 15.0.26 APK (a different release) and the Tor Project's archive copy of it
(signature good) both show this certificate. Alpha: the 17.0a2 APK from dist.torproject.org (signature good), checked with
apksigner, and the signer the Guardian Project index lists for the alpha package. If the Tor Project ever changes its
signing key, a proper rotation signed from the pinned key is accepted; a fresh key with no rotation proof is shown as not
confirmed until the pin is updated in a release. The check is made just before the link is handed over; the small gap between
the check and the start is accepted, since swapping the app in that instant is not practical.

## Check with a second source

More > **Addresses** has **Check with a second source**. It checks, whenever you like, that the coins the wallet shows
are still unspent, with a second operator and never the one that reported each coin. The operators that reported a coin
are recorded, and saved, at the scan that found it, so adding or removing a server afterwards, or restarting the app,
cannot make the same operator confirm its own coin. If a coin's reporter is not known (a record from an older version of
the app), the app does not guess: the check before a spend says "Cannot check now" and this check shows **Unknown**
until a scan has run again. After a restore both operators have reported every coin, so with only the two built-in
operators the check before a spend also waits for the first ordinary scan.

1. A notice says what it costs in privacy: the second operator learns the addresses of these coins too, and that they
   belong to one wallet. Your xpub is not sent. Tap **Check** to go on or **Cancel**.
2. If the app is offline it asks **Go online?** first. If you say no, nothing is asked.
3. Every coin the wallet holds (proven or only reported) is asked of the second operator of its address, on circuits of
   their own.
4. The result is shown per coin: **Still unspent**, **Spent**, or **Unknown** (the second operator
   could not be reached or did not answer for that coin). The summary line counts each.

A coin shown **Spent** is one the second operator does not list with the same value and block. It goes back to Reported,
so no payment uses it until a fresh check has proven it again, exactly as in the check before a spend. Coins shown
**Still unspent** or **Unknown** are not changed.

With only one operator set, or none reachable, it says "Cannot check now" and changes nothing.

## Minimum independent sources

More > Network > **Minimum independent sources**: **2** (the default) or **1**. Unlike the per-session switches, this
setting is saved.

With 2, a restore, the check before each spend and a broadcast all need two different operators. With 1:

- Switching to 1 shows a warning: one source could hide a coin or a spend, and a restore could miss coins.
- Home shows a **Single source** badge.
- Before each spend, a second source is still asked whenever one can be reached. Only when none can be reached does the
  review say **"Checked by one source only"**, and you tick a box for that one payment.
- A restore asks two sources for each address (the one source, if only one is set) and needs every source it asked to
  answer. If one of two is down it stops as incomplete and says so; it does not go on with the one that answered. Try
  again when both are reachable.
- It never goes to 0, and proofs are always checked against the phone's own headers.

Use 1 only if you understand the trade, for example while you rely on your own server.

## Your own server

More > Network > **Add your own server** adds an ElectrumX server you run or trust, in addition to the built-in ones.
None is required.

- The address can be `host:port`, `ssl://host:port`, or `tcp://<onion address>:port` for a Tor onion service. The
  address fields use a keyboard that learns nothing and suggests nothing; pasting works.
- A server with a self-signed certificate can be added with its **pinned key**: the SHA-256 of the certificate's public
  key, 64 hex characters (spaces, colons and a `sha256:` prefix are accepted). The app then accepts that server only
  when it presents exactly that key.
- Plain TCP is accepted only to an onion address, where Tor provides the encryption.
- Your server counts as one more operator and takes its share of your addresses, with two rules. One host is one
  operator whatever its port: `myserver.example:50002` and `myserver.example:50003` are one. A server on a built-in
  operator's own domains (`satoshi.io`, `electrumr.sv`, `api.sv`, `electrum.server.sv`, `electrumx.stn.sv`,
  `gorillapool.io`) counts as that operator, not as a new one. "Use only my servers" with a minimum of 2 needs two
  different operators.
- If a server shows a key other than its pin, the server is reported as a bad source, even when another address of the
  same operator answered.

## Your own relay bridge

More > Network > **Add your own relay bridge**. A relay bridge is a small BSV relay you run yourself, at home or as a
Tor onion address. It works with Sable bridges and with other bridges that offer the same broadcast API.

- **Every payment is also handed to it**, at the same time as the usual servers and never instead of them. A slow
  bridge never delays a payment.
- **It may serve block headers** as one more header source. **Test** asks it and tells you whether it serves headers
  ("Its tip is block ...") or only relays transactions.
- Addresses: `https://` on a public host name, or `http://` or `https://` on a v3 onion address. A numeric address,
  `localhost` and names on your own network are refused, because the phone reaches the bridge over the internet, not
  from your network. A path after the host is allowed.
- **An onion bridge is always reached through Tor.** A bridge on a public host is reached through Tor unless **Connect
  without Tor** is on; then it is reached directly, and the bridge sees the phone's IP address. With Tor down and the
  switch off, the bridge is not asked.
- **SimplySats never pays a bridge.** A bridge that asks for payment is skipped, and the app tells you once.
- The address field uses a keyboard that learns nothing and suggests nothing; pasting works.
- It is off unless you add one. **Remove** takes it away.

After a payment, the done screen adds a line: "Your relay bridge took it too", or why it did not.

## No telemetry

SimplySats sends no analytics, crash reports, announcements or update checks. It has no account, email, phone number
or device id. Logs hold no key, word, address or amount. A transaction id is cut to 8 characters, and error texts are kept as the system gives them.

One button hands a link to your browser: More > About > **Check for a newer version**. It asks first, and the app itself makes no
request. The browser is not covered by the app's Tor setting, and the releases site sees your connection.

## Next

- [Security model](security-model.md)
- [Lookups, spreading and circuits](../reference/lookups-and-privacy.md) (technical)
