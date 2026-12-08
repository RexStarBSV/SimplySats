# Languages

SimplySats is available in eight languages:

- English
- German (Deutsch)
- Spanish (Español)
- French (Français)
- Japanese (日本語)
- Portuguese (Português, Brazilian usage)
- Russian (Русский)
- Chinese, Simplified (简体中文)

By default the app follows the phone's language. To choose another, open the menu and tap **Language**. The app changes
language at once and remembers the choice after a restart. Choosing **Follow the phone** goes back to the phone's own
language. (On Android 13 and newer the choice is also the phone's per-app language, so the phone's own language settings
show it too.)

## Translations are new

The translations are new, and the app says so: under the list of languages it shows, in the language you chose, "These
translations are new. A review by native readers follows. If a warning reads oddly, switch to English to read the
original." They were checked automatically: every text is present in every language, every placeholder (such as an
amount or a number) matches the English, and the security texts were translated back into English and compared. A review
of the security wording by native readers follows. If a warning reads oddly in your language, switch to English to read
the original, and please report it. How to report a problem, or to propose a fix, is on the
[Translations](../translations.md) page.

## Recovery words stay in English

The BIP 39 words of a new wallet are always from the **English** word list, whatever the app's language. That keeps
your backup readable by every wallet and tool, and avoids letters that look alike in different scripts.

Restoring from words, spending from paper and the backup file use the English list. **Import from SimplyCash** also reads
the other official BIP 39 lists SimplyCash could make (Chinese simplified and traditional, Czech, French, Italian,
Japanese, Korean, Portuguese, Spanish); see [Import from SimplyCash](import-from-simplycash.md).

The two words you type to confirm (`ERASE` and `PRINT SECRET`) are also the same in every language.

## The printed sheet and the PDF

The printed sheet and the PDF are in the app's language when every character of the translated sheet texts fits the PDF
writer's alphabet (German, Spanish, French and Portuguese do); otherwise (Japanese, Russian and Chinese) the sheet and
the PDF are in English, and the Print and Save as PDF screens say so in one line.

## Numbers and dates

Amounts are shown in BSV or sats (open the menu, then Unit). On screen, the grouping mark and the decimal sign of an
amount, and the dates and times in History, follow the language you chose (for example 1.234,50000000 in German and
1,234.50000000 in English). The paper sheet prints dates as year-month-day in every language.

What you type is read the same way in every language. In the amount field type a **dot** as the decimal point and no
thousands mark. Any comma is refused, with the line "Use a dot for decimals, for example 0.5. Do not use commas.", in
every language and in every place an amount is typed (Send, including spending from paper, and Request amount), so a
German 0,5 is never read as 5 BSV. Check the amount on the confirmation screen before you send. Amounts written into files, QR codes, payment links and sent to the network never
depend on the language.
