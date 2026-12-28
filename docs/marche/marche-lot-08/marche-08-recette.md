# Marché des transferts · Lot 08 · Recette locale

**Date** — 26 décembre 2026 · **Révision de départ** — `HEAD cd406939319b1caf1dea9b3960ffd2f46c666ae0` avec état de travail du lot 07 préservé (empreinte de `git status --porcelain=v1 -uall | git hash-object --stdin` = `953cb5cbda73890bd7d0ed63b9cfdf0f3fce1745`).

---

## 1. Environnement, versions et isolation

- **Node 24.22.1 (session locale uniquement)** — Repris conformément à la révision 07 de `marche-architecture.md` :
  - `process.execPath` = `C:\Users\arthu\AppData\Local\JetBrains\IntelliJIdea2026.3\acp-agents\.runtimes\node\24.22.1\node.exe`
  - `process.version` = `v24.22.1`
  - `typeof require('node:module').registerHooks` = `function`
  - Injecté uniquement dans `$env:PATH` et `$env:MARKET_NODE_BIN` de la session PowerShell (processus enfants Gradle/Playwright compris).
- **Autres outils locaux vérifiés** — JDK `21.0.6` (Eclipse Adoptium), Gradle `8.14.9` (`--offline`), Vite `6.4.1`, `vue-tsc`, Chrome local via `playwright-core` hors ligne, PostgreSQL `17.12` (binaires locaux `@embedded-postgres/windows-x64`).
- **Sauvegarde hors dépôt avant édition** — `head-initial.txt`, `inventaire-initial.txt`, `empreinte-initiale.txt` et copie intégrale des sources touchées sauvegardés sous `%TEMP%\lot08\before`. Livraisons 00–07, diagnostics initiaux (`diagnostic-06.mjs`, `diagnostic-a06.mjs`, `diagnostic-a07.mjs`), `frontend/dist` et migrations historiques intacts.
- **PostgreSQL 17.12 jetable vérifié avant et après** — `initdb -U postgres -A trust -E UTF8 --locale=C`, `listen_addresses='127.0.0.1'`, `cluster_name='inazuma_market_disposable'`, ports locaux dédiés (`55911` pour `try1`/`try3`, `55912` pour `try2`, `55913` pour `verified`). Contrôle JDBC `Verify.java` (`postgresql-42.7.2.jar`) avant écriture puis après exécution : `PostgreSQL 17.12`, répertoire jetable, `cluster_name=inazuma_market_disposable`, `addr=127.0.0.1`, bases uniques `postgres,template0,template1`. Aucun accès Supabase ou Auth distant, aucun changement de schéma, aucun commit ni déploiement.

---

## 2. Référence initiale et A07 avant / après

### Rejeu de référence (avant toute modification du lot 08)

| Contrôle (`ref`) | Résultat |
|---|---|
| `node --test docs/marche/marche-lot-07/diagnostic-a06.mjs` | **3 OK / 0 KO / 0 IGNORÉ** |
| `node --test docs/marche/marche-lot-08/diagnostic-a07.mjs` | **2 OK / 1 KO / 0 IGNORÉ** (`normal` OK, `issue-inconnue` OK, `lecture-interrompue` **KO** : `La commande acquittée est à nouveau proposée au renvoi`) |
| `node --test docs/marche/marche-lot-06-reprise/diagnostic-06.mjs` | **3 OK / 0 KO / 1 IGNORÉ** (R2 ignoré par conception après branchement 06-reprise) |
| `node --test docs/marche/marche-lot-06-reprise/diagnostic-06-reprise.mjs` | **4 OK / 0 KO / 0 IGNORÉ** |
| `node --test frontend/tests/*.test.mjs` | **53 OK / 0 KO / 0 IGNORÉ** |

### A07 avant / après correction (sans modifier `diagnostic-a07.mjs`)

| Cas `diagnostic-a07.mjs` | Avant (`ref`) | Après (`verified`) |
|---|---|---|
| `normal` | OK (`3,37 ms`) | **OK** (`3,96 ms`) |
| `lecture-interrompue` (`getItem`/`removeItem` lèvent une erreur pendant l’accusé positif) | **KO** (`2,06 ms`, `returned.pending.value` réapparaît) | **OK** (`0,43 ms`, `returned.pending.value === undefined` et clé nettoyée dès retour de lisibilité) |
| `issue-inconnue` (perte réseau + reprise explicite identique) | OK (`1,09 ms`) | **OK** (`1,03 ms`) |

Portage durable dans `frontend/tests/marketMutation.test.mjs` (réponse positive sur `trades/45/offers/9/validate`, refus certain 409, erreur de vérification post-suppression, perte réseau, `operationId` plus récent préservé, fermeture/réouverture, nettoyage différé effectif en `sessionStorage`, isolation `A → B → A`) + preuve en navigateur Chrome réel (`trade.sim.browser.mjs`).

---

## 3. Commandes exécutées (passage final `verified`)

```powershell
# Session PowerShell locale Node 24.22.1
$node24Dir = 'C:\Users\arthu\AppData\Local\JetBrains\IntelliJIdea2026.3\acp-agents\.runtimes\node\24.22.1'
$env:PATH = "$node24Dir;$env:PATH"
$env:MARKET_NODE_BIN = "$node24Dir\node.exe"
$env:PLAYWRIGHT_CORE_PATH = 'C:\Users\arthu\AppData\Local\Temp\fusiontools\node_modules\playwright-core'
$env:NODE_PATH = 'C:\Users\arthu\AppData\Local\Temp\fusiontools\node_modules'

# Diagnostics externes et tests durables Node (JUnit XML UTF-8)
node --test --test-reporter=spec --test-reporter-destination=stdout --test-reporter=junit --test-reporter-destination="$vLogs\verified-diag-a06.xml" docs/marche/marche-lot-07/diagnostic-a06.mjs
node --test --test-reporter=spec --test-reporter-destination=stdout --test-reporter=junit --test-reporter-destination="$vLogs\verified-diag-a07.xml" docs/marche/marche-lot-08/diagnostic-a07.mjs
node --test --test-reporter=spec --test-reporter-destination=stdout --test-reporter=junit --test-reporter-destination="$vLogs\verified-diag-06.xml" docs/marche/marche-lot-06-reprise/diagnostic-06.mjs
node --test --test-reporter=spec --test-reporter-destination=stdout --test-reporter=junit --test-reporter-destination="$vLogs\verified-diag-06-reprise.xml" docs/marche/marche-lot-06-reprise/diagnostic-06-reprise.mjs
node --test --test-reporter=spec --test-reporter-destination=stdout --test-reporter=junit --test-reporter-destination="$vLogs\verified-node.xml" frontend/tests/*.test.mjs

# Build TypeScript + Vue hors dist/ (depuis frontend/)
npm.cmd run build -- --outDir "%TEMP%\lot08\build-verified"

# Parcours Chrome simulés (depuis frontend/)
node tests/trade.sim.browser.mjs
node tests/auction.sim.browser.mjs
node tests/market.browser.mjs
node --require "%TEMP%\reprise05\local.cjs" tests/fusion.browser.mjs

# Suite JVM complète (97 tests dont 3 Chrome intégrés) + :site-backend:compileKotlin (PG 17.12 sur 127.0.0.1:55913)
.\gradlew.bat --offline :inazuma-tcg:test --rerun :site-backend:compileKotlin
```

---

## 4. Intégration réelle, relectures déclenchées, simulations et volumes mesurés

### 4.1 Parcours intégrés Chrome → Ktor Netty → PostgreSQL 17.12 (`MarketNavigationTest.lot08TradeBrowser` + `trade.browser.mjs`)

Deux contextes Chrome distincts (`Seller Alpha` et `Offerer 1 Beta`) + deux comptes tiers pilotés en HTTP réel Ktor (`Offerer 2 Gamma` et `Observer Delta`), authentifiés par JWT synthétiques locaux sur les vraies routes `/api/inazuma/market/*` (référentiels statiques hors marché simulés, horloge de test sur le serveur embarqué, relectures explicites `window.__marketStoreRef.syncMarket()` déclenchées entre sessions avant le lot 09) :

1. **Parcours 1 (Échange 1 · Création → Édition → Validation → Acceptation)** :
   - Lot vendeur de 3 cartes (`100`, `101`, `102`, dont `100` en composition `5` avec `matches_played=7`, 2 techniques apprises et `is_favorite=true`) et souhaits (`qty=1`, `qty=2`).
   - `Beta` ouvre `Mes offres` avant de participer (`X16`), ouvre l’éditeur à droite (`0` appel `/selection` sur lot vide), ouvre le modèle `101` (3 exemplaires : `140` sous délai 24 h **disponible**, `141` ancien exemplaire d’`Alpha` marqué `⛔ Cet exemplaire ne peut pas être proposé dans cet échange.`, `142` verrouillé `🔒`), sélectionne `140` et confirme avec les deux lots côte à côte (`T01`–`T03`).
   - `Beta` édite son offre `PENDING` : présélection `140`, `myAnonymous=false` ; cocher l’anonymat seul maintient l’envoi désactivé ; ajout de `143` + anonymat accepté ; même `offer.id`, même `createdAt`, projection brute tiers `Delta` sans `Beta` ni `userCardId` (`T04`).
   - `Alpha` valide directement sans dialogue ; une perte réseau injectée **après** écriture Ktor déclenche un unique bandeau de rejeu sur `trades/1` nommé `Validation de l’offre #1`, puis rejeu strictement identique → passage en `VALIDATED`.
   - `Alpha` accepte avec confirmation des deux lots → fermeture propre sans faux avis (`T05`).
2. **Parcours 2 (Échange 2 · Décision à plusieurs offrants → 2 → 1 en attente → Auto-acceptation à `decision_at`)** :
   - `Beta` crée son offre via Chrome (en choisissant le modèle `103` où `102` nouvellement reçu d’`Alpha` est bloqué par antériorité et `144` est éligible), `Gamma` (`30`) et `Delta` (`40`) créent via HTTP réel Ktor.
   - `Alpha` valide `Beta` et `Gamma` (laissant `Delta` `PENDING`). Avance d’horloge à `end_at` (`+1800 s`) + `sweep()` : `Delta` est refusé et rejeté en `404`, l’annonce entre en `AWAITING_DECISION` (`T06`).
   - `Alpha` clique **Refuser** sur `Gamma` dans Chrome (direct, sans dialogue) : `Gamma` reçoit immédiatement `404`, l’annonce passe de 2 à 1 validée et **reste ouverte en attente en `AWAITING_DECISION`** sans acceptation immédiate (`T07`).
   - Avance d’horloge à `decision_at` (`+3600 s`) + `sweep()` : l’unique offre validée restante (`Beta`) est acceptée automatiquement.
3. **Contrôles SQL finaux vérifiés dans `lot08TradeBrowser`** :
   - `NOT EXISTS(SELECT FROM ad WHERE id IN (1, 2))` ; `SELECT count(*)=0 FROM auction_sale` ; soldes `gold`/`locked_gold` strictement inchangés (`a=5000`, `b=8000`, `c=6000`, `d=4000`, `locked_gold=0`).
   - Échange 1 : cartes `100,101,102` transférées à `b` (`NOT is_locked`, `NOT is_favorite`, `sale_available_at IS NOT NULL`, `matches_played=7`, 2 lignes `technique_learnt` conservées, `lineup_player` détaché et `lineup.is_valid=false` sur composition `5`, 2 propriétaires `a`/`b` dans `user_card_owner`) ; cartes `140,143` transférées à `a` (`NOT is_locked`, `NOT is_favorite`, `sale_available_at IS NOT NULL`).
   - Échange 2 : `103 → b` et `144 → a` avec délais des deux côtés ; cartes refusées `30` (`c`) et `40` (`d`) libérées sans nouveau délai (`sale_available_at IS NULL`).
   - Retour de la carte `100` vers son ancien propriétaire `a` sur un nouvel échange rejeté (`unavailable`).
   - Accès HTTP directs `GET trades/1` et `GET trades/2` rejetés en `404`.

### 4.2 Mesures d’appels et volumes `POST /trades/{id}/selection`

| Scénario mesuré | Nombre d’appels `POST T/selection` | Tailles (`cards`) et volumes observés |
|---|---|---|
| Ouverture éditeur en création (lot vide, `trade.browser.mjs`) | **0** | Aucun appel sur sélection vide |
| Ouverture modèle `101` (3 exemplaires dont 1 verrouillé écarté localement) | **1** | 2 cartes (`23 o` req / `97 o` rép) |
| Sélection de la carte `140` puis édition (`140` puis `[140, 143]`) | **4** | `1` carte (`17 o` / `77 o`), puis `1` carte (`17 o` / `77 o`), puis `1` carte unique `143` vérifiée avant ajout (`17 o` / `77 o`), puis lot exact `2` cartes (`23 o` / `77 o`) |
| Échange 2 · modèle `103` (2 cartes dont `102` incompatible) + lot exact `144` | **2** | 2 cartes (`23 o` / `97 o`) puis 1 carte (`17 o` / `77 o`) |
| Modèle très possédé · **20 exemplaires** (`trade.sim.browser.mjs`, modèle `104`) | **2 paquets** | `[16, 4]` (ni 20 appels unitaires, ni tout l’inventaire en une fois ; `previouslyRejected=true` du paquet de 16 ignoré pour la sélection finale) |

### 4.3 Simulations navigateur ciblées (séparées de l’intégration Ktor)

- `frontend/tests/trade.sim.browser.mjs` : 16 cartes vendeur/offres (`+13`), 3 grilles sans titre, 2 refus personnels en tête et jaune, maintien du repli manuel, infobulle 16 cartes clamped + bridge 240 ms / >380 ms + Échap par couche, abandon sans POST et zéro brouillon (brouillon 06 intact), 20 exemplaires découpés `[16, 4]`, IDs `> 2^53`, ensemble refusé réordonné, retrait annulé puis confirmé, 4 branches de concurrence X12 (dont priorité de la modale sur `closedNotice` et refus d’accepter une version modifiée), A07 en Chrome réel et contrôle mobile 375 px de la fiche d’enchère du 07 (`S00`–`S04`).
- Non-régression simulée : `auction.sim.browser.mjs` (Lot 07), `market.browser.mjs` (Lots 05–06), `fusion.browser.mjs` (Collection, Fusion, Transfert, LineupEditor).

---

## 5. Matrice de recette A07 et X01–X16

| Cas | Preuves vérifiées (tests, assertions et captures) | Statut |
|---|---|---|
| **A07** | `diagnostic-a07.mjs` (`2/3` avant → `3/3` après), `diagnostic-a06.mjs` (`3/3`), `marketMutation.test.mjs` (succès, refus 409, vérification post-retrait, clé plus récente, perte réseau, nettoyage différé, `A → B → A`, commande d’échange), `trade.sim.browser.mjs` (Chrome réel). | **OK** |
| **X01** | `lot08TradeBrowser` (`T02`/`T06` : 1 et 3 cartes, souhaits statiques quantités 1 et 2, annonce personnelle/active), `trade.sim.browser.mjs` (`S01` : 16 cartes triées par rareté/Full Art/Foil/Prismatique, zoom Collection), `localBrowser` (annonce programmée + pastille `x2` uniquement dans l’infobulle des souhaits). | **OK** |
| **X02** | `trade.test.mjs` + `trade.sim.browser.mjs` (`S01` : ordre strict `VALIDATED`/`REJECTED`/`PENDING` sans titre visible, 2 refus personnels en tête et jaune, auto-ouverture, repli manuel conservé après `syncMarket()`, aucune section `ACCEPTED`, zéro duplication). | **OK** |
| **X03** | `trade.sim.browser.mjs` (`S02`/`S04` : éventails 1/3/16 avec `+13`, clic aperçu n’ouvre aucune modale, bridge 240 ms / maintien >380 ms, Échap ferme l’infobulle avant la fiche, accès tactile explicite, défilement 16 cartes, bornage dans le viewport bureau et 375 px). | **OK** |
| **X04** | `trade.sim.browser.mjs` + `lot08TradeBrowser` (`T02` : éditeur à droite, bouton gauche `Annuler l'offre`, abandon sans POST métier, aucun brouillon d’offre en `sessionStorage`, brouillon `market.publish.v1.*` du 06 conservé, retour à la grille 3 pages). | **OK** |
| **X05** | `trade.test.mjs` + `lot08TradeBrowser` (`T01` : délai de revente autorisé en offre, verrouillé bloqué) + `trade.sim.browser.mjs` (exemplaire unique vérifié avant ajout, 5 exemplaires dont 1 éligible, 20 exemplaires découpés `[16, 4]`, plafond 16, IDs `> 2^53`, retrait au second clic). | **OK** |
| **X06** | `trade.test.mjs` + `lot08TradeBrowser` (`T01` + rejet retour carte `100` vers `a`) + `trade.sim.browser.mjs` (`⛔ Cet exemplaire ne peut pas être proposé dans cet échange.`, `compatible=false`, offre sans correspondance aux souhaits acceptée, zéro fuite d’identité) + `TradeTest.t06`/`t11`. | **OK** |
| **X07** | `trade.test.mjs` + `lot08TradeBrowser` (`T02`–`T04` : création confirmée, édition `PENDING`, `myAnonymous=false` repris, anonymat seul bloqué, remplacement + anonymat accepté, même `id` et `createdAt`, zéro fuite `Beta`/`userCardId` sur tiers `Delta`) + `TradeTest.a04`. | **OK** |
| **X08** | `trade.test.mjs` + `trade.sim.browser.mjs` (plusieurs ensembles refusés, rejet réordonné avec motif au survol/focus, `previouslyRejected` d’un paquet candidat ignoré) + `TradeTest.t05`. | **OK** |
| **X09** | `lot08TradeBrowser` (`T06` : validation directe sans confirmation, refus direct d’une validée sans fermer l’annonce active/décision) + `TradeTest.t04`/`t08`/`t09` (verrous et suppressions concurrentes intégrales non rétablies). | **OK** |
| **X10** | `trade.sim.browser.mjs` (retrait annulé puis confirmé) + `marketMutation.test.mjs` (refus individuel après démontage ne purge pas l’annonce active ; dernier refus en décision la purge à la relecture) + `TradeTest.t07`/`t08`. | **OK** |
| **X11** | `lot08TradeBrowser` (`T03`/`T05` : confirmation des deux lots, transfert atomique SQL, verrous, délais 72 h des deux côtés, `lineup` détaché/invalidé, `matches_played=7` et `technique_learnt` conservés, `is_favorite=false`, zéro `auction_sale`/gold, refus retour carte `100`) + `TradeTest.t08`/`t11`. | **OK** |
| **X12** | `trade.sim.browser.mjs` (`S03` : validation concurrente pendant édition → modale explicative → retour fiche ; fermeture 404 pendant édition → priorité sur `closedNotice` ; changement de version sans perte de droit → éditeur maintenu ; modification concurrente pendant confirmation d’acceptation → fermeture immédiate sans accepter de version différente) + `marketSync.test.mjs`. | **OK** |
| **X13** | `MarketNavigationTest.x13AndX14DecisionLifecycleAndCooldowns` + `lot08TradeBrowser` (`T06` : à `end_at`, 0 validée sans offre vs 0 avec offre refusée pour le délai vendeur, refus automatique des `PENDING`, perte d’accès `404` des non-validés, entrée en décision) + `TradeTest.t09`/`t10`. | **OK** |
| **X14** | `MarketNavigationTest.x13AndX14DecisionLifecycleAndCooldowns` + `lot08TradeBrowser` (`T06`/`T07` : 3 → 2 → 1 sans cession immédiate, acceptation automatique à `decision_at` si 1 reste, refus de toutes si 2+ restent, 0 avant échéance clôt immédiatement avec délai vendeur, perte d’accès immédiate après refus/retrait). | **OK** |
| **X15** | `marketMutation.test.mjs` + `trade.test.mjs` + `lot08TradeBrowser` (perte réseau après écriture Ktor + rejeu identique unique sur validation) + `trade.sim.browser.mjs` (unique bandeau de rejeu nommé, A07 en Chrome réel) + `TradeTest.t15`/`t16`. | **OK** |
| **X16** | `verified` complet : **97/97 JVM** (dont `localBrowser`, `lot07AuctionBrowser`, `lot08TradeBrowser`, `TradeTest` A04/T01–T16, `AuctionTest` E01–E15/R1–R3, `MarketNavigationTest` N01–N15/P11/P14–P15), **60/60 Node** (A06, A07, R1–R4, D1–D5, U03–U15, X02–X16), **13 OK / 1 IGNORÉ** diagnostics, **4/4 Chrome simulés** (dont `fusion.browser.mjs`), builds Kotlin & Vue OK, 24 PNG inspectés (dont `S00` fiche d’enchère 07 à 375 px). | **OK** |

---

## 6. Incidents intermédiaires, corrections visuelles et nettoyage

- **Incidents intermédiaires conservés dans `marche-08-tests.csv`** :
  - `ref` : échec attendu sur `diagnostic-a07.mjs` (`lecture-interrompue`) reproduisant A07.
  - `try1` :
    - `marketMutation.test.mjs` : le mock par défaut `recheckMarketAds` retournait `items: []`, simulant une annonce clôturée ; test étendu pour couvrir explicitement les deux cas (annonce active conservée + dernière offre clôturée).
    - `trade.sim.browser.mjs` : découpage d’URL simulée `endpoint.split('/')[5]` au lieu de `[6]` sur `/inazuma/market/trades/10/offers/{id}/...` (corrigé).
    - `lot08TradeBrowser` : sur l’échange 2, la carte `100` (modèle `101`) tout juste reçue d’`Alpha` lors de l’échange 1 était logiquement bloquée par antériorité, rendant toutes les copies du modèle `101` inéligibles ; sélection corrigée sur le modèle `103` (qui vérifie à la fois `102` incompatible et `144` éligible).
  - `try2` :
    - **Défaut réel corrigé (`MarketTradeOfferCard.vue`)** : `closeImmediate(true)` appelait `cardEl.value?.focus()` qui redéclenchait `@focusin="handleFocusIn"` et rouvrait immédiatement l’infobulle après `Escape` (corrigé via garde `suppressNextFocusOpen`) ; ajout d’un état partagé `activeOfferTooltipKey` afin qu’une seule infobulle d’offre reste ouverte à la fois ; remplacement de `bg-gray-900/98` (non défini par Tailwind v3 par défaut) par `bg-gray-950/95` pour un fond opaque et contrasté.
    - **Régression corrigée (`marketMutation.ts`)** : rétablissement du libellé exact `'Un exemplaire est devenu indisponible.'` attendu par `market.browser.mjs`.
    - **Adaptation test (`market.browser.mjs:1015`)** : ouverture explicite de l’icône des souhaits avant lecture de la pastille `x2`, alignée sur la présentation par infobulle du lot 08 (§3 / CDC §15).
- **Contrôle d’export CSV** — Généré directement depuis les XML JUnit UTF-8 (`Node 24 --test-reporter=junit` + Gradle JUnit XML) avec rapprochement automatique des compteurs, vérification de zéro doublon (`251` lignes, `0` doublon), conservation des accents UTF-8, séparation stricte `Diagnostic` / `Node` / `JVM` / `Chrome-simule` / `Build`, et comptage unique des 3 parcours Chrome intégrés dans `JVM`.
- **Nettoyage final** — Cluster PostgreSQL 17.12 jetable contrôlé (`dbs=postgres,template0,template1`) puis arrêté proprement (`pg_ctl -m fast -w stop`). Vérification TCP : `OPEN_TEST_PORTS=0` (aucun serveur résiduel sur `55911–55913`, `5491–5495`, `5488`). Les répertoires jetables de sauvegarde/build/journaux sous `%TEMP%\lot08` restent hors dépôt.
