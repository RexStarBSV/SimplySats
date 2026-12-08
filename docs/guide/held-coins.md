# My coins are held

After a payment that may or may not have gone out, SimplySats keeps its coins out of your spendable balance. This page
says when that happens, what ends it, and what to do. The short rule: **do not pay the same thing again, and do not
release the coins until you are sure the payment never left.**

## When coins are held

| You see | Why the coins are held |
|---|---|
| **It may have gone out.** | A source or the recipient's host refused the payment but has seen the signed payment, so it may still go through. Or an answer was lost on the way. Or the servers only said they already knew the payment, and no node judged it and the recipient's host did not confirm this exact payment. When the recipient's host took the payment and named its transaction id, and the servers only said they already knew it, the payment shows as sent instead: the host put it on the network first. |
| **A payment may have gone out. Its coins count as spent until a check settles it. It is not given up because time passes.** | The same payment, shown on Home. This notice has **Release these coins** under it. |
| **Sent, not yet seen by a source.** | The payment was taken by a server and no check has reported it yet. If no check reports it within a day, it is not forgotten: it becomes "may have gone out" and stays held. |

The coins are not held when SimplySats is sure nothing left the phone: **The payment could not be sent. Nothing was
spent.** and **The phone's own check of the signed payment refused it. Nothing was sent.** Those coins are free at once.

A level 2 payment that was signed but never handed to the network (the app was closed, or the phone switched off,
before it started to send) never left. Its coins are released the next time the app starts.

## What ends a hold

A hold ends in one of three ways:

1. **A check finds the payment in a block.** It then shows in History as Proven, and any change arrives. Blocks come about
   every ten minutes, so this usually takes minutes to an hour after the payment was taken by the network.
2. **A different payment from the same coins is proven in a block.** The held payment can then never be mined, and the
   hold has nothing left to guard.
3. **You press Release these coins** on Home and confirm.

Time alone does not end a hold. A server that lists the payment before it is in a block does not end it either, and a
server that stops listing it does not free the coins. Only a proof does. That is deliberate: a payment that was refused
by one server can still be mined by another, and giving the coins up early could pay twice.

## What to do

1. Do not pay the same payment again, from these coins or any other.
2. Go online and check again a few times over an hour or more. If the payment went out, it becomes Proven and the hold
   ends by itself.
3. Ask the recipient whether the payment arrived. The app shows no transaction id for a payment that may have gone out,
   and has no explorer link, so the recipient's wallet or your own record of the payment is the way to see it.
4. Release the coins only if you are sure the payment never left, for example the recipient confirms nothing arrived
   after a long wait. If the payment did go out and you release its coins, the coins are already spent, and a new payment
   from them is refused or pays twice.

**Release these coins** frees every held payment of that wallet at once, not only the one on the screen.

## Good to know

- A restore from words, or a damaged saved state, starts without any hold. If a payment may have gone out just before,
  look in History before you spend.
- The change of a held payment is counted as an unmined coin and its change address as used, so the next payment never
  reuses them.
- A held payment is in the wallet that made it only. Other wallets on the phone are not affected.

## See also

- [Sending](sending.md#after-sending)
- [Your balance](balance.md#notices-you-may-see)
- [Spending, exactly](../reference/spending.md#outcomes-and-pending-spends) (technical)
