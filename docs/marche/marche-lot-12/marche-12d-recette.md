# 12D · Recette et réserves

## Lire les preuves

Le [registre CSV](marche-12d-tests.csv) utilise le point-virgule et conserve les échecs. Dans les [sources](marche-12d-sources.zip), `preuves/<passage>/trace.json` contient les actions observées, les méthodes, chemins HTTP et statuts, les signaux SSE observés et les extraits DOM. Les journaux SQL portent le nom de l’étape. Les [visuels](marche-12d-visuels.zip) sont indexés par scénario, taille et compte, avec une empreinte et le chemin de trace dans les sources. Les captures portant la mention incident expliquent un arrêt intermédiaire. Les observations réelles utilisent des contextes Edge distincts et les formulaires du client. L’authentification est synthétique. Le temps et les stocks initiaux sont préparés sur le banc. Les simulations navigateur et les tests JVM de routes restent séparés de ces observations.

Les lectures de contrôle utilisent le pilote JDBC local. Le helper vérifie d’abord le répertoire réel, l’identifiant de pg_control, le nom inazuma_market_disposable, l’écoute sur 127.0.0.1, le port, le rôle et la liste exacte des rôles et bases. Les ports PostgreSQL sont 55432 pour les tests et 55434 pour les sessions. Les autres ports du banc sont 5183, 54321 et 18082. PostgreSQL 17.12, JDK 21.0.6 et Node 24.22.1. Les processus enfants ont une liste fermée de variables, Gradle et npm fonctionnent hors ligne. Les identifiants de cluster sont dans les fichiers verify.log. Les fichiers cleanup.json attestent la suppression des répertoires jetables et l’absence de ports résiduels.

## D01 · Recherche et navigation

- `session2` et `session3` montrent l’enchère sans joueur, le filtre Technique, la sélection par nom et édition, l’ouverture du détail et le favori d’Alpha. Les captures utilisent 1440×900, 1920×1080 et 375×812. Le prix de réserve reste absent du détail adverse.
- `release1`, événement entries, contient deux résultats pour 201, Gardien Local 11B et l’édition technique test. `mixed2` montre une annonce unique dans chacune des deux familles. `pages1` utilise 30 annonces de préparation. Les 24 identifiants initiaux sont le préfixe des 30 identifiants distincts après chargement. Ouverture au clavier, retour et passage au filtre joueur vide.
- La position, le tri et les alertes sont également contrôlés par les scénarios historiques de navigation. Le bandeau du marché est déjà fixe. Les positions avant et après invalidation sont comparées par les tests temps réel. Le débordement hérité du bandeau général MainHeader reste hors du marché. La visibilité de chaque prix sous tous les survols et à toutes les positions de défilement n’est pas certifiée.

## D02 · Lots, propositions et souhaits

- `trade2/published.log` donne 14 + 1 + 1 unités et un souhait 204 ×34. `offered.log` puis `edited.log` attestent le passage d’une à deux éditions proposées. Le délai de revente de la carte 1 n’interdit pas la proposition. `trade3` termine l’acceptation directe. Les deux éditions partagent le même identifiant de technique.
- `mixed2` passe du sélecteur technique au sélecteur joueur, conserve 13 + 1 + 1 techniques et ajoute l’exemplaire 301. Les deux comparaisons sont photographiées. `offline1` atteint les 16 clés de souhaits et vérifie que les boutons restants sont désactivés, comme au plafond de 16 unités. `conflict1` montre le refus définitif du lot 209 et le bouton de renvoi désactivé.
- `market12d.test.tap` couvre les bornes, la correction d’une ligne existante, la limite de Long, l’ordre des clés et le calcul 16 moins 14 égal à 2. La configuration ×14 seule avec deux unités masquées est un test de calcul. Dans la grille réelle, trois lignes tiennent dans l’éventail et les deux autres unités sont visibles. Les techniques n’empruntent ni le sélecteur d’exemplaires ni les badges joueur.

## D03 · Collection et apprentissage

`pages1` réserve 30 unités sur 30 de l’édition 218. La collection indique zéro unité pour l’apprentissage. `release1` annule une annonce dans Mes annonces et fait remonter ce compteur à 1. Le cas tout réservé est contrôlé au niveau du compteur. La tentative de consommation interdite relève du contrôle serveur.

`sale2/before.log`, `learned.log` puis `after.log` montrent la carte 1 de Beta. La première unité est réservée, la deuxième liée. L’apprentissage sur le joueur 302 consomme l’unité liée, la maîtrise passe au niveau 1, B+C reste égal à 1. Après la vente H=0 et O=2. La découverte subsiste. Les relectures ne recréditent aucune unité.

## D04 · Synchronisation et incidents

`offline1` valide l’offre de 304 et 209 avec Alpha hors ligne. L’annonce est anonyme. Deux fermetures de flux sont enregistrées. Au retour, le détail montre la validation puis, après la seconde coupure et l’annulation par Beta, le message d’inaccessibilité. Les états validated et cancelled confirment la libération de 304 et l’absence de mouvement de 209. Les compteurs privés visibles dans le sélecteur appartiennent à son utilisateur.

Le premier essai de déplacement d’une échéance a été rejeté par technique_check, ce qui termine offline1 en échec après la purge réussie. `delay1` prépare une tranche distincte de 15 secondes sur 210. Les lectures clock et after sont identiques. Le DOM passe de 0 à 3 publiables, les 3 unités restant proposables. La trace enregistre les relectures. Elle ne constitue pas un enregistrement exhaustif des octets SSE.

`conflict1` prépare deux confirmations de six unités de 201 sur deux sessions Beta. Après la première publication et la reprise de l’autre session, une seule annonce existe et la sélection est à vérifier. Le contrôle porte sur l’absence de double mouvement. Les avis joueur v1, les lots v2, les doublons, les versions périmées, l’acquittement et le resync sont couverts notamment par les tests Node marketRealtime12cReprise et marketTechniques12c, les routes C14 et les tests de navigation.

## D05 · Règlements

| Parcours | Preuve et constat |
|---|---|
| Vente technique | sale2. Enchère 55, historique de vente à 55, Alpha 2000 → 1945, Beta 777 → 832, aucun gold bloqué. La date de disponibilité est exactement trois jours après la vente. |
| Échange technique | trade2 et trade3. Alpha reçoit 201 ×14, 202 et 203. Beta reçoit 1 et 206. Les variations opposées sont vérifiées par édition. |
| Échange mixte | mixed2. Offre modifiée puis validée, acceptation contre le joueur 301 et 15 unités. Le contrôle suivant retrouve 301 chez Alpha. |
| Retour impossible | conflict1. La sélection de 301 pour le rendre à Beta est bloquée dans le sélecteur. Aucun mouvement de stock technique entre reserved et return. L’offre technique seule est ensuite refusée. |
| Vente joueur | player1 et player2. Enchère 35 sous réserve 50. Passage en décision puis acceptation depuis Mes annonces. Le modèle joueur 202 est historisé à 35, l’exemplaire 302 a deux propriétaires successifs. Les soldes finaux de ce parcours sont 1910 et 867, sans immobilisation. |

## R03 et migration de reprise

R03 place le verrou exclusif de graphe et le verrou propriétaire à clé longue dans la même transaction PostgreSQL. Il lance les deux règlements dans chaque ordre. Avant COMMIT, le test joint détenteur et demandeur sur la même clé de pg_locks, vérifie objsubid=1 et pg_blocking_pids, puis exige trois PID distincts en attente. La borne est de dix secondes par attente. Le journal XML MarketLot12cRepriseTest conserve les deux observations graph=2 owner=1.

**Refus de certification sur une base 12C déjà peuplée.** R02d prépare le marqueur hérité d’une acceptation manuelle échouée en version 3, puis passe l’annonce 999 en version 4 sans offre. Après les deux applications de la migration, le marqueur porte l’état 2, la version 4 et la fin courante. Il satisfait exactement le prédicat de blocage de MarketDeadlines. Le test reproduit la ligne historique par fixture et le prédicat par SQL. Il ne rejoue pas un ancien exécutable 12C.

Avant toute migration peuplée, suspendre les écritures et les travailleurs puis exécuter sur copie le contrôle suivant. Conserver le résultat avec la sauvegarde et le journal des décisions. Toute ligne exige une qualification, y compris si l’échéance est future.

```sql
SELECT b.ad_id, b.reason, b.recipient_user_id, b.technique_card_id,
       b.required_quantity, b.detected_at, b.last_attempt_at, b.attempt_count,
       a.state_id, a.version, a.begin_at, a.end_at, a.decision_at
FROM public.market_settlement_block AS b
JOIN public.ad AS a ON a.id = b.ad_id
ORDER BY b.ad_id;
```

Sous verrou du graphe, de l’annonce et des propriétaires dans l’ordre du service, relire la version, la phase, l’échéance et les lots effectifs. Recalculer le transfert automatique exigible et la capacité par bénéficiaire et édition. Comparer à la cause historique et à l’offre de décision. En l’absence de correspondance prouvée, suspendre la migration de cette base. Archiver les données de l’incident manuel. Après validation opérateur, utiliser la récupération ciblée recoverBlocked sur la copie migrée et vérifier la progression de l’annonce et les quantités. Conserver les blocages automatiques encore justifiés. Vérifier l’idempotence d’un second passage et la reprise du balayage avant toute décision de production. Aucun effacement global, aucune modification de la migration livrée.

## Régressions sur les sources finales

| Passage | Résultat et rapprochement |
|---|---|
| jvm3 | 169 / 169, 21 XML, zéro test ignoré. Compilation Kotlin, tests site et Inazuma, buildFatJar. La vérification négative du relais absent produit bien un refus de démarrage. |
| jvm3/legacy | 9 / 9 dans deux XML, rejoués dans une tâche séparée après la campagne principale. |
| node3 | 123 / 123 dans 21 TAP. Les 119 historiques et quatre cas de market12d.test.mjs. Les entrées de type suite ne sont pas comptées comme tests. |
| node3, builds | npm run build avec vue-tsc, puis vite build. Deux processus sur la copie isolée. |
| node3, simulations | 4 / 4. Marché, enchères, échanges et temps réel. Les journaux utilisent parfois le nom Chrome du test initial. Le banc utilise Edge avec le shim 11B. |

Les deux renforcements de R02d et R03 sont dans les méthodes existantes. Ils ne gonflent pas le décompte JVM. Les deux fixtures navigateur temps réel savent désormais retourner une liste pour la route réelle /inazuma/techniques/cards. Les assertions sont conservées.

### Échecs et corrections

1. La première copie des dépendances excluait aussi les dist internes de Vue. Contrôle TypeScript interrompu avant compilation et 12 erreurs de résolution de modules sur le premier passage JVM, 157 succès sur 169. Recopie complète des dépendances locales dans le répertoire isolé. Le premier contrôle de types exploitable a signalé les champs facultatifs des techniques dans les cartes de détail. Correction dans le type de détail.
2. node1 a enregistré 112 tests réussis et un chargement de fichier en échec. Les 11 cas de realtime.test.mjs nécessitent un lancement depuis le parent de frontend. Les simulations n’avaient pas reçu les noms VITE_SUPABASE_AUTH attendus. Les deux builds ont réussi.
3. node2 a révélé le besoin de préserver le brouillon de session de la publication historique joueur et le contrat de tableau du catalogue technique. Deux simulations sur quatre ont échoué. jvm2 a relevé la même omission de fixture dans MarketRealtimeTest, avec 168 succès sur 169. Le dernier passage a été relancé après correction des deux fixtures et rétablissement du comportement joueur.
4. Les arrêts de pilotes session1, session2, sale1, trade1, trade2, mixed1, offline1 et player1 concernent respectivement un libellé ambigu, une route personnelle incomplète, une navigation initiale sans ouverture du détail, le sélecteur d’un souhait, une grille PENDING repliée, une édition dont le stock avait déjà baissé, la clé immuable de délai et la décision à rechercher dans Mes annonces. Les reprises conservées utilisent les états réels issus des actions précédentes.

## Deuxième banc et rapprochement avec les six sessions

La copie finale a servi à la campagne node3 puis jvm3, à la tâche historique et au banc ta4fhy3y. Une comparaison avant/après a temporairement chargé les originaux dans le répertoire jetable uniquement, puis restauré et contrôlé l’identité des fichiers avant les sessions. Les trois premiers écrans du parcours sont pris à chaque largeur dans avant et apres. Les ensembles D01 à D05 plus détaillés du premier banc ont accompagné le développement. Ils ne constituent pas tous un rejeu du dernier arbre.

| Référence | Passage et résultat |
|---|---|
| learning | banc/learning.json. Perte de réponse PUT, même clé, effet unique, lecture tierce 403. |
| check | banc/check.json. Deux sessions, reprise du relais PostgreSQL, actualisation du prix puis coupure du flux client et reconnexion. Cette régression 11B utilise aussi des appels et fixtures du banc. |
| opening | opening1. Deux refus 403, réponse perdue après engagement, bascule de compte, résolution sous Alpha. Les lectures committed, switched et replayed sont égales. |
| historic | historic1. Deuxième apprentissage, puis reprise de la clé historique. Un segment de progression reste rempli, sans nouvelle dépense. |
| oldpack | oldpack1. Reçu 796 et 1, écran actuel 836 et 0. SQL identique avant et après. Les montants diffèrent de l’ancien tirage 817 et 857. |
| probe12c | probe1. Trois inventaires, contrôle du catalogue et refus des accès privés et de la mauvaise identité. À rapprocher des transferts des deux bancs, de C14 dans la suite JVM et du contrôle de relais check. |

Les sources reçues de check.mjs exposent learning et check. Les quatre autres pilotes ont été reconstitués d’après la recette, leur identité avec les scripts de l’ancienne archive n’est pas revendiquée. Le contrôle opening utilise le vrai service depuis la page authentifiée. Les changements de stock, ventes et échanges D01 à D05 sont pilotés par l’interface. Les injections de reçus et avis historiques constituent des préparations explicites d’état.

- **notices1.** Deux avis préparés pour Alpha, un résultat joueur à 42 et un échange v2 avec ×14. Après rendu, deux identifiants distincts acquittés chacun une fois, zéro pour Beta. Un rechargement ne les réaffiche pas. La table est vide.
- **winner1.** Trois comptes. L’offre perdante de Gamma engage 304 et 209 après validation. Beta accepte la proposition d’Alpha. Les deux lignes de Gamma sont libérées. Le joueur 304 reste à Gamma, la quantité de 209 reste à 1. Les offres et compositions disparaissent. Alpha reçoit 14 unités de 201, Beta reçoit 208. Les soldes et les données de l’autre annonce du banc restent séparés.
- **withdraw1.** Détail, offre et confirmation à 375×812, puis retrait à 1920×1080. Les lectures pending et withdrawn confirment la disparition de l’offre.

## Contrôle des livrables

Depuis une extraction des sources, lancer `python verify.py CHEMIN_DU_DOSSIER_DES_CINQ_LIVRABLES`. Le vérificateur décompresse les deux archives dans de nouveaux dossiers, contrôle les empreintes, les liens des documents et les images de l’index. Il rapproche les lignes CSV des XML, TAP, codes de sortie et traces. controls.py vérifie les valeurs SQL, HTTP et DOM. La dernière étape exécute git apply --check puis git apply sur une copie des originaux et compare intégralement les 25 fichiers obtenus aux sources finales. Le patch est relatif à l’arbre reçu, avec ses fins de ligne. Les chemins de travail historiques des pilotes doivent être réancrés sur le nouveau banc pour une nouvelle exécution. Le mode de reproduction est décrit dans runbook.md.
