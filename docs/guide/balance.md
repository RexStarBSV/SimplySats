# Your balance

SimplySats does not take a server's word for your balance. It keeps its own chain of block headers and checks a proof
for every payment. What you see on Home tells you how far each amount has been checked.

## The states

| State | What it means | Can it be spent? |
|---|---|---|
| **Proven** | The payment is in a block, and its proof matches a block header this phone checked itself. The phone does not wait for blocks on top of it, so for a large amount wait for several more. | Yes |
| **Reported** | A server says it exists, but the phone has not proven it yet. It may still be waiting for a block, or the phone may not hold the header yet. | No |
| **Immature** | A mining reward less than 100 blocks old. The network does not allow it to be spent yet. | No |

- The **large number** is the proven balance.
- Beneath it, smaller: "*amount* reported, not yet proven", and "*amount* immature, a mining reward under 100 blocks"
  when there is any.
- Only proven coins are offered when you send.
- Tap the balance to hide it.

History shows the same states per payment. Tap a payment to see its transaction id (with **Copy full ID**, and **Open in explorer** if you turned it on, see [Block explorer](network.md#block-explorer-off-by-default)), its block height and
its proof state. A payment that left no coin in your wallet (sending everything, or an old payment after a
restore) is proven too, up to 20 per refresh, newest first, so after a restore the older rows read Reported for a few
refreshes.

### Why a proven payment can go back to Reported

Rarely, the network replaces the newest blocks with others (a reorganisation). If the block that held your payment is
replaced, the payment goes back to Reported at once, on every wallet, until it is proven again in the new chain. That is
correct behaviour, not a fault.

## Your own rate

SimplySats does not look up a price. If you want a second figure in dollars, euros or any other currency, you can type
your own rate. Open the menu and tap **Your rate**, pick a currency from the list (154 currencies, each with its
own number of decimals: the yen none, the Kuwaiti dinar three) or **Custom unit** to name your own, and type what 1 BSV
is worth to you in it. Then type your PIN or password and tap **Save**.

- Each currency keeps its own rate and the date you typed it. One shows at a time: saving a rate shows that currency.
  **Remove the rate** removes the one on the screen.
- A custom unit has a name of up to 12 letters of one script (spaces, dots and hyphens inside, no digits). A name that
  could pass for BSV, Bitcoin or satoshis is refused. Renaming a unit clears its rate and date, so the new name has a
  number of its own.
- The figure appears as small grey text beside amounts: the balance and the wallet list, the request amount, History
  rows, unspent addresses, and the amount, fee and total on the send review. It never replaces the satoshi or BSV figure.
- It reads with the symbol ($12.50) or, where a symbol is shared or is not the US dollar's, with the code and a space
  (SEK 12.50). A custom unit reads "12.50 gold oz". A unit with no name shows no label.
- It always says "at your rate" and the date you entered it. A rate older than 30 days, or dated in the future, says
  "old rate". It is your own number: it is not a market price.
- Nothing is fetched. No amount is typed in or converted from it, and it is not used for a send, a fee or the choice of coins.
- One number format in every language: "." is the decimal point and "," only groups thousands, in groups of three
  (60,000.50). Any other comma, such as 60,5, is refused rather than guessed. Before you save, the screen reads the rate
  back exactly ("1 BSV = 60,000.00 USD"); it is never rounded to the currency's decimals.
- A figure under the smallest step of its currency shows as "< 0.01" (or "< 1" for the yen), never as zero.
- It is kept on this phone only, sealed with your lock, and is not in your backup file. It is hidden whenever the app is
  locked, and after a fingerprint unlock until you type your PIN or password in **Your rate** and tap **Show the rate**.
  Changing your PIN or password keeps it. If it cannot be read it is simply hidden: nothing else is affected.
- A rate typed in an earlier build carries over: a code that is in the list selects that currency, and any other text
  becomes your own unit with that name. A name that breaks today's rule keeps its rate but shows no value until you name
  the unit again. If you go back to an earlier build, it opens as usual and shows no figure.
- Without a rate set, nothing on any screen changes.

## Offline

SimplySats starts offline. Home then shows the last proven balance and how old it is:

- "Offline. Last checked 3 hours ago."
- "Offline. Not checked yet." if no check has ever run.

Receiving still works. To refresh, tap **Go online** (or Retry under a notice).

## Notices you may see

| Notice | Meaning |
|---|---|
| Cannot verify now. This is the last proven figure, *age* old. | No header source answered. Nothing new is marked proven. |
| The last check could not read everything. | A server did not answer for every address. SimplySats never shows a partial balance: you see the last complete result and its age. |
| The last check read and proved everything except what is listed below. | An address or a transaction was too long to read. Each is listed with its reason, and coins there are not counted. A coin proven earlier at such a place is shown as "held, last proven (date), not re-checked", outside the balance. It can be spent only by choosing "Spend held coins anyway" in Send and ticking that the check before spending could not run for it; if it is already spent, the network refuses the payment and nothing is lost. |
| Check this phone's clock. | The phone's date is far from the chain's, so headers cannot be checked. Fix the date and time. |
| *N* sources sent proofs that did not fold. | A server sent a proof that does not match the chain. Another server was asked. |
| No route: nothing was checked. | The app is offline, or Tor is not running. |
| Sent, not yet seen by a source. | A payment you made has been handed to the network and is waiting to be reported. |
| A payment may have gone out. | An answer was lost while sending, a source that refused it has seen it, or the servers only said they knew it. Its coins count as spent until a check settles it. See [My coins are held](held-coins.md). |
| Balance unavailable | The saved history of this wallet cannot be read right now (for example the phone's secure storage is busy). No balance, no history rows, no receive address and no amount derived from them is shown, and a send is refused with the same reason, so nothing is ever computed from a history that is missing. The backup, the recovery words and the xpub stay available. Retry reads it again. The screen says why in plain words and shows a Retry button. |
| Proven coins found beyond the restore window: *3*. | That many proven coins sit more than 20 addresses past the last proven payment. The notice ends: move each one by sending it to your own address. |
| This wallet was kept before its restore could be checked by two sources. | A restore check runs the next time the app is online, once in each session. If one source lists many more used addresses than the other (40 or more addresses beyond where both agree), the check stays unfinished and neither source is blamed; it is tried again next time the app is opened. |
| Single source | Shown while the minimum number of independent sources is set to 1. See [Network](network.md#minimum-independent-sources). |

## What "Proven" does not prove

Proven means the payment is in a block that carries real proof of work and that the phone has accepted. A block is taken from one header source without a second source or blocks on top of it, so for a large amount wait for several more blocks before you rely on it. It cannot mean the coin is still unspent: nobody can prove that a coin has not
been spent. It also cannot mean that no payment was hidden: a server can leave one out. SimplySats lowers both risks by
asking a second, independent server before every spend and during a restore from words. You can also ask it yourself at any
time: More > Addresses > **Check with a second source** shows, for each coin, whether a second server still lists it as
unspent. See [Network and privacy](network.md#check-with-a-second-source) and the [security model](security-model.md).

## Next

- [Sending](sending.md)
- [Proofs and coin states](../reference/proofs-and-states.md) (technical)
