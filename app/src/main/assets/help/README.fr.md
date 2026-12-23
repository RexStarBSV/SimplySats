# SimplySats {#top}

Utilisez ce manuel depuis le téléphone : il suit l'ordre dans lequel vous utiliserez l'app. Touchez un lien pour passer à une
section liée, et la flèche de retour pour revenir où vous étiez.

## Sommaire {#contents}

1. [Ce qu'est SimplySats, et ce qu'il n'est pas](#about)
2. [Les trois niveaux de froid](#levels)
3. [Premiers pas](#start)
4. [Recevoir](#receive)
5. [Envoyer](#send)
6. [Solde et Historique](#history)
7. [Sauvegardes](#backups)
8. [Restaurer et importer](#restore)
9. [Balayer une clé papier](#sweep)
10. [Réseau et confidentialité](#privacy)
11. [Ce que le téléphone vérifie, et ce à quoi il fait confiance](#verifies)
12. [L'Inkan Checker](#inkan)
13. [Notes de sécurité](#safety)
14. [Installer, vérifier et mettre à jour](#install)
15. [Compatibilité avec d'autres portefeuilles](#interop)
16. [Normes BRC utilisées](#brc)
17. [Différences avec SimplyCash](#simplycash)
18. [Langues](#languages)
19. [Signaler un problème de sécurité](#security-report)
20. [Aucune garantie, et votre responsabilité](#warranty)
21. [Crédits et licences](#credits)
22. [Autre documentation](#docs)

## Ce qu'est SimplySats, et ce qu'il n'est pas {#about}

**Bêta.** SimplySats est une version candidate destinée aux tests. N'utilisez que de petits montants, gardez vos mots de
récupération sur papier, et essayez une restauration avant de lui confier davantage.

**Vous avez déjà une version antérieure ? Installez le nouvel APK PAR-DESSUS l'ancienne app et appuyez sur Mettre à jour. Ne désinstallez PAS l'app d'abord,
et n'effacez PAS ses données : l'un comme l'autre efface tous les portefeuilles du téléphone, et seuls vos mots de récupération les ramènent.**
Étapes : [Installer, vérifier et mettre à jour](#install).

Les audits et les rapports de bogues sont les bienvenus. Ouvrez un ticket (issue) pour un bogue. Pour un problème de sécurité, suivez
[Signaler un problème de sécurité](#security-report) au lieu d'ouvrir un ticket public.

**Un portefeuille Android simple pour conserver des BSV à froid.** Vos mots de sauvegarde restaurent chaque pièce. Le téléphone
peut être en observation seule : il reçoit et affiche le solde pendant que les clés restent sur papier ou sur un appareil hors ligne distinct.
Les dépôts sont prouvés sur le téléphone à l'aide d'en-têtes de bloc qu'il vérifie lui-même. Les requêtes passent par Tor, réparties sur des serveurs
publics gérés par des opérateurs différents, et votre clé publique étendue (xpub) ne quitte jamais le téléphone.

SimplySats est un fork maintenu et une refonte du [portefeuille SimplyCash](https://github.com/simplycash/simplycashwallet)
(MIT). SimplyCash n'est plus maintenu depuis plus de six ans : sa dernière modification de code date du 2020-08-19 UTC (commit
`773d541` sur sa branche principale ; la source indique la version 0.0.99, sa dernière version étiquetée est v0.0.98). Son app dépendait aussi de son propre serveur de synchronisation. SimplySats garde la
forme simple qui faisait la qualité de SimplyCash, la reconstruit nativement pour Android, et n'a besoin d'aucun serveur propre : il interroge des
serveurs publics par Tor et prouve chaque dépôt sur le téléphone. SimplySats est un projet indépendant. Il n'est ni affilié à Simply Cash Limited ni approuvé par elle. Il est né de la source de SimplyCash sous licence MIT, dont l'avis de copyright est conservé. Il n'est pas produit par le Tor Project et ne porte aucune garantie de sa part. Les serveurs intégrés (GorillaPool et
Satoshi.io) sont des serveurs publics de tiers, sans accord avec ce projet, et peuvent cesser de répondre à tout moment. Plus de détails sur les différences : [Différences avec SimplyCash](#simplycash).

Libre, open source sous licence MIT, BSV uniquement. Par RexStarBSV. Les licences se trouvent dans [Crédits et licences](#credits).

### Ce qu'il est {#is}

**C'est** un petit portefeuille pour garder des BSV en sécurité pendant des années et faire des paiements simples :

- un solde prouvé, un code QR de réception, l'envoi, l'historique, le balayage ([Recevoir](#receive), [Envoyer](#send), [Solde et Historique](#history), [Balayer une clé papier](#sweep)) ;
- plusieurs portefeuilles par téléphone, chacun avec ses propres mots, sa propre vérification de sauvegarde et son propre sceau, pour qu'on ne les confonde jamais ;
- 24 mots BIP 39 par défaut (12 au choix), avec un 25e mot facultatif ;
- un seul chemin de dérivation pour la vie, `m/44'/0'/0'`, de sorte que tout outil BIP 39 qui accepte un chemin personnalisé puisse ouvrir vos pièces
  sans SimplySats ([Restaurer et importer](#restore)) ;
- une vérification de sauvegarde avant la première réception : vous retapez chaque mot, et aucune adresse n'apparaît tant qu'ils ne correspondent pas ([Premiers pas](#start)) ;
- des balayages d'anciennes clés papier (WIF et BIP 38) et un import à sens unique des pièces d'autres portefeuilles (SimplyCash, d'autres mots BIP 39, Electrum et ElectrumSV, l'ancien Electrum 1.x) ;
- l'envoi par PayMail ;
- un taux facultatif que vous saisissez vous-même, affiché comme second chiffre à côté de vos montants (affichage seulement ; SimplySats ne consulte jamais aucun cours) ;
- un fichier de sauvegarde chiffré au format ouvert [age](https://age-encryption.org), que n'importe quel ordinateur ouvre avec l'outil
  de déchiffrement fourni, et une feuille de sauvegarde papier imprimable ([Sauvegardes](#backups)).

### Ce qu'il n'est pas {#is-not}

**Ce n'est pas :**

- un portefeuille de jetons ou d'ordinals (les sorties de 1 satoshi ne sont jamais dépensées, donc un ordinal qui vous est envoyé n'est pas brûlé en frais) ;
- un portefeuille d'applications BRC-100 : il ne se connecte à aucune app ;
- un récepteur PayMail : il n'a pas d'identifiant (handle) ;
- un portefeuille matériel : un téléphone gardé hors ligne n'a pas de puce sécurisée ;
- un portefeuille BCH ou BTC. SimplySats ne prend en charge que BSV : pas d'autres réseaux, formats d'adresse, soldes, analyses ni balayages.

Il n'y a ni compte, ni e-mail, ni statistiques d'usage, ni rapport de plantage, ni appel d'annonce ou de mise à jour, ni frais, ni activation payante. Trouvez les nouvelles versions : Plus > À propos et licences, ou suivez les versions du dépôt. Il n'y a aucun serveur de notre part, et vous n'avez pas non plus à faire tourner un nœud ou un serveur. Voir [Réseau et confidentialité](#privacy).

## Les trois niveaux de froid {#levels}

Vous choisissez un niveau pour chaque portefeuille à sa création. L'app indique à l'écran le niveau du portefeuille. Un portefeuille peut ensuite passer à un niveau plus froid sans déplacer de pièces ni changer d'adresses : Plus > Changer de niveau de froid.

- **1. Téléphone.** Les clés sont sur le téléphone, scellées sous votre code PIN ou mot de passe et le matériel sécurisé du téléphone. Mots sur papier. Pas froid. Quiconque prend le contrôle de ce téléphone peut dépenser. Le plus simple à utiliser. Demande Android 11 ou plus récent et un verrouillage fort : un mot de passe de 8 caractères ou plus, ou un code PIN de 10 chiffres ou plus.
- **2. Papier.** Les clés sont sur papier. Les mots sont créés sur le téléphone, affichés une fois et retapés pour la vérification de sauvegarde, puis le téléphone ne garde que la clé de compte publique (xpub). Ce téléphone ne peut pas dépenser. Pour dépenser, vous tapez vos mots, toutes les radios coupées, pour un seul paiement. Voir [Envoyer depuis le papier](#send-paper).
- **3. Appareil de signature hors ligne.** Les clés sont sur un appareil hors ligne distinct qui exécute un appareil de signature hors ligne compatible. Le téléphone garde la xpub. Les dépenses sont signées sur votre appareil hors ligne. Un téléphone gardé hors ligne éloigne vos mots d'internet, mais il n'a pas de puce sécurisée comme un portefeuille matériel dédié. Les paiements font l'aller-retour par code QR animé.

Le niveau 3 est désactivé pour l'instant : les versions de publication affichent ce choix grisé et inutilisable, avec « Pas encore disponible ». Sa
documentation reste dans ce dépôt pour pouvoir être auditée avec son code, voir [Autre documentation](#docs).

Les niveaux 2 et 3 fonctionnent sur Android 7.0 et plus récent. Le niveau 1 garde des clés dépensables sur le téléphone, il demande donc la protection de clés renforcée d'Android 11 et plus récent. Les versions plus anciennes ne l'ont pas, et les téléphones plus anciens n'ont souvent pas de puce sécurisée. Sur un téléphone sous Android 10 ou plus ancien, l'app le dit quand vous créez ou restaurez un portefeuille : le niveau 1 est grisé et le niveau 2 est déjà choisi. Un fichier de sauvegarde fait sur un téléphone plus récent s'y ouvre quand même, et ses portefeuilles de niveau 2 et en observation seule sont restaurés ; ceux de niveau 1 sont laissés de côté, et chacun peut être restauré au niveau 2 en saisissant ses mots depuis le papier.

Suite : [Premiers pas](#start).

## Premiers pas {#start}

### Configurer un portefeuille {#setup}

La configuration propose cinq façons de commencer : un nouveau portefeuille, restaurer à partir des mots, importer depuis un autre portefeuille, restaurer à partir d'un fichier de sauvegarde, ou observer un portefeuille à partir de sa clé publique. Rien ne peut recevoir d'argent tant que la sauvegarde n'est pas prouvée. Choisissez d'abord le niveau : [Les trois niveaux de froid](#levels). Pour reprendre un portefeuille existant, allez à [Restaurer et importer](#restore).

### Vos mots {#words}

Les 24 mots d'un nouveau portefeuille sont affichés une seule fois, avec la ligne de chemin et un sceau. Vous les écrivez sur papier. Sur un vrai téléphone, cet écran bloque les captures d'écran. Les mots BIP 39 d'un nouveau portefeuille sont toujours en anglais. Un nouveau portefeuille peut aussi avoir un 25e mot facultatif. Écrivez la ligne de chemin sous les mots : voir [Sauvegardes](#backups).

### Prouver la sauvegarde {#prove}

Vous retapez chaque mot depuis votre papier, dans l'ordre, avant que le portefeuille s'ouvre. Aucune adresse n'apparaît tant qu'ils ne correspondent pas. Un mot erroné ou un 25e mot erroné ne signe rien.

L'app indique, sur l'écran des mots d'un nouveau portefeuille et sur l'écran Sauvegarde du portefeuille, qu'effacer ses données ou la désinstaller efface tous les portefeuilles : voir [Notes de sécurité](#safety).

Suite : [Recevoir](#receive).

## Recevoir {#receive}

### Accueil {#home}

L'accueil affiche le solde prouvé, le montant qui est signalé mais pas encore prouvé, et votre adresse de réception sous forme de code QR. Le sceau sous le code permet de comparer l'adresse avec celle du papier. Appuyez longuement pour scanner. Les termes sont expliqués dans [Solde et Historique](#history). Après le déverrouillage, l'application s'ouvre sur Accueil.

### Demander un montant {#request}

Demander un montant place un montant dans le code QR pour que le payeur n'ait pas à le taper, ou, avec Recevoir un montant libre coché, affiche un simple code d'adresse sans montant. Sans montant demandé, le payeur choisit le montant.

### Montrer au payeur {#show-payer}

Après une demande de montant, une vue plein écran que vous tournez vers le payeur : seulement le montant et le code QR, dans un cadre vert avec une ondulation douce. Votre solde, le nom du portefeuille, les sceaux et la route ne sont pas affichés. Touchez deux fois pour fermer. Pour une demande sans montant, elle affiche un simple code d'adresse dans le cadre vert, et rien qui vous identifie.

### La carte de réception {#receive-card}

La carte de réception imprimée affiche l'adresse complète à remettre à un payeur, de sorte que son sceau d'adresse puisse être recréé à partir du papier. Son Print ID et son sceau de page ne portent jamais le sceau du portefeuille. Voir [Sauvegardes](#backups).

### Pendant qu'un balayage est en attente {#home-sweep}

Tant qu'un balayage n'est pas confirmé, l'accueil n'affiche aucune adresse de réception, afin que personne qui vous paie ne puisse être relié aux pièces que vous avez déplacées. Voir [Balayer une clé papier](#sweep).

### Après une restauration {#home-gap}

Quand une restauration pourrait manquer des pièces à cause d'une série d'adresses inutilisées, l'accueil indique combien d'adresses il reste avant cette limite. Voir [Restaurer et importer](#restore).

Suite : [Envoyer](#send).

## Envoyer {#send}

Envoyer lit les liens et codes QR `bitcoin:` (BIP 21) : ils ouvrent Envoyer avec l'adresse et le montant déjà remplis. Les paiements peuvent aller vers des identifiants PayMail (envoi seulement). Les pièces dépensées sont choisies de la même façon sur chaque appareil (BRC-221, voir [Normes BRC utilisées](#brc)). Les sorties de 1 satoshi ne sont jamais dépensées.

### Vérifier ce paiement {#check-payment}

Avant toute signature, la vérification montre qui est payé, les frais, où va la monnaie et le total qui quitte le portefeuille. Avant que chaque paiement parte, la transaction signée est comparée à ce que vous avez vérifié, octet par octet (sorties, montants, clé de monnaie, frais, pièces), puis contrôlée de nouveau pour les scripts, les signatures et les plafonds de frais. Vérifiez chaque adresse et chaque montant avant d'envoyer : les paiements ne peuvent pas être annulés ([Notes de sécurité](#safety)).

### Pièces et frais {#fees}

Avant chaque dépense, un second opérateur indépendant est interrogé sur chaque pièce ; s'il répond qu'elle est dépensée ou s'il ne la connaît pas, rien n'est signé (sauf si vous réglez le minimum de sources indépendantes à 1 : une pièce sur laquelle aucune seconde source n'a pu répondre demande alors votre case cochée pour ce paiement). Le minimum de sources indépendantes se règle sous Réseau ([Réseau et confidentialité](#privacy)). Seules les pièces prouvées sont dépensées ; les montants signalés ne sont jamais dépensés ([Solde et Historique](#history)). La raison pour laquelle un second opérateur est interrogé, et ce qu'il apprend, se trouve dans [Ce que le téléphone vérifie, et ce à quoi il fait confiance](#verifies).

### Envoyer vers mes portefeuilles {#send-own}

Envoyer peut choisir un autre portefeuille de cette app dans une liste, de sorte que l'adresse ne passe jamais par le presse-papiers. La vérification nomme le portefeuille et affiche son sceau.

### Envoyer depuis le papier {#send-paper}

Un portefeuille de niveau 2 ne peut pas dépenser seul : vous tapez vos mots, toutes les radios coupées, pour un seul paiement. Le téléphone dérive la clé de compte à partir de ce que vous avez tapé et la compare à celle du portefeuille. Les dépenses de niveau 3 sont signées sur votre appareil hors ligne et font l'aller-retour par code QR animé ; chaque signature est vérifiée avec la clé que le téléphone dérive lui-même, sur la transaction que le téléphone a construite (le niveau 3 est désactivé dans cette version, voir [Les trois niveaux de froid](#levels)).

### PayMail {#paymail}

L'envoi par PayMail demande à l'hôte où envoyer. PayMail passe par Tor sur son propre circuit. Sans Tor, l'app demande d'abord, une fois par paiement, et dit clairement que l'hôte et votre réseau se verront mutuellement. Ce qu'un hôte PayMail apprend se trouve dans [Réseau et confidentialité](#privacy), et les normes utilisées dans [Normes BRC utilisées](#brc). La réception par PayMail n'est pas prise en charge : SimplySats n'a pas d'identifiant (handle).

Suite : [Solde et Historique](#history).

## Solde et Historique {#history}

### Prouvé et Signalé {#proven}

Un paiement ne compte comme **Prouvée** que lorsque ses octets, une fois hachés, donnent son identifiant de transaction et que sa preuve de Merkle remonte jusqu'à la racine de Merkle d'un en-tête que le téléphone détient. Tout le reste est **Signalée**, affiché plus petit et jamais dépensé. Voir [Ce que le téléphone vérifie, et ce à quoi il fait confiance](#verifies).

### Historique {#history-list}

L'historique liste chaque paiement avec sa date et son montant, marqué Prouvée ou Signalée. Les paiements faits par un balayage ou un import portent une note propre, comme From paper key ou From wallet import, part 3 of 50. Une note que vous écrivez n'est jamais remplacée. Voir [Balayer une clé papier](#sweep).

### Démarrage hors ligne {#offline-start}

Le dernier solde prouvé s'affiche avec son âge à chaque démarrage, car chaque lancement est hors ligne ([Réseau et confidentialité](#privacy)). L'adresse de réception et le code QR fonctionnent toujours.

Suite : [Sauvegardes](#backups).

## Sauvegardes {#backups}

**Les mots sont la sauvegarde.** Les mots BIP 39 (et le 25e mot, si vous en avez choisi un) restaurent chaque pièce. Aucune fonction ne
doit créer un état que les mots ne peuvent pas retrouver : il n'y a ni libellés, ni contacts, ni notes, ni identifiants, ni comptes supplémentaires dont une pièce
pourrait dépendre. Sous les mots, vous écrivez une ligne, la **ligne de chemin** :

```
BIP39  m/44'/0'/0'  P2PKH  gap 20  BSV
```

Avec les mots et cette ligne, tout outil BIP 39 qui accepte un chemin personnalisé retrouve vos pièces. Remarque : de nombreux portefeuilles Bitcoin (BTC)
ouvrent aussi `m/44'/0'` par défaut. Les pièces de ce portefeuille sont des BSV. Pour utiliser les mots, voir [Restaurer et importer](#restore).

Copies supplémentaires, toutes facultatives :

### La feuille de sauvegarde papier {#paper}

Imprimée depuis l'app (Imprimer la feuille de sauvegarde). Elle contient tout sauf les mots : des cases numérotées vides pour les
écrire à la main, le sceau et le code du portefeuille, le chemin, le nombre de mots, l'indication qu'un 25e mot est utilisé ou non (jamais le
mot lui-même), et une carte d'observation seule avec le code QR de la xpub. La carte d'observation seule permet à un téléphone d'observer le portefeuille et de comparer son sceau ; elle ne peut pas dépenser. Sous chaque sceau, une petite étiquette dit sa nature et ce qu'il couvre, et en pied de page figurent un Print ID, le numéro de page et un sceau de page. Une carte de réception avec un code QR d'adresse peut être ajoutée ([Recevoir](#receive-card)). **Enregistrer au format PDF**
écrit la même feuille dans un fichier (chaque enregistrement reçoit un nouveau Print ID et de nouveaux sceaux de page), sans mots et sans clé privée. Imprimer les mots eux-mêmes est une option à activer, avec une
confirmation tapée. L'app n'enregistre jamais une page montrant vos mots sous forme de fichier PDF ordinaire que n'importe qui pourrait ouvrir ; une telle
page n'est conservée qu'à l'intérieur du fichier de sauvegarde chiffré. Chaque PDF que l'app enregistre ne porte aucune métadonnée : ni date, ni
appareil, ni nom ou autre information identifiante. Les sceaux de la page sont expliqués dans [L'Inkan Checker](#inkan).

### Le fichier de sauvegarde chiffré {#backup-file}

Plus > Fichier de sauvegarde écrit vos portefeuilles dans un seul fichier au format ouvert age, verrouillé
par un mot de passe de sauvegarde distinct (12 caractères ou plus, ou une phrase de 6 mots générée par l'app). L'app l'écrit, le relit
et vérifie chaque portefeuille avant de dire que c'est terminé. Le fichier contient aussi la feuille de sauvegarde de chaque portefeuille au format PDF.
**Enregistrer aussi l'outil de déchiffrement** (coché par défaut) écrit un dossier `simplysats-decrypt`, via le sélecteur de dossier, avec
l'outil age pour Windows, Linux et macOS, sa licence, un court mode d'emploi et les empreintes, et vérifie chaque fichier écrit.

**Tester un fichier de sauvegarde** ouvre un fichier et montre chaque portefeuille avec son sceau, sans rien modifier. La configuration propose
**Restaurer à partir d'un fichier de sauvegarde** ([Restaurer et importer](#restore)).

Le 25e mot ne figure jamais dans aucun fichier ni sur aucune feuille imprimée.

### Ouvrir votre fichier de sauvegarde sans SimplySats {#open-file}

Le fichier de sauvegarde est un fichier age standard : vous n'avez donc jamais besoin de SimplySats pour le lire. Utilisez l'outil fourni (dans le
dossier `simplysats-decrypt`, si vous avez gardé le choix coché à l'export ; les mêmes fichiers sont dans le dépôt sous `app/src/main/assets/decrypt/`) ou n'importe quel outil age
v1 :

```
age -d -o backup.json simplysats-backup-2026-12-01.age
```

Tapez le mot de passe de sauvegarde. Il est utilisé sous forme Unicode NFC, que la plupart des claviers donnent déjà. Une phrase de 6 mots générée par l'app
se tape en minuscules avec une seule espace entre les mots, exactement comme affichée. Dans `backup.json`, `words`
désigne vos mots BIP 39, `has_passphrase` dit si un 25e mot est aussi nécessaire (il n'est jamais dans le fichier), `path` est
`m/44'/0'/0'`, et les enregistrements d'observation seule contiennent une `xpub` au lieu de mots. Les portefeuilles de niveau 2 et de niveau 3 ne gardent jamais leurs mots sur le téléphone,
donc le fichier de sauvegarde ne contient que leur clé publique, jamais les mots. Un portefeuille de niveau 2 revient en niveau 2 : vous dépensez en
tapant les mots depuis votre papier, comme avant. Un portefeuille de niveau 3 revient en observation seule : vous voyez ses adresses et son solde,
et pour dépenser vous appairez de nouveau votre appareil de signature hors ligne, car l'appairage n'est pas stocké dans la sauvegarde. Vos pièces ne sont pas
déplacées dans les deux cas.

**Avertissement : le `backup.json` déchiffré contient vos mots. Quiconque le lit peut dépenser vos pièces. Supprimez-le quand
vous avez fini, et ne le laissez jamais dans un dossier cloud.**

Les instructions par système (Windows, Linux, macOS, y compris la remarque sur la première ouverture sous macOS) se trouvent dans le guide des sauvegardes du dépôt ([Autre documentation](#docs)). Le format du fichier de sauvegarde se trouve aussi dans le dépôt.

### Les feuilles PDF à l'intérieur du fichier {#pdf-inside}

Chaque fichier de sauvegarde contient aussi la feuille standard de chaque portefeuille au format PDF (sans mots, vous pouvez donc la réimprimer depuis un ordinateur), dans
la liste facultative `attachments` de `backup.json`. Pour écrire les PDF sous forme de fichiers, depuis le dossier qui contient `backup.json` :

```
jq -r '.attachments[] | [.name, .data] | @tsv' backup.json | while IFS=$'\t' read -r n d; do printf %s "$d" | base64 -d > "$n"; done
```

N'importe quel lecteur JSON convient aussi : chaque entrée a un `name` et ses `data` en Base64. Si vous avez coché « Inclure une feuille de mots imprimable » à la
création du fichier, un PDF `kind: "words"` s'y trouve aussi. **Ce PDF est aussi secret que les mots : il les montre, avec la clé
privée. Supprimez-le quand vous avez fini.**

### Si les données sont effacées {#cleared}

**Effacer les données de l'app, ou la désinstaller, efface du téléphone tous les portefeuilles et le déverrouillage (le code PIN ou le mot de passe).** Sous Android, cela correspond à Paramètres > Applications > SimplySats > Stockage > Effacer les données (ou Vider le stockage), ou Désinstaller. Seuls les
mots, ou un fichier de sauvegarde, ramènent un portefeuille (pour un portefeuille de niveau 2, le fichier ne contient aucun mot : seul le papier peut dépenser ; un 25e mot n'est jamais dans le fichier). La sauvegarde cloud d'Android et le transfert de téléphone à téléphone n'emportent aucune donnée de l'app, par conception (chaque domaine est
exclu dans le manifeste) : un nouveau téléphone démarre donc vide et se restaure à partir des mots ou d'un fichier de sauvegarde. Voir [Restaurer et importer](#restore).

Suite : [Restaurer et importer](#restore).

## Restaurer et importer {#restore}

### Restaurer à partir des mots {#restore-words}

Tapez les mots d'un portefeuille que vous possédez déjà, et choisissez son niveau et son nombre de mots. Avec les mots et la ligne de chemin, tout outil BIP 39 qui accepte un chemin personnalisé peut ouvrir vos pièces : vos mots, le chemin `m/44'/0'/0'`, des adresses P2PKH ordinaires, une anticipation de 20 adresses inutilisées. SimplySats ne cherche pas dans d'autres chemins. Les mots sont comparés à la clé du portefeuille ([Ce que le téléphone vérifie, et ce à quoi il fait confiance](#verifies)).

### Restaurer à partir d'un fichier de sauvegarde {#restore-file}

La configuration propose Restaurer à partir d'un fichier de sauvegarde. Voir [Sauvegardes](#backups) pour savoir comment le fichier est créé et ouvert, et sous quelle forme revient chaque niveau.

**Restaurer un fichier ne fait qu'ajouter des portefeuilles.** Cela ne remplace et n'efface jamais un portefeuille déjà présent sur le téléphone. Un portefeuille du fichier qui est déjà ici est ignoré et garde son nom et son niveau. Un portefeuille différent s'ajoute à ceux que vous avez, jusqu'à 100 portefeuilles sur un téléphone.

Le carnet d'adresses et les notes du fichier s'ajoutent aux vôtres ; si les deux ont la même entrée, la vôtre reste. Une pièce gelée dans le fichier est aussi gelée sur le téléphone, même si vous l'avez dégelée après avoir créé ce fichier. Vous pouvez la dégeler à nouveau. Un fichier plus ancien ne contient pas les portefeuilles ajoutés plus tard : créez donc un nouveau fichier de sauvegarde après en avoir ajouté un.

Un fichier dont tous les portefeuilles sont déjà sur le téléphone récupère quand même ses pièces gelées, ses notes et son carnet d'adresses : ne cochez rien et appuyez sur Restaurer. Cela marche aussi quand le téléphone contient 100 portefeuilles.

### Observer un portefeuille {#watch}

SimplySats peut observer n'importe quelle xpub de compte. Un portefeuille en observation seule reçoit et affiche le solde, et ne peut pas dépenser. La feuille papier porte un code QR de xpub que d'autres outils d'observation peuvent lire ([Sauvegardes](#paper)).

### Sécurité de la restauration {#restore-gap}

Une restauration ne va jamais à plus de 20 adresses inutilisées au-delà du dernier paiement prouvé. Quand une restauration pourrait manquer des pièces à cause d'une série d'adresses inutilisées, l'accueil indique combien d'adresses il reste avant cette limite. Une restauration à partir des mots et une restauration à partir d'un fichier de sauvegarde interrogent deux opérateurs sur chaque adresse et nomment tout opérateur qui a omis ce qu'un autre a signalé ; une xpub en observation seule ne le fait pas. Une restauration est le moment le moins confidentiel : voir [Réseau et confidentialité](#privacy).

### Importer depuis un autre portefeuille {#import-cash}

Vos mots SimplyCash ne s'ouvrent pas comme un portefeuille SimplySats, car le chemin est différent. **Importer depuis un autre portefeuille**
déplace plutôt les pièces : il dérive les anciennes clés selon la dérivation standard et selon celle d'avant la 0.0.80, analyse par Tor,
montre ce qu'il a trouvé, et balaie les BSV vers votre portefeuille SimplySats, par défaut en une transaction par ancienne adresse, chacune vers sa propre adresse de réception inutilisée, de sorte que les anciennes adresses ne soient jamais reliées sur la chaîne (ou en un seul paiement, si vous le choisissez). L'import est à sens unique. Les paiements faits par un import portent une note comme From wallet import, part 3 of 50 ([Solde et Historique](#history)). Les différences entre les deux portefeuilles se trouvent dans [Différences avec SimplyCash](#simplycash).

### Graines Electrum {#electrum}

Les graines Electrum et ElectrumSV comme portefeuille restauré : détectées et expliquées, pas ouvertes (l'import depuis un autre portefeuille balaie leurs pièces vers ici). Les autres types d'adresse ou chemins, par exemple BIP 84, ne fonctionnent pas non plus.

Suite : [Balayer une clé papier](#sweep).

## Balayer une clé papier {#sweep}

Le balayage déplace les pièces d'une ancienne clé papier vers ce portefeuille. Un balayage lit les clés WIF (compressées ou non) et les clés BIP 38 (les deux sortes), de n'importe quel portefeuille, pièces prouvées seulement. Il montre ce qui a été trouvé, ce qui est listé mais pas balayé et les frais, et vous laisse choisir Garder séparées ou Un seul paiement. Il avertit quand la clé papier a été tapée sur un téléphone en ligne.

Avec Garder séparées choisi, chaque ancienne adresse est balayée dans sa propre transaction. La vérification liste les frais des deux choix, puis chaque transaction avec son montant, ses frais et la nouvelle adresse et le sceau qu'elle paie. Rien sur la chaîne ne relie les anciennes adresses entre elles.

Quand seules certaines transactions d'un balayage sont parties, l'app dit combien, et pourquoi chacune des autres ne l'est pas. Envoyer de nouveau n'est proposé que là où cela peut aider. Le papier ou les mots restent en sécurité jusqu'à ce que chaque transaction soit réglée.

Tant qu'un balayage n'est pas confirmé, l'accueil n'affiche aucune adresse de réception ([Recevoir](#home-sweep)). Les paiements portent une note automatique dans l'historique, comme From paper key ([Solde et Historique](#history)). Les balayages utilisent leurs propres circuits ([Réseau et confidentialité](#privacy)).

Suite : [Réseau et confidentialité](#privacy).

## Réseau et confidentialité {#privacy}

### Comment le téléphone se connecte {#connects}

- **Hors ligne à chaque démarrage.** Chaque lancement est hors ligne : pas de Tor, aucun réseau. Le dernier solde prouvé s'affiche avec son
  âge, et l'adresse de réception et le code QR fonctionnent toujours. Tout ce qui a besoin du réseau demande d'abord « Passer en ligne ? ». Le mode en ligne dure
  jusqu'à la fermeture de l'app.
- **Tor par défaut.** Tor (Arti, le client Rust du Tor Project) est intégré à l'app. « Se connecter sans Tor » existe
  pour quand vous en avez besoin : désactivé à chaque démarrage, jamais mémorisé, derrière un avertissement clair, avec une bannière sur chaque écran tant qu'il est actif.
- **La xpub ne quitte jamais le téléphone.** Les requêtes se font adresse par adresse, sous forme de hachages de script ElectrumX, jamais comme un seul appel
  « voici mon portefeuille ».
- **Répartition.** Chaque adresse est attribuée à un opérateur par un hachage à clé : en usage courant, aucun opérateur ne voit
  tout le portefeuille. La part de chaque opérateur est découpée en petits lots, chacun sur son propre circuit Tor. Les diffusions, les téléchargements
  d'en-têtes, les balayages et PayMail utilisent leurs propres circuits.
- **Explorateur de blocs : désactivé, et Tor Browser seulement.** Sur un paiement, vous pouvez toujours **Copier l'ID complet** : l'ID complet de la transaction va dans le presse-papiers, marqué comme privé, et en repart après environ deux minutes. **Ouvrir dans l'explorateur** reste désactivé tant que vous n'avez pas réglé votre propre explorateur dans le menu (**Explorateur de blocs** : une adresse comme `https://whatsonchain.com/tx/` (l'app ajoute l'ID de la transaction), en `https://`, ou en `http://` pour une adresse `.onion`). Il confie alors la page à Tor Browser, et à aucun autre navigateur, parce que le Tor propre à l'application ne peut pas porter la page d'une autre application. Si Tor Browser n'est pas installé, rien ne s'ouvre et l'adresse est affichée à copier. L'explorateur apprend quelle transaction vous avez consultée et qu'elle vous intéresse ; il peut relier plusieurs consultations dans une même session de Tor Browser (utilisez Nouvelle identité entre deux consultations), et une consultation peu après un paiement laisse penser que vous l'avez envoyé ou reçu. Avant de transmettre le lien, l'application vérifie que le Tor Browser installé est signé avec le certificat du Tor Project (épinglé dans l'application). Si cela ne peut pas être confirmé, rien ne s'ouvre et l'adresse est affichée à copier. Rien ne contacte un explorateur à moins que vous ne l'ayez activé et touché.
- **Pas de journaux qui comptent.** Les journaux ne contiennent aucune clé, aucun mot, aucune adresse ni aucun montant. Un identifiant de transaction est coupé à 8 caractères, et les textes d'erreur sont conservés tels que le système les donne.

Vous choisissez sur l'écran Réseau combien de sources indépendantes doivent vérifier vos pièces. Les serveurs ElectrumX publics sont interrogés avec le protocole 1.4, par Tor.

### Ce que chaque partie apprend {#learns}

- **Un opérateur de requêtes, usage courant.** Apprend : les adresses qui lui sont attribuées (avec les deux opérateurs intégrés, environ la moitié), par lots fixes de 4 au plus à chaque tour d'un passage, et quand elles ont été demandées. N'apprend pas : votre adresse IP, la xpub. Comment SimplySats comble l'écart : chaque requête passe par Tor, l'opérateur voit donc une adresse de sortie, pas la vôtre. Les adresses sont demandées une à une sous forme de hachages de script, jamais comme un portefeuille. Un hachage à clé les répartit entre les opérateurs, et chaque lot utilise son propre circuit avec des pauses entre les lots. Le minutage peut encore laisser deviner que des lots vont ensemble ; les pauses réduisent cela sans le supprimer. Une transaction n'est récupérée qu'une fois, auprès du premier groupe qui l'a listée : un opérateur peut donc voir que deux de ses groupes appartiennent au même portefeuille. Si un opérateur ne peut pas fournir une transaction, l'autre opérateur la reçoit en demande et apprend son identifiant.
- **Pareil, pendant une restauration à partir des mots ou d'un fichier de sauvegarde.** Apprend : chaque adresse du portefeuille (la restauration à partir des mots et d'un fichier de sauvegarde interrogent deux opérateurs sur chaque adresse ; une xpub en observation seule non). N'apprend pas : votre adresse IP, la xpub. Comment SimplySats comble l'écart : mêmes circuits Tor et même découpage en lots. Interroger deux opérateurs est voulu : un opérateur menteur ne peut pas cacher des pièces. Le prix est que chacun des deux voit les adresses : une restauration est donc le moment le moins confidentiel. Les mots restent sur le téléphone.
- **Le second opérateur, avant une dépense.** Apprend : les adresses des pièces sur le point d'être dépensées. N'apprend pas : votre adresse IP, la xpub. Comment SimplySats comble l'écart : seules les pièces dépensées sont demandées, sur leur propre circuit. Ce contrôle empêche un opérateur seul de vous présenter une fausse pièce.
- **Une source d'en-têtes.** Apprend : que quelqu'un télécharge des en-têtes. N'apprend pas : vos adresses. Comment SimplySats comble l'écart : les en-têtes sont des données publiques et ne portent aucune adresse. La requête passe par son propre circuit Tor, et les en-têtes ne sont acceptés que selon la règle du plus grand travail : une source ne peut donc pas faire passer des en-têtes sans véritable preuve de travail. Un bloc de vrai travail de la première source suffit à prolonger la chaîne : pour un paiement important, mieux vaut donc attendre plusieurs blocs.
- **Les serveurs de diffusion.** Apprend : une transaction. N'apprend pas : votre adresse IP. Comment SimplySats comble l'écart : la diffusion utilise un nouveau circuit Tor, séparé des requêtes, de sorte qu'un serveur ne peut pas relier la transaction aux requêtes par le circuit. Les serveurs de diffusion sont les opérateurs de requêtes : un opérateur qui a aussi répondu à vos requêtes voit lesquelles de ses adresses figurent dans la transaction et peut deviner par le minutage. La transaction elle-même est publique par nature.
- **Un hôte PayMail.** Apprend : le montant, le paiement, le nom de son propre utilisateur. N'apprend pas : votre adresse IP, vos autres adresses. Comment SimplySats comble l'écart : PayMail passe par Tor sur son propre circuit. Sans Tor, l'app demande d'abord, une fois par paiement, et dit clairement que l'hôte et votre réseau se verront mutuellement.
- **Votre pont relais, si vous en ajoutez un.** Apprend : les transactions que vous envoyez. N'apprend pas : vos adresses. Comment SimplySats comble l'écart : désactivé sauf si vous l'ajoutez. Il passe par Tor comme tout autre serveur. Votre propre pont est le seul moyen pour un serveur de votre choix de voir vos envois.
- **Votre réseau mobile ou Wi-Fi.** Apprend : que le téléphone utilise Tor. N'apprend pas : rien d'autre. Comment SimplySats comble l'écart : Tor cache quels serveurs et ce qui est demandé. « Se connecter sans Tor » est désactivé à chaque démarrage, jamais mémorisé, et affiche une bannière sur chaque écran tant qu'il est actif.
- **Nous.** Apprend : rien. Il n'y a aucun serveur de notre part. Comment SimplySats comble l'écart : il n'y a ni compte, ni statistiques d'usage, ni vérification de mise à jour. Le bouton À propos ne fait que transmettre le lien des versions à votre navigateur, après avoir demandé ; l'app elle-même n'envoie rien. Les journaux ne contiennent aucune clé, aucun mot, aucune adresse ni aucun montant.

Le détail des requêtes, de la répartition et des circuits se trouve dans la référence du dépôt ([Autre documentation](#docs)). Ce que le téléphone vérifie lui-même : [Ce que le téléphone vérifie, et ce à quoi il fait confiance](#verifies).

Suite : [Ce que le téléphone vérifie, et ce à quoi il fait confiance](#verifies).

## Ce que le téléphone vérifie, et ce à quoi il fait confiance {#verifies}

### Vérifié sur le téléphone {#verified}

- **Les en-têtes de bloc.** L'app embarque un point de contrôle et une échelle de hachages depuis le bloc de genèse, et vérifie chaque nouvel
  en-tête : preuve de travail, chaînage, règle de difficulté et règles de temps. La chaîne avec le plus de travail l'emporte. Un
  serveur peut proposer des en-têtes, et chaque en-tête doit porter une vraie preuve de travail, mais un en-tête d'une seule source est pris aussitôt : le téléphone n'attend ni une seconde source ni des blocs par-dessus. Pour un montant important, attendez plusieurs blocs de plus avant de vous y fier.
- **Chaque dépôt.** Un paiement ne compte comme **Prouvée** que lorsque ses octets, une fois hachés, donnent son identifiant de transaction et que sa preuve de Merkle
  remonte jusqu'à la racine de Merkle d'un en-tête que le téléphone détient. Tout le reste est **Signalée**, affiché plus petit et jamais dépensé. ([Solde et Historique](#history))
- **Chaque paiement que vous faites**, avant son départ : la transaction signée est comparée à ce que vous avez vérifié, octet par
  octet (sorties, montants, clé de monnaie, frais, pièces), puis contrôlée de nouveau pour les scripts, les signatures et les plafonds de frais. ([Envoyer](#check-payment))
- **Les signatures de niveau 3** (le niveau 3 est désactivé dans cette version). Chaque signature de l'appareil de signature hors ligne est vérifiée avec la clé que le téléphone dérive lui-même,
  sur la transaction que le téléphone a construite.
- **Les mots que vous tapez.** À la vérification de sauvegarde, à la restauration et à chaque dépense depuis le papier, le téléphone dérive la clé de compte
  à partir de ce que vous avez tapé et la compare à celle du portefeuille. Un mot erroné ou un 25e mot erroné ne signe rien. ([Prouver la sauvegarde](#prove))

### Confiance accordée, et comment elle est limitée {#trusted}

- **Qu'une pièce est toujours non dépensée.** Personne ne peut le prouver. Avant chaque dépense, un second opérateur indépendant est interrogé
  sur chaque pièce ; s'il répond qu'elle est dépensée ou s'il ne la connaît pas, rien n'est signé (sauf si vous réglez le minimum de sources indépendantes à 1 : une pièce sur laquelle aucune seconde source n'a pu répondre demande alors votre case cochée pour ce paiement).
- **Qu'aucun dépôt n'a été caché.** Un serveur peut omettre un paiement. Une restauration à partir des mots et une restauration à partir d'un fichier de sauvegarde interrogent
  deux opérateurs sur chaque adresse et nomment tout opérateur qui a omis ce qu'un autre a signalé ; une xpub en observation seule ne le fait pas.
- **La discrétion des serveurs.** Un serveur apprend sur quelles adresses on l'interroge. Voir [Réseau et confidentialité](#learns).

La liste complète de ce contre quoi l'app se défend, et de ce qu'elle ne peut pas faire, se trouve dans le
modèle de sécurité du guide du dépôt ([Autre documentation](#docs)).

### Une autre application qui couvre l'écran {#overlay}

Certaines applications peuvent s'afficher par-dessus d'autres, et une application hostile pourrait essayer de vous faire toucher autre chose que ce que vous voyez. SimplySats ignore tout toucher qui arrive pendant qu'une autre fenêtre le recouvre, et le dit : « Une autre application s'affiche par-dessus SimplySats. Fermez-la pour continuer. » Sous Android 12 et plus récent, il demande aussi au téléphone de masquer les fenêtres superposées des autres applications tant que SimplySats est ouvert (la permission normale HIDE_OVERLAY_WINDOWS, sans demande), si bien que les gradateurs d'écran, les filtres de lumière bleue et les bulles de discussion disparaissent pendant que vous l'utilisez et reviennent quand vous la quittez. Les services d'accessibilité ne sont pas des superpositions et ne sont pas touchés. Sous Android 7 à 11, où les superpositions ne peuvent pas être masquées, une application de gradation d'écran ou de filtre de lumière bleue fait que SimplySats ignore les touchers jusqu'à ce que cette application soit arrêtée.

### Scanner, copier et le blocage de réception {#scanning}

- **Lumière.** Les écrans de scan d'un téléphone équipé d'un flash ont un bouton de lumière pour lire un code dans le noir. Elle s'éteint quand vous quittez l'écran, quand l'application passe en arrière-plan et quand elle se verrouille.
- **Vitesse.** La taille de la caméra suit le plus grand code qu'un écran peut recevoir. Les scans animés et ceux de l'accueil commencent petits et montent d'un cran si rien ne se lit, et un débit régulier de 30 images par seconde est demandé. Une image qui ne se lit pas est réessayée tournée de 90 degrés, et chaque code que l'application affiche est d'abord vérifié avec le lecteur propre du scanner et redessiné s'il ne se lisait pas.
- **Économiseur de batterie.** L'économiseur de batterie ralentit la caméra : désactivez-le pendant que vous scannez un code animé. Quand il est activé, les écrans de scan et de code affichent un indice d'une ligne avec un bouton qui ouvre les réglages d'économie de batterie du téléphone.
- **Sceaux.** Un sceau d'adresse est dessiné avec une hauteur d'au moins 48 dp à côté d'une adresse et de 96 dp sur la vérification d'un envoi ou d'un balayage, pour pouvoir le comparer au papier.
- **Presse-papiers.** Tout ce que l'application copie (une adresse, un xpub, un ID de transaction, un lien) est marqué comme privé et quitte le presse-papiers après environ deux minutes.
- **Blocage de réception.** Tant que la vérification d'une restauration ou d'un import n'est pas terminée (en cours, annulée, échouée ou reportée), aucune adresse de réception n'est affichée : ni sur Accueil, ni dans la liste de réception, ni sur une feuille de sauvegarde ou d'impression, ni comme destination d'un balayage ou d'un portefeuille à vous. **Vérifier de nouveau** sur Accueil relance la vérification.

## L'Inkan Checker {#inkan}

L'Inkan Checker est un vérificateur de sceaux en direct pour les sceaux de la norme ouverte de sceaux Inkan (BRC-145) : de tout type, ainsi que les sceaux de page des pages papier. Tapez un type et des données, ou un Print ID et un numéro de page, et voyez le sceau et le code au fil de la saisie, pour les comparer à un sceau sur papier ou sur un autre écran.

L'app dessine les sceaux de portefeuille, d'adresse et de version avec la norme Inkan, et tout vérificateur Inkan peut vérifier les sceaux que dessine SimplySats. Le vérificateur de cette app et le vérificateur web Inkan font le même travail. Une app Inkan Checker autonome, pour vérifier des sceaux sans portefeuille, est prévue dans le dépôt Inkan à <https://github.com/RexStarBSV/Inkan>. Elle n'est pas encore disponible.

Le sceau de version de cette app se compare dans [Installer, vérifier et mettre à jour](#install). Sceaux imprimés : [Sauvegardes](#paper).

## Notes de sécurité {#safety}

- **Effacer les données de l'app, ou la désinstaller, efface du téléphone tous les portefeuilles et le déverrouillage.** Seuls vos mots ou un fichier de sauvegarde ramènent un portefeuille. Voir [Si les données sont effacées](#cleared).
- Personne de ce projet ne vous demandera jamais vos mots de récupération, vos clés ou votre code PIN.
- Des mots perdus ne peuvent être récupérés par personne, et les paiements ne peuvent pas être annulés. Vérifiez chaque adresse et chaque montant avant d'envoyer, gardez la sauvegarde papier en lieu sûr, et testez votre restauration avec un petit montant avant de vous y fier.
- Au déverrouillage, chaque mauvais essai de votre code PIN ou mot de passe attend plus longtemps que le précédent.
- Un `backup.json` déchiffré et un PDF de mots sont aussi secrets que les mots : supprimez-les quand vous avez fini ([Ouvrir votre fichier de sauvegarde](#open-file)).
- Ne tapez une clé papier que sur un téléphone de confiance : le balayage avertit quand elle a été tapée sur un téléphone en ligne ([Balayer une clé papier](#sweep)).
- L'app avertit, et refuse de créer des portefeuilles, de prendre des mots ou des clés, ou de dépenser, quand elle détecte qu'elle tourne dans un cloneur ou une app d'espace virtuel (un portefeuille existant peut encore être affiché, sauvegardé et effacé) ; dans un autre espace utilisateur (un second utilisateur, un profil professionnel, Secure Folder), elle le signale seulement et ne refuse rien.
- Ce que l'app collecte est écrit dans l'avis de confidentialité du dépôt : rien.

Voir aussi : [Aucune garantie, et votre responsabilité](#warranty) et [Signaler un problème de sécurité](#security-report).

## Installer, vérifier et mettre à jour {#install}

SimplySats est une app Android (Android 7.0 ou plus récent ; le niveau 1 demande Android 11 ou plus récent). Elle est publiée sur la page des versions du dépôt (https://github.com/RexStarBSV/SimplySats/releases) sous les noms
`simplysats-universal.apk` (téléphones : un seul fichier pour arm64-v8a et armeabi-v7a) et `simplysats-emulator-x86_64.apk`
(**émulateurs seulement, pas pour les téléphones**). La page liste le SHA-256 de chaque APK et porte son **sceau de version** de la norme ouverte de sceaux Inkan (BRC-145).

### Avant d'installer {#before-install}

Avant d'installer, sur un ordinateur :

1. Téléchargez `simplysats-universal.apk`. N'utilisez le fichier x86_64 que dans un émulateur.
2. Calculez son SHA-256 et comparez-le à la page des versions :
   - Linux : `sha256sum <file>.apk`
   - macOS : `shasum -a 256 <file>.apk`
   - Windows : `certutil -hashfile <file>.apk SHA256`
3. Comparez le code `ik1` complet du sceau de version (`ik1` et 64 chiffres hexadécimaux de plus). La version porte un fichier annexe (`<apk>.inkan.json`)
   et l'image du sceau (`<apk>.inkan.png`). Le sceau est calculé à partir du SHA-256 de l'APK. L'image et le
   `short_code` plus court du fichier annexe sont des étiquettes pour reconnaître un fichier, jamais un contrôle : ils contiennent peu de bits, et quelqu'un qui peut
   forcer un fichier modifié pourrait en fabriquer un qui correspond. Le SHA-256 (étape 2) et le code complet sont le vrai contrôle. Un vérificateur
   Inkan recalcule le sceau à partir du fichier téléchargé : le [vérificateur web](https://rexstarbsv.github.io/Inkan/web/inkan-verify.html)
   fonctionne dans un navigateur et ne demande aucun compte (voir [L'Inkan Checker](#inkan)).
4. Vérifiez le certificat de signature : lancez `apksigner verify --print-certs simplysats-universal.apk` (`apksigner` se trouve dans le dossier build-tools
   du SDK Android, qui n'est généralement pas dans le PATH). La ligne `Signer #1 certificate SHA-256 digest` doit être égale à
   la ligne de `releases/signing-certificate.sha256.txt` dans ce dépôt, à l'étiquette (tag) de la version. Ce fichier est la seule valeur
   conservée à part de la page des versions et qui ne change pas d'une version à l'autre : quelqu'un qui peut remplacer les
   fichiers de la page des versions ne peut donc pas aussi la modifier. Si le fichier ne contient encore aucune valeur, aucune version n'a été signée avec la clé.

Personne de ce projet ne vous demandera jamais vos mots de récupération, vos clés ou votre code PIN.

Un seul verrou d'application (PIN ou mot de passe) couvre tous les portefeuilles du téléphone. Le 25e mot facultatif d'un portefeuille et le mot de passe de chaque fichier de sauvegarde sont des secrets distincts, chacun à part.

Le verrou : une seule règle pour tous les portefeuilles, y compris ceux en observation seule : un PIN de 10 chiffres ou plus ou un mot de passe de 8 caractères ou plus. Un verrou plus court issu d'une version plus ancienne ouvre encore l'application, puis l'application en demande un nouveau avant de continuer (les données du portefeuille ne sont pas touchées). PIN ou mot de passe erroné : les 4 premiers essais sont libres, puis l'attente double de 1 seconde jusqu'à 5 minutes. Rien n'est jamais effacé. Le tableau complet est dans le modèle de sécurité du guide du dépôt ([Autre documentation](#docs)).

L'application se verrouille aussi toute seule quand elle reste au premier plan, déverrouillée, pendant 5 minutes sans toucher ni touche. Menu > Verrouillage automatique le règle sur 1, 2, 5, 10 ou 15 minutes ; il n'y a pas de « jamais ». Un code QR animé ou une analyse en cours ne compte pas comme une utilisation, et un paiement en cours d'envoi ou un fichier de sauvegarde en cours d'écriture se termine avant le verrouillage, pour 5 minutes de plus au maximum.

### Après l'installation {#after-install}

Après l'installation, Plus > À propos et licences affiche le nom du paquet (il doit être
`io.github.rexstarbsv.simplysats` ; les Infos sur l'app d'Android ne l'affichent pas), le nom et le code de version, le
SHA-256 du fichier de l'app installée, son code et son sceau, le SHA-256 du certificat de signature et le commit source. Une app
falsifiée, ou une copie, peut mentir sur elle-même : le contrôle solide est donc celui fait sur l'ordinateur, avant l'installation. L'app
avertit aussi, et refuse de créer des portefeuilles, de prendre des mots ou des clés, ou de dépenser, quand elle détecte qu'elle tourne dans un cloneur ou une
app d'espace virtuel (un portefeuille existant peut encore être affiché, sauvegardé et effacé) ; dans un autre espace utilisateur (un second utilisateur, un
profil professionnel, Secure Folder), elle le signale seulement et ne refuse rien. Une imitation avec un autre nom de paquet ne se voit pas
de l'intérieur (l'app ne demande pas la permission de lister les autres apps) : seuls les contrôles ci-dessus l'attrapent.

Permissions : `INTERNET` (utilisée seulement après le passage en ligne), `CAMERA` (scan des codes QR), `ACCESS_NETWORK_STATE` (une permission normale :
elle permet à l'app de demander au téléphone si un réseau est connecté, pour distinguer « pas de réseau » de « Tor est bloqué » ; elle ne lit rien d'autre
et n'envoie rien), les permissions biométriques de la bibliothèque d'empreinte digitale, et `io.github.rexstarbsv.simplysats.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (une permission de signature de la bibliothèque androidx.core qui protège les propres récepteurs de l'app). Elle utilise aussi la permission normale `HIDE_OVERLAY_WINDOWS` (sans demande) : à partir d'Android 12, elle demande au téléphone de masquer les fenêtres superposées des autres applications tant que SimplySats est ouverte. L'app ne cherche aussi que les deux noms de paquet de Tor Browser (une requête de paquets, pas une permission) pour savoir si Tor Browser est installé ; elle ne voit aucune autre application. La version de publication échoue en présence de toute autre permission.

### Mise à jour {#updating}

Vous avez déjà une version antérieure ? Installez le nouvel APK PAR-DESSUS l'ancienne app et appuyez sur Mettre à jour. Ne désinstallez PAS l'app d'abord, et n'effacez PAS ses données : l'un comme l'autre efface tous les portefeuilles du téléphone, et seuls vos mots de récupération les ramènent ([Notes de sécurité](#safety)). Quand une nouvelle bêta arrive, trouvez-la sous Plus > À propos et licences, ou suivez les versions du dépôt. La version, le commit source, le SHA-256 du certificat de signature et les codes de sceau (`ik1`) d'une version figurent sur sa page de version GitHub
et, avec la version suivante, dans `releases/<version>/`. Un arbre étiqueté ne peut pas contenir ses propres empreintes.

L'image du sceau et le code court ne sont que des étiquettes ; le SHA-256 et le code complet sont le contrôle. Les enregistrements de chaque version (fichiers de sceau, `SHA256SUMS`, empreinte du certificat) se trouvent dans le dossier `releases/` du dépôt.

### Compilations {#builds}

La compilation est reproductible : aucune heure de compilation n'entre dans l'APK, les dépendances sont figées, et deux compilations propres du même commit donnent le même APK non signé. La bibliothèque Tor est intégrée à l'app, et une compilation sans bibliothèque Tor complète échoue ; elle ne produit jamais une app qui fonctionne sans Tor. Les étapes de compilation sont dans le dépôt (https://github.com/RexStarBSV/SimplySats). `gold/` contient des vecteurs de test figés que chaque compilation exécute, et `gold/FORMAT-LEDGER.md` liste chaque format que le téléphone écrit. Une version de format n'est jamais redéfinie ; un changement est une nouvelle version, et chaque version publiée doit toujours ouvrir chaque ancienne. Les constantes de restauration (`m/44'/0'/0'`, chaînes 0 et 1, P2PKH, clés compressées, version d'adresse `0x00`, limite d'écart 20) ne pourront jamais être modifiées.

## Compatibilité avec d'autres portefeuilles {#interop}

Ce qui est connu pour fonctionner, avec l'endroit où c'est décrit. Rien ici ne désigne un portefeuille précis comme capable d'ouvrir les mots de SimplySats : cela n'est affirmé qu'après un test concret.

- **Tout outil BIP 39 qui accepte un chemin personnalisé.** Vos mots, le chemin `m/44'/0'/0'`, des adresses P2PKH ordinaires, une anticipation de 20 adresses inutilisées. SimplySats ne cherche pas dans d'autres chemins. Voir [Restaurer et importer](#restore-words).
- **SimplyCash, à sens unique.** Ses pièces passent dans un portefeuille SimplySats, avec ses deux dérivations analysées. Voir [Importer depuis un autre portefeuille](#import-cash).
- **Mots Electrum et ElectrumSV, à sens unique.** Les mots du type standard (Electrum 2 et suivants, ElectrumSV), avec leur extension de graine s'ils en ont une, et les anciens mots Electrum 1.x sont lus par Plus > Importer depuis un autre portefeuille, et leurs pièces sont balayées vers un portefeuille SimplySats. Les mots Electrum segwit et à deux facteurs ne sont pas lus. Une phrase qui convient à deux types de portefeuille est cherchée des deux façons et vous choisissez. Voir [Importer depuis un autre portefeuille](#import-cash).
- **Autres portefeuilles BIP 39, à sens unique.** Leurs mots à `m/44'/0'/0'`, `m/44'/236'/0'`, `m/44'/145'/0'` ou à un chemin que vous saisissez, balayés de la même façon.
- **Clés papier de n'importe quel portefeuille.** Un balayage lit les clés WIF (compressées ou non) et les clés BIP 38 (les deux sortes). Voir [Balayer une clé papier](#sweep).
- **PayMail, envoi seulement.** Destinations de paiement (BRC-28) et paiements BEEF (BRC-70), vérifiés auprès de quatre hôtes publics le 2026-12-06 sans aucun paiement envoyé (voir [Normes BRC utilisées](#brc)). La réception par PayMail n'est pas prise en charge. Voir [Envoyer](#paymail).
- **Liens et codes QR `bitcoin:` (BIP 21).** Ils ouvrent Envoyer avec l'adresse et le montant déjà remplis. Voir [Envoyer](#send).
- **Un appareil de signature hors ligne.** Tout appareil de signature hors ligne qui parle le format d'échange des signataires à froid, transporté par QR animé (BRC-225). Le niveau 3 est désactivé dans les versions de publication. Voir [Les trois niveaux de froid](#levels).
- **Observation seule.** La feuille papier porte un code QR de xpub que d'autres outils d'observation peuvent lire, et SimplySats peut observer n'importe quelle xpub de compte. Voir [Sauvegardes](#paper) et [Observer un portefeuille](#watch).
- **Serveurs ElectrumX publics.** Protocole 1.4, par Tor. Voir [Réseau et confidentialité](#privacy).
- **Sceaux Inkan (BRC-145).** Tout vérificateur Inkan peut vérifier les sceaux que dessine SimplySats. Voir [L'Inkan Checker](#inkan).

Connu pour ne pas fonctionner :

- Les graines Electrum et ElectrumSV comme portefeuille restauré : détectées et expliquées, pas ouvertes (l'import depuis un autre portefeuille balaie leurs pièces vers ici ; voir [Graines Electrum](#electrum)).
- Applications BRC-100.
- D'autres types d'adresses ou chemins, par exemple BIP 84.
- La réception par PayMail.
- BEEF atomique (BRC-95).

## Normes BRC utilisées {#brc}

Un BRC est un Bitcoin Request for Comments : les spécifications ouvertes de l'écosystème BSV, maintenues dans le [dépôt des BRC](https://github.com/bsv-blockchain/BRCs). Les statuts reflètent le code de cette version.

Dans le statut, AUTHORED signifie que l'auteur de ce portefeuille a écrit la norme ; IMPLEMENTED et PARTIAL disent dans quelle mesure le code la réalise.

- **BRC-10: Merkle proof standardised format.** Utilise la forme de preuve (index, nœuds frères, cible) pour vérifier un paiement par rapport à un en-tête de bloc ; la preuve est construite à partir de la branche de Merkle qu'envoie un serveur Electrum, et le JSON BRC-10 d'un indexeur n'est pas lu. Status: PARTIAL: the proof shape and check only. Where: `core/.../Tsc.kt`.
- **BRC-28: Paymail Payment Destinations.** Demande à un hôte PayMail où envoyer, pour l'envoi par PayMail ; un hôte qui n'a que la destination de base n'est payé qu'à une seule adresse simple. Status: PARTIAL: sender side only; one read-only live probe over Tor reached four public hosts (see below), no payment sent. Where: `core/.../paymail/PayMail.kt`.
- **BRC-62: Background Evaluation Extended Format (BEEF) Transactions.** Construit le BEEF remis à un hôte PayMail ; le BEEF entrant n'est pas lu par l'app (le lecteur n'existe que pour les tests). Status: PARTIAL: builds only. Where: `core/.../Beef.kt`, `paymail/PaymentBeef.kt`.
- **BRC-70: Paymail Receive BEEF.** Envoie un paiement à un hôte PayMail sous forme de BEEF. Status: PARTIAL: sender side only; one read-only live probe over Tor reached four public hosts (see below), no payment sent. Where: `core/.../paymail/PaymentBeef.kt`.
- **BRC-74: BSV Unified Merkle Path (BUMP) Format.** Construit les preuves de Merkle à l'intérieur du BEEF et vérifie chacune par rapport à un en-tête que le téléphone détient avant l'envoi ; le lecteur n'existe que pour les tests. Status: PARTIAL: builds and checks; the app reads none. Where: `core/.../Bump.kt`.
- **BRC-145: Registry-Free Typed Content Anchor with On-Chain Code Provenance.** Dessine les sceaux de portefeuille, d'adresse et de version (Inkan). Status: AUTHORED; anchor layer IMPLEMENTED, checked against the standard's vectors. Where: `inkan/`, `core/.../data/InkanSeals.kt`.
- **BRC-221: Deterministic, Order-Independent Coin Selection for Privacy Wallets.** Choisit les pièces à dépenser, de la même façon sur chaque appareil. Status: AUTHORED; IMPLEMENTED, checked against the standard's vectors. Where: `core/.../CoinSelection.kt`.
- **BRC-225: Animated-QR Air-Gap Transport for Arbitrary Payloads.** Transporte un envoi vers l'appareil de signature hors ligne et la signature en retour. Status: AUTHORED; IMPLEMENTED (draws 160-byte frames, reads any size). Where: `core/.../signer/AnimatedQr.kt`.

PayMail face à de vrais hôtes : le 2026-12-06, une sonde ponctuelle, activée sur demande, a exécuté le client PayMail de production par Tor contre les hôtes publics simply.cash, relayx.io, twetch.com et handcash.io, avec des alias inventés. Elle a lu le document de capacités et l'enregistrement SRV de chaque hôte et a demandé une destination de paiement. Trois hôtes (simply.cash, relayx.io, handcash.io) ont répondu par un « not found » ou « bad request » net pour l'alias inconnu, et le client a signalé chacun comme un refus typé ; twetch.com a servi une page web au lieu d'un document PayMail et la requête s'est terminée par un refus typé. Chaque requête est passée par Tor, sans aucune connexion directe. Ce qui n'a pas été testé en réel : toute requête signée, la validation de l'expéditeur, la recherche de clé publique, la réception d'une transaction ou d'un BEEF, le chemin de succès pour un alias existant, les redirections (aucun hôte n'a redirigé : ces règles ne sont donc couvertes que par des tests unitaires), les hôtes onion et les échecs TLS. Aucun argent n'a été envoyé. Les hôtes changent : il s'agit donc d'une observation datée, pas d'une garantie qu'un hôte acceptera un paiement. La sonde est `LivePayMailProof` dans `core/src/test/.../paymail/` et ne s'exécute que sur demande (`SIMPLYSATS_LIVE=1`) ; elle ne fait pas partie de l'exécution normale des tests. Le second résolveur DNS sur HTTPS (Quad9) répond sans longueur déclarée ; ce chemin est couvert par des tests unitaires, pas par une exécution en réel.

Non pris en charge, bien que les spécifications existent : BRC-100 (l'interface de portefeuille d'application, voir [Ce qu'il n'est pas](#is-not)), BRC-95 (BEEF atomique : les paiements sont envoyés sous forme de BEEF simple) et BRC-30 (format étendu, retiré du code).

## Différences avec SimplyCash {#simplycash}

SimplyCash était un portefeuille BSV de Simply Cash Limited, publié sous licence MIT. Il avait une forme courte et claire : un
solde, un grand code QR de réception, un petit menu, et un flux de portefeuille à froid entre deux téléphones. Sa dernière modification de code date du
2020-08-19 UTC (commit `773d541` ; la source indique la version 0.0.99, sa dernière version étiquetée est v0.0.98), il y a plus de six ans, et sa pile technique (Ionic 3, Angular 5,
Cordova Android 8.1) ne peut plus être distribuée sur l'Android actuel. Il dépendait aussi de son propre serveur de synchronisation. SimplySats existe
pour donner à cette forme un foyer maintenu et repensé pour le stockage à froid de BSV. Les écrans, la mise en page, la navigation et le flux
sont conservés. Le code ne l'est pas : SimplySats est réécrit en Kotlin, et aucun fichier source, feuille de style, image ou chaîne de l'amont
n'est livré.

- **Maintenance.** SimplyCash (dernière ligne de version 0.0.99) : dernière modification de code 2020-08-19 UTC ; dernière version étiquetée v0.0.98. SimplySats : maintenu.
- **Pile de l'app.** SimplyCash : Ionic 3, Angular 5, Cordova (clés dans une vue web). SimplySats : Kotlin natif et Jetpack Compose.
- **Données de chaîne.** SimplyCash : son propre serveur de synchronisation ; la xpub du portefeuille lui était envoyée à la connexion. SimplySats : serveurs ElectrumX publics d'opérateurs différents, par Tor ; la xpub ne quitte jamais le téléphone.
- **Solde.** SimplyCash : tel que rapporté par le serveur. SimplySats : prouvé sur le téléphone par rapport à des en-têtes de bloc vérifiés.
- **Réseau.** SimplyCash : direct. SimplySats : hors ligne à chaque démarrage, Tor par défaut.
- **Chemin de dérivation.** SimplyCash : `m/44'/145'/0'`, champ de chemin en texte libre, dérivation non standard avant la 0.0.80. SimplySats : `m/44'/0'/0'` pour la vie, aucun champ de chemin.
- **Étape de sauvegarde.** SimplyCash : portefeuille créé en silence, pouvait recevoir aussitôt. SimplySats : chaque mot retapé avant la première réception.
- **25e mot.** SimplyCash : stocké à côté des mots. SimplySats : jamais stocké.
- **Clés au repos.** SimplyCash : clé tirée directement du mot de passe, sans sel, sans contrôle d'intégrité ; une clé constante quand la protection était désactivée. SimplySats : Argon2id plus le matériel sécurisé du téléphone ; pas de « protection désactivée ».
- **Stockage à froid.** SimplyCash : un second téléphone exécutant l'app. SimplySats : papier (niveau 2) ou appareil de signature hors ligne compatible (niveau 3).
- **Sécurité de la restauration.** SimplyCash : aucune limite d'adresses inutilisées. SimplySats : jamais plus de 20 adresses inutilisées au-delà du dernier paiement prouvé.
- **Sauvegarde chiffrée.** SimplyCash : aucune. SimplySats : un fichier age, lisible sur n'importe quel ordinateur.
- **Clés papier.** SimplyCash : balayage. SimplySats : balayage de WIF et BIP 38 (les deux sortes), pièces prouvées seulement.
- **PayMail.** SimplyCash : envoi et réception (`handle@simply.cash`). SimplySats : envoi seulement, pas d'identifiant (handle).
- **Retiré.** De SimplySats : paiements marchands (BIP 270), contacts et notes, export de clé privée, partage social, envoi rapide par presse-papiers, liens d'explorateur de blocs activés par défaut (un Ouvrir dans l'explorateur facultatif, désactivé par défaut, existe désormais, voir Réseau et confidentialité), annonces et invites de mise à jour, notifications, flux automatique de cours en monnaie fiduciaire (vous pouvez saisir votre propre taux), iOS.

Pour amener vos pièces SimplyCash, voir [Importer depuis un autre portefeuille](#import-cash).

Thème : chaque installation démarre en Sombre. Le menu, puis Thème, propose Comme le téléphone, Clair et Sombre, et l'app se souvient de votre choix. Android n'a un thème sombre pour tout le téléphone qu'à partir d'Android 10 ; sous Android 7, 8 et 9, Comme le téléphone affiche donc toujours le thème clair. Effacer les données de l'app remet le choix sur Sombre.

Copier et coller : un appui long copie un code de sceau (le code complet), une adresse affichée (l'adresse complète), un nom PayMail ou le code d'une demande de paiement (le lien de paiement). Un appui long sur un sceau agrandi propose Copier le code, Partager l'image et Enregistrer l'image, un PNG nommé d'après le code court et sans métadonnées. Le collage fonctionne dans les champs publics (xpub, Inkan Checker, carnet d'adresses, PayMail, adresse d'envoi et montants) et reste bloqué pour les mots de récupération, les clés privées et les mots de passe. Un montant en BSV de plus de 8 décimales est refusé. Le point est la marque décimale ; une virgule ne groupe que les milliers (1,000) et toute autre virgule est refusée.

## Langues {#languages}

L'app existe en anglais, allemand, espagnol, français, japonais, portugais, russe et chinois (simplifié). Les
traductions sont nouvelles, et l'app le dit. Les mots BIP 39 d'un nouveau portefeuille sont toujours en anglais. Ce manuel suit la langue de l'app et se rabat sur l'anglais. Pour signaler ou corriger un problème de traduction, voir la page des traductions du dépôt ([Autre documentation](#docs)).

## Signaler un problème de sécurité {#security-report}

Signalez les problèmes de sécurité en privé, par le signalement privé de vulnérabilités de GitHub sur ce dépôt
(Security, puis Report a vulnerability). Si vous ne pouvez pas l'utiliser, écrivez à **SimplySats@protonmail.com** (ou à l'auteur à
**RexStarBSV@protonmail.com**). N'ouvrez pas de ticket public pour un problème de sécurité. Indiquez la version ou le
commit, ce que vous avez trouvé et comment le reproduire. N'envoyez jamais vos mots, vos clés ni un fichier de sauvegarde contenant de vraies pièces.
Le dépôt a une page de politique de sécurité.

## Aucune garantie, et votre responsabilité {#warranty}

SimplySats est un logiciel libre fourni tel quel, sans garantie d'aucune sorte, comme le dit la licence MIT. Vous êtes
responsable de vos mots de récupération, de votre mot de passe et de vos paiements. Des mots perdus ne peuvent être récupérés par personne, et les
paiements ne peuvent pas être annulés. Vérifiez chaque adresse et chaque montant avant d'envoyer, gardez la sauvegarde papier en lieu sûr, testez votre
restauration avec un petit montant avant de vous y fier, et lisez ce que l'app ne fait pas dans le
modèle de sécurité. L'app affiche le même avis sous Plus. Ce que l'app collecte est
écrit dans l'avis de confidentialité : rien. Voir aussi [Notes de sécurité](#safety).

## Crédits et licences {#credits}

SimplySats est publié sous la **licence MIT**, avec deux lignes de copyright :

```
Copyright (c) 2018 Simply Cash Limited
Copyright (c) 2026 RexStarBSV
```

- **SimplyCash** (MIT, Copyright (c) 2018 Simply Cash Limited) : SimplySats en est un fork et une refonte. La disposition des écrans
  et le flux sont basés sur le portefeuille Simply Cash. « Simply Cash » et « SimplyCash » sont des noms de leur propriétaire, utilisés ici uniquement pour
  dire d'où vient la conception. Aucun visuel de marque, identifiant d'app ou clé de signature de l'amont n'est utilisé.
- **La norme ouverte de sceaux Inkan (BRC-145)** : le moteur Kotlin est repris tel quel sous `inkan/` sous la licence Apache
  2.0, avec ses fichiers LICENSE et NOTICE. Ses vecteurs de conformité sont sous CC0. La marque Inkan n'est pas utilisée.
- **age** v1.2.1 (filippo.io/age, BSD-3-Clause) : l'outil de déchiffrement fourni, compilé depuis les sources, avec sa licence dans
  `app/src/main/assets/decrypt/AGE-LICENSE.txt` et les licences du code Go qui y est compilé dans `GO-LICENSES.txt`.
- **Arti** (le Tor Project, MIT OR Apache-2.0) et chaque crate qu'il lie, chacun sous sa propre licence ; la liste et chaque
  texte se trouvent dans THIRD-PARTY-NOTICES, produit à partir de `tor-shim/Cargo.lock` par `tools/third_party_notices.py`.
- **Bouncy Castle** (licence de type MIT) ; **AndroidX, Jetpack Compose, CameraX, Kotlin, kotlinx.coroutines, ZXing**
  (Apache-2.0) ; **desugar_jdk_libs** (GPL-2.0 avec l'exception Classpath) ; **libyuv** dans CameraX (BSD-3-Clause).
- **La liste de mots anglaise BIP 39**, de python-mnemonic (MIT, Pavol Rusnak), et **les neuf autres listes de mots BIP 39
  officielles** de bitcoin/bips (MIT), lues uniquement par l'import depuis un autre portefeuille. **La liste de mots Electrum 1.x** (1626 mots, MIT, Copyright (C) 2011 thomasv@gitorious), tirée d'Electrum, lue uniquement par cet import pour les anciennes phrases Electrum.
- **hbgnostic/simplycash-recovery** (MIT) : la structure de clés de SimplyCash, y compris la dérivation d'avant la 0.0.80 et la
  clé d'identité à `/2/0`, a été recoupée avec son exposé et son code. Aucun code de ce projet n'est dans SimplySats.

La liste complète des avis de tiers se trouve dans NOTICE, les textes de licence dans THIRD-PARTY-NOTICES,
et l'app embarque les deux fichiers avec LICENSE : Plus > À propos et licences les affiche quand vous touchez les lignes de licence et de bibliothèque.

## Autre documentation {#docs}

Le dépôt se trouve à https://github.com/RexStarBSV/SimplySats. Son dossier docs contient le guide d'utilisation complet et la référence technique.

- Feuille de route de gouvernance : qui maintient SimplySats aujourd'hui et comment le contrôle doit se répartir.
- Guide d'utilisation : installer, mettre à jour et migrer, premiers pas, créer un portefeuille, changer le niveau d'un portefeuille, recevoir, votre solde, envoyer, mes pièces sont retenues,
  dépenser depuis le papier, appareil de signature hors ligne (désactivé dans cette version),
  sauvegardes, lire votre sauvegarde papier, Inkan Checker, restaurer, importer un portefeuille, balayer une clé papier,
  importer depuis un autre portefeuille, réseau,
  langues, modèle de sécurité,
  dépannage et FAQ.
- Référence technique : clés et chemins, en-têtes,
  preuves et états, requêtes et confidentialité,
  règles d'écart, dépenses,
  format du fichier de sauvegarde, format d'échange du niveau 3 (désactivé dans cette version),
  formats de stockage, vecteurs gold,
  compilation et versions, maintenance.

Retour en haut : [Sommaire](#contents).
