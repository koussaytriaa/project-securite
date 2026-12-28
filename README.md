# P3 - Transaction fantôme

Mini-projet Sécurité Informatique, 3LI ESSTHS 2026/2027.
Auteurs : Koussay Triaa et Med Youssef Layouni (binôme)

## Sujet

Une mini-banque TCP locale, dans la continuité du TP3. Un virement enregistré reste correct même si
le serveur s'arrête avant de répondre et que le client renvoie sa demande. Un contrôleur indépendant
le vérifie à partir du journal du serveur et de l'historique du client.

## Vidéo

[P3_Transaction_fantome.mp4](P3_Transaction_fantome.mp4) : présentation, démonstration et explication du code (4 min).

## Installation

Il faut un JDK 17 ou plus, sans bibliothèque externe. Sous Windows, dans le dossier du projet :

    .\check-env.cmd
    .\build.cmd

Les scripts utilisent le JDK d'Android Studio s'il est présent, sinon `JAVA_HOME`.
Pour en imposer un autre : `set P3_JDK=C:\chemin\du\jdk` (cmd) ou `$env:P3_JDK="C:\chemin\du\jdk"` (PowerShell).

Sans les scripts :

    javac -encoding UTF-8 -d out/classes src/*.java test/*.java
    java -cp out/classes ServerV0

## Lancement

| Commande | Rôle |
|---|---|
| `.\server.cmd` | Serveur sur 127.0.0.1:6200, avec A=100 et B=50 si le journal est vide |
| `.\server.cmd A=500 B=0 C=20` | Autres comptes, si le journal est vide |
| `.\client.cmd BAL A` | Lire un solde |
| `.\client.cmd TX r1 A B 30` | Virer 30 de A vers B avec l'identifiant r1 |
| `.\client.cmd --retry TX r1 A B 30` | Relancer la même demande jusqu'à une réponse |
| `.\client.cmd TX r1 A B 30 + TX r2 A B 20` | Envoyer plusieurs demandes en même temps |
| `.\checker.cmd` | Contrôler `data\journal.log` et `data\history.log` |
| `.\reset.cmd` | Effacer les deux fichiers (serveur arrêté) |

Le client sépare les champs par des espaces, car `|` a un autre sens dans un terminal.

## Reproduire la démonstration

Version automatique, avec un vrai serveur arrêté brutalement : `.\demo.cmd`

Version manuelle, avec deux terminaux :

| Étape | Terminal | Commande | Résultat attendu |
|---|---|---|---|
| 1 | 1 | `.\reset.cmd` puis `.\server.cmd --crash=after-save:r1` | A=100, B=50 |
| 2 | 2 | `.\client.cmd TX r1 A B 30` | Pas de réponse, le serveur s'arrête |
| 3 | 2 | `.\checker.cmd` | r1 : client SANS_REPONSE, journal ENREGISTRE, A=70, B=80 |
| 4 | 1 | `.\server.cmd` | REPRISE, A=70, B=80 |
| 5 | 2 | `.\client.cmd TX r1 A B 30` | Même résultat, sans second débit |
| 6 | 2 | `.\client.cmd TX r1 A B 35` | `ERR\|ID_COLLISION` |
| 7 | 2 | `.\checker.cmd` | VERDICT : CONFORME |

Le dossier `exemples/` contient le journal, l'historique et le rapport produits par `demo.cmd`.
Le journal est identique à chaque exécution : il ne contient pas d'heure (elle est affichée dans la console).

## Organisation du code

| Classe | Rôle |
|---|---|
| `Protocol` | Vérifie le format d'une demande |
| `LineReader` | Lit une ligne : 512 octets et 1,5 s au maximum |
| `Ledger` | Soldes et identifiants connus, un seul virement à la fois |
| `Journal` | Écrit chaque ligne sur le disque avant de continuer |
| `ServerV0` | Connexions TCP, 4 travailleurs et 8 places d'attente |
| `TestSwitch` | Points d'arrêt utilisés par les tests |
| `Client`, `History` | Client de test et historique de ses envois |
| `Checker` | Contrôle indépendant, sans utiliser `Ledger`, `Journal` ni `Protocol` |

Formats :

    Demande    : TX|r1|A|B|30        ou BAL|A
    Réponse    : OK|TX|r1|A=70|B=80  ou OK|BAL|A|70  ou ERR|CODE
    Journal    : INIT|A=100|B=50
                 TX|r1|A|B|30 => OK|TX|r1|A=70|B=80
    Historique : ENVOI|1|TX|r1|A|B|30
                 REPONSE|1|...  ou SANS_REPONSE|1  ou NON_ENVOYE|1

## Points d'arrêt et règle de reprise

Ordre d'un virement : calculer le résultat, **l'écrire et le forcer sur le disque**, modifier la mémoire, répondre.

| Arrêt | Déclenchement | État après redémarrage |
|---|---|---|
| Avant l'enregistrement | `--crash=before-save:ID` | Le virement n'a pas eu lieu ; la relance l'exécute |
| Pendant l'écriture | Ligne sans fin, voir `JournalTest` | La ligne incomplète est supprimée : elle n'a jamais été confirmée |
| Après l'enregistrement, avant la réponse | `--crash=after-save:ID` | Le virement a eu lieu ; la relance rend le résultat enregistré |

`--pause=before-save:ID` et `--pause=after-save:ID` ralentissent un virement de 3 s pour observer la concurrence.

**Reprise :** le serveur relit le journal, refait chaque virement et compare avec le résultat enregistré.
Une ligne complète mais incohérente bloque le démarrage, et le fichier n'est pas modifié.

**Identifiants :** même ID et mêmes données, le résultat enregistré est rendu. Même ID et données différentes,
`ERR|ID_COLLISION`. Un refus `ERR|FUNDS` est aussi enregistré : pour réessayer, il faut un nouvel ID.

**Sans réponse, le résultat est inconnu.** Seul le journal permet de savoir si le virement a eu lieu.

## Tests

`.\test-all.cmd` lance tout ; `.\test.cmd LedgerTest` lance un seul test.

| Test | Ce qu'il vérifie |
|---|---|
| `ProtocolTest` | Demandes acceptées et refusées |
| `LedgerTest` | Idempotence et 12 threads simultanés, 500 tours |
| `JournalTest` | Reprise, ligne incomplète, journal falsifié, écriture impossible |
| `ServerTest` | Découpage TCP, taille, client lent, saturation |
| `SecurityTest` | Attaques décrites ci-dessous |
| `CheckerTest` | 6 cas corrects acceptés et 11 fraudes détectées |
| `Demo` | Les quatre tests du sujet |
| `CrashStressTest` | 8 arrêts brutaux pendant que 4 clients envoient |

## Analyse de sécurité

Ces attaques ont d'abord réussi contre notre serveur ou notre client, puis ont été corrigées :

| Attaque | Correction |
|---|---|
| Une page Web envoie un POST vers 127.0.0.1:6200 avec un virement caché | Une ligne invalide ferme la connexion |
| 4 clients gardent leur connexion et bloquent tout le service | Une connexion dure 4 s au maximum |
| 4 clients ne lisent jamais les réponses | La même limite interrompt aussi l'écriture |
| Des identifiants sans fin remplissent la mémoire et le disque | 100 000 identifiants au maximum, puis `ERR\|FULL` |
| Un faux serveur ajoute des lignes dans l'historique du client | Une réponse au format inattendu est rejetée |
| Un saut de ligne cache une seconde demande | Le client refuse les caractères de contrôle |

Limites restantes :

- **Pas d'authentification.** Tout programme local peut demander un virement ou utiliser un ID avant son propriétaire.
  Le TP3 répond à ce problème avec HMAC et TLS, que le sujet P3 ne demande pas.
- **Fichiers modifiables.** Une personne qui modifie de façon cohérente le journal et l'historique n'est pas détectée.
- **Saturation.** Un programme local qui ouvre sans cesse des connexions peut encore ralentir le service.
- **Coupure de courant.** L'écriture est forcée avec `sync()`, mais seul l'arrêt brutal du processus a été testé.

## Aide extérieure

Une IA, Claude Code (Anthropic), a été utilisée pour préparer l'environnement, écrire le code, les tests
et la documentation, et expliquer le fonctionnement.
