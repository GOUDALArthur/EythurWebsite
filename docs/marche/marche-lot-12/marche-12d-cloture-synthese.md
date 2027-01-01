# Inazuma TCG · Clôture locale du lot 12D · Synthèse

## 1. Périmètre, cadre et état de l’arbre

- **Référence Git reçue :** `HEAD 68dcb72787f17674e8d216d574a88f80eaeaf31a` (état reçu sauvegardé hors dépôt avant toute intervention ; index, travaux existants, suppressions, anciennes sorties, `.env`, configuration privée, `frontend/dist` et JAR intégralement préservés ; aucun `git commit`, `git add`, `git reset`, déploiement ni appel distant).
- **Manifeste des sources finales :** `manifeste-sources.json` dans [marche-12d-cloture-sources.zip](marche-12d-cloture-sources.zip) — empreinte SHA-256 unique **`9a6a71282a22ea1afdcaf3b63d3d4599ae7d8e2b0985f3635d6b909e7a01503f`**, consignée dans les métadonnées (`run_meta.json`) de chacune des 7 campagnes finales.
- **Modifications livrées (4 fichiers côté `frontend/` uniquement) :**
  1. `frontend/src/modules/inazuma-tcg/utils/techniqueLearning.ts` *(ajout)* — résolution pure de l’état vide du panneau d’apprentissage (`resolveLearningEmptyState`) avant filtrage sur les unités consommables, toutes éditions pertinentes confondues.
  2. `frontend/src/modules/inazuma-tcg/components/PlayerCardDetail.vue` *(modifié)* — conservation des cartes brutes avant filtrage pour choisir le message d’état vide exact, activation du retour à la ligne borné `wrap` sur la jauge dans `.learning-panel`, adaptation lisible des noms longs sans coupure ni police microscopique.
  3. `frontend/src/modules/inazuma-tcg/components/TechniqueLearntDisplay.vue` *(modifié)* — prop opt-in `wrap` (`false` par défaut) permettant le rendu multi-lignes borné dans le panneau d’apprentissage tout en préservant strictement le défilement horizontal contractuel dans `MarketAdDetailModal` et `UserCardRow`, plus repli de ligne sur l’infobulle pour les noms longs.
  4. `frontend/tests/market12d.test.mjs` *(modifié)* — ajout de 2 tests unitaires D03 (règles `resolveLearningEmptyState` + câblage `<script setup>` réel de `PlayerCardDetail.vue`), portant la suite Node de 126 à **128 tests** sans affaiblir aucune assertion existante.
- **Acquis préservés :** aucune modification de schéma SQL, de migration, de règle transactionnelle, de service Kotlin de production ni des acquis de la reprise 12D (`unavailableTechniques`, sélecteurs, quantités exactes, icônes corrigées, transactions 12C).
- **Environnement local vérifié :** banc 11B isolé, PostgreSQL `17.12` jetable neuf (`cluster_name = inazuma_market_disposable`, `127.0.0.1`, ports `55432`/`55434`, vérifié avant toute opération SQL par `PgE2eHelper` et `ClotureSql`), JDK `21.0.6`, Node `v24.22.1`, Microsoft Edge via `pw-edge-shim.cjs`, variables distantes neutralisées. Tous les processus et répertoires temporaires créés ont été nettoyés (`cleanup.json` : `remaining = []`, `removed = true`).

## 2. Décisions et corrections réalisées

### 2.1 D03 — Panneau d’apprentissage de `PlayerCardDetail`
- **Message d’état vide avant filtrage (`resolveLearningEmptyState`) :**
  - Avant correction (`avant_d03`), avec l’édition `#208` (`H=2, R=2`, `token=10`), le panneau affichait à tort « Aucun manuscrit possédé. » parce que le gabarit testait uniquement la liste filtrée `techniqueCardsForLearning.length === 0`.
  - Après correction, le choix s’effectue sur les données brutes du compte avant filtrage, toutes éditions pertinentes de la technique confondues :
    - `0` unité détenue (`none_owned`) → **« Aucun manuscrit possédé. »** (conservé).
    - Toutes les unités détenues réservées (`all_reserved`) → **« Tous vos manuscrits sont réservés sur le marché. »**.
    - État exact inconnu ou incomplet (`unknown`) → **« Aucun manuscrit utilisable pour le moment. »** (sans conclure à une absence de propriété).
  - Les traitements existants (chargement, erreur, niveau maximal, reprise d’intention ambiguë, unité liée non réservée utilisable via `quantityLearnable` sans double soustraction des réservations) sont intégralement conservés.
  - Libération temps réel prouvée depuis un second onglet (annulation d’une annonce réservant `#208`) : le panneau ouvert passe de « Tous vos manuscrits sont réservés sur le marché. » à `×1` sans rechargement.

### 2.2 D03 — Bornage géométrique de la jauge de progression (`TechniqueLearntDisplay`)
- **Cause racine :** dans la base de test (`core.sql`), `technique_mastery` définit `step_one = 50` et `step_two = 100`. `.progress-bars` (`display: flex; gap: 3px`) sans retour à la ligne produisait `397 px` (`413 px` avec le niveau) dans un panneau `.learning-panel` large de `186 px` à `1440×900` (`201,1 px` à `1920×1080`), provoquant un débordement mesuré de **`+244,0 px`** (`+224,0 px` dans la fiche joueur voisine) à `1440×900` et **`+228,9 px`** (`+208,9 px` dans la fiche voisine) à `1920×1080`.
- **Correction sans coupure ni altération des seuils :** ajout de la prop `wrap` sur `TechniqueLearntDisplay.vue` (activée sur `PlayerCardDetail.vue`) qui passe `.progress-bars` en `flex-wrap: wrap` dans un conteneur `w-full min-w-0` (`overflow-x: visible`). Les 50 et 100 segments restent tous visibles et fidèles aux seuils (`overflowRightPx = -20,0 px` à `1440×900`, `-19,1 px` à `1920×1080`, `intrudesNeighborPx = -40,0 px` / `-39,1 px`).
- **Usages partagés préservés :** la passe intermédiaire `jvm_pass1` a montré que `MarketLot10cTest.c3AndC4ReadabilityTooltipsKeyboardTouchAndHome` exige un défilement horizontal de la barre de 100 segments dans `MarketAdDetailModal`. En rendant `wrap` opt-in (`false` par défaut), `MarketAdDetailModal` et `UserCardRow` conservent leur contrat exact (`169/169` JVM sans aucun affaiblissement d’assertion).
- **Noms longs :** `fitTechniqueName` dans `PlayerCardDetail.vue` bascule vers un retour à la ligne propre (`0.8125rem`, `overflow-wrap: anywhere`) sous le plancher de `12 px` au lieu de réduire indéfiniment la police, et l’infobulle de `TechniqueLearntDisplay.vue` est bornée à `calc(100vw - 16px)`.

### 2.3 D05 — Échange intégralement technique réglé depuis l’interface
- Sur deux contextes navigateur Edge authentifiés distincts (`AlphaE2E` et `BetaE2E`), sans aucune action de marché par SQL ni appel direct :
  - `BetaE2E` publie depuis l’interface un échange purement technique (`#220 ×3`, `Éclair Solaire de Raimon · Raimon Origine`, `0` joueur).
  - `AlphaE2E` vérifie le refus UI de la même édition `#220` (« Déjà dans le lot adverse », bouton d’ajout désactivé), puis propose un lot purement technique composé d’une autre édition de la **même technique** (`#221 ×3`, `Éclair Solaire de Raimon · Aliea Édition`) et d’une seconde technique (`#222 ×2`, `Main Céleste Suprême`), compare les deux lots côte à côte et confirme.
  - `BetaE2E` compare les deux lots dans la modale d’acceptation et confirme le règlement depuis l’interface.
  - Toutes les vérifications SQL, HTTP et UI après règlement sont vertes : annonce fermée, quantités exactes, réservations à `0`, cumuls `quantity_obtained` et `obtained_at` cohérents, délai exact de **72 h** sur les quantités reçues (`#220 ×3` chez Alpha, `#221 ×3` et `#222 ×2` chez Beta), golds inchangés (`2000`/`777`, `locked_gold = 0`), zéro vente historisée (`auction_sale = 0`, `auction_sale_technique = 0`), zéro transfert joueur, avis **v2** (`payloadVersion = 2`, `models = []`) livrés et acquittés une unique fois chacun (`market_notification` vide après acquittement et rechargement), et convergence confirmée des deux vues `Collection → Techniques`.
- La sonde `probe12c_reprise.mjs` (confidentialité du catalogue et refus `403` entre 3 comptes) est conservée sous un intitulé explicite (`probe12c_confidentialite_403`) et strictement séparée du parcours de règlement UI.

### 2.4 Contrôle ciblé à `375×812`
- Après stabilisation complète des transitions CSS (`getAnimations()` + délai post-transition), le bouton de famille actif (`aria-pressed="true"`, fond `rgb(234, 179, 8)`) correspond exactement au contenu affiché (`Techniques` ↔ `Joueurs`) dans `MarketTradeOfferEditor` et `MarketPublish`. Aucun chantier mobile général n’a été ouvert.

## 3. Bilan des campagnes finales sur l’arbre figé (`9a6a7128…`)

Détail complet dans la [recette](marche-12d-cloture-recette.md) et le [registre CSV](marche-12d-cloture-tests.csv).

| Campagne finale | Manifeste SHA-256 | Résultat |
|---|---|---|
| `jvm_final` (`:site-backend:test`, `:inazuma-tcg:test`, fat JAR, contrôle négatif relais absent) | `9a6a7128…` | **169 / 169 OK**, 0 échec, 0 ignoré (21 XML) |
| `jvm_legacy_final` (9 cas historiques de retour arrière) | `9a6a7128…` | **9 / 9 OK**, 0 échec (2 XML) |
| `node_final` (21 suites Node 24) | `9a6a7128…` | **128 / 128 OK** (126 de référence + 2 nouveaux tests D03) |
| Builds frontend séparés (`npm run build` avec `vue-tsc`, puis `vite build`, hors `dist/`) | `9a6a7128…` | **2 / 2 OK** |
| Simulations navigateur Edge (`market`, `auction.sim`, `trade.sim`, `realtime.sim`) | `9a6a7128…` | **4 / 4 OK** |
| 6 parcours de banc (`learning`, `check`, `opening`, `historic`, `oldpack`, sonde `probe12c_confidentialite_403`) | `9a6a7128…` | **6 / 6 OK** |
| Recette réelle finale (`e2e_d01_d02_d03`, `e2e_d05_pure_tech_trade`, `e2e_d04_d05_regression`) | `9a6a7128…` | **3 / 3 OK** (D01–D05, D03 étendu, D05 pur technique UI, 375×812) |

## 4. Réserves maintenues

1. **Migration d’une ancienne base 12C déjà peuplée :** refus de certification intégralement maintenu. Les lignes historiques de `market_settlement_block` doivent être qualifiées manuellement par audit SQL et reprises via `recoverBlocked` sur copie avant toute migration d’une base peuplée (requête et protocole dans la [recette](marche-12d-cloture-recette.md)).
2. **Périmètre local :** exécution intégralement hors ligne sur PostgreSQL `17.12` jetable, GoTrue synthétique local (`AlphaE2E`, `BetaE2E`, `GammaE2E`), horloge et fixtures préparées localement. Aucune base distante ni session Supabase réelle n’a été interrogée.
3. **Mobile :** seul le contrôle ciblé de correspondance bouton de famille actif / contenu à `375×812` après stabilisation des transitions a été effectué ; le débordement préexistant du bandeau global `MainHeader` reste hors périmètre.
4. **Revue externe :** arrêt pour revue externe sans commit, ajout à l’index ni déploiement.
