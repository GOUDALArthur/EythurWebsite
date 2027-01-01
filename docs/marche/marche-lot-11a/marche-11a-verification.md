# Marché des transferts · Lot 11A · Vérification finale C02-02

**Date :** 28 décembre 2026  
**Révision Git de base :** `HEAD = 68dcb72787f17674e8d216d574a88f80eaeaf31a` (inchangée, aucun commit, aucun reset)  
**Périmètre :** Finalisation ciblée du complément profil **C02-02** suite à la revue externe (`marche-11a-revue/revue.md` et `profil-session.patch`) : durcissement client de `inazumaProfileStore.ts`, alignement strict des identités synthétiques dans les fixtures navigateur, renforcement déterministe de `p02` (observation PostgreSQL du verrou + coupure TCP après validation serveur), restitution générée directement depuis les sorties d’exécution réelles, validité XML garantie et journal Gradle brut de `:site-backend:compileKotlin`.  
**Préservation intégrale :** Les **5 sorties initiales 11A**, les **3 sorties du complément profil (`marche-11a-profil*`)**, le dossier `marche-11a-revue/`, les **59 suppressions documentaires préexistantes** et **`frontend/dist`** (64 fichiers, 26/12/2026 13:08:52) sont intégralement intacts (empreintes SHA-256 vérifiées avant/après). Aucune modification du montant (`2000`), des profils existants, des `GET`, du schéma SQL, des migrations ou des règles métier.

---

## 1. Durcissement client (`inazumaProfileStore.ts`) et cohérence des fixtures

### 1.1 Applicabilité du patch et reproduction avant / après (dépendances réelles Vue & Pinia)

- **Vérification à la racine du dépôt :** `git apply --check docs/marche/marche-lot-11a/marche-11a-revue/profil-session.patch` → **code retour `0`** (applicable sans conflit).
- **Reproduction avant correctif (`before-fix`)** sous Node 24.22.1 avec les **véritables dépendances `vue` (`3.5.12`) et `pinia` (`3.0.4`)** de `frontend/node_modules` :
  - **4 réussis, 2 échecs** (`EXIT_CODE=1`) sur `frontend/tests/profileInit.test.mjs` — preuve : `marche-11a-verification-sources.zip#journaux/avant-apres/profileInit.test.before.log`.
  - Échec 1 (`profile initialization rejects mismatched or absent account IDs and allows retry`) : `ensureInitialized('acct-A')` retournait `true` malgré une réponse portant `userId: 'acct-B'` ou `undefined`.
  - Échec 2 (`unexpected AbortError for the current request permits retry, deliberate cancellation stays idle`) : sur `AbortError` inattendue de la requête encore active, le store restait bloqué à `status = 'loading'` au lieu de passer à `'error'`.
- **Correctif appliqué dans `frontend/src/modules/inazuma-tcg/stores/inazumaProfileStore.ts` :**
  - Rejet explicite si `!result || typeof result.userId !== 'string' || result.userId !== userId` → aucune donnée enregistrée (`profile = null`, `initializedAccountId = null`), `status = 'error'`, message sobre `"Impossible de confirmer le profil de cette session."` (ne divulgue jamais l’identifiant erroné).
  - Sur `AbortError` inattendue alors que la requête est toujours active (`curEpoch === epoch && accountId.value === userId && !controller.signal.aborted`), passage en `status = 'error'` avec message générique `"Impossible d'initialiser votre profil Inazuma TCG."`, rendant le bouton `Réessayer` immédiatement accessible dans `InazumaLayout.vue`.
  - Conservation stricte de l’ignorance silencieuse des annulations volontaires (`abortInFlight()`, `reset()`), des réponses obsolètes et des changements de compte `A → B → A`.
- **Rejeu après correctif (`after-fix-targeted`)** avec les vraies dépendances Vue/Pinia :
  - **6 réussis, 0 échec** (`EXIT_CODE=0`, `180,19 ms`) — preuve : `marche-11a-verification-sources.zip#journaux/avant-apres/profileInit.test.after.log`.

### 1.2 Incohérences d’identités synthétiques détectées et corrigées dans les fixtures

L’activation du contrôle strict `result.userId === userId` a mis en évidence 4 incohérences dans les fixtures de test (et aucune anomalie dans le code applicatif ni sur le serveur réel) :

| Fixture | Identité `authStore` | Ancienne réponse `/initialize` | Correction appliquée (fixture uniquement) |
|---|---|---|---|
| `frontend/tests/auction.sim.browser.mjs` | `sim-alpha` puis bascule `sim-beta → sim-alpha` | `acct-buyer` (figé) | Exposition de `window.__currentSimUserId` dans le mock `authStore` et renvoi `userId: window.__currentSimUserId ?? 'sim-alpha'`. |
| `frontend/tests/trade.sim.browser.mjs` | `sim-user-a` | `acct-buyer` | Renvoi `userId: window.__authStoreRef?.user?.id ?? 'sim-user-a'`. |
| `frontend/tests/realtime.sim.browser.mjs` | `sim-rt-user` | `acct-sim` | Renvoi `userId: window.__authStoreRef?.user?.id ?? 'sim-rt-user'`. |
| `frontend/tests/market.browser.mjs` *(mode Ktor `MARKET_KTOR_PORT`)* | `acct-alpha` (figé) face au vrai UUID `sub` du JWT `tokenA` retourné par Ktor | Réponse Ktor réelle (`sub` UUID) | Décodage du claim `sub` de `tokenA` en mode Ktor et initialisation de `window.__initialAuthUser = { id: tokenASub }` dans `mountMarketApp`. Mode simulé (`acct-alpha` / `acct-beta`) inchangé. |

Toutes les assertions d’isolation `A → B → A` (`profileInit.test.mjs`, `profileInit.browser.mjs`, `MarketLot10bTest.b4BrowserSameContextSessionSwitchAndLateResponse`, `market.browser.mjs`, `auction.sim.browser.mjs`) sont intégralement conservées et vertes.

---

## 2. Renforcement de `p02` (concurrence observée et perte de réponse après validation serveur)

Toutes les preuves de `UserProfileInitializationTest` ont été exécutées sur un cluster PostgreSQL 17.12 local jetable (`127.0.0.1:55954`, `cluster_name = inazuma_market_disposable`, `ssl = false`, variables distantes effacées) et émises directement au moment des assertions dans `preuves/runtime/p01.json` à `p05.json` (agrégées sans recopie manuelle dans `preuves/sql-http-aggregates.json`).

| Scénario / Assertion | Attendu | Mesuré (exécution réelle) | Limite explicite | Preuve exacte |
|---|---|---|---|---|
| **P02 · Part A · Chevauchement concurrent réel (sans `Thread.sleep(250)`)** | La 2e transaction est observée en attente de verrou PostgreSQL sur la 1re via `pg_stat_activity` + `pg_blocking_pids(pid)` dans une fenêtre bornée (5 s) ; les deux réussissent, `created=true` 1 fois / `false` 1 fois, 1 ligne SQL, 2 000 golds, même `created_at` ; Hikari global inchangé en `REPEATABLE_READ`. | `tx1Pid=25348`, `tx2Pid=25700`, `state="active"`, `wait_event_type="Lock"`, `wait_event="transactionid"` observé en **3 sondes (35 ms)** ; `worker1Created=true`, `worker2Created=false`, `worker1Gold=2000`, `worker2Gold=2000`, `sqlRowCount=1`, `sameCreatedAt=true`, `hikariGlobalIsolation="TRANSACTION_REPEATABLE_READ"`, `initLocalIsolation="TRANSACTION_READ_COMMITTED"`. | Retenue de Tx1 pilotée par le hook interne `initializeProfileInternal` sur banc local PostgreSQL 17.12 jetable. | `marche-11a-verification-sources.zip#preuves/runtime/p02.json` |
| **P02 · Part B · Double ouverture HTTP concurrente** | Deux `POST /initialize` synchronisés par `CyclicBarrier(2)` → deux `200`, 1 seule création, 1 ligne SQL, 2 000 golds. | `status1=200`, `status2=200`, `createdTrueCount=1`, `gold1=2000`, `gold2=2000`, `sqlRowCount=1`. | Deux appels HTTP concurrents locaux vers Ktor Netty embarqué `127.0.0.1`. | `marche-11a-verification-sources.zip#preuves/runtime/p02.json` |
| **P02 · Part C · Perte réseau réelle après validation serveur** | Le serveur valide `200 OK` (`created=true`, `gold=2000`) et committe en base, le relais TCP ferme la socket client avec `0` octet livré (`SO_LINGER=0`), le client lève `IOException`, puis le rejeu retourne `200`, `created=false`, `gold=2000`, `created_at` inchangé, 1 ligne SQL. | `serverStatusBeforeDrop=200`, `serverCreatedBeforeDrop=true`, `serverGoldBeforeDrop=2000`, `bytesDeliveredToClientOnFirstAttempt=0`, `clientExceptionType="IOException"`, `sqlRowCountAfterDrop=1`, `replayHttpStatus=200`, `replayCreated=false`, `replayGold=2000`, `createdAtUnchanged=true`. | Coupure TCP reproduite par relais local `ServerSocket` sur `127.0.0.1` (pas de coupure WAN/proxy distant). | `marche-11a-verification-sources.zip#preuves/runtime/p02.json` |
| **P02 · Part D · Rejeu après débit** | Après débit de `-600` (solde attendu `1 400`), le rejeu retourne `200`, `created=false`, `gold=1400`, `availableGold=1400`, ligne SQL et `created_at` inchangés. | `goldBeforeDebit=2000`, `debitDelta=-600`, `measuredGoldBeforeReplay=1400`, `replayHttpStatus=200`, `replayCreated=false`, `measuredGoldAfterReplay=1400`, `measuredAvailableGoldAfterReplay=1400`, `rowUnchangedAfterReplay=true`. | **Débit simulé par `UPDATE` SQL synthétique direct** (`UPDATE public.user_data SET gold = gold - 600`), non par un achat boutique/marché complet. | `marche-11a-verification-sources.zip#preuves/runtime/p02.json` |

---

## 3. Rectification et génération directe des agrégats (P01, P03, P04, P05, P06)

Toutes les divergences relevées par `revue.md` dans la synthèse précédente (recopie manuelle erronée `1 350` au lieu de `1 400` pour `p02`, `0 / 450 / 1 200` au lieu de `0 / 500 / 3 500 dont 1 200 immobilisés` et tiers `9 999 dont 400 immobilisés` pour `p03`, marqueurs `<...>` cassant le XML, absence de journal Gradle brut pour `:site-backend:compileKotlin`) sont corrigées **sur les nouvelles sorties uniquement** (les 3 fichiers `marche-11a-profil*` restent intacts).

| Test | Attendu | Mesuré (généré automatiquement) | Limite explicite | Preuve exacte |
|---|---|---|---|---|
| **P01 · Base vierge, GET historiques et 1re init** | Config `2000` ; avant init `GET /data` `404`, `GET /balance` `409 missing_profile` ; `POST /initialize` `200` (`Cache-Control: private, no-store`, `created=true`) ; 1 ligne SQL `2000/0/0/0`, `market_activity=0` ; GET cohérents après. | `measuredInitialGoldConfig=2000`, `legacyGetUserDataStatus=404`, `legacyGetMarketBalanceStatus=409` (`missing_profile`), `postInitStatus=200`, `postInitCacheControl="private, no-store"`, `postInitCreated=true`, `sqlRowCount=1` (`gold=2000, lockedGold=0, availableGold=2000, token=0, badge=0`), `postInitGetUserDataStatus=200`, `postInitGetMarketBalanceStatus=200`, `marketActivityAfter=0`. | Banc PostgreSQL 17.12 jetable + JWT HS256 synthétique ; validation Supabase Auth réelle réservée au 11B. | `marche-11a-verification-sources.zip#preuves/runtime/p01.json` |
| **P03 · Profils préexistants & compte tiers** | Profils synthétiques `zeroUser` (`0`, `locked=0`, `token=7`, `badge=2`), `lowUser` (`500`, `locked=0`, `token=3`, `badge=1`), `lockedUser` (`3 500`, `locked=1 200`, `available=2 300`, `token=10`, `badge=4`) et tiers non sollicité `thirdPartyUntouched` (`9 999`, `locked=400`, `available=9 599`, `token=5`, `badge=9`) tous strictement inchangés (y compris `created_at`). | `unchanged=true` sur les 4 comptes ; valeurs mesurées identiques au champ près (`0 / 0`, `500 / 0`, `3500 / 1200 / 2300`, `9999 / 400 / 9599`). | Soldes synthétiques ; `locked_gold` synthétique remis à `0` après assertions pour le teardown `balances()` du harnais. | `marche-11a-verification-sources.zip#preuves/runtime/p03.json` |
| **P04 · Redémarrage à `3 500` & configs invalides** | 9 configs invalides rejetées (`IllegalArgumentException`), bornes `0` et `Long.MAX_VALUE` acceptées ; serveur 1 à `2 000` puis serveur 2 à `3 500` → nouvel utilisateur à `3 500`, ancien conservé à `2 000`. | `rejectedInvalidConfigCount=9`, `validBoundaryZeroAccepted=0`, `validBoundaryMaxLongAccepted=9223372036854775807`, `measuredNewUserGold=3500`, `measuredExistingUserGoldAfterRestart=2000`, `existingUserUnchanged=true`. | Redémarrage isolé simulé par second serveur Ktor embarqué sur la même base jetable. | `marche-11a-verification-sources.zip#preuves/runtime/p04.json` |
| **P05 · Sécurité & reprise après rollback** | `401` sans auth / JWT invalide ; `400` sur body `userId`/`gold`, query params ou JSON invalide ; rollback à `0` ligne sur échec avant commit puis reprise `200`, `created=true`, `gold=2000`, `victim=0` ligne. | `missingAuthStatus=401`, `invalidJwtStatus=401`, 4 rejets à `400`, `rowsAfterInjectedTxFailure=0`, `recoveryHttpStatus=200`, `recoveryCreated=true`, `recoveryGold=2000`, `actorRowsAfterRecovery=1`, `victimRowsAfterRecovery=0`. | Échec transactionnel injecté après `INSERT` avant `COMMIT` via `initializeProfileInternal`. | `marche-11a-verification-sources.zip#preuves/runtime/p05.json` |
| **P06 · Navigateur réel intégré (7 scénarios)** | Entrée directe Marché / Boosters / Collection, auth tardive (`0` appel anonyme), nav interne sans re-POST, reload + reconnexion, `503` sans boucle + reprise manuelle, bascule `A → B → A` (B à `777`, A à `2 000`), échec `GET /balance` `500` non masqué. | Marché : `displayedBalance="2 000 (0)"`, `initEndSeq=2 < firstDependentStartSeq=18`, `initCallsBeforeNav=1`, `initCallsAfterNav=1`, `totalInitCallsAfterReloadAndReconnect=3` ; Boosters : `144 < 159` ; Auth tardive : `anonCalls=0`, `216 < 231` ; Erreur `503` : `callsDuringError=1`, puis `"2 000 (0)"` ; Bascule : `displayedB="777 (0)"`, `displayedBackA="2 000 (0)"` ; Échec lecture : `initStatus=200`, `balanceStatus=500`, `balanceHidden=true`. | Exécuté sous **Microsoft Edge Chromium `159.0.4402.78`** via repli `chrome → msedge` (Chrome non installé sur le poste). | `marche-11a-verification-sources.zip#preuves/profile-init-browser-proof.json` |

- **Validité XML garantie :** tous les fichiers XML archivés (7 XML `verified` + 1 XML intermédiaire = **8 fichiers XML**) sont anonymisés avec des marqueurs sans chevrons (`LOCAL_HOST`, `USER_HOME`) et validés individuellement par `xml.etree.ElementTree.fromstring(...)` (0 erreur d’analyse). Les copies historiques réparées dans `marche-11a-revue/xml/` n’ont pas été réutilisées comme exécution.

---

## 4. Résultats rejoués et limites

### 4.1 Erreurs intermédiaires relevées (conservées dans le CSV et l’archive)

| Passage | Cible | Statut | Détail et résolution | Preuve |
|---|---|---|---|---|
| `before-fix` | `profileInit.test.mjs` | 4 réussis, **2 échecs** | Reproduction attendue avant correctif sur Vue/Pinia réels (`userId` erroné accepté, `AbortError` laissant `status='loading'`). | `journaux/avant-apres/profileInit.test.before.log` |
| `intermediate-compile-error` | `:inazuma-tcg:compileTestKotlin` | **1 échec** | `Unresolved reference: current` sur `TransactionManager.managerFor(db)!!.current()` lors de l’ajout de l’observation `pg_backend_pid()` dans `p02`. Corrigé en `TransactionManager.current()`. | `journaux/intermediaires/compileTestKotlin-error.log` |
| `intermediate-d01-timeout` | `MarketLot10dTest` | 2 réussis, **1 échec** | Timeout ponctuel (15 s) sur `locator('[data-testid="trade-detail-content"]')` dans `d01TouchScrollZoomComparisonAndSettlement` après `cdpTouchTap` (concomitant à `Re-optimizing dependencies` Vite). Relance isolée verte (`3/3`, `41,619 s`). | `xml/intermediaires/TEST-com.example.inazuma.service.MarketLot10dTest.xml` |

### 4.2 État final (`verified`) — totaux rapprochés du CSV

| Catégorie | Cibles | Réussis | Échecs | Erreurs | Ignorés | Preuve exacte |
|---|---|---:|---:|---:|---:|---|
| **JVM + PG 17.12 + navigateur réel intégré (suites impactées)** | 7 suites (`UserProfileInitializationTest` 6, `MarketNavigationTest` 17, `MarketRealtimeTest` 7, `MarketLot10bTest` 9, `MarketContinuousJourneysTest` 2, `MarketLot10cTest` 2, `MarketLot10dTest` 3) | **46** | 0 | 0 | 0 | `marche-11a-verification-sources.zip#xml/verified/TEST-*.xml` |
| **Suites JVM indépendantes inchangées (non rejouées)** | 8 suites (`AuctionTest` 21, `TradeTest` 22, `MarketCoreTest` 16, `MarketPostgresTest` 12, `MarketRestartRecoveryTest` 1, `LineupPostgresTest` 1, `LineupRulesTest` 4, `TechniqueTransferTest` 4) | 0 | 0 | 0 | **8** *(justifié)* | Déjà validées (81/81) dans le complément 11A et explicitement dispensées de rejeu (§4) |
| **Unitaires frontend Node 24.22.1 (Vue/Pinia réels)** | 15 fichiers (dont `profileInit.test.mjs` 6/6, `realtime.test.mjs` 11/11, `marketSync.test.mjs` 20/20, `marketMutation.test.mjs` 12/12) | **84** | 0 | 0 | 0 | `marche-11a-verification-sources.zip#journaux/node/*.log` |
| **Simulations navigateur du marché** | 4 suites (`market.browser.mjs`, `auction.sim.browser.mjs`, `trade.sim.browser.mjs`, `realtime.sim.browser.mjs`) + `fusion.browser.mjs` ignoré | **4** | 0 | 0 | **1** *(justifié)* | `marche-11a-verification-sources.zip#journaux/sim/*.log` |
| **Compilations réelles** | `:site-backend:compileKotlin --offline --rerun-tasks --console=plain` (`15 807 ms`), `vue-tsc -b` (`6 140 ms`), `vite build --outDir <tmp>` (`8 168 ms`, `frontend/dist` intact) | **3** | 0 | 0 | 0 | `marche-11a-verification-sources.zip#journaux/build/*.log` |
| **Total `verified`** | **146 lignes CSV `verified`** | **137** | **0** | **0** | **9** | `marche-11a-verification-tests.csv` (162 lignes totales toutes tentatives confondues) |

### 4.3 Ignorés et contrôles empêchés / réservés au 11B

- **Ignorés justifiés (9 lignes CSV `verified`) :**
  1. `fusion.browser.mjs` : hors périmètre `InazumaLayout` (monte `Fusion.vue` isolément) et requiert `playwright-core` dans `node_modules` local sans `PLAYWRIGHT_CORE_PATH` (logique métier couverte par `fusion.test.mjs` 3/3).
  2. 8 suites JVM indépendantes inchangées (`AuctionTest`, `TradeTest`, `MarketCoreTest`, `MarketPostgresTest`, `MarketRestartRecoveryTest`, `LineupPostgresTest`, `LineupRulesTest`, `TechniqueTransferTest`) : aucun fichier backend métier ni SQL touché dans cette intervention ; déjà validées 81/81 dans le passage précédent et explicitement dispensées de rejeu (§4).
- **Contrôles empêchés localement / réservés à la préproduction (lot 11B) :**
  - Google Chrome absent du poste local → exécution Chromium via Microsoft Edge Chromium `159.0.4402.78` (`channel: 'msedge'`).
  - Aucun accès Supabase distant ni profil dev réel : validation avec un vrai JWT Supabase Auth, rôle JDBC préproduction réel, profil préexistant réel, relais `LISTEN` sur port session `:5432`, CORS externalisé, reverse-proxy SSE et reconstruction propre des artefacts restent réservés au lot 11B sur copie isolée.

---

## 5. Verdict C02-02

**Verdict local C02-02 : CONFORME SUR PREUVE (banc local isolé).**

Les deux correctifs client (`profil-session.patch`), l’alignement des 4 fixtures navigateur, le renforcement déterministe de `p02` (observation PostgreSQL `Lock/transactionid` + perte TCP réelle après validation serveur), la génération automatique des agrégats sans recopie manuelle, la validité XML intégrale et la sortie Gradle réelle de `:site-backend:compileKotlin` sont tous vérifiés sur l’état final (`137` succès, `0` échec, `0` erreur, `9` ignorés justifiés). Arrêt à la revue externe sans engager le lot 11B ni aucun déploiement.
