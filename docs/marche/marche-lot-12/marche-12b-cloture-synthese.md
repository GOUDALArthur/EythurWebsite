# Inazuma TCG · Clôture ciblée du lot 12B — Synthèse

**Verdict global — Clôture 12B atteinte sur le périmètre local ; prêt pour revue avant décision 12C.** Tous les objectifs de clôture sont démontrés sur un même arbre final, sans contournement de routeur, sans affaiblissement d’assertion, sans changement de schéma ni de règles de transaction. Le lot 12C reste fermé.

## 1. État du dépôt et préservation

- **Révision de base :** `HEAD = 68dcb72787f17674e8d216d574a88f80eaeaf31a` (inchangée).
- **Index Git :** strictement inchangé (`16` suppressions indexées du module `frontend/src/modules/pcm/*`, aucune modification ajoutée à l’index, aucun commit, aucun reset).
- **État reçu relevé et sauvegardé hors dépôt :** `175` entrées `git status --short` (`16` `D ` indexées, `71` ` M` modifiées, `59` ` D` supprimées hors index, `29` `??` non suivies ; empreinte `git status --porcelain=v1 -uall` = `dd753ea928eeb5c2525a4aa168e9bd739a2bfcd9763f0406ec0c11289d26daf2`).
- **Éléments préservés à l’octet près (SHA-256 vérifiés avant et après) :**
  - Paramètres privés : `frontend/.env`, `frontend/.env.local.example`, `backend-root/site-backend/src/main/resources/application.conf`.
  - Artefacts existants : `frontend/dist/` (`66` fichiers, manifeste `da489d7be606579bc441fbcbf4045b021f861951cf0bcda8bb31d28383659bfc`), `backend-root/site-backend/build/libs/site-backend-all.jar` et `site-backend.jar`.
  - Correctifs de la reprise 12B conservés intacts : frontière de session et rejeu (`stockIntent.ts`, `authStore.ts`, `api.ts`, `boosterService.ts`, `userCardService.ts`, `BoosterRoutes.kt`), stock et fixture B03 (`TechniqueStockTest.kt`), P06 (`UserProfileInitializationTest.kt`, `profileInit.browser.mjs`), D01 (`MarketLot10dTest.kt`, `lot10dComplement.browser.mjs`).
- **Banc isolé et bases jetables :** exécution locale exclusivement sur clusters PostgreSQL `17.12` jetables (`cluster_name=inazuma_market_disposable`, `127.0.0.1:55432` et `127.0.0.1:55434`), contrôlés par `PgE2eHelper` (`setup` + `verify`) et détruits proprement en fin de passage (`cleanup.json` : `remaining=[]`, `removed=true`). Aucun accès distant, aucun déploiement, aucune donnée réelle modifiée.

## 2. Décisions et modifications livrées

Seuls **5 fichiers** ont été modifiés pour la clôture (hors les 4 livrables sous `docs/marche/marche-lot-12/`), documentés dans `cloture.patch` :

| Fichier | Nature | Décision et justification |
|---|---|---|
| `frontend/src/modules/inazuma-tcg/views/Market.vue` | Produit (mise en page) | Sortie du bandeau `data-testid="market-pending-refresh"` du flux documentaire vers un bandeau flottant discret hors flux (`fixed inset-x-3 top-3 z-[80]` sur largeur réduite `< 640 px`, `sm:bottom-6 sm:top-auto` centré sur bureau, enveloppe `pointer-events-none`, pilule interne `pointer-events-auto`, `z-[80]` sous les modales `z-[200]` et avis `z-[320]`). Élimine le décalage de `+62 px` sur bureau (`+94 px` à `375 px`) à l’apparition comme à la disparition sans laisser de vide permanent ni masquer les cartes. |
| `backend-root/inazuma-tcg/src/test/kotlin/inazuma/service/MarketLot10cTest.kt` | Fixture de test | Passage du modèle `104` (`Modele Cache 16e`) à `is_available=true` avec `rarity_id=1` (rareté minimale, strictement inférieure à `101`=5 et `102`=4, garantissant la position 16 hors éventail et la compatibilité avec `PlayerCardRepository.getAvailableCards()` / `PlayerCardDTO` non nullable sur ce serveur Ktor complet). Ajout du modèle distinct `110` (`Modele Indisponible`, `is_available=false`, `rarity_id=NULL`) pour le contrôle négatif d’exclusion. |
| `frontend/tests/lot10cC1C2.browser.mjs` | Test navigateur | Distinction explicite entre réouverture du `[role="listbox"]` et présence de l’option `Modele Cache 16e` ; vérification explicite que `m=104` reste absent de l’éventail 3 cartes d’annonce `4` ; ajout du contrôle négatif sur `Modele Indisponible` (`110`) ; alignement de l’étape anti-faux-positif sur les filtres actifs (`Montagne` + `Prismatique` → `['4']`, et `Gardien Legendaire` + `Prismatique` → vide, rejetant l’annonce `3` sans restaurer le filtre `Joueur` volontairement retiré par le développeur). |
| `backend-root/inazuma-tcg/src/test/kotlin/inazuma/service/MarketNavigationTest.kt` | Fixture de test | Passage du modèle `104` (`Modele Sans Rarete`, `rarity_id=NULL`, `can_be_full_art=false`) à `is_available=true` dans `navTest`, tandis que le modèle `103` (`Homonyme Libero`) reste `is_available=false` pour les contrôles négatifs. |
| `frontend/tests/market.browser.mjs` | Test navigateur | Ajout des contrôles négatifs garantissant l’exclusion du modèle indisponible `103` (`Homonyme Libero`) dans les deux sélecteurs : recherche marché (`MarketFilterBar`) et sélecteur de souhaits (`MarketWishEditor`) en mode intégré Ktor (`if (port)`) et en mode simulé (`else`). |

### Vérification du routeur et des liens de navigation

- `frontend/src/router/index.ts` (SHA-256 `30c11d0df9214bc30b476d0991f0ee0cb917deebaa1ad8644ed09c86be5850ba`) ne contenait déjà plus `pcmRoutes` dans l’état reçu (suppression effectuée par le développeur en copie de travail).
- `frontend/src/lib/components/MainHeader.vue` commente déjà le lien `/pcm/results` ; aucune référence active à `pcm` ne subsiste dans `frontend/src/`. Aucun fichier du module `pcm` n’a été restauré.
- Toutes les substitutions de routeur ont été absentes des scripts de clôture ; l’identité SHA-256 du routeur testé avec le fichier livré est vérifiée dans chaque exécution (`builds-initiaux`, `builds-finaux`, `router-nav`, `campagne-jvm`, `session-finale`).

### Contradiction documentée sur les modèles indisponibles (`isAvailable`)

- **Spécifications historiques du dépôt :** `docs/marche/marche-ide.md` (§12 L228 et §16 L333), `docs/marche/marche-lot-05/marche-05-recette.md` (L65) et `docs/marche/marche-lot-06/marche-06-publication.md` (L38) spécifiaient la recherche et les souhaits sur « tout le catalogue de cartes joueurs » / « catalogue complet », incluant `is_available=false`.
- **Contrat effectivement implanté par le développeur dans l’arbre reçu :** `marketStore.ts` expose `availableModels` (`model.isAvailable === true`), consommé par `MarketFilterBar.vue` et `MarketWishEditor.vue` (et testé côté simulé dans `market.browser.mjs` sur `Homonyme`). Parallèlement, le développeur a retiré le filtre `Joueur` (`playerIds`) de `MarketQueryRoutes.kt`, `MarketQueryService.kt` et `MarketFilterBar.vue`.
- **Décision de clôture :** conformément à la consigne, le filtrage `availableModels` existant est **conservé sans modification silencieuse du contrat** ; la contradiction avec les documents antérieurs est explicitement signalée ici et en recette pour arbitrage documentaire ultérieur.

## 3. Verdict par objectif

| Objectif | Verdict | Preuve principale (arbre final unique) |
|---|---|---|
| **1. Compilation du dépôt réel & routeur** | **Validé** | `npm run build` (`0`, `21 550 ms`) et `vite build` (`0`, `10 322 ms`) sur deux copies propres distinctes sans contournement, routeur SHA-256 identique (`30c11d0d…50ba`), `pcm_present=false`. Navigation réelle validée (`/` → `/inazuma/home` → `/inazuma/market` → `/inazuma/home`, `0` route PCM, `0` erreur page). |
| **2a. `MarketLot10cTest.c1AndC2`** | **Validé** | Reproduit en échec sur reçu (`C1_SEARCH_REOPEN_DEFECT`), puis **OK** en isolé (`27,27 s`) et en campagne complète (`16,48 s`) : 3 pages (`24→48→62`), recherche 16e carte (`104` hors éventail → `['4']`), réouverture distinguée du résultat, contrôle négatif `110` exclu, rejet faux positif `3`, tris et retour stable. |
| **2b. `MarketNavigationTest.localBrowser`** | **Validé** | Reproduit en échec sur reçu (`Modele Sans Rarete` absent), puis **OK** en isolé (`18,93 s`) et en campagne complète (`14,73 s`) : modèle `104` disponible sans rareté et non Full Art validé dans les souhaits (bouton Full Art absent), contrôles négatifs `103` exclu des deux sélecteurs. |
| **2c. `MarketRealtimeTest.lot09RealtimeDualInstanceBrowser`** | **Validé** | Reproduit en échec sur reçu (`scrollY` `3504→3566`, `+62 px`, `gridTopDoc` `597→659`), puis **OK** jusqu’au bout en isolé (`45,00 s`), sonde après (`57,10 s`) et campagne complète (`43,58 s`) : `deltaScrollY=0 px`, `deltaCard40Top=0 px`, `deltaDismissGridShift=0 px`, `docOverflow=0` en `1440×900` et `375×812`, toutes les étapes précédemment inaccessibles exécutées et assertions SQL finales vérifiées. |
| **3. Contrôles finaux sur arbre final** | **Validé** | JVM complète 12B **145/145** (dont 19 stock + B03, 9+ parcours navigateur JVM dont P06 et D01, compilations Kotlin et fat JAR + garde relais manquant), **9/9** méthodes historiques séparées sur PG 17.12, **116/116** Node 24 (`18` fichiers TAP), **4/4** simulations Edge, **4/4** parcours session locale 11B (`learning`, `opening`, `historic`, `oldpack`) + démarrage/arrêt propres. |
| **4. Quatre livrables et vérification après extraction neuve** | **Validé** | Synthèse, recette, CSV et ZIP vérifiés par `verifier.py` après extraction neuve (empreintes SHA-256, CSV↔XML/TAP, totaux, `git apply --check`, application du patch sur copie de l’arbre reçu et identité bit à bit). |

## 4. Limites et réserves

1. **Contradiction spécification / implémentation sur `isAvailable` et `playerIds` :** le cahier des charges historique (`marche-ide.md` §§12, 16) mentionne le catalogue complet (y compris indisponibles) et le filtre par joueur ; le code livré filtre `availableModels` et retire `playerIds`. Les documents de spécification devront être alignés si ce choix produit est définitif.
2. **Contrainte `PlayerCardRepository.getAvailableCards()` sur `rarity_id IS NULL` :** dans `CardEntities.kt` / `PlayerCardDTO.kt`, `PlayerCards.rarity` est non nullable ; une carte marquée `is_available=true` avec `rarity_id IS NULL` fait échouer `GET /api/inazuma/cards/players` (alors que `GET /api/inazuma/market/catalog` le tolère en SQL brut). En production, soit les cartes disponibles doivent toujours porter une rareté non nulle, soit `PlayerCardRepository.getAvailableCards()` / `PlayerCardDTO` devra tolérer `rarity_id IS NULL`.
3. **Sensibilité horaire sous saturation CPU parallèle :** lors d’un passage intermédiaire exécuté sous forte contention CPU parallèle (et sous PostgreSQL 19.0), `realtime.browser.mjs:1188` a observé deux lectures `/balance` au lieu d’une sur reconnexion `visibilitychange` (`144/145`) ; le passage final séquentiel sur PostgreSQL 17.12 donne `145/145` (et `lot09RealtimeDualInstanceBrowser` passe 3/3 fois sans contention).
4. **Réserves héritées inchangées (hors périmètre clôture 12B) :** déploiement coordonné client/serveur de `expectedUserId` sur `POST /boosters/{id}/open` ; prérequis distant du relais `LISTEN/NOTIFY` en mode session JDBC ; débordement `MainHeader.vue` (`+331 px` à `375 px`) hors module Marché ; lot 12C non engagé.
