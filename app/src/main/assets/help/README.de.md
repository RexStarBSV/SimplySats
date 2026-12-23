# SimplySats {#top}

Nutzen Sie dieses Handbuch auf dem Telefon: Es folgt der Reihenfolge, in der Sie die App verwenden werden. Tippen Sie auf einen Link, um zu einem verwandten Abschnitt zu springen, und auf den Zurück-Pfeil, um dorthin zurückzukehren, wo Sie waren.

## Inhalt {#contents}

1. [Was SimplySats ist und was nicht](#about)
2. [Die drei Kältestufen](#levels)
3. [Erste Schritte](#start)
4. [Empfangen](#receive)
5. [Senden](#send)
6. [Guthaben und Verlauf](#history)
7. [Sicherungen](#backups)
8. [Wiederherstellen und Importieren](#restore)
9. [Einen Papierschlüssel sweepen](#sweep)
10. [Netzwerk und Datenschutz](#privacy)
11. [Was das Telefon prüft und worauf es vertraut](#verifies)
12. [Der Inkan Checker](#inkan)
13. [Sicherheitshinweise](#safety)
14. [Installieren, prüfen und aktualisieren](#install)
15. [Zusammenarbeit mit anderen Wallets](#interop)
16. [Verwendete BRC-Standards](#brc)
17. [Unterschiede zu SimplyCash](#simplycash)
18. [Sprachen](#languages)
19. [Ein Sicherheitsproblem melden](#security-report)
20. [Keine Gewährleistung und Ihre Verantwortung](#warranty)
21. [Danksagungen und Lizenzen](#credits)
22. [Weitere Dokumentation](#docs)

## Was SimplySats ist und was nicht {#about}

**Beta.** SimplySats ist ein Release Candidate zum Testen. Verwenden Sie nur kleine Beträge, bewahren Sie Ihre Wiederherstellungswörter auf Papier auf und probieren Sie eine Wiederherstellung aus, bevor Sie der App mehr anvertrauen.

**Sie nutzen bereits eine frühere Version? Installieren Sie die neue APK ÜBER die alte App und tippen Sie auf Aktualisieren. Deinstallieren Sie die App NICHT zuerst und löschen Sie NICHT ihre Daten: Beides löscht jedes Wallet auf dem Telefon, und nur Ihre Wiederherstellungswörter bringen sie zurück.**
Schritte: [Installieren, prüfen und aktualisieren](#install).

Audits und Fehlerberichte sind willkommen. Eröffnen Sie für einen Fehler ein Issue. Bei einem Sicherheitsproblem folgen Sie stattdessen [Ein Sicherheitsproblem melden](#security-report) und eröffnen kein öffentliches Issue.

**Ein einfaches Android-Wallet, um BSV in Cold Storage aufzubewahren.** Ihre Sicherungswörter stellen jeden Coin wieder her. Das Telefon kann nur beobachten: Es empfängt und zeigt das Guthaben, während die Schlüssel auf Papier oder auf einem separaten Offline-Gerät bleiben. Einzahlungen werden auf dem Telefon gegen Block-Header nachgewiesen, die es selbst prüft. Abfragen laufen über Tor, verteilt auf öffentliche Server verschiedener Betreiber, und Ihr erweiterter öffentlicher Schlüssel (xpub) verlässt das Telefon nie.

SimplySats ist ein gepflegter Fork und Neuentwurf des [SimplyCash-Wallets](https://github.com/simplycash/simplycashwallet) (MIT). SimplyCash wird seit mehr als sechs Jahren nicht mehr gepflegt: Seine letzte Code-Änderung war am 2020-08-19 UTC (Commit `773d541` auf seinem Main-Branch; der Quelltext nennt Version 0.0.99, sein letztes getaggtes Release ist v0.0.98). Seine App hing außerdem von einem eigenen Sync-Server ab. SimplySats behält die einfache Form, die SimplyCash gut gemacht hat, baut sie nativ für Android neu und braucht keinen eigenen Server: Es fragt öffentliche Server über Tor und weist jede Einzahlung auf dem Telefon nach. SimplySats ist ein unabhängiges Projekt. Es ist weder mit Simply Cash Limited verbunden noch von ihr unterstützt. Es ging aus dem MIT-lizenzierten SimplyCash-Quelltext hervor, dessen Urheberrechtshinweis erhalten bleibt. Es wird nicht vom Tor Project hergestellt und trägt keine Garantie von dort. Die eingebauten Server (GorillaPool und Satoshi.io) sind öffentliche Server Dritter, ohne Vereinbarung mit diesem Projekt, und können jederzeit den Dienst einstellen. Mehr zu den Unterschieden: [Unterschiede zu SimplyCash](#simplycash).

Kostenlos, quelloffen unter der MIT-Lizenz, nur BSV. Von RexStarBSV. Die Lizenzen stehen unter [Danksagungen und Lizenzen](#credits).

### Was es ist {#is}

**Es ist** ein kleines Wallet, um BSV über Jahre sicher aufzubewahren und einfache Zahlungen zu machen:

- ein nachgewiesenes Guthaben, ein QR-Code zum Empfangen, Senden, Verlauf, Sweep ([Empfangen](#receive), [Senden](#send), [Guthaben und Verlauf](#history), [Einen Papierschlüssel sweepen](#sweep));
- mehrere Wallets pro Telefon, jedes mit eigenen Wörtern, eigener Sicherungsprüfung und eigenem Siegel, sodass sie nie verwechselt werden;
- standardmäßig 24 BIP 39-Wörter (12 nach Wahl), mit einem optionalen 25. Wort;
- ein Ableitungspfad fürs ganze Leben, `m/44'/0'/0'`, sodass jedes BIP 39-Werkzeug, das einen eigenen Pfad annimmt, Ihre Coins ohne SimplySats öffnen kann ([Wiederherstellen und Importieren](#restore));
- eine Sicherungsprüfung vor dem ersten Empfang: Sie tippen jedes Wort zurück, und keine Adresse erscheint, bis sie übereinstimmen ([Erste Schritte](#start));
- Sweeps alter Papierschlüssel (WIF und BIP 38) und ein Einweg-Import von Coins aus anderen Wallets (SimplyCash, andere BIP-39-Wörter, Electrum und ElectrumSV, alte Electrum-1.x-Wörter);
- PayMail-Senden;
- ein optionaler Kurs, den Sie selbst eintippen und der als zweite Zahl neben Ihren Beträgen steht (nur Anzeige; SimplySats fragt nie einen Preis ab);
- eine verschlüsselte Sicherungsdatei im offenen [age](https://age-encryption.org)-Format, die jeder Computer mit dem mitgelieferten Entschlüsselungswerkzeug öffnet, und ein druckbares Papiersicherungsblatt ([Sicherungen](#backups)).

### Was es nicht ist {#is-not}

**Es ist nicht:**

- ein Wallet für Token oder Ordinals (Outputs von 1 Satoshi werden nie ausgegeben, sodass ein an Sie gesendetes Ordinal nicht als Gebühr verbrannt wird);
- ein BRC-100-App-Wallet: Es verbindet sich mit keinen Apps;
- ein PayMail-Empfänger: Es hat kein Handle;
- ein Hardware-Wallet: Ein Telefon, das offline bleibt, hat keinen sicheren Chip;
- ein BCH- oder BTC-Wallet. SimplySats unterstützt nur BSV: keine anderen Netzwerke, Adressformate, Guthaben, Scans oder Sweeps.

Es gibt keine Konten, keine E-Mail, keine Analyse, keinen Absturzbericht, keinen Ankündigungs- oder Update-Abruf, keine Gebühr und keine kostenpflichtige Freischaltung. Neue Versionen finden Sie unter Mehr > Info und Lizenzen oder in den Releases des Repositorys. Es gibt keinen Server von uns, und Sie müssen auch keinen Node und keinen Server betreiben. Siehe [Netzwerk und Datenschutz](#privacy).

## Die drei Kältestufen {#levels}

Sie wählen für jedes Wallet beim Erstellen eine Stufe. Die App nennt die Stufe des Wallets auf dem Bildschirm. Ein Wallet kann später auf eine kältere Stufe wechseln, ohne Coins zu verschieben oder Adressen zu ändern: Mehr > Kältestufe ändern.

- **1. Telefon.** Die Schlüssel liegen auf dem Telefon, versiegelt unter Ihrer PIN oder Ihrem Passwort und der sicheren Hardware des Telefons. Wörter auf Papier. Nicht kalt. Wer dieses Telefon übernimmt, kann ausgeben. Am einfachsten zu bedienen. Braucht Android 11 oder neuer und eine starke Sperre: ein Passwort mit 8 oder mehr Zeichen oder eine PIN mit 10 oder mehr Ziffern.
- **2. Papier.** Die Schlüssel liegen auf Papier. Die Wörter werden auf dem Telefon erzeugt, einmal angezeigt und für die Sicherungsprüfung zurückgetippt; danach behält das Telefon nur den öffentlichen Kontoschlüssel (xpub). Dieses Telefon kann nicht ausgeben. Um auszugeben, tippen Sie Ihre Wörter ein, bei ausgeschalteten Funkverbindungen, für eine Zahlung. Siehe [Von Papier senden](#send-paper).
- **3. Offline-Signiergerät.** Die Schlüssel liegen auf einem separaten Offline-Gerät, auf dem ein kompatibles Offline-Signiergerät läuft. Das Telefon behält den xpub. Ausgaben werden auf Ihrem Offline-Gerät signiert. Ein Telefon, das offline bleibt, hält Ihre Wörter vom Internet fern, hat aber keinen sicheren Chip wie ein eigenes Hardware-Wallet. Zahlungen gehen per animiertem QR-Code hin und her.

Stufe 3 ist vorerst abgeschaltet: Release-Builds zeigen die Auswahl ausgegraut und gesperrt mit „Noch nicht verfügbar“. Ihre Dokumentation bleibt in diesem Repository, damit sie zusammen mit ihrem Code geprüft werden kann, siehe [Weitere Dokumentation](#docs).

Die Stufen 2 und 3 laufen auf Android 7.0 und neuer. Stufe 1 hält ausgabefähige Schlüssel auf dem Telefon und braucht daher den stärkeren Schlüsselschutz von Android 11 und neuer. Ältere Versionen haben ihn nicht, und ältere Telefone haben oft keinen sicheren Chip. Auf einem Telefon mit Android 10 oder älter sagt die App das, wenn Sie ein Wallet erstellen oder wiederherstellen: Stufe 1 ist ausgegraut, und Stufe 2 ist schon gewählt. Eine Sicherungsdatei von einem neueren Telefon lässt sich dort trotzdem öffnen, und ihre Wallets der Stufe 2 und die nur beobachteten werden wiederhergestellt; ihre Wallets der Stufe 1 bleiben weg, und jedes davon lässt sich auf Stufe 2 wiederherstellen, indem Sie seine Wörter vom Papier abtippen.

Weiter: [Erste Schritte](#start).

## Erste Schritte {#start}

### Ein Wallet einrichten {#setup}

Die Einrichtung bietet fünf Wege: ein neues Wallet, Wiederherstellen aus Wörtern, Import aus einem anderen Wallet, Wiederherstellen aus einer Sicherungsdatei oder ein Wallet über seinen öffentlichen Schlüssel beobachten. Nichts kann Geld empfangen, bevor die Sicherung nachgewiesen ist. Wählen Sie zuerst die Stufe: [Die drei Kältestufen](#levels). Um ein vorhandenes Wallet zu übernehmen, gehen Sie zu [Wiederherstellen und Importieren](#restore).

### Ihre Wörter {#words}

Die 24 Wörter eines neuen Wallets werden einmal angezeigt, mit der Pfadzeile und einem Siegel. Sie schreiben sie auf Papier. Auf einem echten Telefon blockiert dieser Bildschirm Screenshots. Die BIP 39-Wörter eines neuen Wallets sind immer englisch. Ein neues Wallet kann außerdem ein optionales 25. Wort haben. Schreiben Sie die Pfadzeile unter die Wörter: siehe [Sicherungen](#backups).

### Die Sicherung nachweisen {#prove}

Sie tippen jedes Wort von Ihrem Papier der Reihe nach zurück, bevor sich das Wallet öffnet. Keine Adresse erscheint, bis sie übereinstimmen. Ein falsches Wort oder ein falsches 25. Wort signiert nichts.

Die App sagt auf dem Wörter-Bildschirm eines neuen Wallets und auf dem Bildschirm Wallet sichern, dass das Löschen ihrer Daten oder das Deinstallieren jedes Wallet löscht: siehe [Sicherheitshinweise](#safety).

Weiter: [Empfangen](#receive).

## Empfangen {#receive}

### Start {#home}

Start zeigt das nachgewiesene Guthaben, den Betrag, der gemeldet, aber noch nicht nachgewiesen ist, und Ihre Empfangsadresse als QR-Code. Mit dem Siegel unter dem Code können Sie die Adresse mit der auf Papier vergleichen. Zum Scannen gedrückt halten. Die Begriffe werden in [Guthaben und Verlauf](#history) erklärt. Nach dem Entsperren öffnet die App auf Start.

### Betrag anfordern {#request}

Betrag anfordern legt einen Betrag in den QR-Code, damit der Zahlende ihn nicht eintippen muss, oder zeigt, wenn Beliebigen Betrag empfangen angehakt ist, einen einfachen Adresscode ohne Betrag. Wenn nichts angefordert wird, wählt der Zahlende den Betrag.

### Dem Zahlenden zeigen {#show-payer}

Nachdem Sie einen Betrag angefordert haben, gibt es eine Vollbildansicht, die Sie dem Zahlenden zuwenden: nur der Betrag und der QR-Code, in einem grünen Rahmen mit sanfter Welle. Ihr Guthaben, der Wallet-Name, die Siegel und die Route werden nicht gezeigt. Doppeltippen schließt die Ansicht. Bei einer Anforderung ohne Betrag zeigt sie einen einfachen Adresscode im grünen Rahmen und nichts, was Sie erkennbar macht.

### Die Empfangskarte {#receive-card}

Die gedruckte Empfangskarte zeigt die vollständige Adresse, die Sie einem Zahlenden geben, sodass ihr Adresssiegel vom Papier nachgebildet werden kann. Ihre Print ID und das Seitensiegel tragen nie das Wallet-Siegel. Siehe [Sicherungen](#backups).

### Solange ein Sweep wartet {#home-sweep}

Solange ein Sweep noch nicht bestätigt ist, zeigt Start keine Empfangsadresse, damit niemand, der Sie bezahlt, mit den Coins verknüpft werden kann, die Sie verschoben haben. Siehe [Einen Papierschlüssel sweepen](#sweep).

### Nach einer Wiederherstellung {#home-gap}

Wenn eine Wiederherstellung wegen einer Reihe unbenutzter Adressen Coins übersehen könnte, sagt Start, wie viele Adressen bis zu diesem Punkt noch übrig sind. Siehe [Wiederherstellen und Importieren](#restore).

Weiter: [Senden](#send).

## Senden {#send}

Senden liest `bitcoin:`-Links und QR-Codes (BIP 21): Sie öffnen Senden mit ausgefüllter Adresse und ausgefülltem Betrag. Zahlungen können an PayMail-Handles gehen (nur senden). Welche Coins ausgegeben werden, wird auf jedem Gerät auf dieselbe Weise gewählt (BRC-221, siehe [Verwendete BRC-Standards](#brc)). Outputs von 1 Satoshi werden nie ausgegeben.

### Diese Zahlung prüfen {#check-payment}

Bevor etwas signiert wird, zeigt die Prüfung, wer bezahlt wird, die Gebühr, wohin das Wechselgeld geht und die Gesamtsumme, die das Wallet verlässt. Bevor jede Zahlung hinausgeht, wird die signierte Transaktion Byte für Byte mit dem verglichen, was Sie geprüft haben (Outputs, Beträge, Wechselschlüssel, Gebühr, Coins) und noch einmal auf Skripte, Signaturen und Gebührenobergrenzen geprüft. Prüfen Sie jede Adresse und jeden Betrag, bevor Sie senden: Zahlungen können nicht rückgängig gemacht werden ([Sicherheitshinweise](#safety)).

### Coins und Gebühren {#fees}

Vor jeder Ausgabe wird ein zweiter, unabhängiger Betreiber zu jedem Coin befragt; sagt er, er sei ausgegeben, oder kennt er ihn nicht, wird nichts signiert (es sei denn, Sie haben das Minimum unabhängiger Quellen auf 1 gesetzt; dann braucht ein Coin, zu dem keine zweite Quelle Auskunft geben konnte, Ihren Haken für diese Zahlung). Das Minimum unabhängiger Quellen stellen Sie unter Netzwerk ein ([Netzwerk und Datenschutz](#privacy)). Nur nachgewiesene Coins werden ausgegeben; gemeldete Beträge werden nie ausgegeben ([Guthaben und Verlauf](#history)). Warum ein zweiter Betreiber gefragt wird und was er erfährt, steht in [Was das Telefon prüft und worauf es vertraut](#verifies).

### An meine Wallets senden {#send-own}

Senden kann ein anderes Wallet dieser App aus einer Liste wählen, sodass die Adresse nie durch die Zwischenablage geht. Die Prüfung nennt das Wallet und zeigt sein Siegel.

### Von Papier senden {#send-paper}

Ein Wallet der Stufe 2 kann nicht von selbst ausgeben: Sie tippen Ihre Wörter ein, bei ausgeschalteten Funkverbindungen, für eine Zahlung. Das Telefon leitet den Kontoschlüssel aus dem ab, was Sie getippt haben, und vergleicht ihn mit dem des Wallets. Ausgaben der Stufe 3 werden auf Ihrem Offline-Gerät signiert und gehen per animiertem QR-Code hin und her; jede Signatur wird gegen den Schlüssel geprüft, den das Telefon selbst ableitet, über die Transaktion, die das Telefon gebaut hat (Stufe 3 ist in diesem Release abgeschaltet, siehe [Die drei Kältestufen](#levels)).

### PayMail {#paymail}

PayMail-Senden fragt den Host, wohin gesendet werden soll. PayMail läuft über Tor auf einem eigenen Circuit. Ohne Tor fragt die App zuerst, einmal pro Zahlung, und sagt deutlich, dass der Host und Ihr Netzwerk einander sehen werden. Was ein PayMail-Host erfährt, steht in [Netzwerk und Datenschutz](#privacy), und die verwendeten Standards stehen in [Verwendete BRC-Standards](#brc). Empfangen per PayMail wird nicht unterstützt: SimplySats hat kein Handle.

Weiter: [Guthaben und Verlauf](#history).

## Guthaben und Verlauf {#history}

### Nachgewiesen und Gemeldet {#proven}

Eine Zahlung zählt nur dann als **Nachgewiesen**, wenn ihre Bytes zu ihrer Transaktions-ID hashen und ihr Merkle-Nachweis zur Merkle-Wurzel eines Headers faltet, den das Telefon besitzt. Alles andere ist **Gemeldet**, wird kleiner gezeigt und nie ausgegeben. Siehe [Was das Telefon prüft und worauf es vertraut](#verifies).

### Verlauf {#history-list}

Der Verlauf listet jede Zahlung mit Datum und Betrag auf, markiert als Nachgewiesen oder Gemeldet. Zahlungen aus einem Sweep oder einem Import tragen eine eigene Notiz, zum Beispiel Von Papierschlüssel oder Aus Wallet-Import, Teil 3 von 50. Eine Notiz, die Sie schreiben, wird nie ersetzt. Siehe [Einen Papierschlüssel sweepen](#sweep).

### Offline-Start {#offline-start}

Das zuletzt nachgewiesene Guthaben wird bei jedem Start mit seinem Alter gezeigt, denn jeder Start ist offline ([Netzwerk und Datenschutz](#privacy)). Die Empfangsadresse und der QR-Code funktionieren weiterhin.

Weiter: [Sicherungen](#backups).

## Sicherungen {#backups}

**Die Wörter sind die Sicherung.** Die BIP 39-Wörter (und das 25. Wort, falls Sie eines gewählt haben) stellen jeden Coin wieder her. Keine Funktion darf einen Zustand erzeugen, den die Wörter nicht wiederherstellen können: Es gibt keine Labels, Kontakte, Notizen, Handles oder zusätzlichen Konten, von denen ein Coin abhängen könnte. Unter die Wörter schreiben Sie eine Zeile, die **Pfadzeile**:

```
BIP39  m/44'/0'/0'  P2PKH  gap 20  BSV
```

Mit den Wörtern und dieser Zeile findet jedes BIP 39-Werkzeug, das einen eigenen Pfad annimmt, Ihre Coins. Hinweis: Viele Bitcoin-Wallets (BTC) öffnen standardmäßig ebenfalls `m/44'/0'`. Die Coins dieses Wallets sind BSV. Wie Sie die Wörter verwenden, steht in [Wiederherstellen und Importieren](#restore).

Zusätzliche Kopien, alle optional:

### Das Papiersicherungsblatt {#paper}

Aus der App gedruckt (Sicherungsblatt drucken). Es enthält alles außer den Wörtern: nummerierte leere Felder, um sie von Hand einzutragen, das Wallet-Siegel und den Code, den Pfad, die Anzahl der Wörter, ob ein 25. Wort verwendet wird (nie das Wort selbst) und eine Karte nur zum Beobachten mit dem xpub-QR-Code. Mit der Karte zum Beobachten kann ein Telefon das Wallet beobachten und sein Siegel vergleichen; es kann nicht ausgeben. Unter jedem Siegel nennt ein kleines Label seine Art und was es abdeckt, und am Fuß stehen eine Print ID, die Seitenzahl und ein Seitensiegel. Eine Empfangskarte mit einem Adress-QR-Code kann hinzugefügt werden ([Empfangen](#receive-card)). **Als PDF speichern** schreibt dasselbe Blatt als Datei (jedes Speichern erhält eine neue Print ID und neue Seitensiegel), ohne Wörter und ohne privaten Schlüssel. Das Drucken der Wörter selbst ist eine Option, die eine getippte Bestätigung verlangt. Die App speichert nie eine Seite mit Ihren Wörtern als gewöhnliche PDF-Datei, die jeder öffnen könnte; eine solche Seite wird nur innerhalb der verschlüsselten Sicherungsdatei aufbewahrt. Jede PDF-Datei, die die App speichert, enthält keine Metadaten: kein Datum, kein Gerät, keinen Namen und keine andere identifizierende Angabe. Die Siegel auf der Seite werden in [Der Inkan Checker](#inkan) erklärt.

### Die verschlüsselte Sicherungsdatei {#backup-file}

Mehr > Sicherungsdatei schreibt Ihre Wallets in eine Datei im offenen age-Format, gesperrt mit einem eigenen Sicherungspasswort (12 oder mehr Zeichen oder eine Phrase aus 6 Wörtern, die die App erzeugt). Die App schreibt sie, liest sie zurück und prüft jedes Wallet, bevor sie meldet, dass sie fertig ist. Die Datei enthält auch das Sicherungsblatt jedes Wallets als PDF. **Auch das Entschlüsselungswerkzeug speichern** (standardmäßig angehakt) schreibt über die Ordnerauswahl einen Ordner `simplysats-decrypt` mit dem age-Werkzeug für Windows, Linux und macOS, seiner Lizenz, einer kurzen Anleitung und den Hashes und prüft jede Datei, die es geschrieben hat.

**Sicherungsdatei testen** öffnet eine Datei und zeigt jedes Wallet mit seinem Siegel, ohne etwas zu ändern. Die Einrichtung bietet **Aus Sicherungsdatei wiederherstellen** ([Wiederherstellen und Importieren](#restore)).

Das 25. Wort ist nie in einer Datei oder auf einem gedruckten Blatt.

### Ihre Sicherungsdatei ohne SimplySats öffnen {#open-file}

Die Sicherungsdatei ist eine Standard-age-Datei, sodass Sie SimplySats nie brauchen, um sie zu lesen. Nutzen Sie das mitgelieferte Werkzeug (im Ordner `simplysats-decrypt`, wenn Sie die Auswahl beim Export angehakt gelassen haben; dieselben Dateien liegen im Repository unter `app/src/main/assets/decrypt/`) oder ein beliebiges age-v1-Werkzeug:

```
age -d -o backup.json simplysats-backup-2026-12-01.age
```

Tippen Sie das Sicherungspasswort. Es wird in der Unicode-NFC-Form verwendet, die die meisten Tastaturen schon liefern. Eine Phrase aus 6 Wörtern von der App wird in Kleinbuchstaben mit einem Leerzeichen zwischen den Wörtern getippt, genau wie angezeigt. In `backup.json` sind `words` Ihre BIP 39-Wörter, `has_passphrase` sagt, ob zusätzlich ein 25. Wort gebraucht wird (es steht nie in der Datei), `path` ist `m/44'/0'/0'`, und Einträge nur zum Beobachten enthalten statt der Wörter einen `xpub`. Wallets der Stufe 2 und der Stufe 3 behalten ihre Wörter nie auf dem Telefon, daher enthält die Sicherungsdatei von ihnen nur den öffentlichen Schlüssel, nie die Wörter. Ein Wallet der Stufe 2 kommt als Stufe 2 zurück: Sie geben wie bisher aus, indem Sie die Wörter von Ihrem Papier tippen. Ein Wallet der Stufe 3 kommt nur zum Beobachten zurück: Sie sehen seine Adressen und sein Guthaben, und um auszugeben, koppeln Sie Ihr Offline-Signiergerät erneut, weil die Kopplung nicht in der Sicherung gespeichert ist. Ihre Coins werden in keinem Fall verschoben.

**Warnung: Die entschlüsselte `backup.json` enthält Ihre Wörter. Wer sie liest, kann Ihre Coins ausgeben. Löschen Sie sie, wenn Sie fertig sind, und lassen Sie sie nie in einem Cloud-Ordner liegen.**

Anleitungen je System (Windows, Linux, macOS, einschließlich des Hinweises zum ersten Öffnen unter macOS) stehen im Sicherungsleitfaden des Repositorys ([Weitere Dokumentation](#docs)). Das Format der Sicherungsdatei steht ebenfalls im Repository.

### Die PDF-Blätter in der Datei {#pdf-inside}

Jede Sicherungsdatei enthält auch das Standardblatt jedes Wallets als PDF (ohne Wörter, sodass Sie es von einem Computer aus erneut drucken können), in der optionalen Liste `attachments` von `backup.json`. Um die PDFs als Dateien auszugeben, aus dem Ordner, der `backup.json` enthält:

```
jq -r '.attachments[] | [.name, .data] | @tsv' backup.json | while IFS=$'\t' read -r n d; do printf %s "$d" | base64 -d > "$n"; done
```

Jeder JSON-Betrachter funktioniert ebenfalls: Jeder Eintrag hat einen `name` und seine `data` als Base64. Wenn Sie beim Erstellen der Datei „Ein druckbares Blatt mit den Wörtern einschließen“ angehakt haben, ist auch ein PDF mit `kind: "words"` dabei. **Dieses PDF ist so geheim wie die Wörter: Es zeigt sie, mit dem privaten Schlüssel. Löschen Sie es, wenn Sie fertig sind.**

### Wenn die Daten gelöscht werden {#cleared}

**Das Löschen der Daten der App oder das Deinstallieren der App löscht jedes Wallet und die Entsperrung (die PIN oder das Passwort) vom Telefon.** Auf Android ist das Einstellungen > Apps > SimplySats > Speicher > Daten löschen (oder Speicher löschen) oder Deinstallieren. Nur die Wörter oder eine Sicherungsdatei bringen ein Wallet zurück (bei einem Wallet der Stufe 2 enthält die Datei keine Wörter: Nur das Papier kann ausgeben; ein 25. Wort ist nie in der Datei). Die Cloud-Sicherung von Android und die Übertragung von Telefon zu Telefon übernehmen keine Daten der App, mit Absicht (jede Domäne ist im Manifest ausgeschlossen), sodass ein neues Telefon leer startet und aus den Wörtern oder einer Sicherungsdatei wiederhergestellt wird. Siehe [Wiederherstellen und Importieren](#restore).

Weiter: [Wiederherstellen und Importieren](#restore).

## Wiederherstellen und Importieren {#restore}

### Aus Wörtern wiederherstellen {#restore-words}

Tippen Sie die Wörter eines Wallets, das Sie schon haben, und wählen Sie seine Stufe und die Anzahl der Wörter. Mit den Wörtern und der Pfadzeile kann jedes BIP 39-Werkzeug, das einen eigenen Pfad annimmt, Ihre Coins öffnen: Ihre Wörter, der Pfad `m/44'/0'/0'`, gewöhnliche P2PKH-Adressen, eine Vorausschau von 20 unbenutzten Adressen. SimplySats durchsucht keine anderen Pfade. Die Wörter werden gegen den Schlüssel des Wallets geprüft ([Was das Telefon prüft und worauf es vertraut](#verifies)).

### Aus einer Sicherungsdatei wiederherstellen {#restore-file}

Die Einrichtung bietet Aus Sicherungsdatei wiederherstellen. Wie die Datei erzeugt und geöffnet wird und als was jede Stufe zurückkommt, steht unter [Sicherungen](#backups).

**Das Wiederherstellen einer Datei fügt nur Wallets hinzu.** Es ersetzt oder löscht nie ein Wallet, das schon auf dem Telefon ist. Ein Wallet der Datei, das schon hier ist, wird übersprungen und behält seinen Namen und seine Stufe. Ein anderes Wallet kommt zu Ihren vorhandenen hinzu, bis zu 100 Wallets auf einem Telefon.

Adressbuch und Notizen der Datei kommen zu Ihren hinzu; haben beide denselben Eintrag, bleibt Ihrer. Ein Coin, der in der Datei eingefroren ist, wird auch auf dem Telefon eingefroren, selbst wenn Sie ihn nach dem Erstellen dieser Datei aufgetaut haben. Sie können ihn wieder auftauen. Eine ältere Datei enthält keine Wallets, die Sie später hinzugefügt haben; erstellen Sie deshalb nach jedem neuen Wallet eine neue Sicherungsdatei.

Eine Datei, deren Wallets alle schon auf dem Telefon sind, holt trotzdem ihre eingefrorenen Coins, Notizen und das Adressbuch zurück: nichts ankreuzen und Wiederherstellen drücken. Das geht auch, wenn das Telefon 100 Wallets hat.

### Ein Wallet beobachten {#watch}

SimplySats kann jeden Konto-xpub beobachten. Ein Wallet nur zum Beobachten empfängt und zeigt das Guthaben und kann nicht ausgeben. Das Papierblatt trägt einen xpub-QR-Code, den andere Beobachtungswerkzeuge lesen können ([Sicherungen](#paper)).

### Sicherheit bei der Wiederherstellung {#restore-gap}

Eine Wiederherstellung geht nie mehr als 20 unbenutzte Adressen über die letzte nachgewiesene Zahlung hinaus. Wenn eine Wiederherstellung wegen einer Reihe unbenutzter Adressen Coins übersehen könnte, sagt Start, wie viele Adressen bis zu diesem Punkt noch übrig sind. Eine Wiederherstellung aus Wörtern und eine aus einer Sicherungsdatei fragen zu jeder Adresse zwei Betreiber und nennen jeden Betreiber, der ausgelassen hat, was ein anderer gemeldet hat; ein xpub nur zum Beobachten tut das nicht. Eine Wiederherstellung ist der am wenigsten private Moment: siehe [Netzwerk und Datenschutz](#privacy).

### Aus einem anderen Wallet importieren {#import-cash}

Ihre SimplyCash-Wörter öffnen sich nicht als SimplySats-Wallet, weil der Pfad ein anderer ist. **Aus einem anderen Wallet importieren** verschiebt stattdessen die Coins: Es leitet die alten Schlüssel sowohl nach der Standard-Ableitung als auch nach der Ableitung vor 0.0.80 ab, scannt über Tor, zeigt, was es gefunden hat, und sweept das BSV in Ihr SimplySats-Wallet, standardmäßig als eine Transaktion pro alter Adresse, jede an ihre eigene unbenutzte Empfangsadresse, sodass die alten Adressen auf der Chain nie verknüpft werden (oder in einer Zahlung, wenn Sie das wählen). Der Import ist ein Einweg-Vorgang. Zahlungen aus einem Import tragen eine Notiz wie Aus Wallet-Import, Teil 3 von 50 ([Guthaben und Verlauf](#history)). Die Unterschiede zwischen den beiden Wallets stehen in [Unterschiede zu SimplyCash](#simplycash).

### Electrum-Seeds {#electrum}

Electrum- und ElectrumSV-Seeds als wiederhergestelltes Wallet: erkannt und erklärt, nicht geöffnet (der Import aus einem anderen Wallet überträgt ihre Coins hierher). Andere Adresstypen oder Pfade, zum Beispiel BIP 84, funktionieren ebenfalls nicht.

Weiter: [Einen Papierschlüssel sweepen](#sweep).

## Einen Papierschlüssel sweepen {#sweep}

Sweep verschiebt die Coins eines alten Papierschlüssels in dieses Wallet. Ein Sweep liest WIF-Schlüssel (komprimiert oder nicht) und BIP 38-Schlüssel (beide Arten), aus jedem Wallet, nur nachgewiesene Coins. Er zeigt, was gefunden wurde, was aufgelistet, aber nicht gesweept wird, und die Gebühr, und lässt Sie Getrennt halten oder Eine Zahlung wählen. Er warnt, wenn der Papierschlüssel in ein Telefon getippt wurde, das online ist.

Bei gewähltem Getrennt halten wird jede alte Adresse in einer eigenen Transaktion gesweept. Die Prüfung listet die Gebühr beider Optionen auf, dann jede Transaktion mit ihrem Betrag, ihrer Gebühr und der frischen Adresse und dem Siegel, an die sie zahlt. Nichts auf der Chain verknüpft die alten Adressen miteinander.

Wenn nur einige Transaktionen eines Sweeps hinausgegangen sind, sagt die App, wie viele, und warum jede der anderen nicht. Erneut senden wird nur angeboten, wo es helfen kann. Das Papier oder die Wörter bleiben sicher, bis jede Transaktion abgeschlossen ist.

Solange ein Sweep noch nicht bestätigt ist, zeigt Start keine Empfangsadresse ([Empfangen](#home-sweep)). Die Zahlungen tragen im Verlauf eine automatische Notiz, zum Beispiel Von Papierschlüssel ([Guthaben und Verlauf](#history)). Sweeps verwenden eigene Circuits ([Netzwerk und Datenschutz](#privacy)).

Weiter: [Netzwerk und Datenschutz](#privacy).

## Netzwerk und Datenschutz {#privacy}

### Wie sich das Telefon verbindet {#connects}

- **Bei jedem Start offline.** Jeder Start ist offline: kein Tor, überhaupt kein Netzwerk. Das zuletzt nachgewiesene Guthaben wird mit seinem Alter gezeigt, und die Empfangsadresse und der QR-Code funktionieren weiterhin. Alles, was das Netzwerk braucht, fragt zuerst „Online gehen?“. Online bleibt es, bis Sie die App schließen.
- **Standardmäßig Tor.** Tor (Arti, der Rust-Client des Tor Project) ist in die App eingebaut. „Ohne Tor verbinden“ gibt es für den Fall, dass Sie es brauchen: bei jedem Start aus, nie gespeichert, hinter einer klaren Warnung, mit einem Banner auf jedem Bildschirm, solange es an ist.
- **Der xpub verlässt das Telefon nie.** Abfragen gehen Adresse für Adresse, als ElectrumX-Skript-Hashes, nie als ein einziger Aufruf „hier ist mein Wallet“.
- **Verteilung.** Jede Adresse wird per Schlüssel-Hash einem Betreiber zugewiesen, sodass im normalen Gebrauch kein einzelner Betreiber das ganze Wallet sieht. Der Anteil jedes Betreibers wird in kleine Stapel geschnitten, jeder auf einem eigenen Tor-Circuit. Broadcasts, Header-Downloads, Sweeps und PayMail verwenden eigene Circuits.
- **Block-Explorer: aus, und nur Tor Browser.** Bei einer Zahlung können Sie immer **Vollständige ID kopieren**: Die ganze Transaktions-ID geht in die Zwischenablage, als privat markiert, und verschwindet nach etwa zwei Minuten wieder daraus. **Im Explorer öffnen** ist aus, bis Sie im Menü Ihren eigenen Explorer einstellen (**Block-Explorer**: eine Adresse wie `https://whatsonchain.com/tx/` (die App fügt die Transaktions-ID hinzu), `https://` oder `http://` für eine `.onion`-Adresse). Es übergibt die Seite dann an den Tor Browser und an keinen anderen Browser, weil das eigene Tor der App die Seite einer anderen App nicht tragen kann. Ist der Tor Browser nicht installiert, öffnet sich nichts und die Adresse wird zum Kopieren angezeigt. Der Explorer erfährt, welche Transaktion Sie angesehen haben und dass sie Sie interessiert; er kann mehrere Abfragen in einer Tor-Browser-Sitzung verknüpfen (nutzen Sie zwischen den Abfragen „Neue Identität“), und eine Abfrage kurz nach einer Zahlung legt nahe, dass Sie sie gesendet oder empfangen haben. Bevor die App den Link übergibt, prüft sie, ob der installierte Tor Browser mit dem Zertifikat des Tor Projects signiert ist (in der App festgelegt). Lässt sich das nicht bestätigen, öffnet sich nichts und die Adresse wird zum Kopieren angezeigt. Nichts kontaktiert einen Explorer, wenn Sie es nicht eingeschaltet und getippt haben.
- **Keine Logs, die zählen.** Logs enthalten keinen Schlüssel, kein Wort, keine Adresse und keinen Betrag. Eine Transaktions-ID wird auf 8 Zeichen gekürzt, und Fehlertexte bleiben so, wie das System sie liefert.

Auf dem Bildschirm Netzwerk wählen Sie, wie viele unabhängige Quellen Ihre Coins prüfen müssen. Mit öffentlichen ElectrumX-Servern wird über Tor mit dem Protokoll 1.4 gesprochen.

### Was jede Partei erfährt {#learns}

- **Ein Abfragebetreiber, im normalen Gebrauch.** Erfährt: die ihm zugewiesenen Adressen (bei den zwei eingebauten Betreibern etwa die Hälfte), in festen Stapeln von bis zu 4 pro Runde eines Durchgangs, und wann sie abgefragt wurden. Erfährt nicht: Ihre IP-Adresse, den xpub. Wie SimplySats die Lücke schließt: Jede Anfrage geht über Tor, sodass der Betreiber eine Exit-Adresse sieht, nicht Ihre. Adressen werden einzeln als Skript-Hashes abgefragt, nie als Wallet. Ein Schlüssel-Hash teilt sie zwischen den Betreibern auf, und jeder Stapel nutzt einen eigenen Circuit mit Pausen zwischen den Stapeln. Das Timing kann trotzdem darauf hindeuten, dass Stapel zusammengehören; die Pausen verringern das, beseitigen es aber nicht. Eine Transaktion wird einmal abgerufen, bei der ersten Gruppe, die sie aufgeführt hat, sodass ein Betreiber sehen kann, dass zwei seiner Gruppen zu einem Wallet gehören. Kann ein Betreiber eine Transaktion nicht liefern, wird der andere Betreiber danach gefragt und erfährt ihre ID.
- **Dasselbe, bei einer Wiederherstellung aus Wörtern oder aus einer Sicherungsdatei.** Erfährt: jede Adresse des Wallets (Wiederherstellung aus Wörtern und aus einer Sicherungsdatei fragen zu jeder Adresse zwei Betreiber; ein xpub nur zum Beobachten tut das nicht). Erfährt nicht: Ihre IP-Adresse, den xpub. Wie SimplySats die Lücke schließt: Dieselben Tor-Circuits und Stapel. Zwei Betreiber zu fragen ist Absicht: Ein lügender Betreiber kann keine Coins verbergen. Der Preis ist, dass jeder der beiden die Adressen sieht, daher ist eine Wiederherstellung der am wenigsten private Moment. Die Wörter bleiben auf dem Telefon.
- **Der zweite Betreiber, vor einer Ausgabe.** Erfährt: die Adressen der Coins, die ausgegeben werden sollen. Erfährt nicht: Ihre IP-Adresse, den xpub. Wie SimplySats die Lücke schließt: Gefragt werden nur die Coins, die ausgegeben werden, auf einem eigenen Circuit. Diese Prüfung verhindert, dass ein einzelner Betreiber Ihnen einen falschen Coin unterschiebt.
- **Eine Header-Quelle.** Erfährt: dass jemand Header herunterlädt. Erfährt nicht: Ihre Adressen. Wie SimplySats die Lücke schließt: Header sind öffentliche Daten und tragen keine Adresse. Die Anfrage läuft auf einem eigenen Tor-Circuit, und Header werden nur nach der Regel der meisten Arbeit akzeptiert, sodass eine Quelle keine Header ohne echten Proof of Work unterschieben kann. Ein Block echter Arbeit von der ersten Quelle genügt, um die Chain zu verlängern, daher lohnt es sich, bei einer großen Zahlung mehrere Blöcke abzuwarten.
- **Die Broadcast-Server.** Erfährt: eine Transaktion. Erfährt nicht: Ihre IP-Adresse. Wie SimplySats die Lücke schließt: Der Broadcast nutzt einen frischen Tor-Circuit, getrennt von den Abfragen, sodass ein Server die Transaktion nicht über den Circuit mit den Abfragen verknüpfen kann. Die Broadcast-Server sind die Abfragebetreiber; ein Betreiber, der auch Ihre Abfragen beantwortet hat, sieht daher, welche seiner Adressen in der Transaktion stehen, und kann durch das Timing raten. Die Transaktion selbst ist von Natur aus öffentlich.
- **Ein PayMail-Host.** Erfährt: den Betrag, die Zahlung, den Namen seines eigenen Nutzers. Erfährt nicht: Ihre IP-Adresse, Ihre anderen Adressen. Wie SimplySats die Lücke schließt: PayMail läuft über Tor auf einem eigenen Circuit. Ohne Tor fragt die App zuerst, einmal pro Zahlung, und sagt deutlich, dass der Host und Ihr Netzwerk einander sehen werden.
- **Ihre Relay-Bridge, wenn Sie eine hinzufügen.** Erfährt: die Transaktionen, die Sie senden. Erfährt nicht: Ihre Adressen. Wie SimplySats die Lücke schließt: Aus, solange Sie sie nicht hinzufügen. Sie läuft wie jeder andere Server über Tor. Ihre eigene Bridge ist der einzige Weg, auf dem ein Server Ihrer Wahl Ihre Sendungen sieht.
- **Ihr Telefonnetz oder WLAN.** Erfährt: dass das Telefon Tor nutzt. Erfährt nicht: sonst nichts. Wie SimplySats die Lücke schließt: Tor verbirgt, welche Server und was gefragt wird. „Ohne Tor verbinden“ ist bei jedem Start aus, wird nie gespeichert und zeigt ein Banner auf jedem Bildschirm, solange es an ist.
- **Wir.** Erfährt: nichts. Es gibt keinen Server von uns. Wie SimplySats die Lücke schließt: Es gibt kein Konto, keine Analyse und keine Update-Prüfung. Die Schaltfläche Info übergibt nur den Link zu den Releases an Ihren Browser, nachdem sie gefragt hat; die App selbst sendet nichts. Logs enthalten keinen Schlüssel, kein Wort, keine Adresse und keinen Betrag.

Die Einzelheiten zu Abfragen, Verteilung und Circuits stehen in der Referenz des Repositorys ([Weitere Dokumentation](#docs)). Was das Telefon selbst prüft: [Was das Telefon prüft und worauf es vertraut](#verifies).

Weiter: [Was das Telefon prüft und worauf es vertraut](#verifies).

## Was das Telefon prüft und worauf es vertraut {#verifies}

### Auf dem Telefon geprüft {#verified}

- **Block-Header.** Die App liefert einen Checkpoint und eine Leiter von Hashes ab dem Genesis-Block mit und prüft jeden neuen Header auf Proof of Work, Verkettung, die Schwierigkeitsregel und die Zeitregeln. Die Chain mit der meisten Arbeit gewinnt. Ein Server kann Header anbieten, und jeder Header muss echten Proof of Work tragen, aber ein Header von einer Quelle wird sofort übernommen: Das Telefon wartet weder auf eine zweite Quelle noch auf Blöcke darauf. Warten Sie bei einem großen Betrag auf mehrere weitere Blöcke, bevor Sie sich darauf verlassen.
- **Jede Einzahlung.** Eine Zahlung zählt nur dann als **Nachgewiesen**, wenn ihre Bytes zu ihrer Transaktions-ID hashen und ihr Merkle-Nachweis zur Merkle-Wurzel eines Headers faltet, den das Telefon besitzt. Alles andere ist **Gemeldet**, wird kleiner gezeigt und nie ausgegeben. ([Guthaben und Verlauf](#history))
- **Jede Zahlung, die Sie machen**, bevor sie hinausgeht: Die signierte Transaktion wird Byte für Byte mit dem verglichen, was Sie geprüft haben (Outputs, Beträge, Wechselschlüssel, Gebühr, Coins), und noch einmal auf Skripte, Signaturen und Gebührenobergrenzen geprüft. ([Senden](#check-payment))
- **Signaturen der Stufe 3** (Stufe 3 ist in diesem Release abgeschaltet). Jede Signatur des Offline-Signiergeräts wird gegen den Schlüssel geprüft, den das Telefon selbst ableitet, über die Transaktion, die das Telefon gebaut hat.
- **Die Wörter, die Sie tippen.** Bei der Sicherungsprüfung, bei der Wiederherstellung und bei jeder Ausgabe von Papier leitet das Telefon den Kontoschlüssel aus dem ab, was Sie getippt haben, und vergleicht ihn mit dem des Wallets. Ein falsches Wort oder ein falsches 25. Wort signiert nichts. ([Die Sicherung nachweisen](#prove))

### Worauf vertraut wird und wie das Vertrauen begrenzt ist {#trusted}

- **Dass ein Coin noch nicht ausgegeben ist.** Das kann niemand beweisen. Vor jeder Ausgabe wird ein zweiter, unabhängiger Betreiber zu jedem Coin befragt; sagt er, er sei ausgegeben, oder kennt er ihn nicht, wird nichts signiert (es sei denn, Sie haben das Minimum unabhängiger Quellen auf 1 gesetzt; dann braucht ein Coin, zu dem keine zweite Quelle Auskunft geben konnte, Ihren Haken für diese Zahlung).
- **Dass keine Einzahlung verborgen wurde.** Ein Server kann eine Zahlung auslassen. Eine Wiederherstellung aus Wörtern und eine aus einer Sicherungsdatei fragen zu jeder Adresse zwei Betreiber und nennen jeden Betreiber, der ausgelassen hat, was ein anderer gemeldet hat; ein xpub nur zum Beobachten tut das nicht.
- **Die Diskretion der Server.** Ein Server erfährt, zu welchen Adressen er befragt wird. Siehe [Netzwerk und Datenschutz](#learns).

Die vollständige Liste dessen, wogegen die App sich schützt und wogegen nicht, steht im Sicherheitsmodell des Repository-Leitfadens ([Weitere Dokumentation](#docs)).

### Eine andere App über dem Bildschirm {#overlay}

Manche Apps können über andere Apps zeichnen, und eine feindliche könnte versuchen, Sie etwas anderes antippen zu lassen, als Sie sehen. SimplySats ignoriert jede Berührung, die ankommt, während ein anderes Fenster es verdeckt, und sagt das auch: „Eine andere App zeichnet über SimplySats. Schließen Sie sie, um fortzufahren.“ Ab Android 12 bittet es außerdem das Telefon, die Überlagerungsfenster anderer Apps zu verbergen, solange SimplySats offen ist (die normale Berechtigung HIDE_OVERLAY_WINDOWS, ohne Nachfrage); Bildschirmdimmer, Blaulichtfilter und Chat-Blasen verschwinden dann, solange Sie es benutzen, und kehren zurück, wenn Sie es verlassen. Bedienungshilfen sind keine Überlagerungen und bleiben unberührt. Unter Android 7 bis 11, wo Überlagerungen nicht verborgen werden können, lässt eine Bildschirmdimmer- oder Blaulichtfilter-App SimplySats Berührungen ignorieren, bis diese App ausgeschaltet ist.

### Scannen, Kopieren und die Empfangssperre {#scanning}

- **Licht.** Scan-Bildschirme auf einem Telefon mit Blitz haben eine Licht-Schaltfläche, um einen Code im Dunkeln zu lesen. Sie geht aus, wenn Sie den Bildschirm verlassen, wenn die App in den Hintergrund geht und wenn sie sich sperrt.
- **Tempo.** Die Kameragröße richtet sich nach dem größten Code, den ein Bildschirm empfangen kann. Animierte Scans und Scans auf der Startseite beginnen klein und gehen eine Stufe höher, wenn nichts gelesen wird; angefordert werden gleichmäßige 30 Bilder pro Sekunde. Ein Bild, das sich nicht lesen lässt, wird noch einmal um 90 Grad gedreht versucht, und jeder Code, den die App zeigt, wird zuerst mit dem eigenen Leser des Scanners geprüft und neu gezeichnet, wenn er sich nicht lesen ließe.
- **Energiesparmodus.** Der Energiesparmodus verlangsamt die Kamera: Schalten Sie ihn beim Scannen eines bewegten Codes aus. Ist er an, zeigen die Scan- und Code-Bildschirme einen einzeiligen Hinweis mit einer Schaltfläche, die die Energiespareinstellungen des Telefons öffnet.
- **Siegel.** Ein Adress-Siegel wird neben einer Adresse mindestens 48 dp hoch gezeichnet und bei der Prüfung einer Zahlung oder eines Sweeps 96 dp hoch, damit es mit dem Papier verglichen werden kann.
- **Zwischenablage.** Alles, was die App kopiert (eine Adresse, ein xpub, eine Transaktions-ID, ein Link), wird als privat markiert und verschwindet nach etwa zwei Minuten aus der Zwischenablage.
- **Empfangssperre.** Solange die Prüfung einer Wiederherstellung oder eines Imports nicht abgeschlossen ist (laufend, abgebrochen, fehlgeschlagen oder verschoben), wird keine Empfangsadresse angezeigt: nicht auf Start, nicht in der Empfangsliste, nicht auf einem Sicherungs- oder Druckblatt und nicht als Ziel eines Sweeps oder eines eigenen Wallets. **Erneut prüfen** auf Start startet die Prüfung noch einmal.

## Der Inkan Checker {#inkan}

Der Inkan Checker ist ein Live-Siegelprüfer für Siegel des offenen Inkan-Siegelstandards (BRC-145): jede Art und die Seitensiegel von Papierseiten. Tippen Sie eine Art und einige Daten oder eine Print ID und eine Seitenzahl und sehen Sie das Siegel und den Code beim Tippen, um sie mit einem Siegel auf Papier oder auf einem anderen Bildschirm zu vergleichen.

Die App zeichnet die Siegel für Wallet, Adresse und Release mit dem Inkan-Standard, und jeder Inkan-Checker kann die Siegel verifizieren, die SimplySats zeichnet. Der Checker in dieser App und der Inkan-Web-Verifizierer leisten dasselbe. Eine eigenständige Inkan-Checker-App, um Siegel ohne Wallet zu prüfen, ist für das Inkan-Repository unter <https://github.com/RexStarBSV/Inkan> geplant. Sie ist noch nicht verfügbar.

Das Release-Siegel dieser App wird in [Installieren, prüfen und aktualisieren](#install) verglichen. Gedruckte Siegel: [Sicherungen](#paper).

## Sicherheitshinweise {#safety}

- **Das Löschen der Daten der App oder das Deinstallieren der App löscht jedes Wallet und die Entsperrung vom Telefon.** Nur Ihre Wörter oder eine Sicherungsdatei bringen ein Wallet zurück. Siehe [Wenn die Daten gelöscht werden](#cleared).
- Niemand aus diesem Projekt wird Sie je nach Ihren Wiederherstellungswörtern, Ihren Schlüsseln oder Ihrer PIN fragen.
- Verlorene Wörter kann niemand wiederherstellen, und Zahlungen können nicht rückgängig gemacht werden. Prüfen Sie jede Adresse und jeden Betrag, bevor Sie senden, bewahren Sie die Papiersicherung sicher auf und testen Sie Ihre Wiederherstellung mit einem kleinen Betrag, bevor Sie sich darauf verlassen.
- Bei der Entsperrung wartet jeder falsche Versuch mit Ihrer PIN oder Ihrem Passwort länger als der vorige.
- Eine entschlüsselte `backup.json` und ein PDF mit den Wörtern sind so geheim wie die Wörter: Löschen Sie sie, wenn Sie fertig sind ([Ihre Sicherungsdatei öffnen](#open-file)).
- Tippen Sie einen Papierschlüssel nur auf einem Telefon, dem Sie vertrauen: Der Sweep warnt, wenn er in ein Telefon getippt wurde, das online ist ([Einen Papierschlüssel sweepen](#sweep)).
- Die App warnt und weigert sich, Wallets zu erstellen, Wörter oder Schlüssel anzunehmen oder auszugeben, wenn sie merkt, dass sie in einem Cloner oder einer App für virtuelle Räume läuft (ein vorhandenes Wallet kann weiterhin angezeigt, gesichert und gelöscht werden); in einem anderen Nutzerbereich (ein zweiter Nutzer, ein Arbeitsprofil, Secure Folder) sagt sie es nur und verweigert nichts.
- Was die App sammelt, steht in der Datenschutzerklärung des Repositorys: nichts.

Dazu: [Keine Gewährleistung und Ihre Verantwortung](#warranty) und [Ein Sicherheitsproblem melden](#security-report).

## Installieren, prüfen und aktualisieren {#install}

SimplySats ist eine Android-App (Android 7.0 oder neuer; Stufe 1 braucht Android 11 oder neuer). Sie wird auf der Release-Seite des Repositorys (https://github.com/RexStarBSV/SimplySats/releases) veröffentlicht als `simplysats-universal.apk` (Telefone: eine Datei für arm64-v8a und armeabi-v7a) und `simplysats-emulator-x86_64.apk` (**nur für Emulatoren, nicht für Telefone**). Die Seite listet den SHA-256 jeder APK auf und trägt ihr **Release-Siegel** aus dem offenen Inkan-Siegelstandard (BRC-145).

### Vor der Installation {#before-install}

Vor der Installation, auf einem Computer:

1. Laden Sie `simplysats-universal.apk` herunter. Verwenden Sie die x86_64-Datei nur in einem Emulator.
2. Berechnen Sie ihren SHA-256 und vergleichen Sie ihn mit der Release-Seite:
   - Linux: `sha256sum <file>.apk`
   - macOS: `shasum -a 256 <file>.apk`
   - Windows: `certutil -hashfile <file>.apk SHA256`
3. Vergleichen Sie den vollständigen `ik1`-Code des Release-Siegels (`ik1` und 64 weitere Hex-Ziffern). Das Release trägt eine Sidecar-Datei (`<apk>.inkan.json`) und das Siegelbild (`<apk>.inkan.png`). Das Siegel wird aus dem SHA-256 der APK berechnet. Das Bild und der kürzere `short_code` in der Sidecar-Datei sind Labels, um eine Datei wiederzuerkennen, nie eine Prüfung: Sie enthalten wenige Bits, und wer eine veränderte Datei durch Probieren anpassen kann, könnte eine erzeugen, die passt. Der SHA-256 (Schritt 2) und der vollständige Code sind die eigentliche Prüfung. Ein Inkan-Verifizierer berechnet das Siegel aus der heruntergeladenen Datei neu: Der [Web-Verifizierer](https://rexstarbsv.github.io/Inkan/web/inkan-verify.html) läuft in einem Browser und braucht kein Konto (siehe [Der Inkan Checker](#inkan)).
4. Prüfen Sie das Signaturzertifikat: Führen Sie `apksigner verify --print-certs simplysats-universal.apk` aus (`apksigner` liegt im Ordner build-tools des Android SDK, der meist nicht im PATH ist). Die Zeile `Signer #1 certificate SHA-256 digest` muss der Zeile in `releases/signing-certificate.sha256.txt` in diesem Repository beim Tag des Releases entsprechen. Diese Datei ist der eine Wert, der getrennt von der Release-Seite aufbewahrt wird und sich von einem Release zum nächsten nicht ändert, sodass jemand, der die Dateien auf der Release-Seite ersetzen kann, ihn nicht auch ändern kann. Enthält die Datei noch keinen Wert, wurde noch kein Release mit dem Schlüssel signiert.

Niemand aus diesem Projekt wird Sie je nach Ihren Wiederherstellungswörtern, Ihren Schlüsseln oder Ihrer PIN fragen.

Eine App-Sperre (PIN oder Passwort) gilt für jedes Wallet auf dem Telefon. Das optionale 25. Wort eines Wallets und das Passwort jeder Sicherungsdatei sind eigene, getrennte Geheimnisse.

Die Sperre: eine Regel für jedes Wallet, auch nur beobachtete: eine PIN mit 10 oder mehr Ziffern oder ein Passwort mit 8 oder mehr Zeichen. Eine kürzere Sperre aus einer älteren Version öffnet die App noch, dann verlangt die App eine neue, bevor es weitergeht (die Wallet-Daten bleiben unberührt). Falsche PIN oder falsches Passwort: Die ersten 4 Versuche sind frei, dann verdoppelt sich die Wartezeit von 1 Sekunde bis zu 5 Minuten. Nie wird etwas gelöscht. Die ganze Tabelle steht im Sicherheitsmodell des Repository-Leitfadens ([Weitere Dokumentation](#docs)).

Die App sperrt sich auch selbst, wenn sie entsperrt vorn steht und 5 Minuten lang keine Berührung und kein Tastendruck kommt. Menü > Automatisch sperren stellt 1, 2, 5, 10 oder 15 Minuten ein; „nie“ gibt es nicht. Ein bewegter QR-Code oder ein laufender Scan zählt nicht als Benutzung, und eine Zahlung, die gerade gesendet wird, oder eine Sicherungsdatei, die gerade geschrieben wird, wird vor der Sperre noch abgeschlossen, höchstens 5 weitere Minuten.

### Nach der Installation {#after-install}

Nach der Installation zeigt Mehr > Info und Lizenzen den Paketnamen (er muss `io.github.rexstarbsv.simplysats` lauten; die App-Info von Android zeigt ihn nicht), den Versionsnamen und -code, den SHA-256 der installierten App-Datei, ihren Siegelcode und ihr Siegel, den SHA-256 des Signaturzertifikats und den Quell-Commit. Eine manipulierte App oder eine Kopie davon kann über sich selbst lügen, daher ist die starke Prüfung die auf dem Computer, vor der Installation. Die App warnt außerdem und weigert sich, Wallets zu erstellen, Wörter oder Schlüssel anzunehmen oder auszugeben, wenn sie merkt, dass sie in einem Cloner oder einer App für virtuelle Räume läuft (ein vorhandenes Wallet kann weiterhin angezeigt, gesichert und gelöscht werden); in einem anderen Nutzerbereich (ein zweiter Nutzer, ein Arbeitsprofil, Secure Folder) sagt sie es nur und verweigert nichts. Ein Fälscher mit einem anderen Paketnamen ist von innen nicht zu erkennen (die App bittet nicht um die Berechtigung, andere Apps aufzulisten), sodass ihn nur die obigen Prüfungen erfassen.

Berechtigungen: `INTERNET` (wird erst benutzt, nachdem Sie online gegangen sind), `CAMERA` (QR-Codes scannen), `ACCESS_NETWORK_STATE` (eine normale Berechtigung: Sie lässt die App das Telefon fragen, ob irgendein Netzwerk verbunden ist, um „kein Netzwerk“ von „Tor ist blockiert“ zu unterscheiden; sie liest nichts anderes und sendet nichts), die biometrischen Berechtigungen der Fingerabdruck-Bibliothek und `io.github.rexstarbsv.simplysats.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (eine Signaturberechtigung der Bibliothek androidx.core, die die eigenen Receiver der App schützt). Außerdem nutzt die App die normale Berechtigung `HIDE_OVERLAY_WINDOWS` (ohne Nachfrage): Ab Android 12 bittet sie das Telefon, die Überlagerungsfenster anderer Apps auszublenden, solange SimplySats geöffnet ist. Zusätzlich fragt die App nur nach den zwei Paketnamen des Tor Browsers (eine Paketabfrage, keine Berechtigung), um zu erkennen, ob der Tor Browser installiert ist; andere Apps kann sie nicht sehen. Der Release-Build schlägt bei jeder anderen Berechtigung fehl.

### Aktualisieren {#updating}

Sie nutzen bereits eine frühere Version? Installieren Sie die neue APK ÜBER die alte App und tippen Sie auf Aktualisieren. Deinstallieren Sie die App NICHT zuerst und löschen Sie NICHT ihre Daten: Beides löscht jedes Wallet auf dem Telefon, und nur Ihre Wiederherstellungswörter bringen sie zurück ([Sicherheitshinweise](#safety)). Wenn eine neue Beta erscheint, finden Sie sie unter Mehr > Info und Lizenzen oder in den Releases des Repositorys. Die Version, der Quell-Commit, der SHA-256 des Signaturzertifikats und die Siegelcodes (`ik1`) eines Releases stehen auf seiner GitHub-Release-Seite und, mit dem folgenden Release, in `releases/<version>/`. Ein getaggter Baum kann seine eigenen Hashes nicht enthalten.

Das Siegelbild und der kurze Code sind nur Labels; der SHA-256 und der vollständige Code sind die Prüfung. Die Aufzeichnungen jedes Releases (Siegeldateien, `SHA256SUMS`, Zertifikat-Fingerabdruck) liegen im Ordner `releases/` des Repositorys.

### Builds {#builds}

Der Build ist reproduzierbar: Keine Build-Zeit gelangt in die APK, Abhängigkeiten sind festgelegt, und zwei saubere Builds desselben Commits ergeben dieselbe unsignierte APK. Die Tor-Bibliothek ist in die App eingebaut, und ein Build ohne vollständige Tor-Bibliothek schlägt fehl; er erzeugt nie eine App, die ohne Tor läuft. Die Build-Schritte stehen im Repository (https://github.com/RexStarBSV/SimplySats). `gold/` enthält eingefrorene Testvektoren, die jeder Build ausführt, und `gold/FORMAT-LEDGER.md` listet jedes Format auf, das das Telefon schreibt. Eine Formatversion wird nie neu definiert; eine Änderung ist eine neue Version, und jedes Release muss weiterhin jede alte öffnen. Die Konstanten der Wiederherstellung (`m/44'/0'/0'`, Chains 0 und 1, P2PKH, komprimierte Schlüssel, Adressversion `0x00`, Gap-Limit 20) können nie geändert werden.

## Zusammenarbeit mit anderen Wallets {#interop}

Was bekanntermaßen funktioniert, jeweils mit der Stelle, wo es beschrieben ist. Nichts hier nennt ein bestimmtes Wallet als fähig, SimplySats-Wörter zu öffnen: Das wird erst nach einem praktischen Test behauptet.

- **Jedes BIP 39-Werkzeug, das einen eigenen Pfad annimmt.** Ihre Wörter, der Pfad `m/44'/0'/0'`, gewöhnliche P2PKH-Adressen, eine Vorausschau von 20 unbenutzten Adressen. SimplySats durchsucht keine anderen Pfade. Siehe [Wiederherstellen und Importieren](#restore-words).
- **SimplyCash, in eine Richtung.** Seine Coins wandern in ein SimplySats-Wallet, wobei beide seiner Ableitungen gescannt werden. Siehe [Aus einem anderen Wallet importieren](#import-cash).
- **Electrum- und ElectrumSV-Wörter, in eine Richtung.** Wörter der Standardart (Electrum 2 und neuer, ElectrumSV), mit ihrer Seed-Erweiterung, falls sie eine haben, und die alten Electrum-1.x-Wörter werden von Mehr > Aus einem anderen Wallet importieren gelesen, und ihre Coins werden in ein SimplySats-Wallet gesweept. Segwit- und Zwei-Faktor-Electrum-Wörter werden nicht gelesen. Eine Phrase, die zu zwei Arten von Wallets passt, wird auf beide Weisen nachgeschlagen, und Sie wählen. Siehe [Aus einem anderen Wallet importieren](#import-cash).
- **Andere BIP-39-Wallets, in eine Richtung.** Ihre Wörter bei `m/44'/0'/0'`, `m/44'/236'/0'`, `m/44'/145'/0'` oder einem Pfad, den Sie tippen, auf dieselbe Weise gesweept.
- **Papierschlüssel aus jedem Wallet.** Ein Sweep liest WIF-Schlüssel (komprimiert oder nicht) und BIP 38-Schlüssel (beide Arten). Siehe [Einen Papierschlüssel sweepen](#sweep).
- **PayMail, nur Senden.** Zahlungsziele (BRC-28) und BEEF-Zahlungen (BRC-70), am 2026-12-06 gegen vier öffentliche Hosts geprüft, ohne dass eine Zahlung gesendet wurde (siehe [Verwendete BRC-Standards](#brc)). Empfangen per PayMail wird nicht unterstützt. Siehe [Senden](#paymail).
- **`bitcoin:`-Links und QR-Codes (BIP 21).** Sie öffnen Senden mit ausgefüllter Adresse und ausgefülltem Betrag. Siehe [Senden](#send).
- **Ein Offline-Signiergerät.** Jedes Offline-Signiergerät, das das Wire-Format für Cold-Signer spricht, übertragen per animiertem QR-Code (BRC-225). Stufe 3 ist in Release-Builds abgeschaltet. Siehe [Die drei Kältestufen](#levels).
- **Nur beobachten.** Das Papierblatt trägt einen xpub-QR-Code, den andere Beobachtungswerkzeuge lesen können, und SimplySats kann jeden Konto-xpub beobachten. Siehe [Sicherungen](#paper) und [Ein Wallet beobachten](#watch).
- **Öffentliche ElectrumX-Server.** Protokoll 1.4, über Tor. Siehe [Netzwerk und Datenschutz](#privacy).
- **Inkan-Siegel (BRC-145).** Jeder Inkan-Checker kann die Siegel verifizieren, die SimplySats zeichnet. Siehe [Der Inkan Checker](#inkan).

Bekanntermaßen nicht funktionierend:

- Electrum- und ElectrumSV-Seeds als wiederhergestelltes Wallet: erkannt und erklärt, nicht geöffnet (der Import aus einem anderen Wallet überträgt ihre Coins hierher; siehe [Electrum-Seeds](#electrum)).
- BRC-100-Apps.
- Andere Adresstypen oder Pfade, zum Beispiel BIP 84.
- Empfangen per PayMail.
- Atomic BEEF (BRC-95).

## Verwendete BRC-Standards {#brc}

Ein BRC ist ein Bitcoin Request for Comments: die offenen Spezifikationen des BSV-Ökosystems, gepflegt im [BRCs-Repository](https://github.com/bsv-blockchain/BRCs). Die Status spiegeln den Code dieser Version wider.

Beim Status bedeutet AUTHORED, dass der Autor dieses Wallets den Standard geschrieben hat; IMPLEMENTED und PARTIAL sagen, wie viel davon der Code leistet.

- **BRC-10: Merkle proof standardised format.** Nutzt die Form des Nachweises (Index, Geschwisterknoten, Ziel), um eine Zahlung gegen einen Block-Header zu prüfen; der Nachweis wird aus dem Merkle-Zweig gebaut, den ein Electrum-Server sendet, und das BRC-10-JSON eines Indexers wird nicht gelesen. Status: PARTIAL: nur die Form des Nachweises und die Prüfung. Wo: `core/.../Tsc.kt`.
- **BRC-28: Paymail Payment Destinations.** Fragt einen PayMail-Host, wohin gesendet werden soll, für PayMail-Senden; ein Host mit nur dem einfachen Ziel wird nur an eine einfache Adresse bezahlt. Status: PARTIAL: nur Senderseite; eine einmalige, nur lesende Live-Sonde über Tor erreichte vier öffentliche Hosts (siehe unten), keine Zahlung gesendet. Wo: `core/.../paymail/PayMail.kt`.
- **BRC-62: Background Evaluation Extended Format (BEEF) Transactions.** Baut das BEEF, das an einen PayMail-Host übergeben wird; eingehendes BEEF wird von der App nicht gelesen (der Leser existiert nur für Tests). Status: PARTIAL: nur Bauen. Wo: `core/.../Beef.kt`, `paymail/PaymentBeef.kt`.
- **BRC-70: Paymail Receive BEEF.** Sendet eine Zahlung als BEEF an einen PayMail-Host. Status: PARTIAL: nur Senderseite; eine einmalige, nur lesende Live-Sonde über Tor erreichte vier öffentliche Hosts (siehe unten), keine Zahlung gesendet. Wo: `core/.../paymail/PaymentBeef.kt`.
- **BRC-74: BSV Unified Merkle Path (BUMP) Format.** Baut die Merkle-Nachweise im BEEF und prüft jeden gegen einen Header, den das Telefon besitzt, bevor er gesendet wird; der Leser existiert nur für Tests. Status: PARTIAL: baut und prüft; die App liest keine. Wo: `core/.../Bump.kt`.
- **BRC-145: Registry-Free Typed Content Anchor with On-Chain Code Provenance.** Zeichnet die Siegel für Wallet, Adresse und Release (Inkan). Status: AUTHORED; Anker-Schicht IMPLEMENTED, gegen die Vektoren des Standards geprüft. Wo: `inkan/`, `core/.../data/InkanSeals.kt`.
- **BRC-221: Deterministic, Order-Independent Coin Selection for Privacy Wallets.** Wählt, welche Coins ausgegeben werden, auf jedem Gerät auf dieselbe Weise. Status: AUTHORED; IMPLEMENTED, gegen die Vektoren des Standards geprüft. Wo: `core/.../CoinSelection.kt`.
- **BRC-225: Animated-QR Air-Gap Transport for Arbitrary Payloads.** Trägt eine Sendung zum Offline-Signiergerät und die Signatur zurück. Status: AUTHORED; IMPLEMENTED (zeichnet Frames von 160 Byte, liest jede Größe). Wo: `core/.../signer/AnimatedQr.kt`.

PayMail gegen echte Hosts: Am 2026-12-06 ließ eine einmalige Sonde auf eigenen Wunsch den produktiven PayMail-Client über Tor gegen die öffentlichen Hosts simply.cash, relayx.io, twetch.com und handcash.io laufen, mit erfundenen Aliasen. Sie las das Capability-Dokument und den SRV-Eintrag jedes Hosts und bat um ein Zahlungsziel. Drei Hosts (simply.cash, relayx.io, handcash.io) antworteten für den unbekannten Alias mit einem sauberen „not found“ oder „bad request“, und der Client meldete jeden als getypte Ablehnung; twetch.com lieferte eine Webseite statt eines PayMail-Dokuments, und die Abfrage endete in einer getypten Ablehnung. Jede Anfrage ging über Tor, ohne direkte Verbindung. Was nicht live getestet wurde: jede signierte Anfrage, die Prüfung des Absenders, die Abfrage öffentlicher Schlüssel, das Empfangen einer Transaktion oder von BEEF, der Erfolgsweg für einen vorhandenen Alias, Weiterleitungen (kein Host leitete weiter, daher sind diese Regeln nur durch Unit-Tests abgedeckt), Onion-Hosts und TLS-Fehler. Es wurde kein Geld gesendet. Hosts ändern sich, daher ist dies eine datierte Beobachtung, keine Garantie, dass ein Host eine Zahlung annimmt. Die Sonde ist `LivePayMailProof` in `core/src/test/.../paymail/` und läuft nur auf Anforderung (`SIMPLYSATS_LIVE=1`); sie gehört nicht zum normalen Testlauf. Der zweite DNS-over-HTTPS-Resolver (Quad9) antwortet ohne angegebene Länge; dieser Weg ist durch Unit-Tests abgedeckt, nicht durch einen Live-Lauf.

Nicht unterstützt, obwohl die Spezifikationen existieren: BRC-100 (die Schnittstelle für App-Wallets, siehe [Was es nicht ist](#is-not)), BRC-95 (Atomic BEEF: Zahlungen werden als einfaches BEEF gesendet) und BRC-30 (erweitertes Format, aus dem Code entfernt).

## Unterschiede zu SimplyCash {#simplycash}

SimplyCash war ein BSV-Wallet von Simply Cash Limited, veröffentlicht unter der MIT-Lizenz. Es hatte eine kurze, klare Form: ein Guthaben, ein großer QR-Code zum Empfangen, ein kleines Menü und ein Cold-Wallet-Ablauf zwischen zwei Telefonen. Seine letzte Code-Änderung war am 2020-08-19 UTC (Commit `773d541`; der Quelltext nennt Version 0.0.99, sein letztes getaggtes Release ist v0.0.98), vor mehr als sechs Jahren, und sein Stack (Ionic 3, Angular 5, Cordova Android 8.1) kann auf aktuellem Android nicht mehr ausgeliefert werden. Es hing außerdem von einem eigenen Sync-Server ab. SimplySats existiert, um dieser Form ein gepflegtes, neu entworfenes Zuhause für BSV-Cold-Storage zu geben. Die Bildschirme, das Layout, die Navigation und der Ablauf bleiben erhalten. Der Code nicht: SimplySats ist in Kotlin neu geschrieben, und keine Quelldatei, kein Stylesheet, kein Bild und kein String des Originals wird mitgeliefert.

- **Pflege.** SimplyCash (letzte Release-Linie 0.0.99): Letzte Code-Änderung 2020-08-19 UTC; letztes getaggtes Release v0.0.98. SimplySats: Gepflegt.
- **App-Stack.** SimplyCash: Ionic 3, Angular 5, Cordova (Schlüssel in einer Web-View). SimplySats: Natives Kotlin und Jetpack Compose.
- **Chain-Daten.** SimplyCash: Ein eigener Sync-Server; der xpub des Wallets wurde beim Verbinden an ihn gesendet. SimplySats: Öffentliche ElectrumX-Server verschiedener Betreiber, über Tor; der xpub verlässt das Telefon nie.
- **Guthaben.** SimplyCash: So, wie der Server es meldet. SimplySats: Auf dem Telefon gegen geprüfte Block-Header nachgewiesen.
- **Netzwerk.** SimplyCash: Direkt. SimplySats: Bei jedem Start offline, standardmäßig Tor.
- **Ableitungspfad.** SimplyCash: `m/44'/145'/0'`, Pfadfeld mit freiem Text, eine nicht standardmäßige Ableitung vor 0.0.80. SimplySats: `m/44'/0'/0'` fürs ganze Leben, kein Pfadfeld.
- **Sicherungsschritt.** SimplyCash: Wallet still erzeugt, konnte sofort empfangen. SimplySats: Jedes Wort vor dem ersten Empfang zurückgetippt.
- **25. Wort.** SimplyCash: Neben den Wörtern gespeichert. SimplySats: Nie gespeichert.
- **Schlüssel im Ruhezustand.** SimplyCash: Schlüssel direkt aus dem Passwort gewonnen, kein Salt, keine Integritätsprüfung; ein konstanter Schlüssel, wenn der Schutz aus war. SimplySats: Argon2id plus die sichere Hardware des Telefons; kein „Schutz aus“.
- **Cold Storage.** SimplyCash: Ein zweites Telefon, auf dem die App läuft. SimplySats: Papier (Stufe 2) oder ein kompatibles Offline-Signiergerät (Stufe 3).
- **Sicherheit bei der Wiederherstellung.** SimplyCash: Keine Grenze für unbenutzte Adressen. SimplySats: Nie mehr als 20 unbenutzte Adressen über die letzte nachgewiesene Zahlung hinaus.
- **Verschlüsselte Sicherung.** SimplyCash: Keine. SimplySats: Eine age-Datei, lesbar auf jedem Computer.
- **Papierschlüssel.** SimplyCash: Sweep. SimplySats: Sweep von WIF und BIP 38 (beide Arten), nur nachgewiesene Coins.
- **PayMail.** SimplyCash: Senden und Empfangen (`handle@simply.cash`). SimplySats: Nur Senden, kein Handle.
- **Entfernt.** Aus SimplySats: Händlerzahlungen (BIP 270), Kontakte und Notizen, Export privater Schlüssel, Teilen in sozialen Netzwerken, Schnellsenden aus der Zwischenablage, Links zu Block-Explorern, die standardmäßig eingeschaltet sind (ein optionales, standardmäßig ausgeschaltetes Im Explorer öffnen gibt es jetzt, siehe Netzwerk und Datenschutz), Ankündigungen und Update-Hinweise, Benachrichtigungen, der automatische Fiat-Preisfeed (Sie können stattdessen Ihren eigenen Kurs tippen), iOS.

Um Ihre SimplyCash-Coins zu übernehmen, siehe [Aus einem anderen Wallet importieren](#import-cash).

Design: Jede Installation startet im dunklen Design. Im Menü bietet Design die Auswahl Wie das Telefon, Hell und Dunkel, und die App merkt sich Ihre Wahl. Android hat ein systemweites dunkles Design erst ab Android 10; unter Android 7, 8 und 9 zeigt Wie das Telefon deshalb immer das helle Design. Löschen Sie die Daten der App, wird die Wahl auf Dunkel zurückgesetzt.

Kopieren und Einfügen: Langes Drücken kopiert einen Siegelcode (den ganzen Code), eine angezeigte Adresse (die ganze Adresse), einen PayMail-Namen oder den Code einer Zahlungsanforderung (den Zahlungslink). Langes Drücken auf ein vergrößertes Siegel bietet Code kopieren, Bild teilen und Bild speichern, ein PNG mit dem kurzen Code als Namen und ohne Metadaten. Einfügen funktioniert in den öffentlichen Feldern (xpub, Inkan Checker, Adressbuch, PayMail, Sendeadresse und Beträge) und ist bei Wiederherstellungswörtern, privaten Schlüsseln und Passwörtern gesperrt. Ein BSV-Betrag mit mehr als 8 Dezimalstellen wird abgelehnt. Der Punkt ist das Dezimalzeichen; ein Komma gruppiert nur Tausender (1,000), jedes andere Komma wird abgelehnt.

## Sprachen {#languages}

Die App gibt es auf Englisch, Deutsch, Spanisch, Französisch, Japanisch, Portugiesisch, Russisch und Chinesisch (vereinfacht). Die Übersetzungen sind neu, und die App sagt das. Die BIP 39-Wörter eines neuen Wallets sind immer englisch. Dieses Handbuch folgt der Sprache der App und fällt auf Englisch zurück. Um ein Übersetzungsproblem zu melden oder zu beheben, siehe die Übersetzungsseite des Repositorys ([Weitere Dokumentation](#docs)).

## Ein Sicherheitsproblem melden {#security-report}

Bitte melden Sie Sicherheitsprobleme privat, über die private Meldung von Sicherheitslücken von GitHub in diesem Repository (Security, dann Report a vulnerability). Wenn Sie sie nicht nutzen können, schreiben Sie an **SimplySats@protonmail.com** (oder an den Autor unter **RexStarBSV@protonmail.com**). Eröffnen Sie für ein Sicherheitsproblem kein öffentliches Issue. Geben Sie die Version oder den Commit an, was Sie gefunden haben und wie man es reproduziert. Senden Sie nie Ihre Wörter, Ihre Schlüssel oder eine Sicherungsdatei, die echte Coins enthält. Das Repository hat eine Seite mit der Sicherheitsrichtlinie.

## Keine Gewährleistung und Ihre Verantwortung {#warranty}

SimplySats ist freie Software, bereitgestellt wie sie ist, ohne jede Gewährleistung, wie die MIT-Lizenz es sagt. Sie sind verantwortlich für Ihre Wiederherstellungswörter, Ihr Passwort und Ihre Zahlungen. Verlorene Wörter kann niemand wiederherstellen, und Zahlungen können nicht rückgängig gemacht werden. Prüfen Sie jede Adresse und jeden Betrag, bevor Sie senden, bewahren Sie die Papiersicherung sicher auf, testen Sie Ihre Wiederherstellung mit einem kleinen Betrag, bevor Sie sich darauf verlassen, und lesen Sie im Sicherheitsmodell, was die App nicht leistet. Die App zeigt denselben Hinweis unter Mehr. Was die App sammelt, steht in der Datenschutzerklärung: nichts. Siehe auch [Sicherheitshinweise](#safety).

## Danksagungen und Lizenzen {#credits}

SimplySats wird unter der **MIT-Lizenz** veröffentlicht, mit zwei Copyright-Zeilen:

```
Copyright (c) 2018 Simply Cash Limited
Copyright (c) 2026 RexStarBSV
```

- **SimplyCash** (MIT, Copyright (c) 2018 Simply Cash Limited): SimplySats ist ein Fork und Neuentwurf davon. Bildschirmlayout und Ablauf nach dem Simply-Cash-Wallet. „Simply Cash“ und „SimplyCash“ sind Namen ihres Inhabers und werden hier nur verwendet, um zu sagen, woher das Design stammt. Es werden keine Markenbilder, keine App-ID und kein Signaturschlüssel des Originals verwendet.
- **Der offene Inkan-Siegelstandard (BRC-145)**: Die Kotlin-Engine liegt unverändert unter `inkan/` unter der Apache License 2.0, mit ihrer LICENSE und NOTICE. Ihre Konformitätsvektoren sind CC0. Die Inkan-Marke wird nicht verwendet.
- **age** v1.2.1 (filippo.io/age, BSD-3-Clause): das mitgelieferte Entschlüsselungswerkzeug, aus dem Quelltext gebaut, mit seiner Lizenz in `app/src/main/assets/decrypt/AGE-LICENSE.txt` und den Lizenzen des darin kompilierten Go-Codes in `GO-LICENSES.txt`.
- **Arti** (das Tor Project, MIT OR Apache-2.0) und jede Crate, die es einbindet, jede unter ihrer eigenen Lizenz; die Liste und jeder Text stehen in THIRD-PARTY-NOTICES, erzeugt aus `tor-shim/Cargo.lock` durch `tools/third_party_notices.py`.
- **Bouncy Castle** (Lizenz im MIT-Stil); **AndroidX, Jetpack Compose, CameraX, Kotlin, kotlinx.coroutines, ZXing** (Apache-2.0); **desugar_jdk_libs** (GPL-2.0 mit Classpath Exception); **libyuv** in CameraX (BSD-3-Clause).
- **Die englische BIP 39-Wortliste**, aus python-mnemonic (MIT, Pavol Rusnak), und **die neun anderen offiziellen BIP 39-Wortlisten** aus bitcoin/bips (MIT), nur vom Import aus einem anderen Wallet gelesen. **Die Electrum-1.x-Wortliste** (1626 Wörter, MIT, Copyright (C) 2011 thomasv@gitorious), aus Electrum, nur dafür gelesen, alte Electrum-Phrasen zu importieren.
- **hbgnostic/simplycash-recovery** (MIT): Das Schlüssellayout von SimplyCash, einschließlich der Ableitung vor 0.0.80 und des Identitätsschlüssels bei `/2/0`, wurde gegen seine Beschreibung und seinen Code gegengeprüft. Kein Code davon ist in SimplySats.

Die vollständige Liste der Hinweise zu Drittanbietern steht in NOTICE, die Lizenztexte stehen in THIRD-PARTY-NOTICES, und die App trägt beide Dateien zusammen mit LICENSE: Mehr > Info und Lizenzen zeigt sie, wenn Sie auf die Zeilen zu Lizenz und Bibliotheken tippen.

## Weitere Dokumentation {#docs}

Das Repository liegt unter https://github.com/RexStarBSV/SimplySats. Sein Ordner docs enthält den vollständigen Benutzerleitfaden und die technische Referenz.

- Governance-Fahrplan: wer SimplySats heute pflegt und wie die Kontrolle sich verteilen soll.
- Benutzerleitfaden: Installieren, Aktualisieren und Migrieren, erste Schritte, ein Wallet erstellen, die Stufe eines Wallets ändern, Empfangen, Ihr Guthaben, Senden, meine Coins werden gehalten,
  von Papier ausgeben, Offline-Signiergerät (in diesem Release abgeschaltet),
  Sicherungen, Ihre Papiersicherung lesen, Inkan Checker, Wiederherstellen, ein Wallet importieren, einen Papierschlüssel sweepen,
  Import aus einem anderen Wallet, Netzwerk,
  Sprachen, Sicherheitsmodell,
  Fehlerbehebung und FAQ.
- Technische Referenz: Schlüssel und Pfade, Header,
  Nachweise und Zustände, Abfragen und Datenschutz,
  Gap-Regeln, Ausgeben,
  Format der Sicherungsdatei, Wire-Format der Stufe 3 (in diesem Release abgeschaltet),
  Speicherformate, Gold-Vektoren,
  Bauen und Releases, Pflege.

Zurück nach oben: [Inhalt](#contents).
