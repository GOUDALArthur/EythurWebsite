# Marché des transferts · Lot 11B · Guide de démarrage local (IntelliJ & PowerShell)

Ce guide distingue strictement :
- le **banc local isolé** (recommandé pour le développement et la recette sans service distant — **exécuté et prouvé en 11B**),
- le **lancement développeur habituel** pointant vers les projets Supabase distants (**indications de configuration uniquement — volontairement non exécuté en 11B**).

Aucune valeur secrète, aucun mot de passe réel, aucune IP LAN personnelle et aucun identifiant de projet Supabase ne figure dans ce guide.

---

## 1. Fichiers modèles non sensibles et fichiers ignorés par Git

| Fichier modèle suivi | Copie locale ignorée par Git | Rôle |
|---|---|---|
| `backend-root/site-backend/application-local.conf.example` | `backend-root/site-backend/application-local.conf` | Configuration HOCON autonome **strictement locale** (`database.localOnly = true`, zéro URL Supabase, échec immédiat si une variable `LOCAL_*` manque). |
| `frontend/.env.local.example` | `frontend/.env.local` | Variables Vite locales (`127.0.0.1`), sans modifier le fichier privé `frontend/.env`. |

Les fichiers `application-local.conf`, `local-bench.conf`, `.env.local` et `.env.*.local` sont ignorés dans `.gitignore`.

---

## 2. Mode A · Banc local isolé (EXÉCUTÉ ET PROUVÉ EN 11B)

### 2.1 Prérequis locaux (vérifiés sur ce poste)
- **JDK 21** (exécuté avec Temurin `21.0.6`).
- **PostgreSQL 17 local jetable** (exécuté avec PostgreSQL `17.12` lié sur `127.0.0.1`, `ssl = off`, `cluster_name = inazuma_market_disposable`, deux bases locales `auth_*` et `tcg_*`).
- **Node 22/24** (`node 22.11.0` pour `vite build`, `node 24.22.1` requis pour les tests unitaires utilisant `node:module#registerHooks`).

### 2.2 Variables de session sans secrets (PowerShell)

> **Vérifié en 11B :** effacer d’abord toute variable distante héritée dans la session PowerShell avant de définir les variables `LOCAL_*`.

```powershell
# 1. Effacer toute variable distante éventuellement héritée
foreach ($v in @(
  'DB_AUTH_ID','DB_AUTH_PWD','DB_AUTH_URL','DB_AUTH_USER',
  'DB_INAZUMA_ID','DB_INAZUMA_PWD','DB_INAZUMA_URL','DB_INAZUMA_USER',
  'DB_INAZUMA_RELAY_URL','DB_INAZUMA_RELAY_USER','DB_INAZUMA_RELAY_PWD',
  'AUTH_JWT_SECRET','RESEND_API_KEY','JOAO_TOKEN'
)) { Remove-Item "Env:$v" -ErrorAction SilentlyContinue }

# 2. Copier le modèle non sensible (une seule fois)
Copy-Item backend-root/site-backend/application-local.conf.example backend-root/site-backend/application-local.conf

# 3. Renseigner les variables strictement locales (adapter le port PG local <PG_PORT>)
$pgPort = 54321
$env:HOST = "127.0.0.1"
$env:PORT = "8080"
$env:CORS_ALLOWED_ORIGINS = "http://localhost:5173,http://127.0.0.1:5173"

$env:LOCAL_DB_AUTH_URL = "jdbc:postgresql://127.0.0.1:${pgPort}/auth_local?ApplicationName=auth-local"
$env:LOCAL_DB_AUTH_USER = "postgres"
$env:LOCAL_DB_AUTH_PWD = "local-synthetic-pwd"

$env:LOCAL_DB_INAZUMA_URL = "jdbc:postgresql://127.0.0.1:${pgPort}/tcg_local?ApplicationName=inazuma-pool-local"
$env:LOCAL_DB_INAZUMA_USER = "postgres"
$env:LOCAL_DB_INAZUMA_PWD = "local-synthetic-pwd"

# URL dédiée pour LISTEN inazuma_market_events (obligatoire ; même PG local direct accepté avec application_name distinct)
$env:LOCAL_DB_INAZUMA_RELAY_URL = "jdbc:postgresql://127.0.0.1:${pgPort}/tcg_local?ApplicationName=inazuma-relay-local"

# Secret HS256 synthétique local (partagé uniquement avec la doublure Auth locale du banc)
$env:LOCAL_JWT_SECRET = "local-dev-synthetic-jwt-secret"
```

### 2.3 Démarrage backend (PowerShell & IntelliJ)

- **Depuis PowerShell avec le fat JAR reconstruit (EXÉCUTÉ ET PROUVÉ EN 11B) :**
  ```powershell
  java -jar <chemin-vers>/site-backend-all.jar -config=backend-root/site-backend/application-local.conf
  ```
- **Depuis PowerShell via Gradle (NON EXÉCUTÉ EN MODE SERVEUR INTERACTIF, équivalent EngineMain) :**
  ```powershell
  Set-Location backend-root
  .\gradlew.bat :site-backend:run --args="-config=site-backend/application-local.conf"
  ```
- **Depuis IntelliJ IDEA (INDICATION NON TESTÉE EN UI INTELLIJ — ne pas modifier la configuration privée existante) :**
  1. Dupliquer la configuration d’exécution Gradle `:site-backend:run` sous un nouveau nom explicite, par exemple **`site-backend [LOCAL ISOLÉ]`**.
  2. Dans **Run / Tasks and arguments**, renseigner :
     `:site-backend:run --args="-config=site-backend/application-local.conf"`
  3. Dans **Environment variables**, **retirer** toutes les variables distantes (`DB_*_ID`, `DB_*_PWD`, `AUTH_JWT_SECRET`, `RESEND_API_KEY`, `JOAO_TOKEN`) et ajouter uniquement les variables `LOCAL_*` + `HOST=127.0.0.1`, `PORT=8080`, `CORS_ALLOWED_ORIGINS=http://localhost:5173,http://127.0.0.1:5173`.
  4. Vérifier dans la console de démarrage les lignes suivantes (aucun secret ni URL complète ne doit apparaître) :
     - `CORS configured for <N> explicit origin(s)`
     - `Inazuma module database configured (localOnly=true, app=127.0.0.1:<port>/<db>(appName=...), relay=127.0.0.1:<port>/<db>(appName=...))`
     - `Responding at http://127.0.0.1:8080`

### 2.4 Démarrage frontend & origines CORS facultatives

- **Copie non sensible :** copier `frontend/.env.local.example` vers `frontend/.env.local` (Vite charge `.env.local` en priorité sur `.env` sans modifier `frontend/.env`).
- **Ajout facultatif de `127.0.0.1` ou d’une origine LAN :** définir explicitement `CORS_ALLOWED_ORIGINS` côté serveur sans joker (`*`) et sans slash final, par exemple :
  ```powershell
  $env:CORS_ALLOWED_ORIGINS = "http://localhost:5173,http://127.0.0.1:5173,http://<votre-ip-lan>:5173"
  ```
- **Limite connue du front en mode 100 % isolé :** `frontend/src/lib/api/supabase.ts` requiert une cible HTTP compatible GoTrue (`VITE_SUPABASE_AUTH_URL`) pour la connexion/inscription. Sur le banc local 11B, cette cible est fournie par la doublure locale `127.0.0.1` incluse dans `marche-11b-sources.zip#scripts/b4-rebuilt-e2e.mjs`.

### 2.5 Vérifications rapides et arrêt propre (EXÉCUTÉS ET PROUVÉS EN 11B)

1. **Santé HTTP :** `GET http://127.0.0.1:8080/` → `200 Ok`.
2. **Isolation Discord :** `GET http://127.0.0.1:8080/api/discord/user/123` → `503` (aucun appel sortant vers `discord.com`).
3. **Séparation pool / relais dans PostgreSQL :**
   ```sql
   SELECT datname, application_name, pid, state
   FROM pg_stat_activity
   WHERE datname IN ('auth_local', 'tcg_local')
   ORDER BY datname, application_name;
   ```
   Vérifier la présence d’au moins 1 session `inazuma-pool-local` et d’exactement 1 session `inazuma-relay-local` de PID distinct.
4. **Arrêt ciblé (n’arrêter que les processus du banc) :**
   - Arrêter le processus Java du serveur (Ctrl+C ou `Stop-Process -Id <PID_SERVEUR>`).
   - Arrêter le cluster PostgreSQL jetable via `pg_ctl -D <PGDATA_JETABLE> -m fast -w stop`, puis supprimer `<PGDATA_JETABLE>`.
   - Vérifier qu’aucun processus `postgres.exe` ou `java.exe` du banc ne subsiste et que les ports locaux sont fermés.

---

## 3. Mode B · Lancement développeur habituel IntelliJ (INDICATIONS NON TESTÉES EN 11B)

> **Rappel de périmètre :** aucun démarrage relié aux projets Supabase distants n’a été exécuté durant le lot 11B.

La configuration par défaut `backend-root/site-backend/src/main/resources/application.conf` préserve les variables existantes de la configuration privée IntelliJ (`DB_AUTH_ID`, `DB_AUTH_PWD`, `DB_INAZUMA_ID`, `DB_INAZUMA_PWD`, `AUTH_JWT_SECRET`, `RESEND_API_KEY`, `JOAO_TOKEN`) avec les évolutions suivantes introduites par B2 et B3 :

| Variable d’environnement | Statut | Rôle et règle |
|---|---|---|
| `DB_INAZUMA_RELAY_URL` | **Nouvelle — OBLIGATOIRE** | URL JDBC dédiée pour `PostgresMarketRelay` (`LISTEN inazuma_market_events`). Doit cibler la **même base** (`postgres`) en **mode session** (`:5432` du pooler Supavisor) ou en connexion directe. **Aucun repli automatique sur `:6543`** : si elle est absente ou pointe sur `:6543`, le démarrage échoue immédiatement avec un message explicite. |
| `DB_INAZUMA_RELAY_USER` / `DB_INAZUMA_RELAY_PWD` | Optionnelles | Identifiants dédiés pour le relais ; par défaut réutilisent `database.inazuma.user` et `database.inazuma.password`. |
| `CORS_ALLOWED_ORIGINS` | Optionnelle | Liste CSV d’origines explicites (défaut `http://localhost:5173`). L’ancienne IP LAN codée en dur a été retirée de `HTTP.kt` : ajouter explicitement une origine LAN ou `http://127.0.0.1:5173` ici uniquement si nécessaire. |
| `DB_AUTH_URL`, `DB_AUTH_USER`, `DB_INAZUMA_URL`, `DB_INAZUMA_USER`, `HOST`, `PORT`, `DB_LOCAL_ONLY` | Optionnelles | Surcharges explicites de `application.conf` selon les conventions HOCON `${?...}`. |

---

## 4. Rejouer les tests automatisés en local isolé (EXÉCUTÉ EN 11B)

- **Tests backend complets (`:site-backend:test` + `:inazuma-tcg:test`) :** lancer un cluster PostgreSQL 17 jetable (`cluster_name = inazuma_market_disposable`, rôles `anon`, `authenticated`, `service_role BYPASSRLS`, `market_inherited`), exporter `INAZUMA_TEST_PG_PORT`, `MARKET_BROWSER_FRONTEND`, `PLAYWRIGHT_CORE_PATH`, `MARKET_NODE_BIN` (Node 24.22.1), puis :
  ```powershell
  Set-Location backend-root
  .\gradlew.bat :site-backend:test :inazuma-tcg:test --offline --console=plain
  ```
- **Tests unitaires frontend Node 24 :**
  - Depuis `frontend/` : `node --test tests/<fichier>.test.mjs` (14 fichiers).
  - Depuis la **racine du dépôt** : `node --test frontend/tests/realtime.test.mjs` (`realtime.test.mjs` résout ses chemins depuis la racine).
- Les scripts reproductibles complets utilisés lors de cette recette sont archivés dans `marche-11b-sources.zip#scripts/`.
