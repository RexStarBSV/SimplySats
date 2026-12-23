# Translations

This page is for translators, reviewers and anyone who reads SimplySats in a language other than English. It says where
the translations live, how far they have been checked, the rules they follow, and how to report or fix a problem.

## 1. Languages

SimplySats is written in English (British spelling) and has seven translations:

| Language | Folder | Notes |
|---|---|---|
| English | `app/src/main/res/values/strings.xml` | The source. British spelling. |
| German | `app/src/main/res/values-de/strings.xml` | |
| Spanish | `app/src/main/res/values-es/strings.xml` | |
| French | `app/src/main/res/values-fr/strings.xml` | |
| Japanese | `app/src/main/res/values-ja/strings.xml` | |
| Portuguese | `app/src/main/res/values-pt/strings.xml` | Brazilian usage, in the plain `values-pt` folder. |
| Russian | `app/src/main/res/values-ru/strings.xml` | |
| Chinese, Simplified | `app/src/main/res/values-zh-rCN/strings.xml` | Language tag zh-CN. |

By default the app follows the phone's language. In the menu, **Language** lets you pick one of the eight, or **Follow
the phone**. See [Languages](guide/languages.md) for what the choice changes (numbers, dates, the printed sheet).

## 2. Status

The seven translations are first drafts, written from a shared glossary. **No native speaker of any of the seven
languages has reviewed them yet.** The app says so under its list of languages: "These translations are new. A review
by native readers follows. If a warning reads oddly, switch to English to read the original."

What has been checked mechanically:

- The `checkTranslations` task (part of the build's `check`) fails if a language is missing a string, has an extra or
  empty one, or loses or changes a placeholder, entity, tag or escaped quote. It also fails on an em dash, a bare
  apostrophe or double quote, a lost protected term (BSV, sats, PayMail, BIP 39, BIP 38, xpub, XPUB, WIF, Tor, Sable,
  age, SHA-256, QR, SimplySats, SimplyCash, Inkan Checker, Print ID), a copied fixed string, and an incomplete set of plural forms.
- Tests prove that the check really fails on those faults (`TranslationCheckTest`).
- For each language, the 269 security texts listed in `docs/i18n/security-keys.txt` were translated back into English
  and compared with the English source (section 6). A test (`BackTranslationDocsTest`) pins those tables.
- Dates and the printed sheet follow the language. Amounts are written one way in every language (a point for the decimal, a
  comma for thousands), and tests pin that, and that files, QR codes and links never depend on the language (`LocaleTest`).

What has not been checked:

- Whether the wording is natural, correct and the right register for a native reader.
- The back-translations are a slip check by the same author as the drafts: they catch slips, not
  misjudgements. They are not an independent review.
- Text length on screen. German, French and Russian are longer than English; buttons and footers have not been looked
  at on a device in each language.
- The printed-sheet limits below (tag and title length) have no automatic test in the repository.

## 3. The rules in one page

The full rules and the term table are in [`docs/i18n/glossary.md`](i18n/glossary.md). Read it before translating
anything. In short:

- **One rendering per term.** The glossary table gives the word for each term in each language. Use it everywhere.
- **Protected terms stay as written:** BSV, sats, PayMail, BIP 39, BIP 38, xpub, XPUB, WIF, Tor, Sable, age, SHA-256,
  QR, SimplySats, SimplyCash, Inkan Checker, Print ID, and also Wi-Fi, Bluetooth, NFC, PIN, TLS, HMAC, ElectrumX, https, http, IP, DNS, file
  names, derivation paths, hex and shell text. Where a sentence needs a word for "satoshis", use the accepted local
  form given in the glossary.
- **Typed words stay English.** The two words a person types to confirm, `ERASE` and `PRINT SECRET`, are the same in
  every language. The sentence around them is translated and takes the word as a placeholder.
- **Recovery words are English words in every language.** "The words" always means the recovery words.
- **Placeholders are kept exactly** (`%1$s`, `%2$d`, `%d`, `%%`), in the same count. Word order may change around them.
  Escaped quotes `\"` keep their count, and every apostrophe is written `\'`.
- **Register.** German "Sie"; Spanish "tú" (Escribe, Elige); French "vous"; Japanese polite (です・ます); Brazilian
  Portuguese "você" through imperatives (Digite, Escolha); Russian "вы"; Chinese without a pronoun where possible,
  "您" only if a sentence needs one.
- **Warnings keep their strength.** "Never", "cannot" and "nothing was sent" are not softened. Where the English says
  something did not happen, the translation says so as plainly.
- **Printed sheet texts** (keys starting `sheet_`) in German, Spanish, French and Portuguese use Latin-1 characters
  only: no oe ligature, curly quotes, ellipsis character, en dash or em dash. Tags are at most 9 characters and titles
  about 40, to fit the printed box.
- **No em dash** (U+2014) in any language. Use a full stop, colon, comma or brackets.
- A text that ends with three dots in English ends the same way.

## 4. Reporting a translation problem

Open an issue in this repository. Do not report a security vulnerability this way; use GitHub's private vulnerability
reporting instead (see the README). Copy this block and fill it in:

```
Language: (for example German, or de)
String key: (the name="..." value in strings.xml, for example boot_damaged)
English: (the text in values/strings.xml)
Current text: (the text in the language's strings.xml)
Suggested wording:
Why: (wrong meaning, too weak a warning, unnatural, wrong term, wrong register, too long for the sheet, other)
```

If you cannot find the key, say which screen the text is on and quote it.

## 5. Proposing a fix as a pull request

1. Edit only the one `strings.xml` of the language you are fixing (see the table in section 1).
2. Keep every placeholder and escape as in the English. Keep apostrophes written `\'`.
3. Do not reformat the file, reorder keys or change other lines. Keep the diff to the lines you mean to change.
4. Follow the glossary. If the glossary itself should change, say so in the pull request and change it in a separate
   commit.
5. Run the repository's check: `./gradlew :core:checkTranslations`. The full `./gradlew check` also runs it.
6. In the pull request, give the key, the old text, the new text and the reason, as in the issue block above.

If you change one of the 269 security texts, the matching row in `docs/i18n/back-translations-<lang>.md` goes out of
date. Say so in the pull request; the maintainers regenerate the table.

## 6. Back-translations

`docs/i18n/back-translations-de.md`, `-es`, `-fr`, `-ja`, `-pt`, `-ru` and `-zh-CN` each hold a table for the 269
security texts (those that warn about money, words, keys, the 25th word, cold levels, backups, sweeps, the network or
erasing). Each row has the key, the English, a back-translation into English, and a verdict. The back-translation was
written from the translated text alone, before the English was looked at again.

A reviewer who does not know the source language can use a table to check meaning: read the English and the
back-translation side by side. Where they differ in meaning, especially where the back-translation is weaker than the
English (a missing "never", a softened warning, a lost "nothing was sent"), the translation needs a look. Verdicts are
**match** (same meaning), **minor** (different wording, same meaning, with a note) and **corrected** (the translation
was changed). At the time of writing every row is match or minor and none is corrected. These tables were made by the
same author as the drafts: a slip check, not a review.

## 7. Questions translators ask

**Why do the recovery words stay English?** The BIP 39 words of a new wallet are always from the English word list, so
the backup is readable by every wallet and tool and avoids letters that look alike in different scripts
([Languages](guide/languages.md)). The glossary says "Recovery words are English words in every language."

**Why does "wallet" differ by language?** The glossary picks the word each language's wallet users know. German keeps
"Wallet" (as used in German crypto writing), Spanish uses "monedero" and never "billetera", French "portefeuille",
Japanese ウォレット, Brazilian Portuguese "carteira", Russian "кошелёк", Chinese 钱包. Chinese uses 助记词 for the
recovery words because that is the term wallet users know.

**Sats or satoshis?** Both stay as protected terms. "sats" is kept as written. Where a sentence needs a word for
satoshis, use the local form from the glossary: Satoshis (de), satoshis (es, fr, pt), サトシ (ja), сатоши (ru), 聪 (zh-CN).

**What are the Level words?** "Level 1", "Level 2" and "Level 3" are cold levels. Keep the digit. The glossary words
for "level" are Stufe (de), nivel (es), niveau (fr), レベル (ja), nível (pt), уровень (ru) and 级别 (zh-CN).

**What is the seal?** The picture and code that identify a wallet, address or signer. The glossary words are Siegel,
sello, sceau, 印章, selo, печать and 印章. Japanese uses 印章 because a sticker-like シール would be misread.

**Why is "proven" not "confirmed"?** "Proven" means a coin or balance whose proof folds to a block header. Russian uses
"доказанный" so it is not confused with network confirmation (подтверждение).

**Why is "Sable" never translated?** It is a name. The word "age" in "an age file" is the encryption tool and also stays.

## 8. Open points for a native reviewer, by language

Taken from the notes in the glossary and the back-translation files.

| Language | Look at first |
|---|---|
| German | "Wallet", "Coin", "Host" and "Sweep" are kept as English loanwords. "Sweep" has no common German word and is explained in `sweep_intro`; a native reader should pick the word. |
| Spanish | "monedero" is used consistently instead of "billetera". No other open point is recorded. |
| French | "sceau" (seal), "pièce" (coin) and "balayage" (sweep). The printed tag `RÉCEPTION` is noted as at the length limit. |
| Japanese | 印章 for the seal and スマートフォン for the phone. "Warm" and "hot" as cold-level metaphors (`cl_warm_warning`) read less naturally. The printed sheet and PDF are in English. |
| Portuguese (Brazil) | `cl_warm_warning` reads "quente" (hot) where the English says "warm"; marked minor. Register is "você" through imperatives. |
| Russian | The word for "sweep" ("Перенос ключа") is a stand-in a native reader should confirm. `gap_warn` and `sweep_intro` are marked minor. "warm" versus "hot" as above. The printed sheet and PDF are in English. |
| Chinese (Simplified) | 助记词 for the recovery words and 第 25 个词 for the 25th word. `gap_warn` and `cl_warm_warning` are marked minor. The printed sheet and PDF are in English. |
