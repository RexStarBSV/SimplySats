# Privacy

SimplySats collects nothing. There is no server of ours: no account, no email, no analytics, no crash reporter, no
update check and no advertising. Nothing about you or your wallet is sent to the author.

More > About has a button that, after you confirm, opens the releases page in your phone's browser. The browser is not covered by the app's Tor setting. The app itself makes no request.

## What leaves the phone

The app starts offline every time. Only when you go online does it ask other parties, and then:

| Who | What it learns |
|---|---|
| Public servers that follow the ElectrumX protocol (lookups) | The addresses it is asked about, one at a time, and when. In everyday use each server sees only its share of your addresses, and it may be able to tie its batches together as one wallet, also because a transaction is fetched once for all the groups that listed it. If a server cannot give a transaction, the other server is asked for it and learns its id. |
| Two servers, when you restore from words or from a backup file, or import | Every address of the wallet, at once. Finding every coin matters more here than privacy, and the screen says so. |
| A second server, before a payment or for "Check with a second source" | The addresses of those coins. |
| The servers that take a payment | The one transaction you send. They are the same operators that answer the lookups, so one of them may link it to addresses it already knows. |
| A header source | That someone downloads block headers. |
| A PayMail host, only when you pay a PayMail name | The name and the amount you ask it about, when you press Send, also if you then cancel; and then the payment. With the BEEF route it also receives the parent transaction and merkle proof of each coin spent. A host that offers only the basic destination is only asked where to pay: it receives the name in the web address, a placeholder sender handle and the time, nothing about the wallet and no amount, and it is not sent the payment. |
| A relay bridge, only if you add one | The transactions you send through it. |
| A block explorer, only if you set one and tap **Open in explorer** | The transaction id you look up, and that someone opened it. The app hands the link to Tor Browser, so the explorer does not see your network address. Off until you set an explorer. |

When a PayMail domain's own address gives no PayMail document, the domain's DNS SRV record is looked up by DNS over HTTPS, only through Tor, never with the system's resolver. The first resolver asked is Quad9 (`dns.quad9.net`), over https through Tor: it sees the domain name and the exit address of a Tor circuit, not your network address. Only if it cannot answer is Cloudflare (`cloudflare-dns.com`) asked the same way, and it then sees the same. Nothing is cached or logged. With Tor off the lookup is not made.

A PayMail host on a private Tor address (onion) is reached only through Tor, never directly, and may serve plain http behind its hidden service: Tor already encrypts that link end to end.

All of this goes over Tor by default. Your network address is then not shown to those parties. If you choose
**Connect without Tor**, or ask a PayMail host that refuses Tor directly for one payment, that party sees your network
address, and your network and its DNS provider also see the name of every server and PayMail host you ask. Your extended public key (xpub) is never sent, and a wallet's recovery words never leave the phone.

Your phone's network provider can see that the phone uses Tor. Tor keeps its own cache and state files in the app's private storage, unsealed: their times show when the app was last online, and the state holds the entry relays Tor chose.

## What stays on the phone

The app keeps its data in its private storage. The words of a level 1 wallet and the app lock are sealed under your PIN or
password and a key in the phone's secure hardware. The list of coins and payments the app last read from the network is
kept on the phone, and someone who can read the app's private files (a rooted phone, a forensic tool) may be able to read it.

Files you make yourself, such as a backup file, a printed sheet or a saved PDF, stay where you put them, also after you
erase a wallet or uninstall the app. Delete them yourself.

## What Android and others may record

Android itself records that the app is installed and when it is used, and Google Play Protect may scan a sideloaded file.
What the app copies is marked private and is cleared from the clipboard after about two minutes, but another app or a clipboard history may have read it before then, and the keyboard app sees what you type. These are outside the app's control.

More detail: [Network and privacy](docs/guide/network.md), [Lookups, spreading and circuits](docs/reference/lookups-and-privacy.md)
and [Security model](docs/guide/security-model.md).
