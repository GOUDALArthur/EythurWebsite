# Marché des transferts · Lot 10D · Rapport de recette finale locale

**Date :** 28 décembre 2026  
**Fiche directrice :** `docs/marche/marche-lot-10d/marche-10d-recette-finale.md`  
**Verdict local proposé :** **`À relire`** (aucune bascule distante, arrêt pour revue externe).

---

## 1. Environnement, versions et préservation de l’état reçu

### 1.1 Versions et banc local jetable

| Composant | Version / Chemin vérifié |
|---|---|
| OS | Windows 10/11 x64 |
| JDK | OpenJDK `21.0.6` (Gradle Kotlin/JVM `:inazuma-tcg:test` et `:site-backend:compileKotlin`) |
| Node.js | `v24.22.1` (`C:\Users\arthu\AppData\Local\JetBrains\IntelliJIdea2026.3\acp-agents\.runtimes\node\24.22.1\node.exe`, `module.registerHooks = function`, vérifié sur processus parent et enfant) |
| PostgreSQL jetable | `PostgreSQL 17.12 on x86_64-windows` (`cluster_name = inazuma_market_disposable`, `inet_server_addr() = 127.0.0.1`, port dédié `55944`, `data_directory = %TEMP%\ey10d-bench\data`, bases initiales `postgres,template0,template1`, rôles `anon`, `authenticated`, `service_role`, `market_inherited`) |
| Navigateur | Google Chrome + `playwright-core` (hors dépôt, `%TEMP%\fusiontools`) |
| Accès distants | **Aucun** (zéro appel Supabase, Auth ou MCP distant) |

### 1.2 Empreintes initiales, sauvegarde hors dépôt et empreintes finales

- **Sauvegarde hors dépôt de l’état reçu :** `%TEMP%\ey10d-bench\backup\state-initial.zip` (212 fichiers suivis modifiés et non suivis sauvegardés avant toute action 10D).
- **`HEAD` initial et final :** `cd406939319b1caf1dea9b3960ffd2f46c666ae0` (inchangé, aucun commit ni reset).
- **Empreinte `git status --porcelain=v1 -uall` initiale :** `ebfdbc7600c77fa6ad8caa41ef98858dc5bf803b` (`diffSha256 = c978af7777e377f9ce8db1b4d0b0a51486188c2cabf9558e8248bf97b859f40c`).
- **`frontend/dist` :** 64 fichiers, `distTreeSha256 = d09a9be43de1387e67e5dcbdbbad6f264d52af0992642e97d76a32af2c010640` — **strictement identique** entre état reçu et état final (`distMatchesInitial = true`).
- **Pièces préservées intactes :** migrations historiques (`20261225154404_market.sql`, rollback), toutes livraisons `00` à `10C` (y compris les deux CSV rectifiés 10C utilisés comme index 10C sans ajout aux compteurs 10D), `marche-10-couverture.csv`, `marche-10-matrice-modele.csv`, `cardLight.css`, `PlayerCardBasic.vue`, `PlayerCardFullArt.vue`, `TechniqueCard.vue`, `Collection.vue`, `Fusion.vue`.
- **Fichier produit unique modifié en 10D :** `frontend/src/modules/inazuma-tcg/components/MarketCardThumb.vue`.
- **Tests durables ajoutés en 10D :**
  - `backend-root/inazuma-tcg/src/test/kotlin/inazuma/service/MarketLot10dTest.kt`
  - `frontend/tests/lot10dComplement.browser.mjs`
  - `frontend/tests/lot10dNonTrivialReturn.browser.mjs`

---

## 2. Exécution du complément ciblé (§3) et preuve avant / après

### 2.1 §3.1 — Défilement tactile réel CDP et tap aux coordonnées (`375×812`)

- **Méthode :** Session Chrome CDP (`newCDPSession`) dans un contexte `hasTouch: true, isMobile: true, viewport: 375×812`. Aucun `scrollTop`, aucun `scrollIntoViewIfNeeded`, aucun événement DOM synthétique, aucun auto-scroll par locator Playwright.
- **Mesures (`reports/verified/audit/d01-complement-proof.json`, `s31_touchScrollCdp`) :**
  - Avant glissement (`D03-touch-before-scroll-card16-375-375x812.png`) : `modalScrollTop = 0`, carte 16 hors vue (`top = 1797`, `bottom = 1997`, `visibleRatio = 0`).
  - Après `2` glissements tactiles transmis via `Input.dispatchTouchEvent` (`touchStart` → `touchMove` interpolés → `touchEnd`) : `modalScrollTop = 1595`, carte 16 entièrement visible (`top = 202`, `bottom = 402`, `visibleRatio = 1`), `elementFromPoint(275, 302)` correspond au bouton de la 16e carte (`hitMatches = true`).
  - Tap CDP aux coordonnées visibles `(275, 302)` → ouverture du panneau d’inspection pour **`Modele Cache 16e`** (`D04-touch-card16-inspected-375-375x812.png`).
- **Limite explicite :** Émulation tactile CDP Chrome/Playwright distincte d’un appareil tactile physique.

### 2.2 §3.2 — Lecture des deux lots 16 contre 16 (envoi et acceptation)

- **Parcours vérifiés (`d01-complement-proof.json`, `s32_lotComparison16v16`) :**
  1. **Envoi d’offre 16v16 (`offerSend`) :**
     - Bureau `1440×900` (`D01-offer-send-16v16-desktop-1440x900.png`) : disposition côte à côte (`layout = "side-by-side"`), défilement réel à la molette souris (`mouse.wheel`) sur chacun des deux lots jusqu’à `Offre Carte 16e` (`visibleRatio = 1`, `hitMatches = true`) et `Modele Cache 16e` (`visibleRatio = 1`, `hitMatches = true`), bouton `Confirmer` non masqué (`visibleRatio = 1`, `hitMatches = true`), envoi confirmé `POST /api/inazuma/market/trades/1/offers` HTTP `200` `{"ok":true}` avec `cardsCount = 16`.
     - Mobile `375×812` (`D02-offer-send-16v16-375-given-375x812.png` et `D02-offer-send-16v16-375-received-actions-375x812.png`) : `6` glissements CDP sur le lot cédé (`Offre Carte 16e`, `visibleRatio = 1`, `hitMatches = true`), `3` glissements CDP sur le lot reçu (`Modele Cache 16e`, `visibleRatio = 1`, `hitMatches = true`), `Confirmer`/`Annuler` atteints sans masquage, abandon avec `abandonPostDelta = 0`.
  2. **Acceptation d’offre 16v16 (`offerAccept`) :**
     - Bureau `1440×900` (`D05-accept-16v16-desktop-1440x900.png`) : `layout = "side-by-side"`, défilement molette souris des deux lots jusqu’à `Modele Cache 16e` et `Offre Carte 16e` (`visibleRatio = 1`, `hitMatches = true`) + `Confirmer` accessible.
     - Mobile `375×812` (`D06-accept-16v16-375-given-375x812.png` et `D07-accept-16v16-375-received-actions-375x812.png`) : `layout = "stacked-vertical"`, `6 + 3` glissements CDP jusqu’aux deux 16es cartes et boutons `Confirmer`/`Annuler` (`visibleRatio = 1`, `hitMatches = true`).
- **Distinction visuelle :** L’empilement vertical à `375 px` est une adaptation recommandée de lisibilité soumise à arbitrage utilisateur ; elle est classée en réserve (`Partiel` sur `C15-11` et `C18-08`), sans affecter les transactions elles-mêmes.

### 2.3 §3.3 — Zoom tactile persistant (C4-07) : preuve avant / après

| Mesure (`375×812`, carte 16 après tap CDP) | Avant correctif (`before-fix-3`) | Après correctif (`verified`) |
|---|---|---|
| Classe `.hover-zoom` présente | `true` | **`false`** |
| `:hover` collant navigateur (`matches(':hover')`) | `true` | `true` *(neutralisé localement)* |
| `computedScale` | **`1.6`** *(défaut)* | **`none`** |
| `computedTranslate` | **`0px -16px`** *(défaut)* | **`none`** |
| Débordement droite (`overflowsRightPx`) | **`+15 px`** *(sort du cadre)* | **`-28 px`** *(dans le cadre)* |
| Recouvrement du panneau d’inspection | **`true` (`191 × 17 px`)** | **`false` (`height = 0 px`)** |
| Bouton « Fermer l’inspection » non masqué + fermeture CDP | Non testé après échec | **`closeBtnUnoccluded = true`, `inspectionClosedCleanly = true`** |
| Zoom souris bureau (`1440×900`) | `scale = 1.6`, `translate = 0px -16px` | **`scale = 1.6`, `translate = 0px -16px`** *(préservé)* |
| Bascule hybride tactile → souris | — | **`afterTouchTap: none / false` → `afterMouseMove: 1.6 / true`** |
| Débordement `MainHeader.vue` sur `/inazuma/home` à 375 px | `headerScrollWidth = 706` (`+331 px`), `homeBotRight = 360` | **`headerScrollWidth = 706` (`+331 px`), `homeBotRight = 360`** *(conservé séparément)* |
| Pièces visuelles | `visuels/before-fix/10D/D04-touch-card16-inspected-375-375x812.png` | `visuels/verified/10D/D04-touch-card16-inspected-375-375x812.png` |

### 2.4 §3.4 — Preuve du règlement après confirmation (`s34_actionSettlement`)

- **Consultation (`consultBusinessMutations = 0`)** et **abandon (`abandonBusinessMutations = 0`)** : état SQL strictement identique avant et après (`dbAfterConsultMatchesBefore = true`, `dbAfterAbandonMatchesBefore = true`).
- **Confirmation :**
  - Requête métier exacte tracée : `POST /api/inazuma/market/trades/2/offers/1/accept` (`session = "B"`, `version = "3"`, `offerVersion = "2"`, `operationId` présent) → HTTP **`200`** (`41 ms`), réponse métier **`{"ok":true}`**.
  - Requêtes POST annexes explicitement distinguées : `POST /api/inazuma/market/operations` (1×, HTTP 200) et `POST /api/inazuma/market/notices/ack` (3×, HTTP 200).
- **Effet unique en base PostgreSQL :**
  - Avant confirmation (`dbBefore`) : `ad2Exists = true`, `ad2OffersCount = 1`, `bOwns230to245 = 16`, `dOwns300to315 = 16`, `lockedInTraded32 = 32`, `cooldownOnTraded32 = 0`.
  - Après confirmation (`dbAfterConfirm`) : `ad2Exists = false`, `ad2OffersCount = 0`, `auctionSalesCount = 0`, `bOwns230to245 = 0`, `dOwns230to245 = 16`, `bOwns300to315 = 16`, `dOwns300to315 = 0`, `lockedInTraded32 = 0`, `cooldownOnTraded32 = 32`, soldes `bGold = 50000` et `dGold = 50000` inchangés, témoin neutre `C` intact (`gold = 7500`, `lockedGold = 0`, `ownsCard400 = true`, `notices = 0`).
  - Audit passif `test_notice_audit_10d` en SQL Kotlin : `1` avis `TRADE_COMPLETED` (`type_id = 3`) créé pour `B` (acquitté en direct → `0` restant), `1` pour `D` hors ligne (`1` restant), `0` pour `C`.
  - Vues UI actualisées : `ad2InGridAfter = 0`, `bCollectionHasModel110 = 1`.

### 2.5 §3.5 — Retour sur état non trivial (`d02NonTrivialReturnWithActiveFilterAndCustomSort`)

- **Configuration (`d02-nontrivial-return-proof.json`) :** 56 annonces d’échange Foil, filtres actifs `Échanges` + `Foil`, tri personnalisé `TIME_DESC` (non défaut), 3 pages chargées, ancre `#5` à `top = 260 px`, `scrollY = 4643`, voisines `["6", "4"]`.
- **Résultats :**
  - Après fermeture du détail (`D08-nontrivial-return-after-close-1440x900.png`) : `loadedCount = 56`, `scrollY = 4643`, `targetTop = 260`, `neighbors = ["6", "4"]`, `focus = ARTICLE #5`.
  - Après abandon de l’éditeur d’offre : `loadedCount = 56`, `scrollY = 4643`, `targetTop = 260`, `neighbors = ["6", "4"]`, `focus = ARTICLE #5`.
  - Après sortie vers `/inazuma/home` puis réentrée (`D09-nontrivial-return-after-leave-return-1440x900.png`) : `loadedCount = 56`, `scrollY = 4644`, `targetTop = 259`, `neighbors = ["6", "4"]`, filtres restaurés `["Échanges", "Toutes", "Foil"]`, `sort = TIME_DESC` ; focus observé sur `BODY` (`activeElementAdId = null`, consigné séparément sans exigence de focus après sortie du module).

---

## 3. Rapprochement Z01–Z12 et des 18 cas du tableau §9

### 3.1 Attentes transversales Z01–Z12

| Zone | Statut local | Preuves principales `verified` (et extraits historiques vérifiés) |
|---|---|---|
| **Z01** · Schéma, RLS, rollback & garde `market_activity` | **Démontré** | `MarketPostgresTest` (12/12 : `installationsAndCleanRollback`, `balancesAndRollbackGuard`, `effectiveRoles`, `privateObjectsAndIndependentRollbackGuards`, `destructionAndFusion`, `ownersAndPlacements`, `plans`). |
| **Z02** · Parcours continus V (enchère) & E (échange) | **Démontré** | `MarketContinuousJourneysTest.vContinuousAuctionJourney` & `eContinuousTradeJourney` (rejoués `verified` en strict 375 px, `audit-V.json`, `audit-E.json`, `sql-V.json`, `sql-E.json`, `visuels/verified/V/*` & `E/*`). |
| **Z03** · Exclusions C01–03 & rétention `auction_sale` | **Démontré** *(5 sous-lignes Hors périmètre + 1 Démontré)* | `MarketLot10dTest.d03ExclusionsAndRetentionAudit` : enchère multi-cartes `400 invalid_lot`, champs auto-bid `400`, `/history`/`/sales`/`/stats`/`/estimates`/`/charts`/`/prices` `404`, `auction_sale` conservée après suppression `ad` & `user_card` sans colonne utilisateur/annonce/carte, `user_card_owner` strictement interne. |
| **Z04** · Concurrence, solde disponible, verrous & capacités | **Démontré** | `MarketCoreTest` (16/16), `AuctionTest` (21/21 dont `r1Aggregate`, `r1Overflow`, `r1ConcurrentCredit`, `e15`), `TradeTest` (22/22 dont `t16`), `MarketLot10bTest.b3_c09_09`. |
| **Z05** · Échéances autonomes & redémarrage OS | **Démontré** *(horloge injectée en B2 consignée)* | `MarketRestartRecoveryTest.b2RealProcessRestartRecoveryAcrossAllDeadlines` (2 PID JVM OS distincts, `0` requête client après redémarrage, 5 annonces rattrapées), `AuctionTest.r2`, `TradeTest.t08`/`t10`, `historique/lot-10b/b2-restart-proof.json`. |
| **Z06** · Intégration existant (Fusion, Boosters, Debug, Lineup, `played`) | **Démontré** *(moteur de match absent du dépôt : `Partiel` sur C07-04/05 & C09-19)* | `MarketCoreTest.a1..b5`, `LineupPostgresTest.lifecycle`, `TechniqueTransferTest` (4/4), `fusion.browser.mjs`. |
| **Z07** · Temps réel SSE + `LISTEN`/`NOTIFY` & mode dégradé | **Partiel** *(2 Netty/1 JVM + prérequis pooler mode session)* | `MarketRealtimeTest` (7/7 dont `y01`, `y02`, `y03`, `y06`, `y13AndY14`, `y15`, `lot09RealtimeDualInstanceBrowser`), `realtime.sim.browser.mjs`, `historique/lot-10/audit.json`. |
| **Z08** · Avis, diodes hors pagination, ACK 7 j & 101+ récap | **Démontré** *(veille OS physique `Partiel` sur C20-02)* | `MarketRealtimeTest.y13AndY14` & `lot09RealtimeDualInstanceBrowser`, `verified-durable.xml` (`Y11`, `Y12/Y13`, `Y13 101`, `Z11`), `historique/lot-10/recap101.json` & `cost-101.json`. |
| **Z09** · Atomicité, échec milieu de transaction & idempotence | **Démontré** | `MarketLot10bTest.b3_z09_midTransactionFailureRollbackAndUniqueRetry`, `MarketCoreTest.c2`, `AuctionTest.e11`, `TradeTest.t11`, `verified-a06.xml`, `verified-a07.xml`. |
| **Z10** · Confidentialité, anonymat, bascule `A → B → A` | **Démontré** *(portée B4 respectée : 4 POST interdits sur C seul, late response Node)* | `MarketLot10bTest.b4ConfidentialityRightsAndPrivateTransition` & `b4BrowserSameContextSessionSwitchAndLateResponse`, `TradeTest.a04`, `verified-durable.xml` (`B4 · Client marketStore`), `historique/lot-10b/b4-browser-aba-proof.json` & `b4-server-privacy-proof.json`. |
| **Z11** · Consultation, 3 pages, filtres, tris, retour stable | **Démontré** | `MarketLot10cTest.c1AndC2` (`c1-c2-proof.json`), `MarketLot10dTest.d02` (`d02-nontrivial-return-proof.json`), `MarketNavigationTest` (`n01..n14`, `continuationAcrossWindows`), `verified-durable.xml` (`C1`, `D1..D5`, `R1`, `R2`). |
| **Z12** · Ergonomie, clavier, tactile CDP, 16v16, C4-07 corrigé | **Partiel** *(émulation vs physique ; empilement 375 px ; libellé Home)* | `MarketLot10cTest.c3AndC4` (`c3-c4-proof.json`), `MarketLot10dTest.d01` (`d01-complement-proof.json`, `before-fix-3` vs `verified`), 44 captures visuelles `10D`+`C1C2`+`C3C4`. |

### 3.2 Énumération individuelle des 18 cas du tableau §9

| # | Réf. | Cas §9 | Statut | Test / Preuve exacte `verified` |
|---:|---|---|---|---|
| 1 | `C09-02` | Retrait en décision laissant 1 validée → maintien puis cession à `decision_at` | Démontré | `TradeTest.t10`, `MarketNavigationTest.x13AndX14`, `MarketRestartRecoveryTest.b2` |
| 2 | `C09-03` | Dernier enchérisseur ou dernière validée retirée avant `end_at` → poursuite | Démontré | `AuctionTest.e09`, `TradeTest.t06` |
| 3 | `C09-04` | Offre `PENDING` échue avant acceptation → `REJECTED` sans blocage | Démontré | `TradeTest.t07`, `TradeTest.t07BeforeDeadline`, `TradeTest.t08` |
| 4 | `C09-05` | Retrait de la dernière validée en décision → clôture, révocation accès, délai vendeur | Démontré | `MarketLot10bTest.b3_c09_05_lastWithdrawalInDecisionRevokesAccessAndSetsSellerCooldown` |
| 5 | `C09-06` | `REJECTED` réordonnée seule refusée ; remplacement réel avec nouvel anonymat OK | Démontré | `MarketLot10bTest.b3_c09_06_rejectedReorderedThenRealReplacementWithNewAnonymity`, `TradeTest.t04` |
| 6 | `C09-07` | Prix départ = réserve sans mise → clôture invendue, délai uniquement à expiration (0 sur annulation) | Démontré | `MarketLot10bTest.b3_c09_07_startingEqualsReserveNoBidsCancelAndExpirySeparately` |
| 7 | `C09-08` | Deux mises simultanées sur même annonce → 1 gagne, 1 `409`, 1 seule tête | Démontré | `AuctionTest.e15`, `AuctionTest.e02` |
| 8 | `C09-09` | Mises concurrentes + dépense boutique sur même compte → cohérence `locked_gold`/débit | Démontré | `MarketLot10bTest.b3_c09_09_concurrentBidsAndShopSpendReconcileBestBidsLockedAndDebit`, `MarketCoreTest.a1` |
| 9 | `C09-10` | Deux validations concurrentes partageant 1 carte + cartes distinctes | Démontré | `MarketLot10bTest.b3_c09_10_concurrentValidationsSharedCardWithUnsharedCardsEachLot`, `TradeTest.t16` |
| 10 | `C09-11` | Fusion détruisant un donneur engagé dans `PENDING`/`REJECTED` → suppression silencieuse | Démontré | `MarketCoreTest.b1`, `TradeTest.t07ExpiredDestruction`, `MarketPostgresTest.destructionAndFusion` |
| 11 | `C09-12` | Évolution d’une carte d’offre conservée → actualisation visible sans changement d’état | Démontré | `MarketCoreTest.b1`, `MarketCoreTest.b2`, `TradeTest.t13` |
| 12 | `C09-13` | Deux échéances franchies pendant indisponibilité serveur → rattrapage autonome | Démontré | `MarketRestartRecoveryTest.b2RealProcessRestartRecoveryAcrossAllDeadlines`, `historique/lot-10b/b2-restart-proof.json` |
| 13 | `C09-14` | Rejeu même clé après perte de réponse → même issue sans double effet | Démontré | `AuctionTest.e11`, `TradeTest.t11`, `MarketCoreTest.c2`, `MarketLot10bTest.b3_z09` |
| 14 | `C09-15` | Même carte vendue A → B → C → retour interdit à A même dans un lot de plusieurs | Démontré | `MarketCoreTest.b4`, `AuctionTest.e12`, `TradeTest.t12`, `TradeTest.t12Mixed` |
| 15 | `C09-16` | Changement de compte dans le même navigateur → aucune fuite, annulation réponses tardives | Démontré | `MarketLot10bTest.b4BrowserSameContextSessionSwitchAndLateResponse`, `verified-durable.xml` (`B4 · Client marketStore`), `historique/lot-10b/b4-browser-aba-proof.json` |
| 16 | `C09-17` | Carte placée dans une composition cédée → détachement SQL + invalidation sans toucher les autres | Démontré | `MarketCoreTest.b3`, `MarketPostgresTest.ownersAndPlacements`, `AuctionTest.e11`, `TradeTest.t08` |
| 17 | `C09-18` | Double publication concurrente d’un même exemplaire → 1 acceptée, 1 `409` | Démontré | `MarketNavigationTest.p11ConcurrentPublication`, `MarketPostgresTest.concurrentUniqueness` |
| 18 | `C09-19` | Exemplaire verrouillé à 7 matchs → incrément `7 → 8` (`played()`) puis cession | **Partiel** | `MarketCoreTest.b5` (`played()` + conservation `8` après cession OK ; moteur de match absent du dépôt, conforme Z06) |

---

## 4. Preuves historiques réutilisées et vérifiées

Conformément au §4, les preuves historiques suivantes ont été vérifiées sur leurs archives d’origine (versions sources comparées inchangées sur les composants concernés) et extraites dans `historique/` de `marche-10d-sources.zip` et `marche-10d-visuels.zip` :

- `sources/historique/lot-10/audit.json`, `recap101.json`, `cost-101.json` (extraits du passage `vis-verified` de `marche-10-sources.zip`, recoupés avec les rejeux `verified` 10D `MarketRealtimeTest.y13AndY14` et `verified-durable.xml` `Y13 · 101 notices`).
- `sources/historique/lot-10b/b2-restart-proof.json`, `b4-browser-aba-proof.json`, `b4-server-privacy-proof.json` (extraits de `marche-10b-sources.zip`, recoupés avec les rejeux JVM `verified` 10D `MarketRestartRecoveryTest` et `MarketLot10bTest` ; portée B4 strictement respectée).
- `visuels/historique/10c-before-fix/C3-02-auction-tech-desktop-long-tooltip-1440x900.png` et `C4-07-touch-16th-card-375-375x812.png` (extraits de `marche-10c-visuels.zip`, conservant l’historique avant correctif 10C et le constat initial C4-07).

---

## 5. Commandes exécutées, chronologie des tentatives et incidents

| Passage | Commande principale | Résultat | Diagnostic / Action |
|---|---|---|---|
| `bench-check` | `run-10d.ps1 -Phase bench-check -Mode bench-check` | 1/1 OK (`MarketNavigationTest.n01BalanceAndAuth`) | PG 17.12 `127.0.0.1:55944`, Node `24.22.1` (`registerHooks=function`) vérifiés. |
| `before-fix` | `run-10d.ps1 -Phase before-fix -Mode targeted -CollectAll 1` | 0 OK / 3 KO | Banc : `rarity_id=NULL` sur modèles synthétiques 104/110 et attente `409` vs `400 invalid_lot` dans `d03`. Corrigé dans les tests 10D. |
| `before-fix-2` | `run-10d.ps1 -Phase before-fix-2 -Mode targeted -CollectAll 1` | 0 OK / 3 KO | Banc : tiroir de filtres laissé ouvert dans `d02`, `player_card_id=5000000001` dans `d03`, mesure `headerScrollWidth - 375` dans `d01`. |
| `before-fix-3` | `run-10d.ps1 -Phase before-fix-3 -Mode targeted -CollectAll 1` | 0 OK / 3 KO | **Reproduction produit C4-07 réussie dans `d01`** (`scale=1.6`, `overflowsRightPx=15`, `overlapsInspection=true`, capture `before-fix/10D/D04`). Filtre HMR Vite dans `d02` et `user_card=21` dans `d03` ajustés. |
| `after-fix` | `run-10d.ps1 -Phase after-fix -Mode targeted -CollectAll 1` | 1 OK / 2 KO | `d02` OK ; navigateur `d01` **OK** (C4-07 corrigé), mais assertion SQL post-ACK sur compte B ajustée par trigger passif `test_notice_audit_10d` ; `d03` vérifie `ineligibleByHistory` sur `GET /ads` et `canBid=false` sur `GET /auctions/{id}`. |
| `after-fix-2` | `run-10d.ps1 -Phase after-fix-2 -Mode targeted -CollectAll 0` | **3/3 OK** (`48,2 s`) | Validation stricte complète de `MarketLot10dTest` après correctif `MarketCardThumb.vue`. |
| `verified` (front) | `run-10d.ps1 -Phase verified -Mode front` | **99 OK / 0 KO / 1 IGNORÉ** | Node durable 78/78, diagnostics 13/13 + 1 IGNORÉ (ancien R2), `vue-tsc -b` (`6403 ms`), `vite build` hors `dist/` (`5838 ms`), `:site-backend:compileKotlin` (`2220 ms`), 5 simulations Chrome (`realtime.sim`, `trade.sim`, `auction.sim`, `market`, `fusion`). |
| `verified` (full-jvm) | `run-10d.ps1 -Phase verified -Mode full-jvm -StrictHome375 1` | **121/121 OK** (`310,2 s`) | 14 suites JUnit, 121 cas (dont 11 parcours Chrome intégrés comptés 1 fois), 0 KO, 0 ignoré, 72 captures finales `verified`. |

Aucune tentative interrompue sans résultat n’a été perdue ; toutes les tentatives terminées figurent dans `marche-10d-tests.csv` (`237` lignes) et sous `reports/<passage>/` dans `marche-10d-sources.zip`.

---

## 6. Contrôles de validation et nettoyage du banc

### 6.1 Contrôles structurels et relecture de fond

Exécutés depuis `docs/marche/marche-lot-10d` sur les archives et CSV définitifs :

1. `python ../marche-lot-10/controle-matrice.py marche-10d-couverture.csv`  
   - **Code de sortie : `1`** (attendu : 11 parents `Partiel` + 11 sous-lignes `Partiel`, 0 erreur structurelle).  
   - **Sortie :** `248 lignes, 220 références attendues {'Démontré': 221, 'Hors périmètre': 5, 'Partiel': 22}` · `Structure complète. Vérifier le contenu, les exclusions et les pièces séparément.`
2. `python controle-10d.py`  
   - **Code de sortie : `1`** (attendu : 0 erreur de structure, de CRC, de rapprochement XML/CSV ou de chemin ; statut ouvert dû aux 11 `Partiel` justifiés).  
   - **Sortie :** `237 résultats, dont 229 cas XML attendus. Passage final {'OK': 220, 'IGNORÉ': 1}` · `Références {'Démontré': 209, 'Partiel': 11} et 28 sous-lignes supplémentaires` · `Structure et chemins contrôlés. Relire les assertions, repères, journaux et exclusions.`
3. **Relecture de fond manuelle et contrôles complémentaires :**
   - Vérification automatique de 100 % des noms de cas XML et chemins d’audit/PNG cités dans `marche-10d-couverture.csv` (`0` repère XML manquant, `0` JSON manquant, `0` PNG manquant).
   - Inspection visuelle directe des captures pleine taille (`D01` à `D09`, comparaison avant/après `D04`) confirmant la neutralisation du zoom persistant tactile, le maintien du zoom souris bureau, la lisibilité 16v16 et la stabilité de l’ancre page 3.
   - Vérification d’absence de secrets, données réelles, `node_modules`, `.gradle`, `build/`, `dist/`, bases PostgreSQL ou caches binaires dans les deux archives ZIP.

### 6.2 Nettoyage du banc local jetable

Vérifié après la fin de `verified` :
- `DATA_EXISTS = False` (`%TEMP%\ey10d-bench\data` supprimé),
- `PG_PROCS = 0` (aucun processus `postgres`/`pg_ctl` actif),
- `PORT_55944 = 0` (port local libre).
