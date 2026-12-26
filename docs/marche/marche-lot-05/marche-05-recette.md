# Marché des transferts · Recette 05

26 décembre 2026 · HEAD `6423c04` avec modifications locales préexistantes conservées. [Fiche](marche-05-navigation.md) · [Synthèse](marche-05-synthese.md) · [Relevé par test](marche-05-tests.csv) · [Sources](marche-05-sources.zip) · [Visuels](marche-05-visuels.zip).

## 1. État initial, environnement et référence

- **Consignes lues** — `AGENTS.md` racine (seul fichier `AGENTS.md` du dépôt), [suivi](../marche-suivi.md), [cahier des charges](../marche-ide.md) §§4, 7–15, 19–20, [architecture](../marche-architecture.md) §§4–6, recettes [03](../marche-lot-03/marche-03-recette.md) et [04](../marche-lot-04/marche-04-recette.md), et composants locaux (`Home.vue`, `InazumaLayout.vue`, `Collection.vue`, `PlayerCardDetail.vue`, `Fusion.vue`, `PlayerCardSelector.vue`, `PlayerCardBasic.vue`, `PlayerCardFullArt.vue`, `LineupEditor.vue`).
- **État de travail initial relevé** — Sur `HEAD 6423c04` (« Un deuxième petit commit de routine »), l’arbre contenait 9 fichiers modifiés (`InazumaModule.kt`, `MarketHttp.kt`, `TradeRoutes.kt`, `TradeService.kt`, `TradeTest.kt`, `api.ts`, `PlayerCardBasic.vue`, `PlayerCardFullArt.vue`, `playerCard.ts`) et 6 fichiers non suivis (`MarketQueryRoutes.kt`, `MarketQueryService.kt`, `MarketNavigationTest.kt`, `marketService.ts`, `types/market.ts`, `utils/market.ts`). Toutes ces modifications préexistantes ont été préservées et complétées ; aucune suppression de fichier du dépôt.
- **Versions locales** — JDK Temurin `21.0.6+7`, Gradle `8.14.9` (`--offline`), PostgreSQL `17.12` (`@embedded-postgres/windows-x64` local en cache), Node `v22.11.0`, npm `11.21.1`, Vite `6.4.1`, `vue-tsc` `2.1.8`, Chrome local via `playwright-core` hors réseau (`--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1`).
- **Cluster PostgreSQL jetable vérifié** — `initdb -U postgres -A trust -E UTF8 --locale=C` sur répertoire neuf dédié, écoute `127.0.0.1` uniquement, port libre (`55745` pour référence/A04, `55746` pour `verified`), `cluster_name=inazuma_market_disposable`. Vérification explicite de `inet_server_addr()`, `cluster_name`, `data_directory` avant création des rôles synthétiques (`anon`, `authenticated`, `service_role bypassrls`, `market_inherited`). Aucun accès aux MCP Supabase distants ; empreintes SHA-256 des trois migrations historiques vérifiées identiques avant et après intervention :
  - `20261221_teambuilder.sql` : `4349E439C701252C2CD04C9A5063189583B5031C239674887C8808ED1509B90A`
  - `20261223112526_fusion.sql` : `7A6F8F417C1B200C2FBF302BC4AD4D98CC42B89932C379E7CE0A6FBE7F10C3D5`
  - `20261225154404_market.sql` : `B9413D31599FDB573819F565EF42DAFA689F7370C603A4CC81A5B81DE58D015F`

### Référence rejouée avant changements (`ref`)

Export propre de `HEAD 6423c04` dans un répertoire temporaire isolé puis exécution sur le cluster jetable :

```powershell
$env:INAZUMA_TEST_PG_PORT = '55745'
.\gradlew.bat --offline test :site-backend:compileKotlin --rerun-tasks
```

Résultat `ref` : **79/79** succès sur 7 suites (`AuctionTest` 21, `TradeTest` 21, `MarketCoreTest` 16, `MarketPostgresTest` 12, `LineupPostgresTest` 1, `LineupRulesTest` 4, `TechniqueTransferTest` 4), zéro échec/erreur/ignoré. Tests Node de référence : `node --experimental-strip-types --test frontend/tests/*.test.mjs` : **9/9** succès.

## 2. Correctif isolé A04 · Préserver l’anonymat à l’édition

### Reproduction avant correction (`a04_red`)

Exécution de `TradeTest.a04` sur le code non corrigé de `HEAD 6423c04` (`TradeRoutes.kt`, `MarketHttp.kt`, `TradeService.kt` inchangés) via Ktor Netty local et requêtes HTTP authentifiées :
- Création d’un échange public par `a` (`Alpha`) puis création d’une offre `PENDING` anonyme par `b` (`Beta`, `anonymous: true`, carte `21`).
- Envoi de `POST /api/inazuma/market/trades/1/offers/1/edit` avec `cards: ["22"]` et **champ `anonymous` omis**.
- **Observation avant correction (échec reproduit dans `a04_red`)** :
  - L’auteur `b` relit `myAnonymous: false` au lieu de `true`.
  - Le tiers `c` reçoit le JSON public exposant `"username":"Beta"` :
    `AssertionError: A04: omitting anonymous on an anonymous offer must preserve anonymity (thirdRaw={...,"offers":[{"id":"1","version":"2","state":"PENDING",...,"isMine":false,"username":"Beta",...}]}) expected:<true> but was:<false>`.

### Correction et contrat d’édition actualisé

- `MarketHttp.kt` : ajout de `JsonObject.optionalFlag(name: String): Boolean?` qui retourne `null` uniquement si la clé est absente, retourne le booléen JSON si présent, et rejette `null` JSON, chaînes, nombres ou tableaux par `400 invalid_request`.
- `TradeRoutes.kt` : sur `POST /api/inazuma/market/trades/{id}/offers/{offer}/edit`, lecture via `body.optionalFlag("anonymous")` ; sur `CREATE`, maintien de `body.flag("anonymous")` (défaut `false`, identifié).
- `TradeService.kt` : `TradeOffer` charge `is_anonymous` sous verrou ; lors de `EDIT`, `nextAnonymous = anonymous ?: offer.anonymous`. L’empreinte canonique porte `"anonymous": null` pour une conservation implicite et `"anonymous": false` / `true` pour un choix explicite. Les opérations hors `EDIT` conservent `"anonymous": false/true` à l’identique.
- **Compatibilité des clés encore valides** — Toutes les clés d’opération émises avant correctif pour `CREATE`, `WISHES`, `CANCEL`, `VALIDATE`, `REJECT`, `ACCEPT`, `WITHDRAW` ainsi que pour `EDIT` avec `anonymous` explicite (`true`/`false`) gardent exactement la même empreinte SHA-256. Seule une ancienne clé `EDIT` ayant omis `anonymous` (comportement défectueux) diverge en `409 command_conflict` au lieu d’altérer silencieusement la confidentialité.

### Preuve après correction (`a04_green` et `verified`)

`TradeTest.a04` (intégré HTTP + PostgreSQL) vérifie :
1. Omission de `anonymous` sur offre anonyme → `myAnonymous: true`, `username` absent du JSON tiers, `"Beta"` absent du flux brut, `b` absent des UUID transmis au résolveur de pseudonymes, `id` et `createdAt` conservés, `updatedAt` actualisé, `offer.version: 2`, `ad.version: 3`.
2. Rejeu de la même clé omise → `200 {"ok":true}` ; réemploi de cette clé avec `anonymous: false` explicite → `409 command_conflict`.
3. Rejet `400 invalid_request` pour `anonymous` valant `null`, `"true"`, `1`, `[]`.
4. Rejet `409 unchanged` pour changement de visibilité seul ou inversion de l’ordre des cartes seule.
5. Bascule explicite anonyme → identifié (`anonymous: false` + nouvelles cartes) : `myAnonymous: false`, `"username":"Beta"` visible au tiers, clé divergente sans champ rejetée `409 command_conflict`.
6. Omission sur offre identifiée → conserve `myAnonymous: false` et `"username":"Beta"`.
7. Bascule explicite identifié → anonyme (`anonymous: true` + nouvelle carte) → `myAnonymous: true`, `username` omis, zéro résolution de nom pour `b`.
8. Création sans `anonymous` → conserve le défaut identifié (`Gamma`).
9. Retrait de l’offre puis annulation de l’échange → rejeu ultérieur de la clé d’édition omise toujours `200 {"ok":true}` avant toute relecture d’offre, divergence toujours `409 command_conflict`.

## 3. Contrat HTTP et état client livrés (lot 05)

Préfixe `/api/inazuma/market`, authentification `auth-jwt`, acteur déduit du sujet UUID, `Cache-Control: private, no-store` sur toutes les réponses, chaînes décimales exactes pour tous les `bigint`.

| Méthode et chemin | Paramètres / Corps | Réponse et droits |
|---|---|---|
| `GET /balance` | — | `{ gold, lockedGold, availableGold, serverTime }` ; `409 missing_profile` si `user_data` absent ; `401` hors session. |
| `GET /catalog` | — | `{ models, expansions, ownedModelIds }`. Inclut tous les modèles `player_card`, y compris `is_available=false` et `rarity_id IS NULL`. |
| `GET /alerts` | — | `{ serverTime, sellerAdIds, participantEvents: [{ adId, keys }], hasPendingNotices }`. Agrégation hors pagination sur tout le périmètre accessible. Aucun acquittement d’avis. |
| `GET /ads` | `tab` (`MARKET`/`MY_ADS`/`MY_OFFERS`/`FAVORITES`), `sort` (`TIME_ASC`/`TIME_DESC`/`PRICE_ASC`/`PRICE_DESC`/`LOT_ASC`/`LOT_DESC`), `limit` (1..60, défaut 24), `cursor`, `anchor`, `neighbors` ; filtres publics (`type`, `minPrice`, `maxPrice`, `modelId`, `playerIds`, `teamIds`, `positionIds`, `elementIds`, `rarityIds`, `expansionIds`, `isFoil`, `isPrismatic`, `isFullArt`, `isUpgraded`, `isMaxed`, `ownership`) appliqués **uniquement** sur `MARKET`. | `{ serverTime, tab, sort, items, nextCursor, reconstructed }`. Chaque résumé porte `id`, `version`, `type`, `state`, `beginAt`, `endAt`, `decisionAt?`, `isMine`, `isFavorite`, `canFavorite`, `ineligibleByHistory`, `displayPrice?`, `hasWishes`, `wishes?`, `cardCount`, `previewCards` (≤3), `sellerActionRequired`, `participantAlertKeys`. Zéro pseudo, compteur de favoris, réserve, comptage d’offres/mises, techniques ou identifiant privé. |
| `POST /ads/{id}/favorite` | `{ operationId, favorite: boolean }` | `200 {"ok":true}` idempotent via `market_command`. Refus auto-favori `403 forbidden`, annonce inconnue ou décision inaccessible `404 missing_ad` (identiques), clé divergente `409 command_conflict`. N’incrémente pas `ad.version`. |
| `GET /auctions/{id}` & `GET /trades/{id}` | — | Détails typés existants réutilisés pour la modale en lecture seule. |

### État client, stockages et raccordements lots 06–09

- **Pinia (`stores/marketStore.ts`)** — Contexte isolé par `accountId` (surveillé dans `InazumaLayout.vue` et `Market.vue`), annulation immédiate des `AbortController` et purge totale de la mémoire privée à la déconnexion ou au changement de compte. Génération de requête anti-réponses obsolètes.
- **Stockages distincts** — `sessionStorage` (`inazuma.market.session.v1.<accountId>`) pour les filtres publics et le tri indépendant par onglet (durée de session navigateur). `localStorage` (`inazuma.market.reads.v1.<accountId>`) pour les clés d’événements participant effectivement rendus dans le détail (`ad:<id>:outbid:<myMaxBid>`, `ad:<id>:offer:<offerId>:<STATE>`, `ad:<id>:decision`).
- **Horloge et actualisation** — Synchronisation monotone (`performance.now() + serverTime`), un seul temporisateur partagé (zéro appel par seconde), resynchronisation aux bornes, sur `visibilitychange`, sur `online` et sur rafraîchissement manuel via `syncMarket()` (point d’entrée prêt pour le lot 09 SSE). Mises à jour en place sans saut de grille ; bannière discrète pour insertions/réordonnancements ; purge immédiate + emplacement neutre + fermeture unique de la modale sur perte d’accès (`404 missing_ad`).
- **Raccordements réservés** — Onglet `Publier une annonce` visible et désactivé (lot 06) ; slots nommés `#auction-actions` (lot 07) et `#trade-offers` (lot 08) dans `MarketAdDetailModal.vue` ; `syncMarket()` et `hasHomeDiode` prêts pour le flux SSE et le récapitulatif du lot 09.

## 4. Matrice de recette N01 à N15 (intégré vs simulé)

| ID | Preuve intégrée (PostgreSQL 17.12 + HTTP) | Preuve Node / Navigateur (Chrome simulé) & captures | Statut |
|---|---|---|---|
| N01 | `MarketNavigationTest.n01BalanceAndAuth` (401, 409 `missing_profile`, bigint `9007199254740999`/`9007199254740993`, `Cache-Control: private, no-store`). | `market.test.mjs` (format exact), `market.browser.mjs` (Home, route, 5 onglets dont Publier désactivé, solde exact, erreur + Réessayer, session absente, changement de compte). Captures `00-accueil-diode.png`, `01-grille-mixte-1440.png`. | Vérifié |
| N02 | `MarketNavigationTest.n02FourTabsMatrix` (4 onglets × programmée/active/décision/supprimée × vendeur/tiers/dépassé/tête/refusé/retiré/validé, déduplication multi-participations, retard du travailleur). | `market.browser.mjs` (`MY_ADS`, `MY_OFFERS`, `FAVORITES`). Captures `03-mes-annonces-diode.png`, `04-mes-offres-diode.png`, `05-favoris.png`. | Vérifié |
| N03 | `MarketNavigationTest.n03Favorites` (programmée/active/décision, auto-favori 403, rejeu & conflit, retrait répété, course favori vs annulation, `version` intacte, favori conservé en base mais masqué en perte de droits, parité 404, cascade). | `market.browser.mjs` (bascule favori isolée du clic détail, `FAVORITES`). Capture `05-favoris.png`. | Vérifié |
| N04 | `MarketNavigationTest.n04AndN05CatalogSearchAndSingleCopyFilters` (catalogue complet dont sans rareté `104`, absent `105`, homonymes `101`/`103`, souhait ignoré, filtres ignorés hors `MARKET`). | `market.test.mjs` (`buildMarketAdsQuery`), `market.browser.mjs` (recherche modèle sans rareté, absence des filtres publics sur onglets privés). Capture `02-recherche-filtres-1440.png`. | Vérifié |
| N05 | `MarketNavigationTest.n04AndN05CatalogSearchAndSingleCopyFilters` (`EXISTS` corrélé sur `to_sell`, 16e carte masquée retrouvée, faux positif Mark Foil + Axel Prismatique rejeté, poste secondaire, multi-équipes sans doublon, possession actuelle). | `market.browser.mjs` (panneau filtres cumulés). Capture `02-recherche-filtres-1440.png`. | Vérifié |
| N06 | `MarketNavigationTest.n06PricesAndSorting` (prix départ/courant, bornes inclusives, bornes invalides & échange+prix rejetés `400`, grand prix `9007199254740995`, 6 tris, égalités stables, échanges en dernier dans les 2 sens). | `market.test.mjs` (`validatePriceBounds`, `buildMarketAdsQuery`), `market.browser.mjs` (erreur `min > max`, bornes désactivées en Échanges). Capture `02-recherche-filtres-1440.png`. | Vérifié |
| N07 | `MarketNavigationTest.n07PaginationSnapshotAndSecurity` (instantané multi-pages, prix/ordre modifiés en cours de parcours, ajout, suppression, page centrale morte franchie, expiration + reconstruction par ancre et voisin, curseur d’un autre compte `403`). | `market.browser.mjs` (défilement progressif 3 pages, 36 annonces, déduplication, fin de liste). | Vérifié |
| N08 | `MarketNavigationTest.n07PaginationSnapshotAndSecurity` (reconstruction serveur par ancre et voisin). | `market.test.mjs` (`sessionStorage` vs `localStorage` et séparation comptes), `market.browser.mjs` (retour après 3 pages vers carte `30` avec scroll + focus restaurés, puis disparition d’ancre `31` → focus sur voisin, changement de compte). | Vérifié |
| N09 | `MarketNavigationTest.n09AndN11HttpSummaryAndAccessLoss` (ordre éventail rareté > Full Art > Foil > Prismatique, lot entier pour antériorité, zéro métadonnée exclue dans le JSON résumé). | `market.test.mjs` (`sortMarketCards`), `market.browser.mjs` (enchère, échange unitaire, lots 2/3/4/+1 et 16/+13, hauteurs identiques, zéro texte exclu visible, contraste diode sur jaune, mobile 375px). Captures `01-grille-mixte-1440.png`, `09-grille-mobile-375.png`. | Vérifié |
| N10 | `MarketNavigationTest.n09AndN11HttpSummaryAndAccessLoss` (détails typés accessibles y compris annonce grisée). | `market.browser.mjs` (clic carte, clic grisée, favori et souhaits isolés, modale floutée sans panneau coloré, 16e carte masquée inspectée avec techniques, Escape + restauration focus, mobile tactile). Captures `06-souhaits-infobulle.png`, `07-detail-enchere.png`, `08-detail-echange-16.png`. | Vérifié |
| N11 | `MarketNavigationTest.n09AndN11HttpSummaryAndAccessLoss` (ouverture programmée, prolongation 60s, décision privée des deux types : ayants droit maintenus, tiers 404). | `market.test.mjs` (horloge monotone + bornes), `market.browser.mjs` (décision maintenue en place pour ayant droit ; 404 ferme la fiche une seule fois, purge cache/DOM et place un emplacement neutre). | Vérifié |
| N12 | `MarketNavigationTest.n12AndN13DiodesAndNotices` (alerte vendeur hors page à 2 actions, dépassement puis re-dépassement, validation puis refus, évolution de carte sans nouvel événement). | `market.test.mjs` (extraction clés), `market.browser.mjs` (consultation vendeur n’éteint rien ; lecture détail participant éteint uniquement les clés rendues ; bump de version n’allume rien ; nouveau dépassement rallume). Captures `03-mes-annonces-diode.png`, `04-mes-offres-diode.png`. | Vérifié |
| N13 | `MarketNavigationTest.n12AndN13DiodesAndNotices` (avis durable allume l’accueil sans acquittement, expiration exacte à 7 jours, aucune alerte sur annonce interdite). | `market.test.mjs` (séparation comptes et appareils `localStorage`), `market.browser.mjs` (diode accueil active sans acquittement, séparation deux comptes). Capture `00-accueil-diode.png`. | Vérifié |
| N14 | `MarketNavigationTest.n14VolumeAndSqlPlans` (150 annonces dont lots de 16, mesures ci-dessous + `EXPLAIN ANALYZE` + plafonnement instantanés). | Chargement différé par page (3 pages), absence de requêtes de détail dans la grille, purge mémoire au changement de compte. | Vérifié |
| N15 | Passage complet `verified` : **89/89** serveur + `:site-backend:compileKotlin`, zéro ignoré. | Node **15/15**, `vue-tsc -b` + Vite build hors `dist/` réussi, `fusion.browser.mjs` réussi, `market.browser.mjs` réussi, zéro erreur console/page. | Vérifié |

## 5. Mesures N14 et plan SQL

Jeu synthétique `MarketNavigationTest.n14VolumeAndSqlPlans` : 150 annonces actives (75 enchères, 75 échanges dont 10 lots de 16 cartes, 300 exemplaires), instantanés plafonnés (`16` en test, `512` en production, TTL 5 min, max `10 000` ids par instantané).

| Opération mesurée | Temps (ms) | Taille JSON | Requêtes SQL | Observation |
|---|---:|---:|---:|---|
| 1re page (`limit=24`, création instantané) | 37,31 | 10 636 o | 5 (groupées) | 1 sélection ordonnée + 4 requêtes de lot (`headers`, `ROW_NUMBER ≤ 3`, `wishes`, `offers`). Zéro N+1. |
| Page suivante (`cursor`, `limit=24`) | 8,90 | 10 646 o | 4 (groupées) | Réutilisation directe de l’instantané en mémoire sans recalculer l’ordre complet. |
| Recherche cumulée (`player + team + foil + upgraded`, tri `PRICE_DESC`) | 27,23 | — | 5 (groupées) | 15 annonces correspondantes, `EXISTS` corrélé sur `to_sell`. |
| Alertes hors pagination (`GET /alerts`) | 13,09 | — | 4 (groupées) | Vendeur + enchères participant + échanges participant + `EXISTS` avis non expirés. |

Plan `EXPLAIN (ANALYZE, COSTS OFF, TIMING OFF)` capturé sur PostgreSQL 17.12 pour la recherche filtrée `player_id=2 AND is_foil` :
- `Planning Time: 0.823 ms` · `Execution Time: 0.868 ms`
- Utilise `Index Scan using to_sell_user_card_id_key on to_sell s`, `Index Scan using player_variant_pkey on player_variant pv` et `Index Only Scan using ad_end on ad a` avec `HashAggregate` sur `s.ad_id` (zéro doublon, zéro lecture par annonce).

## 6. Revue visuelle et corrections appliquées

Toutes les 10 captures de `marche-05-visuels.zip` ont été inspectées visuellement avant remise :
1. **Autocomplétion transparente** (`02-recherche-filtres-1440.png`) : `bg-gray-900/98` (non généré en Tailwind v3) remplacé par `bg-gray-950` opaque.
2. **Collision grand prix / décompte** (`01-grille-mixte-1440.png`, `04-mes-offres-diode.png`) : pied adaptatif de hauteur uniforme (`min-h-[64px]`) garantissant zéro collision sur `9 007 199 254 740 995` et hauteur strictement identique entre enchère unitaire et échange unitaire.
3. **Transition d’onglet lente** (`03`, `04`, `05`) : durée ramenée à `75ms` et synchronisation d’attente `aria-selected="true"`.
4. **Diode d’accueil** (`00-accueil-diode.png`) : décalée à l’intérieur de la bordure arrondie (`top: 1.5rem; right: 2.75rem`).
5. **Filtre joueurs homonymes** (`02-recherche-filtres-1440.png`) : ajout automatique de `(#id)` lorsque deux joueurs partagent le même nom.
6. **Superposition badges UP/MAX** (`01`, `08`) : `isolation: isolate` sur `MarketCardThumb` avec `z-[60]` interne et `:hover { z-index: 55 }` pour éviter toute coupure de badge et toute fuite sur un voisin survolé.

## 7. Commandes de non-régression et nettoyage

- Serveur (`verified`, cluster jetable `55746`) : `.\gradlew.bat --offline test :site-backend:compileKotlin --rerun-tasks` → **BUILD SUCCESSFUL**, 14 tâches, **89/89** tests XML comptés indépendamment, zéro échec/erreur/ignoré. Avertissements préexistants uniquement (`PositionDTO.kt:16` et dépréciation Gradle 9).
- Catalogue final du cluster vérifié : `postgres,template0,template1` uniquement ; arrêt confirmé (`pg_ctl stop`, `status` code 3) et suppression du répertoire jetable.
- Node : `node --experimental-strip-types --test frontend/tests/*.test.mjs` → **15/15** OK.
- Build frontend : `npm.cmd run build -- --outDir <dossier temporaire hors dist>` → **BUILD_EXIT=0**, `frontend/dist` intact.
- Navigateur Chrome (API simulée) : `node tests/market.browser.mjs` (**OK**, 10 captures, 0 erreur console/page) et `node --require <local.cjs> tests/fusion.browser.mjs` (**OK**, `Fusion browser checks passed`).

## 8. Limites

- Les parcours navigateur (`market.browser.mjs` et `fusion.browser.mjs`) simulent l’API dans Vite avec des réponses calées sur les JSON réels des tests HTTP Ktor/PostgreSQL ; l’intégration complète navigateur ↔ serveur réel avec Auth Supabase reste hors périmètre local.
- Aucun contrôle sur les bases distantes, aucun commit, aucun déploiement. Arrêt après restitution du lot 05.
