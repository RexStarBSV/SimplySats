# Spend from paper (level 2)

A level 2 phone holds no keys. It knows your public account key, so it shows your addresses and balance, but it cannot
sign. To spend, you type your words for one payment, with every radio off. The phone signs, forgets the words, and only
then lets the radios come back on to send.

## Before you start

- Have your paper with the words, and the 25th word if the wallet has one. The `Print ID` and `page n of m` at the foot of
  each printed page tell your copies and pages apart; you do not need them to spend (see [Reading your paper backup](reading-your-paper-backup.md)).
- Know how to switch flight mode, Wi-Fi, Bluetooth and NFC from the quick settings panel (swipe down from the top).
  Leaving SimplySats to open the full Settings app cancels the payment.
- The screen stays on during these steps.
- Unplug every cable and dock (Ethernet, USB tethering). The app's radio check does not look at them (see [Wired connections](#wired-connections)).

## The steps

1. **Send, as usual.** Fill in the payment and tap Send. The app goes online, picks the coins, asks a second server
   about each coin, and fixes the payment. This review is the payment you will sign; it cannot change while you type.
2. **Turn the radios off.** The screen lists any radio that is still on:
   - "Flight mode is off, so mobile data may be on. Turn flight mode on."
   - "Wi-Fi is on." "Bluetooth is on." "NFC is on."

   The button works only when every radio is off. SimplySats never switches a radio itself. It waits.
3. **Type your words.** First check the word count (12, 15, 18, 21 or 24) and whether you use a 25th word: the phone may
   have recorded them wrongly, and you can change them here (this clears what you typed). One field per word, in order,
   then the 25th word if the wallet has one. When the payment is signed, the true count and 25th word are kept for next time. If a radio comes on
   while you type, everything you typed is wiped and you go back to step 2.
4. **Sign this payment.** The phone checks that the words give this wallet. If they do not (a wrong word, a missing or
   wrong 25th word), it says "Those words do not give this wallet. ... Nothing was signed, and nothing you typed was
   kept." It gives no hint about which part was wrong. If they do, it signs exactly the reviewed payment, checks the
   signed bytes, checks the radios a third time, and drops the words and keys.
5. **"Signed. The words are gone from memory."** Now turn the radios back on. The signed payment waits in memory only.
6. **Send now.** When the network is back, the payment goes out through the usual route (two operators, and your relay
   bridge if you added one).

## Rules that protect you

- The words are never written to storage, never shown, never put on the clipboard. The typing fields use no
  suggestions, no learning and no autofill. The screen blocks screenshots.
- The radios are checked three times while signing: before the key is made, after it is made, and after it is last
  used. A radio on at any of those moments stops everything; nothing is kept.
- The payment is never sent while every radio is still off.
- If you leave the screen before sending, the signed payment is thrown away and its coins are free again. A short trip
  to the quick settings panel, up to 5 minutes, keeps it. Typed words are never kept through any absence.
- The review stays good for 30 minutes, so you have time to fetch your paper.

## After a spend

The app then says: **"Your words were typed on an everyday phone. The safest next step is to move the rest of this
wallet to a new wallet whose words have never been typed here. You do not have to."** A **Start a new wallet** button
is offered. It is your choice.

Why: your phone is a general-purpose device. SimplySats wipes everything it controls, but the keyboard, the operating
system or malware could keep a copy of what you typed. Moving the rest to fresh words that were never typed here
removes that risk.

## Old phones

On Android 10 or older, the app warns: "This phone runs Android 10 or older. Older versions lack the stronger key protection of Android 11 and newer, and older phones often lack a secure chip.
Words typed here go into a phone that may be compromised. Use one-time spending from paper only if you accept that."
You can still go on.

## Wired connections

The radio check reads four things: flight mode, Wi-Fi, Bluetooth and NFC. It does not read a cable, and it does not read
mobile data on its own (mobile data counts as off only when flight mode is on).

The app does hold one network permission, `ACCESS_NETWORK_STATE`. With it the app can ask the phone whether its active
network can carry Internet traffic, whatever kind of network that is, a cable included. It cannot tell a cable from Wi-Fi
or mobile data, and it sees nothing else about the connection. The app uses this only to explain a Tor start that failed
("No network connection"). It is not part of the radio check before you type your words, so it never stops the payment
and never warns about a cable.

So a phone on a USB-C dock with Ethernet, or tethered by USB to a computer, can be online with every radio off, and the
screen will still say every radio is off. **Unplug every cable and dock before you type your words.** The payment waits
until a radio is back; turn Wi-Fi on to send.

What this means if you isolate a phone for spending: put it in flight mode, switch Wi-Fi, Bluetooth and NFC off, and
unplug every cable and dock yourself, because the app will not check them for you. If you want the phone never to be
online while it holds your words, use the [offline signer](offline-signer.md) instead.

## PayMail at level 2

PayMail works here too. The host's outputs are fetched while you are online (step 1), and the host gets the signed
payment only at step 6, never while the radios are off.

## Next

- [Offline signer (level 3)](offline-signer.md): signing without typing words on the phone at all.
