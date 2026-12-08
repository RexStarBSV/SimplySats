# Translation glossary

Written before any translation and used for every language. One rendering per term, used the same way everywhere.

## Rules for every language

- Protected terms stay exactly as written: BSV, sats, satoshis (only where a sentence needs a word for it, use the accepted local form: Satoshis, satoshis, satoshis, サトシ, satoshis, сатоши, 聪), PayMail, BIP 39, BIP 38, xpub, XPUB, WIF, Tor, Sable, age, SHA-256, QR, SimplySats, SimplyCash, Inkan Checker, Print ID. Also kept: Wi-Fi, Bluetooth, NFC, PIN, TLS, HMAC, ElectrumX, https, http, IP, DNS, URL names, file names, `m/44'/145'/0'` style paths, hex and shell text.
- The two typed confirmation words stay English in every language: `ERASE` and `PRINT SECRET`. The word `none`, typed in the Inkan Checker for a page with no wallet seal code, stays English too. The sentence around them is translated and takes the word as a placeholder.
- Recovery words are English words in every language. Where a text says "the words", it means the recovery words.
- Placeholders (`%1$s`, `%2$d`, `%d`, `%%`) are kept exactly, in the same count. Word order may change around them. Escaped quotes `\"` are kept in the same count. Every apostrophe is written `\'`.
- No em dash (U+2014) in any language. Use a full stop, a colon, a comma or brackets.
- A text that ends with three dots or an ellipsis in English ends the same way.
- Form of address: German "Sie"; Spanish "tú" (imperatives: Escribe, Elige); French "vous"; Japanese polite (です・ます); Brazilian Portuguese "você" through imperatives (Digite, Escolha); Russian "вы" (Введите); Chinese without a pronoun where possible, "您" only if a sentence needs one.
- Warnings keep their strength: "never", "cannot", "nothing was sent" must not be softened. Where English says a thing did not happen (nothing was signed, nothing was sent), the translation says so as plainly.
- "Level 1", "Level 2", "Level 3" are cold levels. Keep the digit.
- Printed sheet texts (keys starting `sheet_`) in German, Spanish, French and Portuguese use Latin-1 characters only: no oe ligature, no curly quotes, no ellipsis character, no en or em dash. They must fit a printed box: tags at most 9 characters, titles about 40 characters. In the sheet the English word "passphrase" is rendered with the 25th word term of that language.

## Terms

| Term | Note | de | es | fr | ja | pt (Brazil) | ru | zh-CN |
|---|---|---|---|---|---|---|---|---|
| recovery words, the words | the 24 or 12 BIP 39 words | Wiederherstellungswörter, die Wörter | palabras de recuperación, las palabras | mots de récupération, les mots | リカバリーワード、ワード | palavras de recuperação, as palavras | слова восстановления, слова | 助记词 |
| 25th word | the optional BIP 39 passphrase | 25. Wort | palabra 25 | 25e mot | 25番目の単語 | 25ª palavra | 25-е слово | 第 25 个词 |
| wallet | | Wallet | monedero | portefeuille | ウォレット | carteira | кошелёк | 钱包 |
| cold wallet | | Cold Wallet | monedero frío | portefeuille froid | コールドウォレット | carteira fria | холодный кошелёк | 冷钱包 |
| cold level, Level n | | Stufe | nivel | niveau | レベル | nível | уровень | 级别 |
| phone | the device the app runs on | Telefon | teléfono | téléphone | スマートフォン | celular | телефон | 手机 |
| offline signer | Level 3 device that holds the words | Offline-Signiergerät | dispositivo firmante sin conexión | appareil de signature hors ligne | オフライン署名デバイス | dispositivo assinador offline | офлайн-устройство для подписи | 离线签名设备 |
| paper backup | words written on paper | Papiersicherung | copia en papel | sauvegarde sur papier | 紙のバックアップ | backup em papel | бумажная копия | 纸质备份 |
| backup | | Sicherung | copia de seguridad | sauvegarde | バックアップ | backup | резервная копия | 备份 |
| backup file | the age file | Sicherungsdatei | archivo de copia de seguridad | fichier de sauvegarde | バックアップファイル | arquivo de backup | файл резервной копии | 备份文件 |
| sweep | move every coin of a paper key into this wallet; short label | Sweep | barrido | balayage | スイープ | varredura | перенос ключа | 清扫 |
| seal | the picture and code that identify a wallet, address or signer | Siegel | sello | sceau | 印章 | selo | печать | 印章 |
| proven | a coin or balance whose proof folds to a block header | nachgewiesen | comprobado | prouvé | 証明済み | comprovado | доказанный | 已证明 |
| reported | told by a source, not proven here | gemeldet | informado | signalé | 報告済み | informado | сообщённый | 已报告 |
| proof | | Nachweis | prueba | preuve | 証明 | prova | доказательство | 证明 |
| source | an independent operator that answers lookups | Quelle | fuente | source | ソース | fonte | источник | 来源 |
| route | the way the app reaches the network (Tor or direct) | Route | ruta | route | 経路 | rota | маршрут | 线路 |
| network | the BSV network | Netzwerk | red | réseau | ネットワーク | rede | сеть | 网络 |
| online, offline | | online, offline | con conexión, sin conexión | en ligne, hors ligne | オンライン、オフライン | online, offline | онлайн, офлайн | 在线、离线 |
| flight mode | | Flugmodus | modo avión | mode avion | 機内モード | modo avião | режим полёта | 飞行模式 |
| address | | Adresse | dirección | adresse | アドレス | endereço | адрес | 地址 |
| receive, send | the two main actions | Empfangen, Senden | Recibir, Enviar | Recevoir, Envoyer | 受け取る、送る | Receber, Enviar | Получить, Отправить | 收款、发送 |
| payment | money sent | Zahlung | pago | paiement | 支払い | pagamento | платёж | 付款 |
| transaction | the record on the chain | Transaktion | transacción | transaction | トランザクション | transação | транзакция | 交易 |
| coin | one unspent output | Coin | moneda | pièce | コイン | moeda | монета | 币 |
| balance | | Guthaben | saldo | solde | 残高 | saldo | баланс | 余额 |
| fee | | Gebühr | comisión | frais | 手数料 | taxa | комиссия | 手续费 |
| change | the part of a payment that returns to you | Wechselgeld | cambio | monnaie | おつり | troco | сдача | 找零 |
| spent, unspent | | ausgegeben, nicht ausgegeben | gastado, sin gastar | dépensé, non dépensé | 使用済み、未使用 | gasto, não gasto | потрачен, не потрачен | 已花费、未花费 |
| immature | a mining reward under 100 blocks old | unreif | inmaduro | immature | 未成熟 | imaturo | незрелый | 未成熟 |
| private key | | privater Schlüssel | clave privada | clé privée | 秘密鍵 | chave privada | закрытый ключ | 私钥 |
| public key | | öffentlicher Schlüssel | clave pública | clé publique | 公開鍵 | chave pública | открытый ключ | 公钥 |
| account key | an xprv or xpub at account depth | Kontoschlüssel | clave de cuenta | clé de compte | アカウント鍵 | chave da conta | ключ счёта | 账户密钥 |
| PIN | kept as PIN | PIN | PIN | code PIN | PIN | PIN | PIN-код | PIN 码 |
| password | | Passwort | contraseña | mot de passe | パスワード | senha | пароль | 密码 |
| PIN or password | | PIN oder Passwort | PIN o contraseña | code PIN ou mot de passe | PIN またはパスワード | PIN ou senha | PIN-код или пароль | PIN 码或密码 |
| fingerprint | | Fingerabdruck | huella digital | empreinte digitale | 指紋 | impressão digital | отпечаток пальца | 指纹 |
| lock | the app lock | Sperre | bloqueo | verrouillage | ロック | bloqueio | блокировка | 锁定 |
| watch only | follows a wallet, cannot spend | nur beobachten | solo observación | observation seule | 監視専用 | somente observação | только наблюдение | 仅观察 |
| restore | | Wiederherstellen | restaurar | restaurer | 復元 | restaurar | восстановить | 恢复 |
| erase | | Löschen | borrar | effacer | 消去 | apagar | стереть | 删除 |
| scan | with the camera | scannen | escanear | scanner | スキャン | escanear | сканировать | 扫描 |
| print | | Drucken | imprimir | imprimer | 印刷 | imprimir | печать | 打印 |
| frame | one piece of an animated QR code | Bild | fotograma | image | フレーム | quadro | кадр | 帧 |
| block header, block height | | Block-Header, Blockhöhe | encabezado de bloque, altura de bloque | en-tête de bloc, hauteur de bloc | ブロックヘッダー、ブロック高 | cabeçalho de bloco, altura do bloco | заголовок блока, высота блока | 区块头、区块高度 |
| relay bridge | a node the user runs | Relay-Bridge | puente de retransmisión | pont relais | リレーブリッジ | ponte de retransmissão | мост-ретранслятор | 中继桥 |
| host | a PayMail or server operator | Host | host | hôte | ホスト | host | хост | 主机 |
| word list | | Wortliste | lista de palabras | liste de mots | 単語リスト | lista de palavras | список слов | 词表 |
| dice | | Würfel | dados | dés | サイコロ | dados | кубики | 骰子 |
| gap, unused address limit | | Lücke, Limit unbenutzter Adressen | límite de direcciones sin usar | limite d'adresses inutilisées | 未使用アドレスの上限 | limite de endereços não usados | лимит неиспользованных адресов | 未使用地址上限 |
| disclaimer | | Haftungsausschluss | aviso legal | avertissement | 免責事項 | aviso legal | отказ от ответственности | 免责声明 |
| Follow the phone | the default setting (theme, language) | Wie das Telefon | Igual que el teléfono | Comme le téléphone | 端末に合わせる | Seguir o celular | Как в телефоне | 跟随手机 |
| Theme, Light, Dark | | Design, Hell, Dunkel | Tema, Claro, Oscuro | Thème, Clair, Sombre | テーマ、ライト、ダーク | Tema, Claro, Escuro | Тема, Светлая, Тёмная | 主题、浅色、深色 |
| Language, Unit, Protection | menu settings | Sprache, Einheit, Schutz | Idioma, Unidad, Protección | Langue, Unité, Protection | 言語、単位、保護 | Idioma, Unidade, Proteção | Язык, Единица, Защита | 语言、单位、保护 |
| Tor onion address | | Onion-Adresse | dirección onion | adresse onion | onion アドレス | endereço onion | onion-адрес | onion 地址 |

## Decisions and notes

- Chinese uses 助记词 for the recovery words because that is the term wallet users know; the 25th word is 第 25 个词 so the link to "the words" is kept.
- German keeps "Wallet", "Coin", "Host" and "Sweep" as they are used in German crypto writing. "Sweep" is explained in the sentence where it first matters (move every coin of a paper key into this wallet).
- Spanish uses "monedero" (not "billetera"), consistently.
- Japanese uses 印章 for "seal" (a sticker-like シール would be misread), and スマートフォン for "phone".
- Russian "доказанный" is used for "proven" so it is not confused with network confirmation (подтверждение).
- The word "Sable" is never translated. The word "age" in "an age file" is the encryption tool and stays "age".
- Date and number formats are not part of the translations: the app formats them for the chosen locale in code.
