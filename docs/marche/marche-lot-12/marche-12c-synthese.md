# Inazuma TCG · Lot 12C — Marché des cartes techniques et lots mixtes — Synthèse

**Verdict global — Lot 12C livré et validé sur banc local isolé ; prêt pour revue externe avant ouverture du lot 12D.** L’ensemble des exigences 12C (persistance des engagements et blocages de capacité, règles de stock et délais, contrats HTTP/SSE, lectures publiques et privées, recette C01 à C14 et non-régression complète 12B/11B) est prouvé sur un même arbre final, sans contournement, sans affaiblissement d’assertion et sans ouverture du lot 12D.

---

## 1. État du dépôt et préservation

- **Révision de base :** `HEAD = 68dcb72787f17674e8d216d574a88f80eaeaf31a` (strictement inchangée).
- **Index Git :** strictement inchangé (`git ls-files -s` SHA-256 = `99de0c4d89562b0ca2b12e2ff79d08693ad95f7d5cb206aade6f1ba5a2b73f4f`, `16` suppressions indexées `pcm/*`, aucun `git add`, aucun commit, aucun reset).
- **État reçu sauvegardé hors dépôt :** `258` entrées `git status --porcelain=v1 -uall` (`16` `D ` indexées, `72` ` M` modifiées, `59` ` D` supprimées hors index, `111` `??` non suivies ; empreinte `25f1f7aee3cedc92df71475b425e64c1e8945ca8b910ed91a5160e3ee562fd5d`).
- **Artefacts et fichiers sensibles préservés à l’octet près (SHA-256 vérifiés avant et après) :**
  - Paramètres privés : `frontend/.env`, `frontend/.env.local.example`, `backend-root/site-backend/src/main/resources/application.conf`.
  - Routeur livré : `frontend/src/router/index.ts` (`30c11d0df9214bc30b476d0991f0ee0cb917deebaa1ad8644ed09c86be5850ba`).
  - Artefacts de compilation du développeur : `frontend/dist/` (`66` fichiers, manifeste `cb95458b938ad5869efc690cd48185fb85a5a0150c6f393ddab1997a7da82672`), `backend-root/site-backend/build/libs/site-backend-all.jar` et `site-backend.jar`.
- **Environnement de validation :** PostgreSQL `17.12` jetable (`cluster_name=inazuma_market_disposable`, `127.0.0.1:55432` et `55434`, vérifié avant tout SQL et détruit en fin de passage avec `remaining=[]`, `removed=true`), JDK `21.0.6+7-LTS`, Node `24.22.1`, Edge local (Playwright). Variables distantes neutralisées ; aucun appel distant, aucun déploiement.

---

## 2. Décisions appliquées (324 à 339) et périmètre livré

Toutes les décisions 324 à 339 et le cadrage 12A/12B sont appliqués dans le marché existant (un seul marché, aucune authentification supplémentaire, aucune identité individuelle de carte technique, aucune réinitialisation de compteur déjà migré conformément à la décision 339) :

- **Stock & engagements (324–330, 336–339) :** réutilisation directe des structures 12B (`inventory_technique` avec `O/H/B/C`, `technique_delay`, `technique_allocation`, `to_sell_technique`, `to_form_technique`, `trade_wish_technique`, `auction_sale_technique`, reçus durables et garde de session) ; formules `H−R` (apprendre), `F=H−B−R` (proposer/valider), `P=F−(D−I)` (publier) ; réservation dès la création y compris programmée ; purge atomique des `PENDING` impossibles à chaque baisse de `F` sans jamais les convertir en refus ; consommation d’une liée (`B>0`) laissant `F` stable ; respect strict des priorités de prélèvement 12B (`expires_at DESC` pour imputations et sorties libres) ; délais de 72 h sur les seules quantités reçues au règlement, à l’instant commun de clôture serveur.
- **Lots, souhaits et anti-retour (331–335) :**
  - Enchère sur exactement `1` unité (joueur **ou** technique), jamais mixte ni ×2.
  - Échange et proposition de `1` à `16` unités toutes familles confondues (joueur seul, technique seul ou mixte) ; agrégation des répétitions d’une même édition technique, refus des doublons d’exemplaires joueur.
  - **Décision 331 :** interdiction du même modèle technique (`technique_card.id`) des deux côtés effectifs même si les quantités diffèrent ; deux éditions distinctes d’une même technique (`technique.id`) restent compatibles.
  - Souhaits facultatifs et indicatifs, au plus `16` clés distinctes toutes familles confondues, clés polymorphes préfixées par la famille (`PLAYER` vs `TECHNIQUE`), variantes joueur conservées via `mergeWishes`, quantités souhaitées sans coût de place (bornées jusqu’à `Long.MAX_VALUE`).
  - **Décision 332 :** détection `previously_rejected` comparant `(ids joueur triés, couples (techniqueCardId, quantity) agrégés triés)` indépendamment de l’ordre, du fractionnement et de l’anonymat, y compris lorsqu’une famille est vide, par auteur et par annonce ; empreinte d’idempotence conservant tous les paramètres significatifs et les anciennes requêtes joueur inchangées.
- **Dépassement de capacité tardif & transaction commune :** contrôle de capacité de réception (`O` et `H`) dès l’engagement puis au règlement dans une transaction physique commune sans `marketWrite` imbriqué, ordre de verrouillage strict 12A (incluant premières acquisitions concurrentes) ; table additive `market_settlement_block` isolant les dépassements tardifs après rollback atomique sans boucle de retraitement ni blocage des autres annonces, avec reprise idempotente après correction sur fixture.
- **Hors périmètre respecté :** aucun éditeur/sélecteur/visuel 12D, aucune récompense de collection versée, aucune estimation de prix, aucun `playerIds` ni modèle indisponible (`isAvailable=false`) réintroduit dans les sélecteurs, aucune activation hors banc local.

---

## 3. Changements par couche (37 fichiers : 33 modifiés, 4 ajoutés)

| Couche | Fichiers | Changements principaux |
|---|---|---|
| **Delta SQL & retour local** (`+2`) | `backend-root/inazuma-tcg/migrations/20261230120000_market_techniques_12c.sql`<br>`backend-root/inazuma-tcg/rollback/20261230120000_market_techniques_12c.sql` | Vérification des prérequis 12B, création de `market_settlement_block` (RLS activée, zéro droit `anon`/`authenticated`, CRUD `service_role`) et index `trade_offer_author_state` (`user_id, state_id, ad_id`). Retour local gardé par cluster jetable et refusé si un blocage actif existe. |
| **Persistance & stock technique** (`4`) | `InventoryTechniqueRepository.kt`, `TechniqueCardDTO.kt`, `TechniqueCardService.kt`, `InventoryTechniqueService.kt` | Ajout `getNextAvailableAt`, `credit(..., obtainedAt)`, `addDelay` sans modifier la signature de `InventoryQuantities` (compatibilité 12B). Purge des `technique_delay` + `technique_allocation` expirés sous verrou de stock. Purge des `PENDING` techniques sur baisse de `F` (`useCardDetailed` si `B==0`, `adjust` à la baisse, `bind`). `nextAvailableAt` privé sur `/cards/techniques` et absent en public. |
| **Moteur marché & transactions** (`11`) | `MarketTransactions.kt`, `MarketCards.kt`, `MarketDeadlines.kt`, `MarketNotifications.kt`, `AuctionService.kt`, `AuctionDetail.kt`, `TradeService.kt`, `TradeDetail.kt`, `MarketQueryService.kt`, `UserCardService.kt`, `DebugService.kt` | `CapacityOverflowException`, lots polymorphes (`TechniqueQty`, `Lot`), verrouillage multi-comptes/multi-familles ordonné 12A (`lockRoots` séparé de `changedRoots`), `prunePendingTechniques` avec `protectExpiry`, `checkOverlap` (D331), `repeated` sans produit cartésien (D332), `checkReceptionCapacity`, `market_settlement_block` + `recoverBlocked` + exclusion de `candidates()`, avis versionnés `payloadVersion: 2` (`items`, `givenItems`) tout en conservant le format v1 pour les avis joueur seuls, ventes `auction_sale_technique`, lectures `LEFT JOIN` sans `to_sell`, filtres publics `family`/`techniqueCardId`/`techniqueId`/`techniqueTypeIds` sur même carte compatible sans doublon, comptage par unités, `nextAvailableAt` dans `/inventory`, `clock` optionnel sur `UserCardService`/`DebugService`. |
| **Routes HTTP** (`4`) | `MarketHttp.kt`, `AuctionRoutes.kt`, `TradeRoutes.kt`, `MarketQueryRoutes.kt` | Liste blanche stricte des champs, parsing chaînes décimales positives `techniques` et `techniqueWishes`, préservation des requêtes joueur historiques et de leurs empreintes d’idempotence. |
| **Tests JVM & banc local** (`+1`, `5`) | `MarketLot12cTest.kt` *(ajouté)*, `MarketScenario.kt`, `MarketCoreTest.kt`, `MarketRestartRecoveryTest.kt`, `SiteBackendLocalBenchTest.kt`, `tools/market11b/PgE2eHelper.java` | Suite 12C complète (`15` tests : migration/rollback/rejeu + `C01` à `C14` + `B08`/`B09`/`B11`/`B12` sur engagements réels) et chargement de la migration delta `20261230120000_market_techniques_12c.sql` sur les 5 points d’amorçage locaux. |
| **Client minimal (types, services, stores, sync)** (`+1`, `9`) | `types/techniqueCard.ts`, `types/market.ts`, `services/marketService.ts`, `utils/market.ts`, `utils/marketRealtime.ts`, `stores/marketStore.ts`, `stores/marketRealtimeStore.ts`, `components/MarketAdDetailModal.vue`, `components/MarketRecapDialog.vue`, `frontend/tests/marketTechniques12c.test.mjs` *(ajouté)* | Types 12C (`MarketFamily`, `MarketTechniqueItem`, `MarketTechniqueWish`, `MarketNoticeItem`, `nextAvailableAt`), sérialisation des filtres et requêtes, résolution de noms techniques et formatage des avis v1/v2 avec séparation polymorphe des clés, 3 gardes null-safety `v-if="auctionData.card"` pour `vue-tsc` (aucun changement UX 12D), et 2 tests Node 24. |

---

## 4. Écarts vérifiés entre propositions 12A et code livré 12B / 12C

1. **Signature `InventoryQuantities` :** conservée strictement identique au 12B (`obtained, held, bound, consumed, reserved, delayed, allocated`) afin de préserver les assertions d’égalité des 19 tests `TechniqueStockTest`. `nextAvailableAt` est lu séparément via `InventoryTechniqueRepository.getNextAvailableAt`.
2. **Purge des échéances sous horloge contrôlée :** `technique_check()` SQL utilise `clock_timestamp()`. Pour concilier horloge contrôlée (C09/C10) et invariant SQL, `TechniqueStock` purge les lignes `technique_delay` et `technique_allocation` où `expires_at <= at` sous verrou de stock avant les calculs `D` et `I`, ce qui applique exactement la règle 12A (« ignorer simultanément tranche et imputation sans perdre `R` »).
3. **Delta SQL 12C minimal :** toutes les tables de lots et de stock existaient déjà en 12B (`to_sell_technique`, `to_form_technique`, `trade_wish_technique`, `auction_sale_technique`, `technique_delay`, `technique_allocation`). Seuls `market_settlement_block` (traçabilité et anti-boucle de dépassement tardif de capacité) et `trade_offer_author_state` (accélération de la recherche des `PENDING` par auteur) ont été ajoutés en delta 12C.
4. **Séparation `lockRoots` vs `changedRoots` :** découverte lors de la recette (passage `targeted-2` sur C06) : les annonces `PENDING` d’un auteur affecté par une baisse de `F` doivent être verrouillées dans l’ordre global (`lockRoots`), mais seules les annonces effectivement purgées doivent subir un incrément de version (`revise`), et non les offres `PENDING` survivantes.
5. **Compatibilité `isAvailable` et `playerIds` :** conforme au code livré 12B (`availableModels` et `availableTechniqueModels` filtrent `isAvailable === true` ; `playerIds` reste absent). Les souhaits continuent de valider l’existence du modèle en table (`player_card` / `technique_card`), préservant `TradeTest.t02`.

---

## 5. Verdict par objectif

| Objectif | Verdict | Preuve principale (arbre final unique) |
|---|---|---|
| **1. Cadre, préservation et banc isolé PG 17.12** | **Validé** | `HEAD`, index Git, `.env`, `application.conf`, `router/index.ts`, `frontend/dist/`, JARs inchangés (`preuves/etat.json`). Tous les clusters jetables PG 17.12 vérifiés et nettoyés (`remaining=[]`, `removed=true`). |
| **2. Données, delta SQL 12C, rollback et contrats HTTP** | **Validé** | `MarketLot12cTest.migration12cDeltaRollbackAndReplay` (base 12B peuplée, coupure simulée, idempotence, RLS, refus rollback si blocage actif, retour local propre, conservation 12B) + `C01`..`C04` + `MarketWishTest` (`1/1`). |
| **3. Transactions, stock, délais, courses et dépassement tardif** | **Validé** | `C05`..`C10`, `C13` + rejeu `B08`/`B09`/`B11`/`B12` sur vrais engagements marché + `19/19` `TechniqueStockTest` : barrières déterministes deux ordres, injection d’échec au dernier crédit, retry transitoire `40001`, détection et récupération idempotente de `market_settlement_block`. |
| **4. Dénouements, lectures, avis v1/v2 et SSE deux comptes** | **Validé** | `C11`, `C12`, `C14` + banc réel `final-session` (`live-12c-proof.json` : vente technique `30` golds, échange technique pur `71×2 ↔ 72×2`, échange mixte `401+71×2 ↔ 402+72×1`, filtres `family`, 33 appels HTTP, 33/32 trames SSE Alpha/Beta, coupure relais + resync + avis hors ligne). |
| **5. Non-régression complète et builds séparés** | **Validé** | **160/160** JVM (`20` XML, dont `145` base 12B + `15` 12C), **9/9** historiques séparées PG 17.12, **118/118** Node 24 (`19` TAP, dont `116` base + `2` 12C), `npm run build` (`0`, `18 362 ms`), `vite build` (`0`, `9 312 ms`), **4/4** simulations Edge, **3/3** étapes banc session (`learning`, `check`, `probe12c`) + fat JAR + garde relais manquant (`exit=1`). |
| **6. Cinq livrables et vérification après extraction neuve** | **Validé** | `synthese`, `contrats`, `recette`, `tests.csv` et `sources.zip` vérifiés par `verifier.py` après extraction neuve (empreintes SHA-256, liens CSV, totaux XML/TAP, `git apply --check`, application du patch sur copie de l’arbre reçu et identité bit à bit des 37 fichiers). |

---

## 6. Risques, limites et prérequis pour le lot 12D

### Risques et limites connus
1. **Arbitrage restant sur dépassement de capacité tardif :** en cas de dépassement tardif (`O + q > Int.MAX_VALUE`), le lot 12C garantit le rollback atomique, la préservation des engagements, la traçabilité durable (`market_settlement_block`), l’isolation des autres annonces et la reprise idempotente après correction manuelle/fixture. Aucun délai métier automatique ni annulation destructive n’a été inventé ; une décision produit/exploitation reste attendue si un outil d’administration ou une règle métier d’annulation est souhaitée à terme.
2. **Retour local après premières opérations mixtes :** le rollback SQL 12C (`rollback/20261230120000_market_techniques_12c.sql`) est sûr tant qu’aucun `market_settlement_block` actif n’existe, mais les données déjà écrites dans les tables 12B (`to_sell_technique`, `to_form_technique`, `trade_wish_technique`, `auction_sale_technique`, avis `payloadVersion: 2`) ne sont pas effacées par le rollback 12C et ne doivent pas être renvoyées vers un serveur 12B dépourvu de lecture mixte (détail en §2 de `marche-12c-contrats.md`).
3. **Écart de décompte des parcours de session par rapport à la clôture 12B :** la clôture 12B listait 4 scripts de session (`learning`, `opening`, `historic`, `oldpack`), alors que le dépôt reçu expose `tools/market11b/check.mjs` (`learning`, `check`, `smoke`). En 12C, `final-session` exécute `learning` + `check` + `probe12c` (qui inclut explicitement le contrôle `opening` `expectedUserId` 403/403/200/rejeu et les trois parcours marché 12C réels), tandis que `stockSession.test.mjs` (`18/18`) et `stockViews.test.mjs` (`10/10`) couvrent les protections client de frontière de session et de reçus historiques.
4. **Réserves héritées inchangées (hors périmètre 12C) :** déploiement coordonné `expectedUserId` sur `/boosters/{id}/open`, relais `LISTEN/NOTIFY` distant en mode session JDBC, `PlayerCardRepository.getAvailableCards()` sur `rarity_id IS NULL`, débordement mobile `MainHeader.vue` hors module Marché.

### Prérequis prêts pour le lot 12D (UI & parcours complets)
- Tous les contrats serveur sont en place et stabilisés : filtres `family`, `techniqueCardId`, `techniqueId`, `techniqueTypeIds`, pagination, tri `LOT_ASC`/`LOT_DESC` en unités, détail `technique` / `techniques` / `techniqueWishes`, `/catalog` (`techniqueModels`, `ownedTechniqueCardIds`, `discoveredTechniqueCardIds` sans compteurs privés), `/inventory` (`techniques` avec `O/H/B/C/R/D/I/F/P` et `nextAvailableAt`), avis `payloadVersion: 2`, et SSE privé/public.
- Les types TypeScript, services HTTP (`marketService.ts`), stores (`marketStore.ts`, `marketRealtimeStore.ts`) et utilitaires de synchronisation (`market.ts`, `marketRealtime.ts`) exposent déjà les données 12C : le lot 12D pourra bâtir directement les sélecteurs, éditeurs, filtres UI, badges et la recette D01–D05 sans modifier les contrats serveur.
