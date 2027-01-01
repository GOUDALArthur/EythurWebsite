# 12B · Recette locale du 29 décembre 2026

## Périmètre et état vérifié

Point de départ `68dcb72787f17674e8d216d574a88f80eaeaf31a`, index Git (`git ls-files -s`) inchangé avant et après intervention (empreinte consignée dans `preuves/etat.log`). Les 29 fichiers créés ou modifiés du lot 12B sont confrontés à la sauvegarde hors dépôt de l’arbre reçu ; `lot12b.patch` s’applique sans avertissement et reproduit les 29 fichiers octet pour octet (`preuves/diff.log`). Les documents 12A (`marche-12a-*.md`) et les lots antérieurs sont laissés intacts. Aucun accès Supabase distant ni modification de base hors cluster jetable.

Toutes les preuves SQL proviennent de clusters PostgreSQL 17.12 jetables (`inazuma_market_disposable`, `127.0.0.1`, port `55434` pour les sessions et la suite stock, port `55432` pour la suite complète), contrôlés par `PgE2eHelper` (`setup.log` et `verify.log`) et supprimés à l’arrêt (`cleanup.json` : `remaining: []`, `removed: true`).

| Passage | Rôle | Port PG | Identifiant système (`pg_control`) | Nettoyage |
|---|---|---:|---|---|
| `preflight` | Vérification initiale `verify12` | 55434 | `7724755953736942116` | OK |
| `browser2` | Session interactive `start` + `learning` + `check` | 55434 | `7724758803624116292` | OK |
| `stock` | Suite ciblée `bench.ps1 stock -Lot12B` (`TechniqueStockTest`) | 55434 | `7724765476192587960` | OK |
| `final` | Suite complète `bench.ps1 test -Lot12B` | 55432 | `7724766473431373420` | OK |

## Suite 12B `TechniqueStockTest` · preuves dans `preuves/stock/` et `preuves/final/`

La suite comporte 19 tests automatisés sur PostgreSQL 17.12. Tous réussissent intégralement en passage ciblé (`preuves/stock/TEST-com.example.inazuma.service.TechniqueStockTest.xml`, 33,445 s) et dans la suite complète (`preuves/final/TEST-com.example.inazuma.service.TechniqueStockTest.xml`, 28,262 s).

Un essai intermédiaire ciblé (`preuves/stock-essai/`, 18/19 OK) a détecté une incohérence de jeu de données dans le nouveau test `malformedAllocationsAndMixedLots` : l’insertion directe de 4 unités dans `to_form_technique` sur un stock de 5 unités dont 2 sous délai non imputées violait à juste titre l’invariant `delayed - allocated <= held - bound - reserved` (`2 > 1`) contrôlé par `technique_check()`. Après correction de la quantité d’essai de 4 à 3 dans `TechniqueStockTest.kt`, la relance `stock` puis `final` passe à 19/19 OK.

| Test | Ce qui est prouvé | `stock` | `final` |
|---|---|---:|---:|
| `B01_schemaRightsAndRoundTrip` | Rejet doublon (`23505`), FK (`23503`), `H > O` (`23514`), dépassement `smallint` (`22003`) ; droits nuls pour `anon`, `authenticated`, `market_inherited` ; `INSERT` sans `DELETE` sur `technique_spend` pour `service_role` ; aller-retour `up -> down -> up` sans altération de `inventory_technique`, `user_card`, `technique_learnt` ni `obtained_at`. | OK | OK |
| `rejectUnexpectedSchemaAndUnrepairableRows` | Rejet d’une ligne négative (`23514`) et d’un schéma altéré (`P0001`) sans création partielle d’objet 12B. | OK | OK |
| `B02_decision339` | Application de la décision 339 (`C = 0`, `B = 0` sur paires préexistantes `O = 5, H = 3`) sans modifier `O`, `H`, `obtained_at` ni les maîtrises ; survie à interruption/relance avant et après incrément de `B`/`C` ; refus du rollback (`P0001`) dès qu’un compteur est non nul. | OK | OK |
| `B03_concurrentFirstCreditAndBoosterReceipt` | Deux premiers crédits concurrents `+2` et `+3` produisent une seule ligne `O = H = 5` ; ouverture de booster idempotente via `booster_receipt`, rejet de conflit de cible, seconde ouverture distincte et refus du rollback. | OK | OK |
| `B04_capacity` | Passage `32 767 -> 32 768` après élargissement `integer`, refus du rollback (`P0001`), puis dépassement `Int.MAX_VALUE` atomique sans crédit partiel chez le second compte. | OK | OK |
| `B05_learningReceipt` | Course concurrente de deux apprentissages avec même `operationId` -> un seul débit de stock, de jetons et de maîtrise ; rejeu identique ; conflit `OperationConflict` sur modèle ou exemplaire joueur différent ; survie à relance migration ; refus jetons insuffisants et maîtrise maximale ; `transferTechniques` et `setMastery` laissent `C` inchangé. | OK | OK |
| `incompatibleLockedOrRemovedInstance` | Rejet de technique incompatible ou exemplaire joueur verrouillé sans reçu ni débit ; conservation du reçu `technique_spend` et rejeu exact même après suppression de l’exemplaire joueur. | OK | OK |
| `B06_debug` | Refus de réduire `H` sous `B + R` (`DebugActionException`), baisse libre admise sans toucher `O` ni `C`, hausse incrémentant `O`. | OK | OK |
| `B07_sharedProgression` | Simulation chiffrée complète : acquisition 5, liaison A (3), apprentissage prioritaire sur liée (`H=4, B=2, C=1`), liaison B (5 -> complément 2, `B=4`), doublon libre, cession, second apprentissage (`H=3, B=3, C=2`). | OK | OK |
| `B08_discoveryAfterDeparture` | Après sortie (`O=1, H=0`), la ligne et la découverte subsistent, liaison et apprentissage sont refusés, et une nouvelle acquisition porte `O` à 2 et `H` à 1. | OK | OK |
| `B09_delayAndApproval` | Agrégation des exigences (`1 + 2`), refus lorsque le complément excède le plafond confirmé, puis liaison d’une unité libre prélevée sur la tranche d’échéance la plus lointaine en préservant la réservation. | OK | OK |
| `B10_concurrentCollections` | Liaisons concurrentes pour A (3) et B (5) sur `H = 5` avec réutilisation partagée de la progression (`B = 5`, rejeu idempotent). | OK | OK |
| `B11_bothOrders` | Sérialisation sous verrou `pg_advisory_xact_lock` dans les quatre ordres `{liaison, apprentissage} × {réservation d’abord, autre d’abord}` : au plus un gagnant, `B + R + C = 1`, débit de jetons cohérent. | OK | OK |
| `B12_atomicity` | Échec sur modèle manquant, erreur injectée après liaison et trigger d’échec avant insertion `technique_spend` : aucune mutation partielle de stock, tranche, maîtrise, jetons ou reçu. | OK | OK |
| `mixedDelaysExactExpiry` | Calculs simultanés (`learnable = 4`, `tradable = 3`, `publishable = 2`), fin exacte du délai à `expires_at` sans purge physique, immuabilité des clés, libération à suppression d’offre, maintien de `R` sur annonce échue/en décision, priorité liée puis tranche libre. | OK | OK |
| `restoreLogicalSnapshotOnAnotherCopy` | Refus du rollback après liaison puis restauration logique du cliché 11B sur une seconde base PostgreSQL distincte avec égalité JSON exacte. | OK | OK |
| `delayedReleaseAndDeparture` | Retrait et départ d’une offre validée à T+71 h et T+73 h sur tranche 72 h : aucune double déduction, rétablissement de `publishable` à 5 avant terme et 7 après terme en cas de retrait, `H = 4` en cas de départ. | OK | OK |
| `malformedAllocationsAndMixedLots` | Rejet d’imputation sur offre non validée, propriétaire ou modèle divergent, chevauchement vendeur/offrant, `B + R > H`, dépassement de 16 en échange, quantité > 1 ou mixité sur enchère. | OK | OK |
| `groupedPlanAndLimits` | 501 modèles, 300 tranches, plafonds 16/17 sur souhaits et lots, vente enchère à quantité ≠ 1 rejetée ; `EXPLAIN (ANALYZE, BUFFERS)` sur `technique_stock` (`Planning Time: 0.584 ms`, `Execution Time: 1.005 ms`, `shared hit=19`, `Bitmap Index Scan on inventory_technique_pkey` — mesure synthétique locale). | OK | OK |

## Session navigateur et non-régression 11B · preuves dans `preuves/browser2/`

Exécutée sur PostgreSQL 17.12 (`127.0.0.1:55434`), Auth synthétique (`54321`), Vite (`5183`), témoin CORS (`5184`) et Ktor (`18082`, port 8080 déjà occupé sur le poste). Les origines observées dans Edge se limitent à `http://127.0.0.1:5183`, `http://127.0.0.1:54321` et `http://127.0.0.1:18082`.

- **Apprentissage et reprise réseau (`preuves/browser2/learning.json`, `learning.png`)** : connecté en Beta (`777` golds), ouverture de `/inazuma/collection/me?instance=302`, affichage `x2` pour le manuscrit consommable, confirmation avec perte simulée de la première réponse HTTP 200 après commit serveur. Le client relance automatiquement avec le même `operationId` (`lost response retried with same key = true`), met à jour l’affichage à `x1` et le solde de jetons à `0`. Le rejeu direct de la requête renvoie exactement le même reçu (`masteryLevel = 1`, `masteryProgress = 0`, `newTokenBalance = 0`). Les contrôles de confidentialité confirment : catalogue sans compteurs personnels (`true`), lecture sur le compte Alpha refusée (`403`), lecture propre Beta cohérente (`consumed = 1, bound = 0, held = 1`).
- **Parcours marché 11B (`preuves/browser2/check.json`)** : prévols CORS `200` pour `5183` et `403` pour `5184`, blocage navigateur de `5184` confirmé, publication de la carte `301` par Beta, rendus Alpha en chaîne `25 -> 35 -> 55` (après coupure volontaire du relais `oldPid = 18588`, commit silencieux et reprise `relay_reconnected`) `-> 75 -> 75` (après coupure HTTP `AbortController`), sans doublon.
- **Essais antérieurs (`preuves/browser1/`)** : trois échecs de mise au point du script navigateur (`first`, `second`, `third`) conservés à part avant les passages réussis `browser1` et `browser2`.

## Suite complète `final`, témoins pré-12B, Node 24 et builds

Le commutateur `-Lot12B` exclut uniquement les 9 scénarios historiques de `MarketPostgresTest` et `MarketCoreTest.acquisitionGuard` qui testent la réinstallation ou le rollback du marché initial 11B (hors périmètre 12B).

| Volet (`preuves/final/`) | Résultat | Détail |
|---|---|---|
| Compilations Kotlin (`jvm.log`) | **3/3 OK** | `:inazuma-tcg:compileKotlin`, `:inazuma-tcg:compileTestKotlin`, `:site-backend:compileKotlin`. |
| Suites JVM sans navigateur embarqué | **136/136 OK** | Dont `TechniqueStockTest` **19/19**, `SiteBackendLocalBenchTest` **3/3**, `AuctionTest` **21/21**, `TradeTest` **22/22**, `MarketCoreTest` **15/15**, `MarketLot10bTest` **9/9**, `MarketNavigationTest` hors `localBrowser` **16/16**, `MarketRealtimeTest` hors `lot09` **6/6**, `UserProfileInitializationTest` hors `p06` **5/5**, `MarketPostgresTest` **4/4**, `InazumaLocalConfigAndRelayTest` **4/4**, `TechniqueTransferTest` **4/4**, `LineupRulesTest` **4/4**, `MarketContinuousJourneysTest` **2/2**, `LineupPostgresTest` **1/1**, `MarketRestartRecoveryTest` **1/1**, `MarketWishTest` **1/1**. |
| Tests JVM à navigateur embarqué | **4/9 OK, 5 ECHEC** | Échecs sur `MarketLot10cTest.c1AndC2SearchSortThreePagesAndStableReturn`, `MarketLot10dTest.d01TouchScrollZoomComparisonAndSettlement`, `MarketNavigationTest.localBrowser`, `MarketRealtimeTest.lot09RealtimeDualInstanceBrowser`, `UserProfileInitializationTest.p06BrowserDirectRoutesLateAuthReloadReconnectErrorAndSwitch` — **reproduits à l’identique sur la copie reçue pré-12B** (`preuves/temoin` : 3 échecs ; `preuves/temoin2` : 2 échecs, mêmes messages de ré-optimisation Vite / timeouts). |
| Tests unitaires frontend Node 24 (TAP) | **88/88 OK** | 16 fichiers `.test.log`, dont `stockIntent.test.log` **2/2 OK** (reprise unique après perte de réponse post-commit, survie d’un crédit non résolu, isolation par compte et conflit définitif). |
| Simulations navigateur Edge | **4/4 OK** | `market.browser` (27 849 ms), `auction.sim.browser` (11 261 ms), `trade.sim.browser` (17 077 ms), `realtime.sim.browser` (10 565 ms). |
| `npm run build` (`vue-tsc -b && vite build`) | **ECHEC (code 2)** | 19 281 ms ; 13 erreurs `TS2304: Cannot find name 'axios'` dans `src/modules/pcm/api/pcmApi.ts`, strictement identiques octet pour octet au témoin pré-12B `preuves/temoin/npm-build.log`. |
| `vite build` | **OK (code 0)** | 21 221 ms dans `final`, également validé isolément dans `preuves/vite-only.log` (22,98 s, 394 modules, `exit=0`). |
| Fat JAR et contrôle négatif (`negative.json`) | **OK** | Un unique fat JAR incluant `market.conf` et `profile.conf` ; démarrage refusé (`exit = 1`, `missingRelay = true`) lorsque `LOCAL_DB_INAZUMA_RELAY_URL` est absente. |

## Traçabilité et vérification de l’archive

Le fichier `marche-12b-tests.csv` recense l’ensemble des passages (`preflight`, `browser1`, `browser2`, `intermediaire`, `temoin`, `temoin2`, `stock-essai`, `stock`, `final`, `vite-propre`) et lie chaque ligne à son fichier de preuve dans `marche-12b-sources.zip`. L’archive embarque les 29 sources, `lot12b.patch`, `SHA256SUMS`, `verifier.py`, les trois documents `marche-12b-*.md`, `marche-12b-tests.csv` et le répertoire `preuves/`.

Depuis une extraction neuve hors dépôt, `python verifier.py` vérifie l’intégralité des empreintes SHA-256, la correspondance de chaque ligne CSV avec les rapports JUnit XML, les journaux TAP et `preuves/totaux.txt`, ainsi que l’application inverse (`--reverse` comparé à `preuves/etat.log`) puis directe (`--check` et `apply` comparés aux 29 sources).
