# Marché des transferts · Lot 11B · Rapport de recette locale

**Date :** 29 décembre 2026  
**Révision Git de référence :** `HEAD = 68dcb72787f17674e8d216d574a88f80eaeaf31a` (inchangée)  
**Contrôle initial 11A (`verifier-11a.py .`) :** exécuté avant toute modification → code retour **`0`** (`identique_lf: 28`, `inclusion_seule_verifiee: 1`). Sauvegarde hors dépôt effectuée avant édition (`25` fichiers).  
**Environnement d’exécution :** Poste Windows local, JDK Temurin `21.0.6`, PostgreSQL `17.12` local jetable (`inazuma_market_disposable`, `127.0.0.1`, `ssl = off`), Node `22.11.0` (Vite) et Node `24.22.1` (tests unitaires + Playwright), Microsoft Edge Chromium (repli `chrome → msedge`, Chrome absent du poste). **Zéro connexion distante, zéro accès Supabase, zéro modification du schéma SQL.**

---

## 1. Sources, doublures et séparation des contextes de preuve

| Contexte | Composants réels exécutés | Doublures / limites | Preuve principale |
|---|---|---|---|
| **Site complet sur artefacts reconstruits (B4)** | Fat JAR `site-backend-all.jar` neuf (`EngineMain` → `ApplicationKt.module` : `CORS` + `Security` + `Routing` + `authModule` + `inazumaModule` + `PostgresMarketRelay` + `MarketDeadlines`), SPA Vite `dist/` neuf, PostgreSQL `17.12` (2 bases `auth_b4_11b` et `tcg_b4_11b`), Edge Chromium réel sur 2 ports distincts. | Doublure HTTP locale `127.0.0.1` pour GoTrue `/auth/v1/*` (JWT HS256 synthétique), `/api/discord/*` isolé (`503`), 3 ressources CSS/SVG CDN externes de `Login.vue` neutralisées localement. | `marche-11b-sources.zip#preuves/runtime/b4-rebuilt-e2e-proof.json` |
| **Serveur complet en test JVM (`SiteBackendLocalBenchTest`)** | `ApplicationKt.module` embarqué Netty + 2 bases PG `17.12` (`auth_site_11b_*`, `tcg_site_11b_*`) + requêtes HTTP réelles `java.net.http.HttpClient`. | JWT HS256 synthétique, `discord.botToken = ""`. | `marche-11b-sources.zip#xml/verified/TEST-com.example.SiteBackendLocalBenchTest.xml` |
| **Module Inazuma isolé (`InazumaLocalConfigAndRelayTest`)** | `inazumaModule()` réel sur Netty + PG `17.12` + `PostgresMarketRelay` + `MarketDeadlines` + `profile.conf` / `market.conf`. | Doublure lambda `usernames`/`isAdmin`, JWT HS256 synthétique. | `marche-11b-sources.zip#xml/verified/TEST-com.example.inazuma.service.InazumaLocalConfigAndRelayTest.xml` & `preuves/runtime/b2-relay-proof.json` |
| **Suites de non-régression marché & profil (15 suites JVM + 15 Node + 4 Sim)** | Code produit complet + PG `17.12` + Edge Chromium intégré (12 scénarios navigateur) + Vue/Pinia réels en Node 24. | Horloges synthétiques, doublures Auth/API sur les 4 simulations, 2 instances Ktor dans une même JVM pour `MarketRealtimeTest` (indiqué explicitement), 2 processus OS distincts pour `MarketRestartRecoveryTest`. | `marche-11b-tests.csv` & `marche-11b-sources.zip#xml/verified/` |

---

## 2. Preuves détaillées par objectif (B1 à B4)

### 2.1 Ciblage local, chargement de configuration et garde-fou sans repli distant (B1)

- **Vérification systématique du cluster PostgreSQL jetable avant chaque campagne :**
  - `cluster_name = inazuma_market_disposable`, `inet_server_addr() = 127.0.0.1`, `ssl = off`, `server_version = 17.12`, rôles jetables `anon`, `authenticated`, `service_role`, `market_inherited`, variables distantes effacées.
- **Preuve négative 1 — absence d’une variable locale (`b4-neg-missing-local-var.log`) :**
  - Lancement de `java -jar site-backend-all.jar -config=local-bench-b4.conf` avec `LOCAL_DB_INAZUMA_RELAY_URL` non définie et `DB_INAZUMA_ID=polluted-remote-ref-must-be-ignored` volontairement injectée.
  - Résultat : arrêt immédiat (`exit 1`) sur `ConfigException$UnresolvedSubstitution: Could not resolve substitution to a value: ${LOCAL_DB_INAZUMA_RELAY_URL}` avant toute ouverture de socket → **aucune connexion distante de secours**.
- **Preuve négative 2 — refus du pooler transactionnel `:6543` (`b4-neg-pooler-6543.log`) :**
  - Lancement du fat JAR avec `LOCAL_DB_INAZUMA_RELAY_URL=jdbc:postgresql://127.0.0.1:6543/tcg_b4_11b?prepareThreshold=0`.
  - Résultat : arrêt immédiat (`exit 1`) avec `IllegalArgumentException: database.inazuma.relayUrl ne peut pas cibler un pooler transactionnel (:6543)`.
- **Preuves unitaires complémentaires (`InazumaLocalConfigAndRelayTest` & `SiteBackendLocalBenchTest`) :**
  - Rejet de `relayUrl` absente/vide, rejet de `*.pooler.supabase.com:6543`, acceptation du mode session `:5432` quand `localOnly=false` et même base `postgres`, rejet de bases TCG différentes entre `url` et `relayUrl`, rejet de tout hôte non loopback quand `database.localOnly=true`, rejet d’un `user` incomplet (`"postgres."`), absence de mot de passe ou d’hôte distant dans `safeSummary()` et dans les logs de démarrage (`b4-rebuilt-jar.stdout.log`).
- **Chargement vérifié de `market.conf` et `profile.conf` :**
  - Dans le classpath de test (`SiteBackendLocalBenchTest`) et dans le fat JAR reconstruit (`artifact-inventory.json`) : `inazuma.profile.initial-gold = 2000`, `inazuma.market.poll-ms = 1000`, `inazuma.lineup.zone-limit = 6`.
- **Isolation de `/api/discord/user/{userId}` :** retourne `503` sans appel réseau sortant lorsque `discord.botToken = ""`.

### 2.2 Séparation de la connexion du relais PostgreSQL, coupure ciblée et récupération (B2)

- **Preuve 1 — Module isolé `InazumaLocalConfigAndRelayTest` (`preuves/runtime/b2-relay-proof.json`) :**
  - `application_name` distincts observés dans `pg_stat_activity` : pool `inazuma-pool-11b` (PIDs `16656`, `22644`, `31564`) vs relais `inazuma-relay-11b` (PID initial `34200`).
  - Événement réel `SELECT pg_notify('inazuma_market_events', ...)` depuis une connexion SQL externe → reçu sur SSE (`318d646f-3947-4313-b416-4ce844b63632:1`).
  - Coupure ciblée du **seul** relais via `SELECT pg_terminate_backend(34200)` → publication réelle d’une enchère (`adId = 1`) pendant la coupure → reconnexion automatique du relais sur un nouveau PID (`17404`), pool Hikari inchangé (`[16656, 22644, 31564]`), réception de `resync (reason: "relay_reconnected")`, lecture API de l’annonce manquée (`200`), puis réception d’un nouvel événement externe (`84cc194b-6760-4da2-be20-2db421f3b088:1`) compté **exactement 1 fois** (0 doublon).
- **Preuve 2 — Fat JAR + SPA reconstruits en navigateur réel (`preuves/runtime/b4-rebuilt-e2e-proof.json`) :**
  - `pg_stat_activity` observe 3 groupes de connexions distincts sur 2 bases locales : `auth_b4_11b / jar-auth-11b` (PIDs `10308, 19016, 25512`), `tcg_b4_11b / jar-pool-11b` (PIDs `8424, 13928, 17556`), `tcg_b4_11b / jar-relay-11b` (PID `35524`).
  - Avant coupure : mise à jour SQL + `pg_notify` (prix `25 → 35`) visible en temps réel sur l’écran d’Alpha **sans clic de rafraîchissement**.
  - Coupure ciblée `pg_terminate_backend(35524)` + mutation SQL directe sans broker local (`35 → 55`, `notified=false`) : `PostgresMarketRelay` journalise `Market PG LISTEN relay interrupted (PSQLException): reconnecting in 200ms`, se reconnecte sur le nouveau PID `10956` (pool `jar-pool-11b` préservé), diffuse `resync`, et l’interface affiche automatiquement `55` **sans clic de rafraîchissement**.
  - Après reprise : nouvelle mutation SQL + `pg_notify` (`55 → 75`, `notified=true`) visible immédiatement **sans clic de rafraîchissement**, avec **1** seule carte visible (`visibleCardCountAfterRecovery = 1`, zéro doublon).
- **Non-régression double instance et échéances :**
  - `MarketRealtimeTest` (`7/7` verts, dont `y02DualInstanceCommitRollbackReplayEchoAndPrivacy`, `y03RelayDropReconnectAndResync` et `lot09RealtimeDualInstanceBrowser`) : **deux instances Ktor Netty dans un même processus JVM** sur la même base jetable, distinguant l’émission locale (`echoDedup`) de la diffusion PostgreSQL (`relayReceived`).
  - `MarketRestartRecoveryTest` (`1/1` vert) : **deux processus JVM OS distincts** (`b2-restart-proof.json`) démontrant le rattrapage autonome des 5 échéances sans requête client.

### 2.3 Origines frontales configurables (CORS) et protections du profil (B3)

- **Configuration CORS (`SiteBackendLocalBenchTest.b3CorsConfigExplicitOriginsAndStrictValidation`) :**
  - Défaut `["http://localhost:5173"]`, zéro présence de `192.168.1.75`, surcharge CSV explicite validée, rejet des 8 formes invalides (`*`, `http://*`, `http://*.localhost:5173`, vide, blanc, slash final, `ftp://`, identifiants dans l’URL).
- **Contrôle navigateur + prérequête sur 2 ports locaux distincts (`b4-rebuilt-e2e-proof.json`) :**
  - Origine autorisée (`http://127.0.0.1:64505`) : `OPTIONS /api/inazuma/users/me/initialize` → `200`, `Access-Control-Allow-Origin: http://127.0.0.1:64505`, `Access-Control-Allow-Headers: Authorization, Content-Type, Last-Event-ID`, `Access-Control-Allow-Credentials: true` ; `POST /initialize` `200`, `GET /api/inazuma/market/events` `200`, `GET /api/users/me` `200` (dans `SiteBackendLocalBenchTest`).
  - Origine non autorisée (`http://127.0.0.1:64506`) : `OPTIONS` → **`403`** sans `ACAO` ; depuis le navigateur Edge Chromium, `fetch` échoue en `TypeError` sur `GET /market/balance`, `POST /users/me/initialize` et `GET /market/events`.
  - **Distinction restriction navigateur / autorisation serveur :** hors navigateur (sans en-tête `Origin`), `GET /market/balance` sans JWT renvoie **`401`** et `GET /users/{userB}/data` avec le JWT de `userA` renvoie **`403`**.
- **Protections profil préservées :**
  - Sur les artefacts reconstruits (`b4-rebuilt-e2e-proof.json`) : première entrée `Alpha` → `2 000 (0)` (`sql: gold=2000`), profil préexistant `Beta` → `777 (0)` (`sql: gold=777, token=2, badge=1`), retour `Alpha` → `2 000 (0)` sans double crédit.
  - Suite `UserProfileInitializationTest` rejouée intégralement (`6/6` verts) : `p02` confirme le verrou PostgreSQL `Lock/transactionid` observé entre `tx1Pid=22700` et `tx2Pid=33136` en `3` sondes (`35 ms`), la perte TCP après validation serveur (`0` octet livré → `IOException` → rejeu `created=false`), et le rejeu après débit SQL synthétique `-600` (`1 400` conservé).

### 2.4 Reconstruction propre, inventaire des artefacts et rejeu global (B4)

- **Artefacts reconstruits depuis copie temporaire propre (`artefacts/artifact-inventory.json`) :**
  - **`site-backend-all.jar` :** `62 675 099` octets, SHA-256 `f0e8085b7fcd788d203c67ce310413d267a902aefe6171d4d51101a60744b8e1`, durée `31 523 ms`. Ressources présentes : `application.conf`, `market.conf`, `profile.conf`, `technique-learning.conf`, `custom.config.conf`. Scan secrets/IP LAN : **0 occurrence**.
  - **Frontend `dist/` :** `65` fichiers, durée `vite build` `6 582 ms`. Routes `/market/events` et `/users/me/initialize` présentes. Scan secrets / IP LAN / `supabase.co` : **0 occurrence**.
  - **`vue-tsc --noEmit -p tsconfig.app.json` (`6 648 ms`) :** **0 erreur** dans `inazuma-tcg`, `auth`, `lib`, `router` ; **13 erreurs préexistantes** hors périmètre dans `src/modules/pcm/api/pcmApi.ts` (`TS2304: Cannot find name 'axios'`).

---

## 3. Incidents intermédiaires conservés et totaux vérifiés (`marche-11b-tests.csv`)

### 3.1 Tentatives intermédiaires consignées (147 lignes dans le CSV, toutes conservées)
1. `intermediaire-compile-http` (`1` échec) : erreur de smart-cast `String?` dans `HTTP.kt:62` lors de la première compilation, corrigée par `?.takeIf { ... } ?: throw`.
2. `intermediaire-pass1` (`SiteBackendLocalBenchTest`, `1` réussi / `2` échecs) : absence initiale des rôles PG jetables (`anon` etc.) et usage de `resolveWith` au lieu de `withFallback` dans le test HOCON ; corrigé via `PgBootstrap.java` et `withFallback`.
3. `intermediaire-pass1/2/3` (`InazumaLocalConfigAndRelayTest`, `2` réussis / `1` échec chacun) : format JSON filaire manuel différent de `MarketRealtimeCodec` puis lecture de `id` au lieu de la table `ad` après `POST /auctions` (`{"ok":true}`) ; corrigé dans le test.
4. `intermediaire-pass-node22-no-chrome` (`122` réussis / `11` échecs navigateur) : première passe exécutée avec Node `22.11.0` du `PATH` (dépourvu de `registerHooks`) et sans repli `chrome → msedge`. Relance intégrale avec Node `24.22.1` + repli Edge hors dépôt (`pw-edge-shim.cjs`) → **`133/133` JVM verts**.
5. `intermediaire-wrong-cwd` (`realtime.test.mjs`, `1` échec) : exécuté depuis `frontend/` au lieu de la racine du dépôt ; relancé depuis la racine → **`11/11` verts**.

### 3.2 État final vérifié (`passage = verified`, 230 lignes CSV)

| Catégorie | Cibles | Réussis | Échecs / Réserves | Non rejoués | Preuve exacte |
|---|---|---:|---:|---:|---|
| **JVM `site-backend`** | `SiteBackendLocalBenchTest` | **3** | 0 | 0 | `marche-11b-sources.zip#xml/verified/TEST-com.example.SiteBackendLocalBenchTest.xml` |
| **JVM `inazuma-tcg` (16 suites complètes dont 12 navigateur intégré)** | `InazumaLocalConfigAndRelayTest` (3), `UserProfileInitializationTest` (6), `MarketRealtimeTest` (7), `MarketRestartRecoveryTest` (1), `AuctionTest` (21), `TradeTest` (22), `MarketCoreTest` (16), `MarketPostgresTest` (12), `MarketNavigationTest` (17), `MarketLot10bTest` (9), `MarketContinuousJourneysTest` (2), `MarketLot10cTest` (2), `MarketLot10dTest` (3), `LineupPostgresTest` (1), `LineupRulesTest` (4), `TechniqueTransferTest` (4) | **130** | 0 | 0 | `marche-11b-sources.zip#xml/verified/TEST-com.example.inazuma.service.*.xml` |
| **Unitaires frontend Node 24.22.1** | 15 fichiers `frontend/tests/*.test.mjs` | **85** | 0 | 0 | `marche-11b-sources.zip#journaux/node/*.log` |
| **Simulations navigateur marché** | `market.browser.mjs`, `auction.sim.browser.mjs`, `trade.sim.browser.mjs`, `realtime.sim.browser.mjs` + `fusion.browser.mjs` | **4** | 0 | **1** *(hors périmètre)* | `marche-11b-sources.zip#journaux/sim/*.log` |
| **Compilations, contrôles d’artefacts, démarrages négatifs & E2E reconstruits (B4)** | `buildFatJar`, `vite build`, `inspect-artifacts`, 2 démarrages négatifs, `b4-rebuilt-e2e.mjs` + `vue-tsc` (hors périmètre `pcm`) | **6** | **1** *(`echec_hors_perimetre_pcm`)* | 0 | `marche-11b-sources.zip#artefacts/artifact-inventory.json`, `preuves/runtime/b4-rebuilt-e2e-proof.json`, `journaux/b4-*.log` |
| **Total `verified`** | **230 lignes CSV `verified`** *(377 lignes au total avec les 147 lignes intermédiaires)* | **228** | **1** *(hors périmètre `pcm`)* | **1** *(hors périmètre `fusion`)* | `marche-11b-tests.csv` |

*Remarque sur `D01` (`MarketLot10dTest`) :* aucune récurrence du timeout observé en 11A — `d01TouchScrollZoomComparisonAndSettlement` a réussi dès le premier passage avec Node 24.22.1 + Edge.

---

## 4. Nettoyage ciblé et préservation de l’état de travail

- **Processus du banc :** `RESIDUAL_BENCH_PG = 0`, `RESIDUAL_BENCH_JAR = 0` ; tous les répertoires temporaires PostgreSQL et de copie propre `clean-build-11b-*` ont été supprimés.
- **Artefacts utilisateur intacts (empreintes SHA-256 vérifiées avant/après) :**
  - `frontend/dist/` : **`64` fichiers**, SHA-256 arborescent inchangé `c4d13c33320343bd55fc1585a9c93fcbd3c5d06578700d12da69a06d167e5fd1` (26/12/2026).
  - `backend-root/site-backend/build/libs/site-backend-all.jar` (`6dfe9ed...`) et `site-backend.jar` (`b3a100c...`) inchangés (18/12/2026).
- **État Git & travaux utilisateur :** `HEAD = 68dcb72787f17674e8d216d574a88f80eaeaf31a`, `0` fichier indexé, **`59` suppressions documentaires préexistantes intégralement préservées** (les sorties temporaires recréées par les anciens tests navigateur Lot 05–10D ont été nettoyées), tous les fichiers profil 11A non suivis et le fichier utilisateur `mega_seisme.jpg` préservés, aucune modification de `.idea/` ni de `frontend/.env`.
- **Contrôle final des livrables 11B :** `38` fichiers XML dans `marche-11b-sources.zip` validés par analyseur XML (`0` erreur), `100 %` des chemins de preuves du CSV vérifiés dans l’archive, `0` secret / `0` binaire / `0` base / `0` dépendance / `0` contenu `.env` privé.
