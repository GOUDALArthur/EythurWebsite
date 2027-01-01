# Marché des transferts · Lot 11A · Complément local C02-02 (Initialisation `public.user_data` et crédit initial)

**Date :** 28 décembre 2026  
**Révision Git de départ :** `HEAD = 68dcb72787f17674e8d216d574a88f80eaeaf31a` (inchangée, aucun commit, aucun reset)  
**Périmètre :** Complément local C02-02 (création idempotente du profil de jeu `public.user_data` et attribution unique du crédit initial configuré de **2 000 golds** à la première entrée authentifiée dans Inazuma TCG).  
**Livrables 11A antérieurs :** Les 5 sorties d’audit A1–A5 (`marche-11a-synthese.md`, `marche-11a-audit-ide.md`, `marche-11a-git.csv`, `marche-11a-controles.csv`, `marche-11a-preuves.zip`) ainsi que `frontend/dist` (64 fichiers, 26/12/2026 13:08:52) et les 59 suppressions préexistantes de l’utilisateur dans `docs/marche/marche-lot-07..10d/` ont été intégralement préservés (empreintes SHA-256 vérifiées avant/après).

---

## 1. Diagnostic initial et point de départ

Les contrôles A2 et A3 de l’audit 11A (`marche-11a-audit-ide.md`) ont établi sur `68dcb72787f17674e8d216d574a88f80eaeaf31a` que :

1. **Aucun mécanisme d’initialisation de `public.user_data` n’existait** dans le dépôt (ni `UserDatas.insert`, ni route dédiée, ni Edge Function, ni déclencheur côté jeu ; côté Auth, `handle_new_user` ne crée que `public.profile`).
2. **Compte Auth et profil de jeu sont strictement distincts** : un compte Auth existant ou nouvellement inscrit hors module Inazuma TCG ne possède aucune ligne dans `public.user_data`.
3. **Absence de profil sur les lectures existantes** : `GET /api/inazuma/users/{userId}/data` retourne `404` et `GET /api/inazuma/market/balance` retourne `409 missing_profile`.
4. **Surface RLS client verrouillée** : la politique `INSERT` client sur `public.user_data` exige `gold = 0 AND token = 0 AND badge = 0 AND locked_gold = 0`, et `DELETE`/`TRUNCATE` sont révoqués pour `anon` et `authenticated`. L’initialisation avec crédit initial doit donc exclusivement passer par le backend autorisé.

Aucune évolution concurrente du dépôt sur ce périmètre n’a été observée depuis `68dcb72787f17674e8d216d574a88f80eaeaf31a`.

---

## 2. Fichiers créés et modifiés

Aucun fichier de migration SQL, aucun rollback, aucune politique RLS, aucun relais LISTEN, aucun proxy, aucun CORS et aucun fichier de `frontend/dist` n’ont été modifiés.

### 2.1 Production backend (2 créés, 5 modifiés)

| Statut | Fichier | Rôle |
|---|---|---|
| **Créé** | `backend-root/inazuma-tcg/src/main/resources/profile.conf` | Source de vérité unique fixant `inazuma.profile.initial-gold = 2000`. |
| **Modifié** | `backend-root/site-backend/src/main/resources/application.conf` | Inclusion obligatoire `include required(classpath("profile.conf"))`. |
| **Créé** | `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/InazumaProfileRules.kt` | Lecture et validation stricte au démarrage d’un `Long` non négatif (zéro valeur de secours). |
| **Modifié** | `backend-root/inazuma-tcg/src/main/kotlin/inazuma/dto/UserDataDTO.kt` | Ajout de `UserProfileInitializationDTO` (`userId`, `gold`, `lockedGold`, `availableGold`, `token`, `badge`, `createdAt`, `created`). |
| **Modifié** | `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/UserService.kt` | Ajout de `initializeProfile(userUuid)` (insertion atomique `ON CONFLICT DO NOTHING`, isolation locale `READ COMMITTED`, reprise bornée, zéro `UPDATE`). |
| **Modifié** | `backend-root/inazuma-tcg/src/main/kotlin/inazuma/controller/UserRoutes.kt` | Ajout de `POST /api/inazuma/users/me/initialize` avec `requireUserUuid()`, rejet `400 invalid_request` de tout paramètre/champ client, préservation intacte de `GET /{userId}/data` -> `404`. |
| **Modifié** | `backend-root/inazuma-tcg/src/main/kotlin/inazuma/InazumaModule.kt` | Chargement de `InazumaProfileRules(environment.config.config("inazuma.profile"))` au démarrage et injection dans `UserService`. |

### 2.2 Production frontend (1 créé, 3 modifiés)

| Statut | Fichier | Rôle |
|---|---|---|
| **Modifié** | `frontend/src/modules/inazuma-tcg/types/userData.ts` | Ajout de l’interface `UserProfileInitialization`. |
| **Modifié** | `frontend/src/modules/inazuma-tcg/services/userDataService.ts` | Ajout de `initializeUserProfile(signal?: AbortSignal)` (`POST /inazuma/users/me/initialize`). |
| **Créé** | `frontend/src/modules/inazuma-tcg/stores/inazumaProfileStore.ts` | Store Pinia d’initialisation par compte : déduplication des appels en vol, `epoch` + `AbortController`, rejet des réponses tardives, zéro boucle de réessai, reprise explicite `forceRetry`. |
| **Modifié** | `frontend/src/modules/inazuma-tcg/views/InazumaLayout.vue` | Intégration au point d’entrée commun `/inazuma/*` avant le montage des vues enfants, `DebugMenu`, `MarketToastHost` et avant `realtimeStore.connect(userId)`. État d’erreur sobre avec reprise manuelle. |

### 2.3 Tests créés et mis à jour (3 créés, 15 adaptés)

| Statut | Fichiers | Rôle |
|---|---|---|
| **Créé** | `backend-root/inazuma-tcg/src/test/kotlin/inazuma/service/UserProfileInitializationTest.kt` | Suite dédiée `p01`–`p06` couvrant §4.1 à §4.6 (PG 17.12 jetable + Chromium réel). |
| **Créé** | `frontend/tests/profileInit.test.mjs` | 4 tests unitaires Node 24 du store `inazumaProfileStore` (anonyme, déduplication, échec sans boucle, bascule `A → B → A` avec réponse tardive). |
| **Créé** | `frontend/tests/profileInit.browser.mjs` | 7 scénarios navigateur réel (Chromium + Vite + Ktor Netty + PG 17.12) avec capture chronologique HTTP et instantanés SQL (`profile-init-browser-proof.json`). |
| **Modifiés (7)** | `MarketCoreTest.kt`, `MarketContinuousJourneysTest.kt`, `MarketLot10bTest.kt`, `MarketLot10cTest.kt`, `MarketLot10dTest.kt`, `MarketNavigationTest.kt`, `MarketRealtimeTest.kt` | Passage de `profileRules` à `UserService` et montage de `inazumaUserRoutes(userService)` sur les serveurs Ktor de test. Aucune assertion affaiblie (`MarketNavigationTest.n01BalanceAndAuth` intégralement préservé). |
| **Modifiés (8)** | `market.browser.mjs`, `auction.browser.mjs`, `trade.browser.mjs`, `realtime.browser.mjs`, `auction.sim.browser.mjs`, `trade.sim.browser.mjs`, `realtime.sim.browser.mjs`, `lot10dComplement.browser.mjs` | Routage/simulation de `POST /inazuma/users/me/initialize` et distinction explicite entre l’initialisation de profil et les mutations métier de marché (sans neutraliser aucune assertion d’absence de mutation lors des consultations). |

---

## 3. Configuration serveur (source de vérité unique)

- **Fichier chargé par Ktor :** `backend-root/inazuma-tcg/src/main/resources/profile.conf`, inclus par `include required(classpath("profile.conf"))` dans `backend-root/site-backend/src/main/resources/application.conf`.
- **Clé livrée :**
  ```hocon
  inazuma.profile {
      initial-gold = 2000
  }
  ```
- **Absence totale de constante de secours :** aucune valeur par défaut (`2000` ou autre) n’existe dans `InazumaProfileRules.kt`, `UserService.kt`, `UserRoutes.kt`, le SQL ou le frontend.
- **Validation stricte au démarrage (`InazumaProfileRules`) :**
  - Clé absente ou vide → `IllegalArgumentException` immédiate au démarrage du module (`InazumaModule.kt`).
  - Valeur négative (`-1`), décimale (`2000.5`), non numérique (`abc`) → rejet par l’expression `^[0-9]+$`.
  - Dépassement `Long.MAX_VALUE` (`9223372036854775808`) → rejet explicite.
  - `0` est accepté (entier `Long` non négatif).
- **Portée d’une évolution ultérieure :** une modification de `inazuma.profile.initial-gold` après redémarrage ne s’applique qu’aux créations futures ; les profils déjà persistés restent strictement inchangés (prouvé par `p04IsolatedRestartWithDifferentConfigAndInvalidConfigs` avec redémarrage à `3500`).

---

## 4. Contrat HTTP et préservation des lectures historiques

### 4.1 Nouvelle opération `POST /api/inazuma/users/me/initialize`

- **Authentification :** protégée par `authenticate("auth-jwt")`, identité dérivée exclusivement du claim `sub` vérifié via `call.requireUserUuid()` (sans session ou JWT invalide → `401 Unauthorized`).
- **En-tête de réponse :** `Cache-Control: private, no-store`.
- **Rejet strict des entrées client :**
  - Toute présence de paramètre query (ex. `?userId=...`, `?gold=...`) → `400 Bad Request` (`code = "invalid_request"`).
  - Tout corps non vide autre que `{}` (ex. `{"userId":"..."}`, `{"gold":999999}`, JSON malformé) → `400 Bad Request` (`code = "invalid_request"`).
- **Réponse `200 OK` (création initiale et profil déjà présent) :**
  ```json
  {
    "userId": "<uuid>",
    "gold": 2000,
    "lockedGold": 0,
    "availableGold": 2000,
    "token": 0,
    "badge": 0,
    "createdAt": "2026-12-28T19:39:20.435472Z",
    "created": true
  }
  ```
  - Les champs restituent toujours l’état **réellement persisté en base** (`availableGold = Math.subtractExact(gold, lockedGold)`).
  - `created = true` lors de la création effective ; `created = false` lorsque le profil existait déjà (y compris en cas de course concurrente perdante ou de rejeu après réponse perdue / dépense).

### 4.2 Lectures historiques préservées (zéro écriture)

En l’absence de ligne `public.user_data` :
- `GET /api/inazuma/users/{userId}/data` retourne **`404 Not Found`** sans rien créer.
- `GET /api/inazuma/market/balance` retourne **`409 Conflict`** avec `code = "missing_profile"` sans rien créer.
- `MarketNavigationTest.n01BalanceAndAuth` demeure intégralement pertinent et vert.

---

## 5. Ordre d’initialisation frontend et isolation des sessions

L’initialisation est centralisée dans `InazumaLayout.vue` (parent commun de toutes les routes `/inazuma/*`, protégé par `meta: { requiresAuth: true }`) via le store Pinia `useInazumaProfileStore` :

1. **Déclenchement unique à l’entrée authentifiée :** dès que `auth.user?.id` est défini (entrée directe sur `/inazuma/market`, `/inazuma/boosters`, `/inazuma/collection/me`, `/inazuma/home`, `/inazuma/teambuilder`, ou arrivée tardive de la session), `InazumaLayout.vue` appelle `profileStore.ensureInitialized(userId)` avant de monter `<RouterView>`, `DebugMenu`, `MarketToastHost` et avant d’appeler `realtimeStore.connect(userId)`.
2. **Zéro déclenchement hors module ou anonyme :** une visite anonyme, l’inscription globale ou une route hors `/inazuma/*` ne déclenche aucun `POST /api/inazuma/users/me/initialize`.
3. **Chronologie prouvée sur navigateur réel (`profile-init-browser-proof.json`) :**
   - Entrée directe `/inazuma/market` : `POST /initialize` terminé à `endSeq = 2`, première lecture dépendante / SSE démarrée à `startSeq = 18`, solde disponible affiché `2 000 (0)`.
   - Entrée directe `/inazuma/boosters` : `POST /initialize` terminé à `endSeq = 144`, `GET /users/{id}/data` démarré à `startSeq = 159`.
   - Authentification tardive sur `/inazuma/boosters` : `0` appel anonyme, puis `POST /initialize` terminé à `endSeq = 216` avant `GET /users/{id}/data` à `startSeq = 230`.
4. **Absence de re-POST sur navigation interne :** les changements d’onglets du marché (`MY_ADS`, `MY_OFFERS`, `MARKET`) et la navigation vers `/inazuma/boosters` puis retour `/inazuma/market` maintiennent le compteur d’appels `POST /initialize` à `1` (`initCallsBeforeNav = 1`, `initCallsAfterNav = 1`).
5. **Isolation des comptes et bascule `A → B → A` :** chaque tentative incrémente un `epoch` monotone et crée un `AbortController`. Lors d’une déconnexion ou bascule de compte, la requête en vol est annulée et toute réponse tardive dont `curEpoch !== epoch` ou `accountId !== userId` est ignorée. Le compte `B` affiche exactement son propre solde (`777 (0)`), puis le retour sur `A` affiche `2 000 (0)` sans fuite inter-comptes.
6. **Échec temporaire et absence de masquage :**
   - Sur `503` initial, `InazumaLayout.vue` affiche un bloc d’erreur sobre `[data-testid="inazuma-profile-init-error"]` avec le bouton manuel `[data-testid="inazuma-profile-init-retry"]`, sans solde fictif et sans boucle automatique (`callsDuringError = 1`). Un clic manuel relance `forceRetry` et rétablit le parcours (`2 000 (0)`).
   - Le store n’injecte aucun solde dans `marketStore` : si `POST /initialize` réussit (`200`) mais qu’un `GET /market/balance` ultérieur échoue (`500`), le solde reste masqué (`balanceHidden = true`) — le succès d’initialisation ne masque jamais une défaillance de lecture ultérieure.

---

## 6. Garanties de concurrence, préservation de l’existant, droits DB et risques résiduels

### 6.1 Atomicité, isolation et concurrence

- **Unicité en base :** appuyée sur la clé primaire `public.user_data(user_id)` (`user_resources_pkey`, attestée par `A1-SQL-1`).
- **Instruction SQL atomique paramétrée :**
  ```sql
  INSERT INTO public.user_data (user_id, gold, token, badge, locked_gold)
  VALUES (?, ?, 0, 0, 0)
  ON CONFLICT (user_id) DO NOTHING
  RETURNING user_id
  ```
  suivie dans la même transaction d’un `SELECT user_id, gold, locked_gold, token, badge, created_at FROM public.user_data WHERE user_id = ?`.
- **Aucun `UPDATE` sur `user_data`**, aucune écriture sur `market_activity`, `ad`, `auction_sale`, `market_notification`, `market_command`.
- **Isolation locale sans modifier Hikari global :**
  - Le pool Hikari global conserve son niveau `TRANSACTION_REPEATABLE_READ` (vérifié explicitement dans `p02`).
  - `UserService.initializeProfile` ouvre une transaction top-level dédiée en `Connection.TRANSACTION_READ_COMMITTED` avec `SET LOCAL lock_timeout = '8s'` et une reprise bornée à 3 tentatives sur SQLSTATE `40001` (sérialisation) / `40P01` (deadlock) ou non-visibilité transitoire.
  - En `READ COMMITTED`, si deux transactions concurrentes exécutent simultanément `INSERT ... ON CONFLICT DO NOTHING` pour le même `user_id` absent, la seconde attend la validation de la première, reçoit 0 ligne du `RETURNING` (`created = false`), puis lit immédiatement la ligne validée par la première via son `SELECT` (`gold = 2000`, `created_at` identique) sans erreur `500` ni double crédit.
  - Prouvé dans `p02` avec barrière de synchronisation (`CountDownLatch`) sur deux connexions JDBC indépendantes (`both_succeeded = true`, `created_true_count = 1`, `created_false_count = 1`, `sql_row_count = 1`, `final_gold = 2000`).

### 6.2 Préservation intégrale des profils existants

- Prouvé dans `p02` et `p03` :
  - Profil préexistant à solde nul (`gold=0, locked=0, token=3, badge=1`) : tous les champs et `created_at` inchangés.
  - Profil préexistant positif inférieur à 2 000 (`gold=450, locked=0, token=5, badge=2`) : inchangé, aucun rattrapage.
  - Profil préexistant avec golds immobilisés (`gold=1200, locked=400, available=800, token=7, badge=4`) : inchangé, `availableGold = 800`.
  - Rejeu après réponse perdue puis après dépense effective (`2000 → 1350`) : le solde reste `1350` et `created_at` est inchangé.
  - Compte tiers non ciblé : intégralement inchangé.

### 6.3 Droits applicatifs requis

L’opération d’initialisation requiert côté rôle JDBC backend **uniquement** :
- `INSERT` sur `public.user_data`
- `SELECT` sur `public.user_data`

Elle ne requiert ni `UPDATE`, ni `DELETE`, ni accès aux tables du marché, ni séquence, ni modification des politiques RLS client. Sur le banc local `MarketScenario`, l’exécution est prouvée sous `service_role` (`BYPASSRLS`) tandis que `anon` et `authenticated` demeurent contraints par RLS (`gold=0 AND token=0 AND badge=0 AND locked_gold=0`) et `REVOKE`.

### 6.4 Chemins de suppression et risque résiduel signalé

- **Constat code & base :** aucun chemin applicatif backend ou frontend n’exécute de `DELETE FROM public.user_data` ; `REVOKE DELETE, TRUNCATE ON public.user_data FROM anon, authenticated` interdit toute suppression directe par un client.
- **Risque résiduel identifié :** une suppression manuelle administrative directe en SQL (possible sous le rôle propriétaire `postgres` en base) d’une ligne `public.user_data` pour un `user_id` existant permettrait à un appel ultérieur `POST /api/inazuma/users/me/initialize` avec le même UUID de recréer la ligne et de réattribuer `initial-gold`, car `public.user_data` ne dispose pas de table tombstone dédiée et `user_card` ne porte pas de clé étrangère vers `user_data`. En exploitation, toute suppression manuelle de `user_data` pour un compte Auth conservé doit donc rester proscrite (ou être accompagnée d’un registre de comptes déjà crédités si un cas métier de purge partielle apparaissait).

---

## 7. Résultats des vérifications locales

Toutes les exécutions ont eu lieu sur un cluster **PostgreSQL 17.12 local jetable** (`127.0.0.1:55952`, `cluster_name = inazuma_market_disposable`, `ssl = false`), variables Supabase distantes effacées (`0` connexion et `0` écriture distante), données 100 % synthétiques, arrêt et suppression propres du cluster vérifiés (`0` processus `postgres` résiduel, `0` dossier temporaire).

### 7.1 Historique transparent des passages intermédiaires

Tous les passages intermédiaires sont conservés séparément dans `marche-11a-profil-tests.csv` et `marche-11a-profil-sources.zip` :

| Passage | Périmètre | Résultat | Cause identifiée et correction apportée |
|---|---|---|---|
| `pass1-targeted` | `UserProfileInitializationTest` (`p01`–`p06`) | 0/6 (6 échecs) | Erreurs de montage du harnais de test uniquement (zéro anomalie produit) : `core.sql` pré-active `market_activity=1` (corrigé en exécutant `p01` sur base vierge `MarketPostgresTest().database`), teardown `balances()` vérifiant `locked_gold` synthétique sans enchère (`p03`), `MapApplicationConfig.config()` non évalué avant `InazumaProfileRules` (`p04`), données `booster_group`/`element`/`technique_type` manquantes dans `p06`. |
| `pass2-targeted` | `UserProfileInitializationTest` (`p01`–`p06`) | 5/6 (`p06` échec) | Binaire Google Chrome absent du poste local (`channel: 'chrome'`). Ajout du repli explicite vers Microsoft Edge Chromium (`channel: 'msedge'`) dans `profileInit.browser.mjs`. |
| `pass3-targeted` | `UserProfileInitializationTest` (`p01`–`p06`) | 5/6 (`p06` timeout) | Le scénario `profileInit.browser.mjs` rechargeait `/inazuma/home` (qui n’affiche pas le solde) en attendant `'2000'`. Corrigé pour revenir sur `/inazuma/market` et vérifier `[data-testid="market-balance"]`. |
| `pass4-targeted` | `profileInit.browser.mjs` | 7/7 scénarios écrits en 4,4 s puis arrêt bloqué | Socket SSE proxy ouvert vers Ktor empêchant `server.close()`. Corrigé par suivi/destruction des sockets amont et `server.httpServer?.closeAllConnections?.()` dans `finally`. |
| `pass5-node22-sandbox` *(hors CSV XML, consigné)* | 15 fichiers `*.test.mjs` sous Node 22.11 | 7/15 pass, 8/15 fail | `registerHooks` absent de Node 22.11 ; les tests TS du dépôt requièrent Node 24. Bascule sur Node 24.22.1 (`82/82` PASS). |
| `pass5-full-shim-bug` | Suite JVM + navigateur complète (127 tests) | 115/127 (12 échecs navigateur) | 115/115 tests JVM/PG verts dès le premier passage ; faute de guillemets PowerShell dans le script temporaire `pw-shim.cjs` (backticks échappés dans une here-string `@"..."@`). Corrigé avec here-string littérale `@'...'@` + `process.env.REAL_PLAYWRIGHT_CORE_PATH`. |

### 7.2 Résultats finaux sur l’état livré (`verified`)

| Catégorie | Suites / Cibles | Réussis | Échecs | Erreurs | Ignorés | Durée / Preuve |
|---|---|---:|---:|---:|---:|---|
| **JVM + PG 17.12 + Navigateur réel intégré** (`:inazuma-tcg:test --offline --rerun-tasks`) | 15 suites (`AuctionTest`, `TradeTest`, `MarketCoreTest`, `MarketPostgresTest`, `MarketNavigationTest`, `MarketRealtimeTest`, `MarketRestartRecoveryTest`, `MarketContinuousJourneysTest`, `MarketLot10bTest`, `MarketLot10cTest`, `MarketLot10dTest`, `LineupPostgresTest`, `LineupRulesTest`, `TechniqueTransferTest`, `UserProfileInitializationTest`) | **127** | 0 | 0 | 0 | 5 min 46 s (`BUILD SUCCESSFUL`) · 15 XML dans `xml/verified/` + `preuves/profile-init-browser-proof.json` |
| **Frontend unitaire Node 24.22.1** (`frontend/tests/*.test.mjs`) | 15 fichiers (dont `profileInit.test.mjs` 4/4, `realtime.test.mjs` 11/11, `marketSync.test.mjs` 20/20, `marketMutation.test.mjs` 12/12) | **82** | 0 | 0 | 0 | ~9,2 s cumulés · 15 journaux dans `journaux/node/` |
| **Navigateur simulé Chromium** | 4 suites impactées (`market.browser.mjs`, `auction.sim.browser.mjs`, `trade.sim.browser.mjs`, `realtime.sim.browser.mjs`) | **4** | 0 | 0 | **1** *(justifié)* | 44,4 s cumulés · `journaux/sim/` |
| **Compilations finales** | `vue-tsc -b`, `vite build --outDir <tmp>`, `:site-backend:compileKotlin` | **3** | 0 | 0 | 0 | `vue-tsc` 6,8 s · `vite` 7,0 s (`frontend/dist` inchangé) · `:site-backend:compileKotlin` OK |

- **Justification de l’unique suite ignorée (`fusion.browser.mjs`) :** `fusion.browser.mjs` monte `Fusion.vue` isolément sans passer par `InazumaLayout.vue` (hors périmètre impacté par C02-02) et résout `require('playwright-core')` directement sans variable `PLAYWRIGHT_CORE_PATH` ni repli `msedge`. Ses règles métier restent couvertes par `fusion.test.mjs` (3/3 PASS).
- **Couverture des 7 preuves demandées (§4.1 à §4.7) :**
  1. **§4.1 Profil manquant + GET historiques + 1re entrée :** prouvé par `p01` (base vierge : `GET /data` 404, `GET /balance` 409 `missing_profile`, `POST /initialize` 200 `created=true`, 1 ligne SQL `2000/0/0/0`, `market_activity=0`, `GET` cohérents) et `p06` (`displayedBalance = "2 000 (0)"`).
  2. **§4.2 Double ouverture concurrente + réponse perdue + post-dépense :** prouvé par `p02` (2 connexions synchronisées par `CountDownLatch`, 2 réponses réussies, `created` vrai 1 fois et faux 1 fois, 1 ligne SQL à 2 000 golds, rejeu post-réponse perdue et post-dépense à 1 350 golds sans modification ni de `gold` ni de `created_at`).
  3. **§4.3 Profils préexistants & tiers :** prouvé par `p03` (profils à `0`, `450`, `1200/400` immobilisés et compte tiers tous strictement inchangés sur tous les champs).
  4. **§4.4 Redémarrage à autre valeur + configs invalides :** prouvé par `p04` (`initial-gold = 3500` → nouvel utilisateur à `3500`, ancien conservé à `2000` ; 6 configurations invalides rejetées au démarrage).
  5. **§4.5 Sécurité & reprise après échec transactionnel :** prouvé par `p05` (`401` sans auth / JWT invalide, `400 invalid_request` sur paramètres query / champs JSON `userId` ou `gold` / JSON invalide, rollback transactionnel vérifié à 0 ligne suivi d’une reprise réussie à 1 ligne et 2 000 golds).
  6. **§4.6 Navigateur réel complet :** prouvé par `p06` / `profileInit.browser.mjs` (routes directes Marché / Boosters / Collection, authentification tardive, navigation interne sans re-POST, rechargement + reconnexion, `503` temporaire + reprise manuelle sans boucle, bascule `A → B → A` avec réponse tardive ignorée, échec ultérieur `GET /balance` 500 non masqué).
  7. **§4.7 Régression complète sur layout partagé :** prouvé par `MarketContinuousJourneysTest` (vente & échange continus), `MarketNavigationTest` (`n01BalanceAndAuth`, `localBrowser`, `lot07AuctionBrowser`, `lot08TradeBrowser`), `MarketRealtimeTest` (double instance SSE), `MarketLot10bTest` (bascule session & confidentialité), `MarketLot10cTest`, `MarketLot10dTest` (zéro mutation marché lors des consultations, en distinguant `POST /initialize`), et les 4 suites navigateur simulées.

### 7.3 Limites locales assumées

- **Moteur Chromium utilisé :** Google Chrome n’étant pas installé sur le poste local, toutes les exécutions navigateur ont tourné sous **Microsoft Edge Chromium `159.0.4402.78`** via repli `channel: 'chrome' → 'msedge'` (intégré dans `profileInit.browser.mjs` et fourni hors dépôt via `PLAYWRIGHT_CORE_PATH` temporaire pour les scripts existants non modifiés).
- **Environnement 100 % synthétique :** aucune validation contre les deux projets Supabase distants n’a été effectuée dans ce complément local (conformément aux règles de sécurité).

---

## 8. Verdict local C02-02 et contrôles réservés à la préproduction (11B)

- **Verdict local C02-02 :** **CONFORME SUR PREUVE (banc local isolé).** Le complément C02-02 lève localement l’écart A2 identifié en 11A sans régression sur les 127 tests JVM/navigateur réel, 82 tests unitaires Node, 4 suites navigateur simulées et 3 compilations.
- **Arrêt demandé :** aucune bascule, aucun commit, aucune modification de `frontend/dist` et aucun démarrage du lot 11B. En attente de revue externe.

### Contrôles réservés à la préproduction (lot 11B sur copie isolée)

1. **Authentification réelle Supabase Auth :** valider `POST /api/inazuma/users/me/initialize` avec un véritable compte Supabase Auth neuf (JWT réel signé par le projet cible, vérification parité secret/algorithme JWT et expiration sur SSE).
2. **Rôle JDBC cible réel :** rejouer la création initiale et l’idempotence sous l’identité PostgreSQL effectivement retenue en préproduction (rôle moindre privilège `INSERT`/`SELECT` sur `public.user_data` ou rôle applicatif arbitré).
3. **Préservation du compte réel préexistant :** vérifier sur copie isolée restaurée que le compte préexistant (`user_data` déjà présent) conserve intégralement son solde et sa date lors de sa première visite post-livraison.
4. **Concurrence réelle multi-instances & infrastructure cible :** vérifier la double ouverture simultanée à travers le reverse-proxy cible, la séparation de l’URL JDBC session (`:5432`) pour `PostgresMarketRelay`, l’externalisation CORS et la reconstruction propre des artefacts (`frontend/dist` + `site-backend`).
