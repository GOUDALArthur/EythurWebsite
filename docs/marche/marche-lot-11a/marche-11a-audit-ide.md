# Marché des transferts · Lot 11A · Rapport d’audit IDE (lecture seule)

**Date :** 28 décembre 2026  
**Dépôt :** `D:/DEV/JAVA/Perso/EythurWebsite` · `HEAD = origin/main = 68dcb72787f17674e8d216d574a88f80eaeaf31a`  
**Mode opératoire :** Inspection statique du dépôt et de la configuration locale accessible + lectures SQL minimales en lecture seule (métadonnées et agrégats uniquement) sur les deux projets Supabase identifiés (`supabase-inazuma` et `supabase-auth`).  
**Exclusions respectées :** Aucun démarrage de serveur/worker/navigateur, aucune création de compte, aucune opération utilisateur, aucune écriture distante, aucune modification du code/configuration/Git/historique, aucune exécution de migration ou de rollback. Tous les secrets, identifiants de projet, URL privées, adresses e-mail et chaînes JDBC complètes sont masqués.

---

## 0. Distinction des sources : preuves réutilisées vs lectures nouvelles 11A

| Catégorie | Pièces / relevés | Portée et divergence éventuelle |
|---|---|---|
| **Preuves réutilisées (audit externe & 10D)** | `docs/marche/marche-lot-11a/marche-11a-releves.json` (`01T`–`11`, `edge_functions_compte`), `reference-10d.csv`, `decision-production-marche-10d.md`, `marche-11a-audit.md`, `docs/marche/marche-architecture.md`, `docs/marche/marche-deploiement.md`, `docs/marche/marche-suivi.md`, `docs/marche/marche-ide.md`, `docs/marche/marche-lot-10d/marche-10d-synthese.md`, `docs/fusion/fusion-deploiement.md`, `AGENTS.md`. | **Divergence Git expliquée :** au 10D, `HEAD` était `cd406939319b1caf1dea9b3960ffd2f46c666ae0` avec 34 modifiés et 17 non suivis. Depuis, le commit `68dcb72787f17674e8d216d574a88f80eaeaf31a` (`28/12/2026 19:16:09 +0100`, poussé sur `origin/main`) a intégré l’intégralité des 53 fichiers de référence. **Divergence DB :** aucune divergence sur les comptes exacts entre le relevé `05` réutilisé et le nouveau relevé `A3-SQL-3`. |
| **Lectures nouvelles 11A (MCP en lecture seule)** | Confirmation des cibles `get_project_url`, `list_migrations`, `list_branches` sur `supabase-inazuma` et `supabase-auth` ; requêtes métadonnées/agrégats `A1-SQL-1` (contraintes/index/triggers complets), `A1-SQL-2` (`pg_stat_user_tables` + `pg_stat_database` + `schema_migrations`), `A3-SQL-1` (rôles/paramètres/connexions agrégées), `A3-SQL-2` (propriétaires, RLS, privilèges `postgres`/`service_role` sur 58 tables), `A3-SQL-3` (privilèges séquences/fonctions + agrégats d’intégrité étendus), `A3-SQL-4` (extensions, policies complètes, cohérence badges/techniques), `AUTH-SQL-1` (rôles, tables, policies, agrégats `auth.users`/`public.profile`), `query_logs` (`supabase-inazuma`, tranches 25/12, 26/12 et 27–28/12). | Confirment la cible des deux MCP avant toute requête SQL, complètent les définitions complètes non couvertes par `marche-11a-releves.json`, révèlent la chronologie `pg_stat_user_tables` (`2026-12-25T21:23:18Z`), le rôle `postgres` propriétaire avec `BYPASSRLS` et l’écart de 211 `player_card` sans rareté. |
| **Lectures nouvelles 11A (système de fichiers & Git)** | `comparer-10d.py`, vérification SHA-256 des blobs `HEAD` et `index`, `git status --porcelain=v1 -uall`, `git log`, `git diff`, scan masqué de `.ai/mcp/mcp.json`, `frontend/.env`, `.idea/workspace.xml`, variables d’environnement OS/registre, inspection statique du code Kotlin/Vue/TS/HOCON et des artefacts `frontend/dist` et `site-backend/build/libs`. | Confirment le câblage dev local sur les deux projets Supabase, exposent le port `6543` (`Transaction Pooler`), le CORS codé en dur et l’obsolescence des artefacts compilés locaux. |

---

## 1. A1 · Cible, provenance et chaîne de livraison

### 1.1 Correspondance séparée des cibles (dev / préproduction / production)

Les identifiants des deux projets MCP ont d’abord été confirmés via `get_project_url` (`<REF_INAZUMA_MASQUE>` et `<REF_AUTH_MASQUE>`, distincts) et concordent avec `.ai/mcp/mcp.json` (`supabase-inazuma` et `supabase-auth`, tous deux en `read_only=true`).

| Composant / flux | Configuration dans le code | Environnement Développement local (poste IDE) | Environnement Préproduction | Environnement Production | Statut A1 |
|---|---|---|---|---|---|
| **Module TCG (base de données)** | `InazumaModule.kt` lit `database.inazuma.url/user/password` depuis `backend-root/site-backend/src/main/resources/application.conf` (`user = "postgres."${DB_INAZUMA_ID}`, hôte pooler `:6543`). | **Cible confirmée sur `<REF_INAZUMA_MASQUE>`** : la configuration d’exécution IntelliJ `.idea/workspace.xml` (`backend-root [:site-backend:run]`) renseigne `DB_INAZUMA_ID` avec une valeur strictement égale à `<REF_INAZUMA_MASQUE>` (et `DB_INAZUMA_PWD` non vide). Variables OS/processus Windows non définies (`set=False`). | **Cible non confirmée** (aucune config ni branche Supabase ; `list_branches = []`). | **Cible non confirmée** (aucune config hébergement / variable distante accessible). | Conforme sur preuve (dev local) / Non vérifiable (préprod & prod) |
| **Résolution des pseudonymes & rôles ADMIN** | `Application.kt` injecte `authUserService::usernames` et `getUserById` (`backend-root/auth/src/main/kotlin/auth/service/UserService.kt`), relié à `AuthDatabaseFactory` via `database.auth.*` (`user = "postgres."${DB_AUTH_ID}`). | **Cible confirmée sur `<REF_AUTH_MASQUE>`** : `.idea/workspace.xml` renseigne `DB_AUTH_ID` égal à `<REF_AUTH_MASQUE>` (et `DB_AUTH_PWD` non vide). | **Cible non confirmée** (`list_branches = []`). | **Cible non confirmée**. | Conforme sur preuve (dev local) / Non vérifiable (préprod & prod) |
| **Client Auth frontend** | `frontend/src/lib/api/supabase.ts` utilise `VITE_SUPABASE_AUTH_URL` et `VITE_SUPABASE_AUTH_ANON_KEY`. | **Cible confirmée sur `<REF_AUTH_MASQUE>`** : `frontend/.env` (ignoré par Git) pointe `VITE_SUPABASE_AUTH_URL` vers `https://<REF_AUTH_MASQUE>.supabase.co` et le claim `ref` du JWT anon correspond également à `<REF_AUTH_MASQUE>`. `VITE_API_BASE_URL` pointe sur `http://<IP_LAN_LOCALE>:8080/api`. | **Cible non confirmée**. | **Cible non confirmée**. | Conforme sur preuve (dev local) / Non vérifiable (préprod & prod) |
| **Validation de session serveur (JWT)** | `backend-root/auth/src/main/kotlin/auth/security/Security.kt` vérifie la signature **HMAC256** avec `jwt.secret = ${AUTH_JWT_SECRET}`, audience `"authenticated"`, `exp` présent et `sub` UUID valide. `application.conf` déclare aussi `jwt.jwksUri = "https://${DB_AUTH_ID}.supabase.co/auth/v1/.well-known/jwks.json"`, **non utilisé** dans `Security.kt`. | **Partiellement vérifiable** : `AUTH_JWT_SECRET` est non vide dans `.idea/workspace.xml`, mais sa correspondance cryptographique avec le secret JWT actif du projet Supabase Auth n’est pas vérifiable en lecture seule (aucune exposition du secret JWT par MCP, aucun test de connexion autorisé en 11A). | **Cible non confirmée**. | **Cible non confirmée**. | Non vérifiable / À tester en 11B |

**Constat clé :** aucune séparation explicite développement / préproduction / production n’existe dans le dépôt (`application.conf` code en dur l’hôte pooler et le port `6543`, `HTTP.kt` code en dur deux origines dev, aucun fichier `.env.staging` / `.env.production` / profil Gradle / workflow de déploiement). Il convient de ne supposer aucun environnement de préproduction existant.

### 1.2 Provenance de l’installation et risque de réapplication automatique du SQL

#### Chaîne de livraison et risque de réapplication automatique
- **Inspection exhaustive du dépôt et de l’historique Git complet (`00e3a97` → `68dcb72`) :**
  - Aucun dossier `.github/`, aucun workflow CI/CD, aucun `Dockerfile`, aucun `docker-compose*`, aucun script de déploiement (`.sh`/`.ps1`), aucun manifeste hébergeur (`vercel`, `render`, `railway`, `fly.toml`, `Procfile`, `netlify`).
  - Aucun répertoire `supabase/` ni fichier `supabase/config.toml` reliant `backend-root/inazuma-tcg/migrations/*.sql` à la CLI Supabase.
  - Aucune dépendance ni tâche Flyway, Liquibase ou exécuteur SQL dans `backend-root/build.gradle.kts`, `site-backend/build.gradle.kts`, `inazuma-tcg/build.gradle.kts`, `auth/build.gradle.kts`, `InazumaModule.kt` ou `InazumaDatabaseFactory`.
  - Le fichier `backend-root/inazuma-tcg/migrations/20261225154404_market.sql` n’est référencé en code que dans les tests unitaires/d’intégration locaux (`MarketPostgresTest` et harnais locaux sous `src/test/`).
- **Verdict sur la réapplication automatique :** dans l’état observable du dépôt, **aucun mécanisme automatisé ne réappliquerait `migrations/20261225154404_market.sql` au prochain démarrage ou déploiement** *(Conforme sur preuve dans le périmètre du dépôt)*. En revanche, tout outil externe non versionné (ex. pipeline hébergeur non visible ici ou exécution manuelle) reste hors portée et **le blocage strict sur toute réexécution du SQL doit être maintenu**.

#### Chronologie et provenance observées sur `supabase-inazuma`
- **Registre `supabase_migrations.schema_migrations` :** confirme exactement 2 entrées antérieures (`20261222135206 add_teambuilder_rls_policies`, `20261222135513 index_teambuilder_foreign_keys`), identique au relevé `03`/`10` et à l’observation antérieure du lot 00 (`marche-architecture.md` §3 : déjà ni `20261221_teambuilder.sql` ni `20261223112526_fusion.sql` n’y figuraient bien que leurs objets soient actifs, conformément à une habitude d’application manuelle directe hors CLI Supabase, telle que décrite dans `docs/fusion/fusion-deploiement.md`).
- **Statistiques catalogue (`A1-SQL-2`, `pg_stat_user_tables` + `pg_stat_database`, `stats_reset = null`) :**
  - `user_card_owner` : `last_autoanalyze = 2026-12-25T21:23:18.787927+00:00`, `n_tup_ins = 75`, `n_tup_upd = 0`, `n_tup_del = 11`, `n_live_tup = 64` (`75 - 11 = 64`).
  - `user_card` : `last_autoanalyze = 2026-12-25T23:25:23.998574+00:00`, `n_tup_ins = 47`, `n_tup_upd = 13`, `n_tup_del = 17`, `n_live_tup = 64`.
  - `market_activity` : `n_tup_ins = 1`, `n_tup_upd = 0`, `n_tup_del = 0`, `n_live_tup = 1`.
  - `ad`, `ad_auction`, `ad_trade`, `bid`, `trade_offer`, `auction_sale`, `market_command`, `market_notification` : **tous à `0` (`n_tup_ins=0`, `n_tup_upd=0`, `n_tup_del=0`, `n_live_tup=0`)**.
- **Journaux Supabase (`query_logs`) :** aucune donnée retournée pour les tranches du `2026-12-25` et `2026-12-26` (rétention limitée à 24 h) ; la tranche `2026-12-27T18:35Z → 2026-12-28T18:35Z` ne contient que des checkpoints, une réinitialisation de connexion et des métadonnées Supavisor/PgBouncer, sans trace DDL.
- **Interprétation factuelle (faits vs incertitudes) :**
  - **Fait établi :** le schéma du marché était déjà présent et `user_card_owner` peuplée au plus tard le `2026-12-25T21:23:18Z` (soit le soir même de la rédaction du lot 01). Aucune annonce, mise, offre, vente, commande ni notification n’a jamais été insérée depuis la création des tables. Le témoin `market_activity` (`1` ligne) est cohérent avec les mutations ultérieures sur `user_card` (acquisitions / suppressions ordinaires déclenchant `market_acquire` ou `ON DELETE CASCADE` sur `user_card_owner`, qui active `market_mark_activity`, sachant que dans la migration le trigger `market_activity` sur `user_card_owner` est créé *après* le backfill initial).
  - **Incertitude maintenue (`Non vérifiable`) :** l’opérateur et l’outil exacts ayant exécuté le SQL le 25 décembre 2026 (SQL Editor, `psql`, etc.) ne sont attestés par aucun journal disponible ni par le registre des migrations.

### 1.3 Rapprochement détaillé des contraintes, index partiels, déclencheurs et rôles

La requête nouvelle `A1-SQL-1` (et `A3-SQL-4`) a vérifié les définitions SQL complètes (au-delà des seuls noms) sur les 19 tables (`user_card`, `user_data` + 17 tables du marché) face à `migrations/20261225154404_market.sql` :

| Garanties sensibles | Définition observée sur `supabase-inazuma` (`A1-SQL-1` / `A3-SQL-4`) | Concordance |
|---|---|---|
| **Offre ouverte unique** | `CREATE UNIQUE INDEX trade_offer_open ON public.trade_offer USING btree (ad_id, user_id) WHERE (state_id = ANY (ARRAY[(1)::bigint, (2)::bigint]))` (`valid=true, ready=true`). | Conforme sur preuve |
| **Index partiels de phases** | `ad_start` (`WHERE state_id = 1`), `ad_end` (`WHERE state_id = 2`), `ad_decision` (`WHERE state_id = 3`), tous valides et prêts ; 14/14 index nommés conformes. | Conforme sur preuve |
| **Spécialisation différée des annonces** | 3 triggers de contrainte actifs (`tgenabled='O'`, `DEFERRABLE INITIALLY DEFERRED`) : `ad_specialization` (`AFTER INSERT OR UPDATE OF id ON ad`), `auction_specialization` (`AFTER INSERT OR DELETE ON ad_auction`), `trade_specialization` (`AFTER INSERT OR DELETE ON ad_trade`) → `market_specialization()`. Plus `auction_fixed` et `trade_fixed` (`BEFORE UPDATE OF ad_id`) → `market_fixed_parent()`. | Conforme sur preuve |
| **Propriété et destruction d’exemplaire** | `user_card_owner_pkey (user_card_id, user_id)` + FK `ON DELETE CASCADE` ; `market_acquire` (`AFTER INSERT OR UPDATE OF user_id ON user_card`, `'O'`) ; `market_destroy_card` (`BEFORE DELETE ON user_card`, `'O'`) ; `detach_lineup_card` (`BEFORE DELETE OR UPDATE OF user_id ON user_card`, `'O'`). Empreintes MD5 des 7 corps vérifiées en relevé `06` + `search_path=""` + `SECURITY INVOKER`. | Conforme sur preuve |
| **Solde et bornes `ad`/`bid`/`to_sell`** | `user_data_available CHECK (0 <= locked_gold AND locked_gold <= gold)` ; `ad_check (end_at > begin_at)` ; `ad_check1 (decision_at > end_at)` ; `ad_check2 ((decision_at IS NOT NULL) = (state_id = 3))` ; `ad_auction_check (reserve_price >= starting_price)` ; `ad_auction_check1 (current_price >= starting_price)` ; `to_sell_user_card_id_key UNIQUE (user_card_id)` ; `bid_auction_id_amount_key UNIQUE (auction_id, amount)` ; toutes `convalidated = true`. | Conforme sur preuve |
| **Irréversibilité du témoin `market_activity`** | Table `market_activity (started boolean PRIMARY KEY CHECK (started))` ; 8 déclencheurs `market_mark_activity` actifs (`'O'`) avec les prédicats `WHEN` attendus (`market_gold_activity`, `market_initial_gold`, `market_card_activity`, et 5 triggers `market_activity` sur `ad`, `auction_sale`, `market_command`, `market_notification`, `user_card_owner`). **Point d’attention rôle :** les `REVOKE UPDATE, DELETE, TRUNCATE, TRIGGER` portent sur `service_role` uniquement (`sr_upd=false, sr_del=false`) ; le rôle `postgres` (propriétaire et rôle JDBC configuré) conserve `UPDATE`/`DELETE` (voir A3). | Conforme sur preuve (schéma) / Écart (moindre privilège JDBC en A3) |
| **Politiques RLS clients** | `0` politique sur les 17 tables du marché (`POLICIES_MARKET = 0`, RLS active, `0` privilège `anon`/`authenticated`). Sur `user_card` : `Users can view own cards` (`SELECT`) et `Users can toggle favorite on own cards` (`UPDATE`, colonne `is_favorite` seule). Sur `user_data` : `Users can view own data` (`SELECT`), `Users can insert own initial profile` (`PERMISSIVE INSERT`, `gold=0, token=0, badge=0`) et `market_initial_profile` (`RESTRICTIVE INSERT TO anon, authenticated`, `gold=0, token=0, badge=0, locked_gold=0`). | Conforme sur preuve |

---

## 2. A2 · Premier accès, création de `user_data` et crédit initial

### 2.1 Parcours complet d’un nouvel utilisateur (tracé de bout en bout)

1. **Inscription (`frontend/src/modules/auth/views/Login.vue` → `authStore.ts#signUp`) :**
   - Appelle `supabase.auth.signUp({ email, password, options: { data: { username: nickname } } })` sur le projet `supabase-auth`.
   - Côté `supabase-auth`, le trigger `handle_new_user` sur `auth.users` (`tgenabled='O'`, `SECURITY DEFINER`, relevés `04A` et `07`) crée la ligne `public.profile (id, username)` sans aucune référence à `user_data`, `inazuma`, `gold` ni à aucun appel externe (`net.`, `http`, `dblink`, `webhook`).
   - Remarque : `backend-root/auth/src/main/kotlin/auth/service/UserService.kt` possède une méthode `getOrCreateUser(...)` qui n’est appelée par aucune route de `auth/controller/UserRoutes.kt` (et ne crée de toute façon qu’un `Profile` côté Auth).
2. **Connexion & garde de routeur (`Login.vue` → `authStore.signIn` → `frontend/src/router/index.ts`) :**
   - `router.beforeEach` initialise la session Supabase (`authStore.initializeAuth()`) et impose `to.meta.requiresAuth` sur `/inazuma` (`frontend/src/modules/inazuma-tcg/routes.ts`).
   - L’entrée dans `/inazuma/*` monte `InazumaLayout.vue`, qui déclenche `marketStore.ensureAccount(userId)` et `realtimeStore.connect(userId)` (`GET /api/inazuma/market/events` SSE). Ce flux authentifié par JWT fonctionne sans lire `user_data`.
3. **Accueil `/inazuma/home` (`Home.vue`) :**
   - Charge les référentiels (`loadStores()`), `marketStore.loadAlerts()`, les cartes récentes (`fetchRecentUserCards`, `appearances`) et la liste des boosters (`fetchBoosters`). Aucun appel ne crée `user_data`.
4. **Boutique `/inazuma/boosters` (`BoostersHome.vue`) et détail carte (`PlayerCardDetail.vue`) :**
   - Appellent `fetchUserData(userId)` → `GET /api/inazuma/users/{userId}/data` (`inazuma/controller/UserRoutes.kt` → `UserService.findDataById` → `UserRepository.findById`).
   - En l’absence de ligne `user_data`, le backend renvoie **HTTP `404 Not Found`** (`{"error": "Données introuvables pour cet utilisateur"}`). `BoostersHome.vue` bascule en affichage d’erreur et bloque l’ouverture de boosters.
5. **Marché `/inazuma/market` (`Market.vue` → `marketStore.ts#loadBalance`) :**
   - Appelle `GET /api/inazuma/market/balance` (`MarketQueryRoutes.kt` → `MarketQueryService.balance`).
   - `MarketQueryService.balance` exécute `SELECT gold, locked_gold, gold - locked_gold FROM user_data WHERE user_id=?` et lève `MarketConflict("missing_profile")` si la ligne est absente.
   - `MarketHttp.kt#marketResponse` traduit `"missing_profile"` (branche `else`) en **HTTP `409 Conflict`** avec corps `{"code": "missing_profile", "error": "Opération indisponible"}` — **distinct du `404` de `GET /api/inazuma/users/{userId}/data`** (conformément à la rectification C02-02 de `decision-production-marche-10d.md` §3).
   - `marketStore.ts` positionne `balanceMissingProfile = true`, affichant la pastille *« Profil de solde non initialisé »* dans `Market.vue`. Toutes les opérations d’écriture du marché nécessitant un profil (`AuctionService.publish`, `GoldService` sur enchère, `TradeService.publish` et `TradeService.create`) rejettent également avec **`409 missing_profile`** (`TradeDetail.kt` passe `eligible = false`).

### 2.2 Constat sur la création de `user_data` et le crédit initial

- **Composant créateur :** **ABSENT** du dépôt et des deux projets Supabase.
  - Zéro `UserDatas.insert` ou `INSERT INTO user_data` dans tout `backend-root/` (y compris historique Git `9749bd1 → 68dcb72`).
  - Aucun client Supabase JS pointant vers `supabase-inazuma` dans `frontend/src/` (`supabase.ts` ne cible que `VITE_SUPABASE_AUTH_URL`).
  - `0` Edge Function sur les deux projets (`marche-11a-releves.json`), aucune extension `pg_cron`/`pg_net`/`http`/`dblink` sur `supabase-inazuma` (`A3-SQL-4`), aucune routine d’initialisation côté jeu (`04T`).
  - Les politiques `INSERT` existantes sur `public.user_data` (`Users can insert own initial profile` + `market_initial_profile`) n’autorisent une insertion client que pour `gold = 0, token = 0, badge = 0, locked_gold = 0` — elles ne peuvent donc verser aucun crédit d’ouverture > 0.
- **Montant du crédit initial :** **NON ATTESTÉ.** Ni le cahier des charges (`marche-ide.md` §2 évoque un « premier crédit » sans chiffre), ni `application.conf`/`market.conf`, ni le code, ni les valeurs par défaut SQL (`gold=0`, `token=0`, `locked_gold=0`, `badge` sans défaut) ne fixent de montant.
- **Comptes existants :** les agrégats relevés montrent `auth.users = 1`, `public.profile = 1` (`profiles_without_username = 0`) côté Auth (`AUTH-SQL-1`) et `user_data = 1` côté TCG (`A3-SQL-3`). Cette correspondance 1-pour-1 sur l’unique compte existant **ne prouve aucun mécanisme d’initialisation pour les futurs comptes**.
- **Garanties d’unicité / idempotence existantes en base :** `user_data` possède une clé primaire `user_resources_pkey (user_id)` qui garantit l’unicité d’une seule ligne par UUID si un `INSERT ... ON CONFLICT (user_id) DO NOTHING` est employé ultérieurement ; aucune idempotence applicative n’existe aujourd’hui.

### 2.3 Options préparées pour le lot 11B (sans application ici)

| Option | Mécanisme proposé | Avantages | Risques / points d’arbitrage |
|---|---|---|---|
| **Option A (Recommandée)** | Provisionnement idempotent côté backend Inazuma (`ensureProfile(userUuid)` exécutant `INSERT INTO public.user_data(user_id, gold, token, badge, locked_gold) VALUES (?, ?, ?, ?, 0) ON CONFLICT (user_id) DO NOTHING` sous transaction dédiée) appelé sur le point d’entrée métier défini (ex. `GET /api/inazuma/users/{userId}/data` et/ou `GET /api/inazuma/market/balance`, ou route dédiée d’ouverture `POST /api/inazuma/users/me/init`). | Un seul propriétaire applicatif de l’écriture ; idempotence garantie par `PK (user_id)` même sous double ouverture concurrente ; crédit initial externalisable en configuration (`application.conf` / `market.conf`) ; compatible avec la séparation des deux projets Supabase (aucun appel inter-projets) ; ne touche pas les comptes existants (`DO NOTHING`). | Définir explicitement si un `GET` peut effectuer un provisionnement idempotent ou s’il faut une route explicite `POST` appelée à l’entrée d’`InazumaLayout.vue` ; fixer les montants initiaux exacts (`gold`, `token`, `badge`) pour éviter toute dérive. |
| **Option B** | Provisionnement via Edge Function ou webhook déclenché à l’inscription côté `supabase-auth` appelant `supabase-inazuma`. | Initialise dès l’inscription Auth, avant toute visite du module TCG. | Introduit un couplage inter-projets, un secret inter-services, un risque de désynchronisation en cas d’échec réseau à l’inscription (nécessitant malgré tout un rattrapage au premier accès pour les comptes existants sans profil). |
| **Option C** | Maintien temporaire sans crédit initial (`0/0/0`) avec création explicite à la demande ou manuelle. | Zéro risque de double crédit. | Bloquant pour l’ouverture publique : tout nouveau compte reste en `404`/`409 missing_profile` s’il n’y a pas de création automatique. |

### 2.4 Protocole du futur test isolé 11B (non exécuté en 11A)

À exécuter exclusivement sur la copie isolée autorisée en 11B (aucun compte créé en 11A) :
1. **Compte neuf :** inscrire un utilisateur de test sur l’instance Auth isolée → vérifier la création de `public.profile` → ouvrir `/inazuma/home`, `/inazuma/boosters` et `/inazuma/market` → vérifier la création d’exactement `1` ligne `user_data` avec les montants initiaux convenus (`locked_gold = 0`), HTTP `200` sur `/data` et `/market/balance`.
2. **Double ouverture concurrente :** sur un second compte neuf, déclencher deux requêtes simultanées (deux onglets / deux appels parallèles) avant toute création → vérifier `0` erreur `500`, exactement `1` ligne `user_data` créée et exactement `1` seul versement du crédit initial.
3. **Reconnexion :** déconnecter/reconnecter le compte (et dépenser ou verrouiller de l’or) → vérifier qu’aucun second versement n’a lieu et que les soldes sont conservés.
4. **Compte existant sans profil :** simuler un compte Auth valide dépourvu de ligne `user_data` → vérifier le comportement attendu (rattrapage contrôlé selon l’option retenue, ou refus `404` `/data` et `409 missing_profile` `/market/balance` si l’initialisation reste volontairement séparée).

---

## 3. A3 · Rôle serveur, privilèges, infrastructure temps réel et sauvegardes

### 3.1 Rôle JDBC effectif, matrice de privilèges et RLS

- **Source autorisée :** `backend-root/site-backend/src/main/resources/application.conf` (`user = "postgres."${DB_INAZUMA_ID}` et `user = "postgres."${DB_AUTH_ID}`). Sous Supavisor Supabase, le format `postgres.<ref>` authentifie la session PostgreSQL sous le rôle **`postgres`**. *(Note de rigueur : ce constat provient de la configuration déclarée dans le dépôt ; aucune connexion applicative n’a été ouverte en 11A pour le mesurer en exécution.)*
- **Distinction rôle d’audit / rôle applicatif :** le rôle d’audit MCP était `postgres` ; la configuration déclarée de l’application pointe également sur `postgres`, ce qui constitue un **fait de configuration distinct** à ne pas confondre avec une preuve d’exécution distante.
- **Attributs de `postgres` relevés (`A3-SQL-1`, `AUTH-SQL-1`) :** `rolsuper = false`, **`rolbypassrls = true`**, `rolcanlogin = true`, `rolconnlimit = -1`, membre de `anon, authenticated, authenticator, pg_create_subscription, pg_monitor, pg_read_all_data, pg_signal_backend, service_role, supabase_privileged_role`.

| Périmètre SQL requis par l’application | Besoin applicatif | Droits effectifs du rôle `postgres` (`A3-SQL-2` / `A3-SQL-3` / `AUTH-SQL-1`) | Droits `service_role` (comparaison) | Droits clients `anon` / `authenticated` (relevé `08` + `A3-SQL-4`) | Constat |
|---|---|---|---|---|---|
| **17 tables du marché** (`ad`, `ad_auction`, `ad_trade`, `to_sell`, `bid`, `trade_offer`, `to_form`, `trade_wish`, `favorite_ad`, `user_card_owner`, `auction_sale`, `market_notification`, `market_command`, `market_activity`, 3 référentiels) | Lecture, DML métier, append `user_card_owner`/`market_activity`, lecture seule référentiels | Propriétaire des 17 tables (`owner=postgres`), `SELECT/INSERT/UPDATE/DELETE = true` sur toutes, `BYPASSRLS = true`, `force_rls = false`. | `SELECT/INSERT/UPDATE/DELETE` sur tables métier ; `UPDATE/DELETE` révoqués sur `market_activity` et `user_card_owner` ; `INSERT/UPDATE/DELETE` révoqués sur les 3 référentiels. | `0` accès table, `0` politique RLS (`RLS = true` sur 17/17). | **Fonctionnellement suffisant**, mais **Écart moindre privilège** : `postgres` contourne les garde-fous `REVOKE ... FROM service_role` et la RLS. |
| **6 séquences marché** (`ad`, `bid`, `trade_offer`, `trade_wish`, `auction_sale`, `market_notification`) | `USAGE/SELECT/UPDATE` | `USAGE/SELECT/UPDATE = true` | `USAGE/SELECT/UPDATE = true` | `0` accès (`sequence_accesses = 0`) | Conforme sur preuve (fonctionnel + isolation client). |
| **7 fonctions (`SECURITY INVOKER`, `search_path=""`)** (`fuse_card`, `detach_lineup_card`, 5 `market_*`) | `EXECUTE` + droits sur tables appelées (`user_card`, `lineup`, `lineup_player`, `technique_learnt`, `trade_offer`, `to_form`, `to_sell`, `user_card_owner`, `market_activity`) | Propriétaire des 7 fonctions, `EXECUTE = true`, et droits complets sur toutes les tables cibles. | `EXECUTE = true` (attention : si le serveur utilisait un rôle sans `BYPASSRLS`, les fonctions `INVOKER` échoueraient sous RLS sans politique serveur dédiée). | `0` accès `EXECUTE` (`fn_accesses = 0`). | Conforme sur preuve (isolation client + exécution sous `postgres`). |
| **Tables existantes TCG** (`user_data`, `user_card`, `player_card`, `card_rarity`, `technique_learnt`, `lineup`, `lineup_player`, `booster*`, etc. — 41 tables) | Lecture, dépenses, verrous, transferts, fusion, compositions, tâches autonomes `MarketDeadlines` | Propriétaire des 41 tables, `SELECT/INSERT/UPDATE/DELETE = true`, `BYPASSRLS = true`. | `SELECT/INSERT/UPDATE/DELETE = true`, `BYPASSRLS = true`. | `user_card` : `SELECT` propre + `UPDATE(is_favorite)` seul ; `user_data` : `SELECT` propre + `INSERT` initial nul (politique restrictive active). | Conforme sur preuve (fonctionnel + verrou client corrigé). |
| **Base Auth** (`public.profile`, `public.profile_role`, `public.role`) | `SELECT` pseudonymes & rôles (`UserService.usernames`, `getUserById`), `UPDATE username` | Propriétaire (`owner=postgres`), `SELECT/INSERT/UPDATE/DELETE = true`, `BYPASSRLS = true`. | `BYPASSRLS = true`. | `authenticated` : `SELECT`/`UPDATE` propre sur `profile`, `SELECT` propre sur `profile_role`. | Conforme sur preuve. |

### 3.2 Connexion JDBC, session `LISTEN`, proxy SSE et échéances

#### 1. Écart bloquant : `PostgresMarketRelay` (`LISTEN`) sur pooler transactionnel port `6543`
- **Configuration déclarée (`backend-root/site-backend/src/main/resources/application.conf` L22-26) :**
  ```hocon
  inazuma {
      url = "jdbc:postgresql://<HOTE_POOLER_SUPABASE>:6543/postgres?prepareThreshold=0"
      user = "postgres."${DB_INAZUMA_ID}
      password = ${DB_INAZUMA_PWD}
  }
  ```
- **Code serveur (`InazumaModule.kt` L76, L126-127 ; `MarketRealtime.kt` L394-475) :**
  - `InazumaModule.kt` passe **la même URL `dbUrl`** à `InazumaDatabaseFactory.init` (pool Hikari, 3 connexions, `TRANSACTION_REPEATABLE_READ`, `isAutoCommit = false`) **et** à `PostgresMarketRelay(dbUrl, dbUser, dbPassword, realtimeBroker)`.
  - `PostgresMarketRelay` ouvre une connexion JDBC dédiée (`DriverManager.getConnection`, `autoCommit = true`), exécute `LISTEN inazuma_market_events`, interroge `pgConn.getNotifications(250)` et lance un contrôle de vivacité `SELECT 1` toutes les 10 s (`livenessMs = 10_000L`).
- **Incompatibilité structurelle (`Écart`) :**
  - Sur Supavisor Supabase, le port **`6543`** correspond au **mode transaction (Transaction Pooler)** (confirmé aussi par `prepareThreshold=0`). Or le mode transaction **ne préserve pas l’état de session PostgreSQL entre requêtes** : `LISTEN` ne peut pas fonctionner durablement sur le port `6543` (soit rejeté, soit attaché à un backend PostgreSQL éphémère libéré aussitôt, faisant perdre silencieusement les notifications inter-instances ou déclenchant des reconnexions en boucle).
  - En cas de coupure/échec du relais, `MarketRealtime.kt` prévoit un repli borné avec dispersion (`200 ms → 5 000 ms`, facteur ×2, gigue jusqu’à 1/3) et diffuse `resync (reason: "relay_reconnected")` à la reprise ; la diffusion locale intra-instance et les commandes HTTP continuent de fonctionner, **mais la diffusion temps réel inter-instances est inopérante** et une boucle de reconnexion sur `6543` génère une charge de reconnexion permanente.
  - **Action requise avant 11B :** introduire une URL JDBC dédiée en **mode session** (port `5432` du pooler Supavisor ou connexion directe IPv4/IPv6 selon l’hébergement) pour `PostgresMarketRelay` (ex. `database.inazuma.relayUrl`), en conservant le port `6543` uniquement pour le pool Hikari si souhaité (ou en validant la capacité en mode session).

#### 2. Capacité de connexions disponible (déclarée vs observée en métadonnées)
- **PostgreSQL `supabase-inazuma` (`A3-SQL-1`) :** `max_connections = 60`, `superuser_reserved_connections = 3` → **57 créneaux non-superuser** (au relevé `A1-SQL-2` / `A3-SQL-1` : `numbackends = 7` dont 5 processus système/supabase_admin, 1 `authenticator`, 1 `pgbouncer`, 1 `postgres` actif).
- **Consommation déclarée par instance Ktor :**
  - Pool Hikari Inazuma : `maximumPoolSize = 3` (`InazumaDatabaseFactory`).
  - Pool Hikari Auth : `maximumPoolSize = 3` sur le projet Auth distinct (`AuthDatabaseFactory`, `max_connections = 60` également).
  - Relais `PostgresMarketRelay` : **`+1` connexion persistante dédiée** hors Hikari sur `supabase-inazuma`.
  - Clients SSE : **`0` connexion SQL** retenue par client SSE (`MarketRealtimeBroker` utilise un `Channel<String>(capacity = 64)` en mémoire par session).
- **Temporisations serveur PostgreSQL (`A3-SQL-1`) :** `statement_timeout = 120 000 ms`, `lock_timeout = 0 ms` (surchargé par `SET LOCAL lock_timeout = '8s'` dans `MarketTransactions.kt` L273), `idle_in_transaction_session_timeout = 0 ms`, `max_locks_per_transaction = 64`.
- **Remarque :** le comportement réel sous charge, le dimensionnement multi-instances et les limites du pooler Supavisor (limites `pool_size` / `max_client_conn` côté plan Supabase, non lisibles par SQL) restent **À tester en 11B**.

#### 3. Chemin SSE, proxy, mise en tampon, reconnexion et CORS
- **En-têtes et flux serveur (`MarketRealtimeRoutes.kt`) :**
  - `Content-Type: text/event-stream; charset=utf-8`
  - `Cache-Control: private, no-store, no-cache, no-transform`
  - `X-Accel-Buffering: no`
  - Refus explicite `400` de tout jeton en paramètre d’URL ; authentification uniquement par `Authorization: Bearer <jwt>` (`fetch` streaming dans `frontend/src/lib/api/apiStream.ts`).
  - Enregistrement de la session dans `MarketRealtimeBroker` avant l’envoi de `event: connected`, puis keepalive commentaire `: keepalive\n\n` toutes les **`15 000 ms`** (`keepaliveMs = 15_000L`) et coupure automatique à `JWT.exp`.
  - Anti-engorgement borné : `Channel(capacity = 64)` avec `trySend` non bloquant ; en cas de saturation d’un lecteur lent, purge de la file et émission d’une unique trame `resync (reason: "buffer_overflow")`.
  - Limitation taille `pg_notify` : découpage automatique des lots au plafond de `7 000 octets UTF-8` (`MAX_NOTIFY_PAYLOAD_BYTES = 7000 < 8000`) et coalescence en `resync` en cas de liste démesurée.
- **Reconnexion client (`marketRealtimeStore.ts` + `utils/marketRealtime.ts`) :**
  - Repli exponentiel avec gigue (`baseMs = 500 ms`, `maxMs = 15 000 ms`, gigue `±25 %`, min `100 ms`), arrêt propre sans boucle sur `401`/`403` (`status = 'auth_stopped'`), reprise sur `visibilitychange` et `online`, dédoublonneur borné (`2 048` entrées), réconciliation immédiate après `connected`.
- **Écarts / Manques infrastructure :**
  - **Proxy SSE (`Non vérifiable` / `À tester en 11B`) :** aucune configuration de proxy inverse (Nginx, Caddy, Traefik, Cloudflare, reverse-proxy PaaS) n’est présente dans le dépôt. En production, un proxy tamponnant les réponses ou fermant les flux HTTP longs (malgré `X-Accel-Buffering: no` et les keepalives 15 s) casserait la diffusion temps réel.
  - **CORS (`Écart` bloquant hors dev local) :** `backend-root/site-backend/src/main/kotlin/HTTP.kt` autorise `Last-Event-ID` et `Authorization`, mais **code en dur exclusivement `localhost:5173` et `<IP_LAN_LOCALE>:5173` en `http`**. Toute origine HTTPS de préproduction ou de production sera bloquée par le navigateur.

#### 4. Démarrage et arrêt du traitement des échéances (`MarketDeadlines`)
- `InazumaModule.kt` (L128-138) démarre `deadlines.start(this)` automatiquement au démarrage du module (`poll-ms = 1000`, `batch = 30` dans `market.conf`) et enregistre un hook `ApplicationStopping` qui annule proprement `worker.cancelAndJoin()`, arrête `realtimeRelay.stop()`, ferme `realtimeBroker.closeAll()`, puis `ApplicationStopped` ferme le pool Hikari (`pool.close()`).
- **Point de vigilance multi-instances (déclaré, à tester en 11B) :** chaque instance démarre sa propre boucle `MarketDeadlines` (sécurisée en base par le verrou consultatif global `pg_advisory_xact_lock(20261225, 2)` et `FOR UPDATE` dans `wake(id)`), ce qui assure la sûreté transactionnelle mais implique que **toutes les instances en cours de démarrage exécutent le balayage dès le lancement** (important à intégrer dans le plan de bascule et de maintenance).

#### 5. Sauvegardes, agrégats étendus et dépendances
- **Sauvegardes (`Non vérifiable` / `À tester en 11B`) :** `A3-SQL-1` et `AUTH-SQL-1` observent `wal_level = logical` et `archive_mode = on` (paramètres standards des clusters Supabase), mais les outils MCP en lecture seule ne donnent accès ni au plan de facturation, ni à l’historique des sauvegardes quotidiennes/PITR, ni à une preuve de restauration. Aucune restauration n’est attestée à ce stade.
- **Intégrité des données existantes (`A3-SQL-3`, `A3-SQL-4`, `AUTH-SQL-1`) :**
  - `profiles = 1`, `negative_gold = 0`, `balance_errors = 0`, `reserved_profiles = 0`.
  - `cards = 64`, `owner_history = 64`, `missing_current_owner = 0`, `extra_owner_rows = 0`, `cards_without_profile = 0`.
  - `locked_cards = 0`, `cooldowns = 0`, `invalid_dates = 0`, `badge_anomalies = 0`, `lineup_owner_mismatch = 0`.
  - `total_tech_learnt = 5`, `maxed_cards = 0`, `upgraded_cards = 0`, `maxed_without_any_tech = 0`, `upgraded_without_any_tech = 0`.
  - `ads = 0`, `bids = 0`, `trade_offers = 0`, `auction_sales = 0`, `commands = 0`, `notices = 0`, `activity_marker = 1`.
  - **Constat de donnée à noter :** `player_cards_null_rarity = 211` (211 modèles dans `player_card` ont `rarity_id IS NULL` ; `MarketQueryService.catalog` le gère via `LEFT JOIN` et nullable, mais `PlayerCardRepository.getAllCards` hors marché continue d’écarter les raretés nulles comme noté en lot 00).

---

## 4. A4 · Intégrité du dépôt et inventaire des livrables

### 4.1 État Git et résultats de `comparer-10d.py`

- **Commande exécutée :**
  ```powershell
  $env:PYTHONIOENCODING = 'utf-8'
  python docs/marche/marche-lot-11a/comparer-10d.py . | Set-Content -Encoding utf8 docs/marche/marche-lot-11a/sorties-11a/marche-11a-git.csv
  ```
- **Résultat :** **`{'identique': 53}`**, code retour **`0`**.
- **État Git relevé :**
  - `HEAD` = `origin/main` = **`68dcb72787f17674e8d216d574a88f80eaeaf31a`** (`28/12/2026 - Marché des transferts - Lot 10`, commité le `2026-12-28 19:16:09 +0100`).
  - `git diff` (travail vs index) = **0 octet** ; `git diff --cached` (index vs HEAD) = **0 octet**.
  - Fichiers non suivis dans le dépôt avant création de `sorties-11a/` : uniquement les 5 fichiers du dossier reçu `docs/marche/marche-lot-11a/`.
  - Les 53 références ont toutes `dans_index = 1` et `dans_head = 1` dans `marche-11a-git.csv`.
- **Contrôle séparé du contenu réel dans `HEAD` et dans l’index (au-delà de la seule présence du chemin) :**
  - Comparaison SHA-256 des objets `HEAD:<chemin>` et `:<chemin>` contre `reference-10d.csv` :
    - **`HEAD` vs `reference-10d.csv` :** **29** identiques octet à octet, **24** identiques après normalisation LF (`sha256_lf`), **0** différence de contenu.
    - **`index` vs `reference-10d.csv` :** **29** identiques octet à octet, **24** identiques après normalisation LF, **0** différence de contenu (`HEAD == index` sur 53/53).
  - **Explication des 24 écarts CRLF/LF :** `git config --show-origin core.autocrlf` vaut `true` sur ce poste Windows ; les blobs Git sont stockés en LF alors que le répertoire de travail extrait ces 24 fichiers en CRLF (exactement identiques aux octets Windows de `reference-10d.csv`). Le contenu fonctionnel de `HEAD` (`68dcb72`) certifie donc intégralement les 53 fichiers validés localement au 10D.

### 4.2 Inventaire des fichiers nécessaires hors liste des 53 références

| Catégorie | État dans le dépôt | Détail des fichiers clés | Impact livraison |
|---|---|---|---|
| **Sources & build suivis dans `68dcb72` hors liste (208 fichiers hors images)** | Présents et versionnés | **Backend Marché (lots 01–06 déjà suivis avant 10D) :** `AuctionRoutes.kt`, `AuctionDetail.kt`, `TradeRoutes.kt`, `TradeDetail.kt`, `MarketHttp.kt`, `MarketQueryRoutes.kt`, `MarketQueryService.kt`, `MarketDeadlines.kt`, `MarketCommands.kt`, `MarketRules.kt`, `GoldService.kt`, `UserAuthentication.kt`, `UserRoutes.kt`, `UserService.kt`, `UserRepository.kt`, `InventoryEntities.kt`, `inazuma/database/DatabaseFactory.kt`.<br>**Backend Auth & socle :** `Application.kt`, `AuthModule.kt`, `auth/database/DatabaseFactory.kt`, `Security.kt`, `auth/service/UserService.kt`, `auth/controller/UserRoutes.kt`.<br>**Configuration & Gradle :** `site-backend/src/main/resources/application.conf`, `inazuma-tcg/src/main/resources/market.conf`, `technique-learning.conf`, `logback.xml`, `build.gradle.kts` (racine + 3 modules), `settings.gradle.kts`, `gradle.properties`, `gradlew`, `gradlew.bat`.<br>**Frontend socle & Marché :** `package.json`, `package-lock.json`, `vite.config.ts`, `tsconfig*.json`, `tailwind.config.js`, `postcss.config.js`, `index.html`, `main.ts`, `App.vue`, `router/index.ts`, `lib/api/api.ts`, `lib/api/supabase.ts`, `modules/auth/*`, `modules/inazuma-tcg/routes.ts`, `components/MarketWishEditor.vue`, `services/userDataService.ts`, `utils/exactInteger.ts`, `utils/publication.ts`. | Inclus dans une extraction propre de `68dcb72`. |
| **Fichiers ignorés par Git mais indispensables à l’exécution locale** | Présents localement uniquement (exclus de Git) | `frontend/.env` (`VITE_BACKEND_URL`, `VITE_API_BASE_URL`, `VITE_SUPABASE_AUTH_URL`, `VITE_SUPABASE_AUTH_ANON_KEY`) et `.idea/workspace.xml` (contenant les 7 variables d’environnement backend pour `:site-backend:run`). Aucun `.env.example` versionné. | Une extraction propre sur un autre poste ou serveur ne peut pas démarrer sans recréer ces variables. |
| **Artefacts compilés locaux obsolètes (ignorés par Git)** | **OBSOLÈTES — NE PAS LIVRER** | • `frontend/dist/` : 64 fichiers datés du **`26/12/2026 13:08:52`** (lot 06) ; contient `/inazuma/market` (`True`) mais **ne contient PAS `/market/events` (`False`)** (lots 07–10 absents).<br>• `backend-root/site-backend/build/libs/site-backend-all.jar` (49,4 Mo) et `site-backend.jar` : datés du **`18/12/2026 05:56`** (antérieurs au Teambuilder, à la Fusion et au Marché). | **Écart critique** si livrés par erreur. Reconstruction obligatoire depuis une copie propre. |
| **Éléments de livraison absents hors liste** | **MANQUANTS** | 1. Propriété URL JDBC session dédiée pour `PostgresMarketRelay` (`application.conf`).<br>2. Externalisation des origines CORS (`HTTP.kt`).<br>3. Configuration de proxy inverse SSE (Nginx/Caddy/Traefik/Cloudflare).<br>4. Modèles `.env.example` et profils préprod/prod.<br>5. Pipeline CI/CD, packaging conteneur/service (`Dockerfile`/systemd/etc.) et procédure de déploiement serveur/front.<br>6. Provisionnement initial `user_data` (voir A2). | Bloquants pour une mise en préproduction/production reproductible. |
| **Hygiène du commit `68dcb72`** | Observation non bloquante | Le commit `68dcb72` a suivi `docs/marche/marche-lot-05/visuels-tmp/` (36 PNG + 2 JSON temporaires) et de volumineuses archives ZIP de recette sous `docs/marche/`. Ils ne sont pas inclus dans les builds Gradle/Vite mais alourdissent le dépôt. | Nettoyage optionnel hors 11A. |

---

## 5. Synthèse des distinctions : Faits observés · Incertitudes · Essais réservés à 11B

- **Faits observés sur preuves :** correspondance des cibles dev locales (`.idea/workspace.xml`, `frontend/.env`, `.ai/mcp/mcp.json`) avec les deux projets Supabase ; concordance 100 % du schéma installé (contraintes, 14 index + prédicats, 16 triggers + différés, 7 fonctions, RLS/droits clients) ; absence totale de créateur de `user_data` et de montant de crédit initial ; distinction `404` (`/users/{id}/data`) vs `409 missing_profile` (`/market/balance`) ; port `6543` Transaction Pooler passé à `PostgresMarketRelay` ; rôle JDBC `postgres` propriétaire avec `BYPASSRLS` contournant les `REVOKE service_role` ; CORS codé en dur ; absence de mécanisme automatique de réapplication SQL dans le dépôt ; intégrité `53/53` sur `HEAD = 68dcb72` ; obsolescence de `frontend/dist` (26/12) et `site-backend-all.jar` (18/12) ; zéro anomalie sur les agrégats de données actuels (`1` profil, `64` cartes, `0` activité commerciale, `1` témoin `market_activity`).
- **Incertitudes (`Non vérifiable` en 11A) :** cibles réelles de préproduction et de production ; provenance opératoire exacte (outil/opérateur) de l’application SQL du 25/12/2026 ; correspondance cryptographique de `AUTH_JWT_SECRET` avec Supabase Auth ; disponibilité et restaurabilité des sauvegardes/PITR Supabase ; configuration effective du proxy inverse et limites Supavisor du plan hébergé.
- **Essais strictement réservés à une copie isolée en 11B :** création de compte neuf, double ouverture concurrente, reconnexion et compte sans profil ; validation Auth/JWT et pseudonymes réels ; `PostgresMarketRelay` `LISTEN`/`NOTIFY` en mode session sur 2 processus distincts + coupure/reprise réseau ; traversée SSE réelle derrière le proxy cible ; restauration d’une sauvegarde sur copie isolée ; charge réelle et bascule à blanc avec `MarketDeadlines` actif.

*Aucune connexion applicative, aucun déploiement, aucune restauration ni aucune ouverture de compte n’est déclaré réussi dans cet audit statique.*
