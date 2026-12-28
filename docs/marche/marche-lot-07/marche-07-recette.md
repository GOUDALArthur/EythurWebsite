# Marché des transferts · Lot 07 · Recette locale

**Date** — 26 décembre 2026 · **Révision de départ** — `HEAD cd406939319b1caf1dea9b3960ffd2f46c666ae0` (arbre de travail propre au démarrage, empreinte de statut `e69de29bb2d1d6434b8b29ae775ad8c2e48c5391`).

## 1. Environnement, outils et isolation

- **Versions vérifiées** — JDK `21.0.6` (Eclipse Adoptium), Gradle `8.14.9` (`--offline`), Node `v24.22.1` (`C:\Users\arthu\AppData\Local\JetBrains\IntelliJIdea2026.3\acp-agents\.runtimes\node\24.22.1\node.exe`, injecté uniquement dans le `$env:PATH` de la session PowerShell sans modifier l’installation système `v22.11.0`), Vite `6.4.1`, `vue-tsc`, Chrome local via `playwright-core` hors ligne, PostgreSQL `17.12` (binaires locaux `@embedded-postgres/windows-x64` en cache).
- **Sauvegarde initiale hors arbre** — Inventaire (`head-initial.txt`, `inventaire-initial.txt`, `empreinte-initiale.txt`) et copie de départ (`frontend/src`, `frontend/tests`, `backend-root/inazuma-tcg/src`, documents transverses) conservés sous `%TEMP%\lot07\before`. Les livraisons antérieures (`marche-lot-00` à `marche-lot-06-reprise`), `diagnostic-06.mjs`, `diagnostic-a06.mjs`, `frontend/dist` et les migrations restent intacts.
- **PostgreSQL 17.12 jetable vérifié avant et après** — Initialisation neuve `initdb -U postgres -A trust -E UTF8 --locale=C`, `listen_addresses='127.0.0.1'`, `cluster_name='inazuma_market_disposable'`, ports locaux dédiés (`55908` pour la référence, `55909` pour `try1`–`try5`, `55910` pour `verified`). Avant toute écriture de rôle puis après l’exécution Gradle, `Verify.java` (JDBC `postgresql-42.7.2.jar`) a contrôlé la version `PostgreSQL 17.12`, le répertoire de données, le `cluster_name`, l’adresse `127.0.0.1` et l’unique présence des bases `postgres,template0,template1`. Aucun accès Supabase ou Auth distant, aucun changement de schéma, aucun commit ni déploiement.

## 2. Référence initiale et A06 avant / après

### Rejeu de référence (avant toute modification)

| Contrôle | Résultat de référence |
|---|---|
| `node --test docs/marche/marche-lot-07/diagnostic-a06.mjs` (avant correction) | **1 OK / 2 KO** (`normal` OK ; `quota` et `interdit` KO : `Commande exacte perdue avant toute fermeture. Message affiché : Connexion impossible. Réessayez.`) |
| `node --test frontend/tests/*.test.mjs` | **44 OK / 0 KO / 0 ignoré** |
| `node --test docs/marche/marche-lot-06-reprise/diagnostic-06.mjs` | **3 OK / 0 KO / 1 ignoré** (R2 ignoré après changement de branchement du 06-reprise) |
| `node --test docs/marche/marche-lot-06-reprise/diagnostic-06-reprise.mjs` | **4 OK / 0 KO / 0 ignoré** |
| `.\gradlew.bat --offline :inazuma-tcg:test --rerun :site-backend:compileKotlin` (PG 17.12 `:55908`) | **94 OK / 0 KO / 0 ignoré** (dont `localBrowser`) + `:site-backend:compileKotlin` OK |
| `node tests/market.browser.mjs` (Chrome simulé) | **OK** (20 captures) |
| `node --require .../local.cjs tests/fusion.browser.mjs` (Chrome simulé) | **OK** (Collection, Fusion, Transfert, LineupEditor) |

### Résultat A06 avant / après correction

| Cas `diagnostic-a06.mjs` | Avant correction | Après correction (`verified`) |
|---|---|---|
| Stockage `normal` | OK (`29,61 ms`) | **OK** (`3,86 ms`) |
| Stockage `quota` (`setItem` lève une erreur) | **KO** (`pending.value === undefined`, `Connexion impossible. Réessayez.`) | **OK** (`1,06 ms`, mêmes octets et même `operationId`) |
| Stockage `interdit` (`getItem`/`setItem`/`removeItem` lèvent une erreur) | **KO** (`pending.value === undefined`, `Connexion impossible. Réessayez.`) | **OK** (`0,50 ms`, mêmes octets et même `operationId`) |

Portage durable dans `frontend/tests/marketMutation.test.mjs` (4 nouveaux tests couvrant les trois modes + remontage sans auto-renvoi + `A → B → A` + divergence clé enveloppe/corps + anti-résurrection sur échec `removeItem` + 5 issues distinctes + commandes d’enchère `bids`/`accept`/`reject` et expiration en mémoire) et vérification en navigateur Chrome (`auction.sim.browser.mjs`, `sessionStorage.setItem` bloqué sur une enchère avec sortie/retour, `A → B → A` et rejeu identique).

## 3. Commandes exécutées (passage final `verified`)

```powershell
# Session PowerShell locale (sans modifier l'installation globale)
$node24Dir = 'C:\Users\arthu\AppData\Local\JetBrains\IntelliJIdea2026.3\acp-agents\.runtimes\node\24.22.1'
$env:PATH = "$node24Dir;$env:PATH"

# Diagnostics et suite Node durable (racine du dépôt)
node --test docs/marche/marche-lot-07/diagnostic-a06.mjs
node --test docs/marche/marche-lot-06-reprise/diagnostic-06.mjs
node --test docs/marche/marche-lot-06-reprise/diagnostic-06-reprise.mjs
node --test frontend/tests/*.test.mjs

# Build TypeScript + Vue hors dist/ (depuis frontend/)
npm.cmd run build -- --outDir "%TEMP%\lot07\build-verified"

# Suite JVM complète + parcours Chrome intégrés (PG 17.12 jetable sur 127.0.0.1:55910)
.\gradlew.bat --offline :inazuma-tcg:test --rerun :site-backend:compileKotlin

# Parcours Chrome simulés (depuis frontend/)
node tests/auction.sim.browser.mjs
node tests/market.browser.mjs
node --require "%TEMP%\reprise05\local.cjs" tests/fusion.browser.mjs
```

## 4. Distinction intégration réelle, relectures déclenchées et simulations

1. **Intégration réelle Chrome → Ktor Netty → PostgreSQL 17.12 (`MarketNavigationTest.lot07AuctionBrowser` + `frontend/tests/auction.browser.mjs`)** :
   - Deux contextes Chrome indépendants (`Seller Alpha` et `Buyer1 Beta`) + deux comptes tiers en HTTP réel Ktor (`Buyer2 Gamma` et `Observer Delta`), tous authentifiés par JWT synthétiques locaux via les vraies routes `/api/inazuma/market/*` et `/api/inazuma/users/{userId}/players/cards/{playerCardId}` (`userCardRoutes`).
   - **Parcours 1 (Vente effective sous réserve)** : enchère 1 (`starting=100`, `reserve=200`, `autoReject=false`, carte 100 placée dans la composition 5 du vendeur) ; Buyer 1 (solde `100 000` dont `30 000` immobilisés sur l’enchère 3 → `70 000 (30 000)`) consulte ses 2 exemplaires personnels réels (`U02`), mise `100` anonymement sans confirmation (`U05`/`U06`), Gamma mise `120` (rejet `403` sur auto-surenchère de Gamma), Delta mise `150` pendant que Buyer 1 a personnalisé `130` (`150 → 158`, `130` conservé et envoi désactivé, `U07`), Buyer 1 mise `160` avec perte réseau injectée **après** écriture Ktor puis rejeu identique (`U09`), double prolongation dernière minute à `end_at − 20 s` puis `end_at + 25 s` (`U10`), entrée en `AWAITING_DECISION` avec exclusion `404` de Gamma et Delta (`U13`), puis clic de Seller Alpha sur « Accepter la vente » (`U14`).
   - **Parcours 2 (Refus vendeur sous réserve)** : enchère 2 (`starting=100`, `reserve=300`, `autoReject=false`, carte 101) ; Buyer 1 mise `100` de façon identifiée (`myAnonymous=false` verrouillé, `U06`), entrée en `AWAITING_DECISION`, puis clic de Seller Alpha sur « Refuser la vente » (`U14`).
   - **Relectures déclenchées pour les essais avant le lot 09** : entre chaque action d’un compte tiers ou avancée d’horloge de test (`/test-control/clock`, limité au serveur embarqué du test), les sessions Chrome appellent explicitement `window.__marketStoreRef.syncMarket()` pour relire l’état serveur. Il ne s’agit pas d’une diffusion temps réel (lot 09).
   - **Éléments synthétiques du banc intégré** : sessions JWT locales, résolution des pseudonymes (`Alpha`/`Beta`/`Gamma`/`Delta`), référentiels statiques hors marché (joueurs, éléments, postes, raretés, équipes, techniques) et horloge contrôlée du test.
   - **Assertions SQL finales vérifiées dans `lot07AuctionBrowser`** :
     - `NOT EXISTS(SELECT FROM ad WHERE id IN (1, 2)) AND EXISTS(SELECT FROM ad WHERE id=3)`
     - Exactement **1** ligne `auction_sale` (`player_card_id=101`, `price=180`, `is_foil=true`, `is_prismatic=false`, `is_full_art=true`, `is_upgraded=true`, `is_maxed=false`) ; **0** ligne pour l’enchère 2 refusée.
     - Carte 100 cédée à `b`, `is_locked=false`, `is_favorite=false`, `matches_played=7` conservé, `sale_available_at` renseigné, 2 propriétaires (`a`, `b`) dans `user_card_owner`, placement retiré de `lineup_player` et `lineup.is_valid=false` sur la composition 5.
     - Carte 101 conservée par `a`, `is_locked=false`, `sale_available_at` renseigné.
     - Soldes exacts : `b` `gold=99820` et `locked_gold=30000` (réservation de l’enchère 3 préservée, `100` de l’enchère 2 libérés) ; `a` `gold=5180` et `locked_gold=0` ; `c` `gold=50000` et `locked_gold=0`.
     - Accès directs `GET auctions/1` et `GET auctions/2` rejetés en `404`.
2. **Simulations navigateur ciblées (`frontend/tests/auction.sim.browser.mjs`, `market.browser.mjs`, `fusion.browser.mjs`)** :
   - Réponses HTTP simulées alignées sur les contrats Ktor pour exercer sans latence les cas limites UI : A06 avec `sessionStorage.setItem` bloqué en Chrome réel, annonce anonyme/personnelle, états vide/erreur/course de `UserCardList`, bornes `70 000`/`70 001` et formats invalides, double clic/Entrée/changement de version durant `POST /operations`, réponse détail hors ordre, suspension locale à `0s`, partage de préférence anonymat avec le lot 06, et non-régression des écrans partagés (Collection, Fusion, Transfert, LineupEditor).

## 5. Matrice de recette A06 et U01–U16

| Cas | Niveau de preuve | Tests, assertions et captures associées | Statut |
|---|---|---|---|
| **A06** | Node + Chrome simulé | `diagnostic-a06.mjs` (avant `1/3` → après `3/3`), `marketMutation.test.mjs` (4 tests A06 : `normal`/`quota`/`interdit`, remontage, `A → B → A`, clé enveloppe/corps, anti-résurrection, 5 issues, expiration), `auction.sim.browser.mjs` (enchère 07 avec `sessionStorage.setItem` bloqué, sortie/retour, `A → B → A`, rejeu identique). | **OK** |
| **U01** | Chrome Ktor + Chrome simulé | `lot07AuctionBrowser` (`K01-avant-mise-desktop/mobile.png`, `K05-decision-vendeur-desktop/mobile.png` : carte et techniques sans clic, pseudo/favori à gauche sans doublon, pas d’auto-favori et compteur conservé) ; `auction.sim.browser.mjs` (annonce anonyme sans `detail-seller-name`, égalité départ/réserve sans mise annulable). | **OK** |
| **U02** | Chrome Ktor + Chrome simulé | `lot07AuctionBrowser` (`K02-infobulle-exemplaires-desktop/mobile.png` : 2 exemplaires réels via `GET /users/{id}/players/cards/101`, entrée à 240 ms, maintien > 380 ms, fermeture après 300 ms) ; `auction.sim.browser.mjs` (0 exemplaire, erreur + « Réessayer » sans requête au survol, clic tactile, clavier `Escape`, changement rapide de fiche écartant une réponse tardive, isolation inter-comptes). | **OK** |
| **U03** | Node + JVM + Chrome Ktor/simulé | `auction.test.mjs` (départ, `99 → 104`, `150 → 158`, pas configurés `1`/`25`/`50`, `> 2^53`, dépassement `bigint` → `null`), `AuctionTest.e03`/`e14`, `lot07AuctionBrowser` (`K01`, `K04` avec `150 → 158`), `auction.sim.browser.mjs` (pas `5`, `minimum: null`). | **OK** |
| **U04** | Node + Chrome Ktor/simulé | `auction.test.mjs` (`70 000 (30 000)`, `70 000`/`70 001`, `0`, `-100`, vide, fraction, exposant, `9223372036854775808`, `−`/`+` aux limites), `lot07AuctionBrowser` (`K01`, `K04`), `auction.sim.browser.mjs` (`70 001` désactivé sans afficher la somme manquante, formats invalides, `−` au plancher, `+` à `Long.MAX_VALUE`). | **OK** |
| **U05** | Chrome Ktor + Chrome simulé + JVM | `lot07AuctionBrowser` (`K03`, mise directe sans confirmation, rejet `403` auto-surenchère Gamma), `auction.sim.browser.mjs` (double clic + Entrée = 1 clé/1 POST, changement de version durant `POST /operations` sans auto-renvoi, phase `SCHEDULED`), `AuctionTest.e02`/`e04`. | **OK** |
| **U06** | Chrome Ktor + Node + Chrome simulé + JVM | `auction.test.mjs`, `lot07AuctionBrowser` (`K03` anonyme sur enchère 1 verrouillé après dépassement, `myAnonymous=false` verrouillé sur enchère 2, contrôle JSON brut tiers Delta sans fuite), `auction.sim.browser.mjs` (préférence partagée avec l’onglet Publication du 06), `AuctionTest.e04`/`e14`. | **OK** |
| **U07** | Chrome Ktor + Node | `lot07AuctionBrowser` (`K03` → `K04` : mise distante avant modification suit `126`, puis après saisie `130` et mise distante `150` conserve `130` avec `ENCHÉRIR` désactivé, prix perd le jaune, bulle personnelle antérieure reste jaune), `marketSync.test.mjs`. | **OK** |
| **U08** | JVM + Chrome simulé | `AuctionTest.e05`/`e06`/`r1ConcurrentCredit` (courses de version et dépense concurrente), `auction.sim.browser.mjs` (réponse détail `v2` retardée après `v3` sans régression), `marketSync.test.mjs` (`D5`). | **OK** |
| **U09** | Chrome Ktor + Node + JVM | `lot07AuctionBrowser` (perte simulée après écriture Ktor à `160`, rejeu strictement identique, unicité vérifiée en base), `marketMutation.test.mjs` (sortie/retour, `A → B → A`, panne de lecture post-succès, expiration, `409`), `AuctionTest.e13`. | **OK** |
| **U10** | Chrome Ktor + JVM + Chrome simulé | `lot07AuctionBrowser` (double prolongation `+1780s → +1840s` puis `+1825s → +1885s`), `AuctionTest.e07` (seuil exact 60 s, ancien réveil, offre invalide, refus à la fin exacte), `auction.sim.browser.mjs` (`S01`, suspension locale à `0s`). | **OK** |
| **U11** | JVM + Chrome Ktor | `AuctionTest.e09`/`e11`/`e12` (règlement automatique à réserve atteinte), `lot07AuctionBrowser` (`K07`, assertions SQL sur soldes, préservation réservation enchère 3, transfert, détachement composition, délai 72 h, ligne unique `auction_sale`). | **OK** |
| **U12** | JVM + Chrome simulé | `AuctionTest.e08`/`e09` (sans mise, sous réserve avec `autoReject=true`, annulation avant atteinte et refus après atteinte), `MarketNavigationTest.p14AndP15SellerConflictsAndCooldown`, `auction.sim.browser.mjs` (égalité départ/réserve sans mise annulable). | **OK** |
| **U13** | Chrome Ktor + JVM | `lot07AuctionBrowser` (`K05`/`K06` : passage en décision, vendeur et meneur conservés, Gamma dépassé et Delta tiers rejetés en `404`), `MarketNavigationTest.n02FourTabsMatrix`/`n03Favorites`/`n09AndN11HttpSummaryAndAccessLoss`, `AuctionTest.e10`. | **OK** |
| **U14** | Chrome Ktor + JVM + Node | `lot07AuctionBrowser` (Parcours 1 acceptation + Parcours 2 refus vendeur, fermeture sans faux avis, absence de retrait acheteur, unicité SQL), `AuctionTest.e10`/`e12` (expiration sans action, décision tardive/concurrente), `marketSync.test.mjs`. | **OK** |
| **U15** | Chrome Ktor + Node + Chrome simulé | `lot07AuctionBrowser` (`MY_OFFERS` chargé avant mise, soldes et `K07`), `marketSync.test.mjs` (`MY_OFFERS` déjà chargé actualisé sans détruire `MARKET` filtré multipages/ancre/scroll), `market.browser.mjs` (diodes dépassement, ancre, retour). | **OK** |
| **U16** | Complet (`verified`) | **95/95 JVM** (dont E01–E15, A04, N01–N15, P11, P14–P15, `localBrowser`, `lot07AuctionBrowser`), `:site-backend:compileKotlin` OK, **53/53 Node** (dont D1–D5, R1–R4, A06, U03–U07, U14–U15), **3/3 `diagnostic-a06.mjs`**, **4/4 `diagnostic-06-reprise.mjs`**, `diagnostic-06.mjs` (`3 OK / 1 ignoré R2`), `vue-tsc -b && vite build` hors `dist/` OK, Chrome simulé (`auction.sim.browser.mjs`, `market.browser.mjs`, `fusion.browser.mjs`) OK, 15 PNG inspectés bureau et mobile 375 px. | **OK** |

## 6. Incidents intermédiaires, corrections et nettoyage

- **Incidents intermédiaires conservés dans `marche-07-tests.csv`** :
  - `avant_a06` : 2 échecs attendus (`quota`, `interdit`) sur `diagnostic-a06.mjs` reproduisant A06.
  - `try1` : `import('vue')` bare specifier dans `page.evaluate` (corrigé via résolution Vite `dep('vue')`/`dep('pinia')`/`dep('vue-router')` comme `market.browser.mjs`).
  - `try2` : erreurs de compilation Kotlin dans le nouveau test `lot07AuctionBrowser` (`TechniqueLearningPricing` attend `MapApplicationConfig`, paramètre nommé `algorithm`) + échec clic `personal-copies-retry` dans `auction.sim.browser.mjs`.
  - `try3` : `lot07AuctionBrowser` a remonté 8 exemplaires réels de modèle 101 au lieu des 2 attendus (nettoyage SQL du jeu de test pour `b`) + diagnostic du défaut réel sur `MarketPersonalCopiesTooltip.vue` (`handleEnter` relançait `ensureLoaded()` au survol de l’infobulle en état d’erreur, détachant « Réessayer » au clic, en violation du §3 « sans nouvel appel à chaque mouvement »).
  - `try4` : `lot07AuctionBrowser` a confirmé le refus `403 ineligible` lorsque Gamma tentait de se surenchérir (corrigé en ajoutant cette assertion explicite puis en faisant surenchérir Delta à `150`) ; inspection visuelle de `K02-infobulle-exemplaires-mobile.png` révélant une coupure à gauche sur 375 px (corrigé en ancrant l’infobulle sur la largeur de `auction-card-surround`).
  - `try5` : `lot07AuctionBrowser` **OK** ; inspection de `K05` révélant un espace superflu avant le point final dans `MarketSeller.vue` (corrigé) ; correction de la garde `error.value !== null` dans `MarketPersonalCopiesTooltip.vue`.
  - `try6`/`try7` : 2 ajustements dans `auction.sim.browser.mjs` (`__resolveOpGate` et `page.evaluate` pour `bidCalls.length`) puis `try8` **OK**.
- **Nettoyage final** — Cluster PostgreSQL 17.12 vérifié (`dbs=postgres,template0,template1`) puis arrêté proprement (`pg_ctl -m fast -w stop`, code 0). Vérification TCP : `OPEN_TEST_PORTS=0` (aucun serveur résiduel sur `55908`, `55909`, `55910`, `5491`, `5492`, `5493`, `5488`). Aucun commit, aucun déploiement, `frontend/dist` et migrations historiques intacts.
