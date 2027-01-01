# Inazuma TCG · Clôture ciblée du lot 12B — Rapport de recette

## 1. Principes de lecture et traçabilité

Chaque ligne de `marche-12b-cloture-tests.csv` pointe vers un fichier exact contenu dans `marche-12b-cloture-sources.zip`. Les passages initiaux, intermédiaires et finaux sont **strictement séparés** et **ne doivent jamais être cumulés** entre eux. Les traces et scripts expurgent les chemins personnels et identifiants machine ; aucun secret, aucune base de données, aucune dépendance ni aucun binaire compilé ne figure dans l’archive.

Tous les passages finaux sont exécutés sur **le même arbre final** (`5` fichiers modifiés par `cloture.patch`), avec **PostgreSQL 17.12** jetable vérifié (`cluster_name=inazuma_market_disposable`, `127.0.0.1`), **JDK 21.0.6+7-LTS**, **Node v24.22.1**, **Microsoft Edge** via `playwright-core`, **sans aucune réécriture du routeur**.

## 2. Compilation du dépôt réel et contrôle du routeur

### Constat sur l’état reçu
- `frontend/src/router/index.ts` (SHA-256 `30c11d0df9214bc30b476d0991f0ee0cb917deebaa1ad8644ed09c86be5850ba`, `899` octets) ne contient plus `pcmRoutes` (l’import et le spread avaient déjà été retirés par le développeur dans la copie de travail).
- `frontend/src/lib/components/MainHeader.vue` (L28) commente déjà `<router-link to="/pcm/results">PCM</router-link>`. La recherche plein texte dans `frontend/src/` confirme **zéro** référence active à `pcm`. Le dossier `frontend/src/modules/pcm/` reste supprimé dans l’index et l’arbre de travail.

### Builds propres sans contournement (`builds-initiaux` et `builds-finaux`)
Deux copies propres et indépendantes de `frontend/` (excluant `.env*`, `dist`, caches temporaires) ont été créées séparément pour `npm run build` (`vue-tsc` + `vite build`) et `vite build`, avant puis après les modifications de clôture :

| Passage | Commande | Node | Sortie | Durée | Routeur testé = livré (SHA-256) | Module PCM | Fichiers `dist` | Preuve |
|---|---|---|---:|---:|---|---|---:|---|
| `builds-initiaux` | `npm run build` | `v24.22.1` | `0` | `24 613 ms` | Oui (`30c11d0d…50ba`) | Absent | `60` | `preuves/builds-initiaux/npm-build.log` |
| `builds-initiaux` | `vite build` | `v24.22.1` | `0` | `9 742 ms` | Oui (`30c11d0d…50ba`) | Absent | `60` | `preuves/builds-initiaux/vite-build.log` |
| `builds-finaux` | `npm run build` | `v24.22.1` | `0` | `21 550 ms` | Oui (`30c11d0d…50ba`) | Absent | `60` | `preuves/builds-finaux/npm-build.log` |
| `builds-finaux` | `vite build` | `v24.22.1` | `0` | `10 322 ms` | Oui (`30c11d0d…50ba`) | Absent | `60` | `preuves/builds-finaux/vite-build.log` |

### Navigation réelle avec le routeur livré (`router-nav`)
Sur une copie propre avec le fichier `frontend/src/router/index.ts` livré (SHA-256 vérifié `30c11d0d…50ba`, seul `supabase.ts` doublé pour la session synthétique) :
- Liens actifs dans `MainHeader.vue` : `Accueil` (`/`), `RATIØ²` (`/ratio`), `Pick'em` (`/pickem`), `Inazuma Eleven TCG` (`/inazuma/home`) — **0 lien PCM**.
- Routes enregistrées dans Vue Router : `15` routes, **0 route PCM**.
- Transitions vérifiées dans Edge (`0` erreur page) : `/` → clic `Inazuma Eleven TCG` → `/inazuma/home` → clic `home-market-button` → `/inazuma/market` (`router-nav-market.png`) → clic `Retour à l’accueil` → `/inazuma/home`. Preuve : `preuves/router-nav/router-nav.json`.

## 3. Diagnostic et clôture des trois scénarios interrompus

### 3.1 Vérification préalable des spécifications (`isAvailable`)
- Les spécifications initiales (`docs/marche/marche-ide.md` §12 L228 et §16 L333 ; `marche-05-recette.md` L65 ; `marche-06-publication.md` L38) prévoyaient la sélection de modèles sur le catalogue complet, y compris `is_available=false`.
- Dans l’arbre reçu, le développeur a introduit `availableModels` dans `marketStore.ts` (`catalog.value?.models.filter((model) => model.isAvailable)`) et l’a branché sur `MarketFilterBar.vue` et `MarketWishEditor.vue`, tout en retirant le filtre `Joueur` (`playerIds`) de `MarketQueryRoutes.kt`, `MarketQueryService.kt` et `MarketFilterBar.vue`.
- Conformément aux instructions de clôture, **ce filtrage existant des modèles indisponibles est conservé**, la contradiction est documentée et les fixtures + contrôles négatifs vérifient explicitement les deux versants du comportement effectif.

### 3.2 `MarketLot10cTest.c1AndC2SearchSortThreePagesAndStableReturn`
- **Reproduction initiale (`initial-repro3`) :** échec en `18,49 s` (`C1_SEARCH_REOPEN_DEFECT`) alors que le listbox s’était bien rouvert avec le texte « Aucun modèle trouvé dans le catalogue. ». La cause était double : (1) le test confondait réouverture du `[role="listbox"]` et visibilité du premier `button` résultat ; (2) le modèle `104` (`Modele Cache 16e`, carte `219` en 16e position de l’annonce `4`) était marqué `is_available=false` dans `seedCatalog10c()`.
- **Correction de fixture et justification :**
  - Dans `MarketLot10cTest.kt`, le modèle `104` passe à `is_available=true` avec `rarity_id=1` (rareté Common, rang `1`). Pourquoi `rarity_id=1` au lieu de `NULL` ? Parce que `MarketLot10cTest` démarre un serveur Ktor complet incluant `playerCardRoutes` → `PlayerCardRepository.getAvailableCards()` → `PlayerCardDTO.fromEntity()`, dont le champ `PlayerCards.rarity` est non nullable dans Exposed : une ligne `is_available=true` avec `rarity_id=NULL` provoquerait HTTP 500 sur `GET /api/inazuma/cards/players`. Avec `rarity_id=1`, `104` reste strictement inférieur aux cartes `101` (rang `5`) et `102` (rang `4`) de l’annonce `4`, préservant la **position 16** hors éventail 3 cartes (`c1AndC2` comme `c3AndC4`).
  - Ajout d’un modèle distinct `110` (`Modele Indisponible`, `is_available=false`, `rarity_id=NULL`) non rattaché à une annonce.
  - Dans `lot10cC1C2.browser.mjs` : distinction entre réouverture (`[role="listbox"]` visible) et présence du résultat (`[role="listbox"] button` contenant `Modele Cache 16e`) ; contrôle explicite que `m=104` reste absent de l’éventail de l’annonce `4` et que la recherche retourne uniquement `['4']` ; contrôle négatif distinct sur `Modele Indisponible` (`110` → listbox ouvert, `0` bouton, message « Aucun modèle trouvé dans le catalogue. ») ; maintien du contrôle anti-faux-positif sur l’annonce `3` (`Montagne` + `Prismatique` → `['4']` et `Gardien Legendaire` + `Prismatique` → vide) en cohérence avec le retrait du filtre `Joueur` par le développeur.
- **Résultat final :** **OK** en isolé (`27,270 s`, `isoles-final`) et en campagne complète (`16,478 s`, `campagne-jvm`), ainsi que `c3AndC4ReadabilityTooltipsKeyboardTouchAndHome` **OK** (`25,553 s`).

### 3.3 `MarketNavigationTest.localBrowser`
- **Reproduction initiale (`initial-repro3`) :** échec en `15,592 s` lors de la configuration du second souhait (`Modele Sans Rarete`, `104`), absent du sélecteur `MarketWishEditor` car marqué `is_available=false` dans `navTest`.
- **Correction de fixture et justification :**
  - Dans `MarketNavigationTest.kt`, `withServer` n’expose pas `playerCardRoutes` ; le catalogue est servi par `GET /api/inazuma/market/catalog` (SQL brut tolérant `rarity_id IS NULL`). Le modèle `104` (`Modele Sans Rarete`) passe à `is_available=true` en conservant `rarity_id=NULL` et `can_be_full_art=false`. Le modèle `103` (`Homonyme Libero`) demeure `is_available=false`.
  - Dans `market.browser.mjs` : ajout de contrôles négatifs distincts en mode Ktor intégré (`if (port)`) et simulé (`else`) garantissant que `Homonyme Libero` (`103`) reste exclu **à la fois** de `MarketFilterBar` (`[role="listbox"]` ouvert, `0` bouton) et de `MarketWishEditor` (`0` bouton dans `dialog[open] .grid`), tandis que `Modele Sans Rarete` (`104`) est sélectionnable sans rareté et masque le bouton `Full Art`.
- **Résultat final :** **OK** en isolé (`18,932 s`, `isoles-final`), en campagne complète (`14,732 s`, `campagne-jvm`) et en simulation Edge (`market.browser`, `27 053 ms`, `sim-final`). Les 17 tests de `MarketNavigationTest` passent sans régression.

### 3.4 `MarketRealtimeTest.lot09RealtimeDualInstanceBrowser` (Y04)
- **Reproduction initiale (`initial-repro3` et `before-realtime-probe`) :** échec en `9,044 s` sur `assert.deepEqual(priced, initialGrid)` (`realtime.browser.mjs:605`). Le bandeau `data-testid="market-pending-refresh"` étant inséré dans le flux au-dessus de `MarketFilterBar` (`46 px` + marge `mb-4` `16 px` = `62 px` en `1440×900` ; `78 px` + `16 px` = `94 px` en `375×812`), l’ancrage de défilement décalait `scrollY` de `3504` à `3566` (`+62 px`) et `gridTopDoc` de `597` à `659`, tout en laissant le bandeau hors écran (`top = -3405 px`) lorsque l’utilisateur consulte la page 3.
- **Correction (`Market.vue`) :** passage du bandeau `market-pending-refresh` en positionnement fixe hors flux (`pointer-events-none fixed inset-x-3 top-3 z-[80] flex justify-center sm:inset-x-6 sm:bottom-6 sm:top-auto`) avec pilule interne `pointer-events-auto`. En bureau (`1440×900`), la pilule centrée en bas reste à l’écart de `BackButton` (bas gauche `z-50`), `DebugMenu` (bas droite), `MarketToastHost` (haut droite `z-[320]`) et `MarketAdDetailModal` (`z-[200]`). En largeur réduite (`375×812`), la pilule en haut reste à l’écart de `BackButton` (bas gauche) et `MarketToastHost` (bas droite), sans débordement horizontal.
- **Mesures avant / après (`Y04-before-measurements.json` vs `Y04-after-measurements.json`) :**

| Mesure | Avant (`before-realtime-probe`) | Après (`after-realtime-probe`) | Écart |
|---|---:|---:|---|
| `1440×900` · `scrollY` initial → pendant notification | `3504 → 3566` | `3504 → 3504` | **`+62 px` → `0 px`** |
| `1440×900` · `card40TopViewport` (ancre visuelle) | `287 → 287` | `287 → 287` | `0 px` |
| `1440×900` · `card40TopDoc` (coordonnée document) | `3791 → 3853` | `3791 → 3791` | **`+62 px` → `0 px`** |
| `1440×900` · `gridTopDoc` / `gridHeight` | `597 → 659` / `4944` | `597 → 597` / `4944` | **`+62 px` → `0 px`** |
| `1440×900` · `bannerRect` (pendant scroll `3504`) | `top=-3405, h=46` (hors écran) | `top=834..876, h=42` (visible, bouton cliquable) | Accessible en place |
| `1440×900` · disparition après clic `Actualiser la grille` (Delta) | Non atteint (scénario interrompu) | `gridTopDoc: 258 → 258`, `scrollY: 0 → 0` | **`0 px` au retrait** |
| `375×812` · `gridTopDoc` / `docOverflow` | `1358` (`+94 px`) / `0` | `1264` (`0 px`) / `0` | **`+94 px` → `0 px`** |
| `375×812` · `bannerRect` / `buttonClickable` | `top=331..409, h=78` | `top=12..76, h=64` / `true` | Accessible, `0` chevauchement |
| Grille, identifiants, filtre et tri | `54` IDs, `AUCTION`, `TIME_ASC` | `54` IDs identiques, `AUCTION`, `TIME_ASC` | Strictement préservés |

- **Captures archivées dans `preuves/captures/` :**
  - Avant : `Y04-before-desktop-card40.png`, `Y04-before-desktop-top.png`, `Y04-before-mobile-top.png`.
  - Après : `Y04-after-desktop-card40.png`, `Y04-after-desktop-top.png`, `Y04-after-mobile-top.png`, `Y04-after-desktop-dismissed.png`.
- **Résultat final :** **OK** jusqu’à `Lot 09 REAL dual-instance Chrome realtime checks passed` et l’ensemble des assertions PostgreSQL finales (`44,997 s` en isolé, `43,584 s` en campagne complète, `57,103 s` en sonde après). Toutes les assertions et tolérances existantes ont été conservées.

## 4. Totaux par campagne (initiaux, intermédiaires, finaux)

| Phase | Passage | Réussis / exécutés | Portée et constat | Preuve principale |
|---|---|---:|---|---|
| Initial | `builds-initiaux` | `2 / 2` | `npm run build` et `vite build` sur deux copies propres de l’état reçu (routeur déjà débarrassé de PCM). | `preuves/builds-initiaux/builds.json` |
| Initial | `initial-repro3` | `0 / 3` | Reproduction fidèle des 3 échecs sur l’arbre reçu (`MarketLot10cTest`, `MarketNavigationTest.localBrowser`, `MarketRealtimeTest.lot09`). | `preuves/initial-repro3/xml/` |
| Initial | `before-realtime-probe` | `0 / 1` | Mesures (`+62 px` bureau, `+94 px` mobile) et captures avant correction sur `MarketRealtimeTest`. | `preuves/before-realtime-probe/` |
| Intermédiaire | `intermediaire-campagne-pg19` | `144 / 145` | Passage intermédiaire exécuté par erreur sur binaire PG 19.0 en parallèle de la suite front (saturation CPU → 1 échec transitoire `realtime.browser.mjs:1188`, `reads=2`). Archivé pour traçabilité, non retenu. | `preuves/intermediaires/campagne-jvm-pg19/` |
| Intermédiaire | `intermediaire-historique-pg19` | `8 / 9` | Passage intermédiaire sous PG 19.0 (divergence signature `legacy1` sous PG 19 vs PG 17.12). Remplacé par la détection stricte PG 17.12. | `preuves/intermediaires/historique-pg19/` |
| **Final** | `isoles-final` | **`3 / 3`** | Les 3 scénarios corrigés rejoués isolément sur PG 17.12, routeur livré intact. | `preuves/isoles-final/xml/` |
| **Final** | `after-realtime-probe` | **`1 / 1`** | Mesures (`0 px` apparition/disparition) et captures après correction sur PG 17.12. | `preuves/after-realtime-probe/` |
| **Final** | `campagne-jvm` | **`145 / 145`** | Campagne JVM complète 12B sur PG 17.12 (`19` classes : `:inazuma-tcg` `142` + `:site-backend` `3`), dont `TechniqueStockTest` `19/19` (B03 corrigé), `UserProfileInitializationTest` `6/6` (P06), `MarketLot10dTest` `3/3` (D01), les 9+ parcours navigateur JVM, `:inazuma-tcg:compileKotlin`, `:site-backend:compileKotlin`, `:site-backend:buildFatJar` et garde négative relais manquant (`missing_relay_rejected=true`). | `preuves/campagne-jvm/xml/` |
| **Final** | `historique-final` | **`9 / 9`** | Les 9 méthodes historiques rejouées séparément sur bases jetables PG 17.12 adaptées (`legacy0`..`legacy8`). | `preuves/historique-final/xml/` |
| **Final** | `node-final` | **`116 / 116`** | Suite Node `v24.22.1` (`18` fichiers TAP), incluant `stockSession` (`18/18`), `stockViews` (`10/10`), `stockIntent`, `profileInit`, `market`, `realtime`, etc. | `preuves/node-final/` |
| **Final** | `sim-final` | **`4 / 4`** | Simulations Edge (`market.browser`, `auction.sim.browser`, `trade.sim.browser`, `realtime.sim.browser`), sans réécriture du routeur. | `preuves/sim-final/` |
| **Final** | `builds-finaux` | **`3 / 3`** | `npm run build` (`0`) et `vite build` (`0`) sur deux copies propres de l’arbre final + navigation réelle `router-nav` (`/` → `/inazuma/home` → `/inazuma/market` → `/inazuma/home`). | `preuves/builds-finaux/`, `preuves/router-nav/` |
| **Final** | `session-finale` | **`4 / 4`** | Banc local 11B sur PG 17.12 (`127.0.0.1:55434/54321/5183/18082`) sans réécriture du routeur : `learning` (perte de réponse PUT + rejeu même clé, stock `2→1`, privé `403`), `opening` (deux comptes Alpha/Beta, refus `403/403`, perte de réponse POST + bascule Beta sans débit + résolution Alpha + ouverture volontaire Beta), `historic` (reçu historique progression `0`, DOM conservé `filled=1`), `oldpack` (reçu `817/1`, DOM `857/0`). Démarrage et arrêt vérifiés (`cleanup.json`). | `preuves/session-finale/` |

### Détail des 19 classes de la campagne JVM finale (`campagne-jvm`, 145 / 145)
`AuctionTest` (`21`), `InazumaLocalConfigAndRelayTest` (`4`), `LineupPostgresTest` (`1`), `LineupRulesTest` (`4`), `MarketContinuousJourneysTest` (`2`), `MarketCoreTest` (`15`), `MarketLot10bTest` (`9`), `MarketLot10cTest` (`2`), `MarketLot10dTest` (`3`), `MarketNavigationTest` (`17`), `MarketPostgresTest` (`4`), `MarketRealtimeTest` (`7`), `MarketRestartRecoveryTest` (`1`), `MarketWishTest` (`1`), `TechniqueStockTest` (`19`), `TechniqueTransferTest` (`4`), `TradeTest` (`22`), `UserProfileInitializationTest` (`6`), `SiteBackendLocalBenchTest` (`3`).

## 5. Exclusions historiques

Le filtre 12B de `campagne-jvm` écarte uniquement les **9 méthodes historiques** suivantes (aucune exclusion nouvelle ajoutée), rejouées séparément avec succès (`9/9`) dans `historique-final` sur leurs bases adaptées PG 17.12 :

| Tâche | Classe et méthode | Statut (`historique-final`) | Preuve XML |
|---|---|---|---|
| `legacy0` | `MarketCoreTest.acquisitionGuard` | `OK` | `preuves/historique-final/xml/legacy0/TEST-com.example.inazuma.service.MarketCoreTest.xml` |
| `legacy1` | `MarketPostgresTest.installationsAndCleanRollback` | `OK` | `preuves/historique-final/xml/legacy1/TEST-com.example.inazuma.service.MarketPostgresTest.xml` |
| `legacy2` | `MarketPostgresTest.balancesAndRollbackGuard` | `OK` | `preuves/historique-final/xml/legacy2/TEST-com.example.inazuma.service.MarketPostgresTest.xml` |
| `legacy3` | `MarketPostgresTest.ownersAndPlacements` | `OK` | `preuves/historique-final/xml/legacy3/TEST-com.example.inazuma.service.MarketPostgresTest.xml` |
| `legacy4` | `MarketPostgresTest.specializationAndDates` | `OK` | `preuves/historique-final/xml/legacy4/TEST-com.example.inazuma.service.MarketPostgresTest.xml` |
| `legacy5` | `MarketPostgresTest.setsAndCleanup` | `OK` | `preuves/historique-final/xml/legacy5/TEST-com.example.inazuma.service.MarketPostgresTest.xml` |
| `legacy6` | `MarketPostgresTest.concurrentBackfill` | `OK` | `preuves/historique-final/xml/legacy6/TEST-com.example.inazuma.service.MarketPostgresTest.xml` |
| `legacy7` | `MarketPostgresTest.privateObjectsAndIndependentRollbackGuards` | `OK` | `preuves/historique-final/xml/legacy7/TEST-com.example.inazuma.service.MarketPostgresTest.xml` |
| `legacy8` | `MarketPostgresTest.atomicFailures` | `OK` | `preuves/historique-final/xml/legacy8/TEST-com.example.inazuma.service.MarketPostgresTest.xml` |

## 6. Vérification après extraction neuve

Depuis une extraction neuve de `marche-12b-cloture-sources.zip`, exécuter `python -B verifier.py` avec `git` disponible. Le vérificateur contrôle :
1. L’inventaire SHA-256 complet (`inventaire.json`) et l’absence de tout secret, base, dépendance ou binaire compilé.
2. L’existence de chaque preuve référencée par `marche-12b-cloture-tests.csv`.
3. La concordance exacte cas par cas entre tous les fichiers `.xml`/`.tap` de l’archive et les lignes du CSV, ainsi que `totaux.json`.
4. L’état propre de chaque cluster jetable (`cleanup.json` et `verify.log`), l’identité SHA-256 du routeur livré et testé, les mesures Y04 avant/après et les invariants de la session locale (`learning`, `opening`, `historic`, `oldpack`).
5. `git apply --check cloture.patch`, l’application effective de `cloture.patch` sur une copie propre de `initial/`, et l’identité SHA-256 bit à bit de chacun des `5` fichiers obtenus avec `final/`.
