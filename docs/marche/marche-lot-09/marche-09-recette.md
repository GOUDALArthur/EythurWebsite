# Marché des transferts · Lot 09 · Recette locale

**Date** — 27 décembre 2026 · **Révision de départ** — `HEAD cd406939319b1caf1dea9b3960ffd2f46c666ae0` avec état de travail réel des lots 07 et 08 préservé (empreinte `git status --porcelain=v1 -uall | git hash-object --stdin` = `ec13b36acfaffd3ea208b22e771e9368580f0b21`).

---

## 1. Environnement, versions et isolation

- **Node 24.22.1 (session et enfants uniquement)** :
  - `process.execPath` = `C:\Users\arthu\AppData\Local\JetBrains\IntelliJIdea2026.3\acp-agents\.runtimes\node\24.22.1\node.exe`
  - `process.version` = `v24.22.1`
  - `typeof require('node:module').registerHooks` = `function`
  - Injecté uniquement dans `$env:PATH` et `$env:MARKET_NODE_BIN` de la session courante.
- **Outillage local** — JDK `21.0.6` (Eclipse Adoptium), Gradle `8.14.9` (`--offline`), Vite `6.4.1`, `vue-tsc`, Chrome local via `playwright-core` hors ligne (`%TEMP%\fusiontools\node_modules\playwright-core`), PostgreSQL `17.12` (binaires locaux `@embedded-postgres/windows-x64` sous `%TEMP%\m04-9c2a76`).
- **Sauvegarde hors dépôt avant modification** — `head-initial.txt`, `inventaire-initial.txt`, `empreinte-initiale.txt` et copie de 30 fichiers ciblés sous `%TEMP%\lot09\before`. Travaux 00–08, diagnostics externes, `frontend/dist` et migrations historiques préservés intacts.
- **PostgreSQL 17.12 jetable vérifié avant et après écriture** — `initdb -U postgres -A trust -E UTF8 --locale=C`, `listen_addresses='127.0.0.1'`, `cluster_name='inazuma_market_disposable'`. Contrôle JDBC `VerifyPg.java` (`postgresql-42.7.2.jar`) avant et après chaque exécution (`ref` sur port `55921`, intermédiaires `try1`–`try7`, final `verified` sur port `55928`) :
  - `VERSION=PostgreSQL 17.12 on x86_64-windows, compiled by msvc-19.44.35229, 64-bit`
  - `CLUSTER=inazuma_market_disposable`, `ADDR=127.0.0.1`, `DATADIR=C:/Users/arthu/AppData/Local/Temp/lot09/pg-verified-55928/data`, `DBS=postgres,template0,template1`.
  - Aucun accès Supabase ou Auth distant, aucun changement de schéma ni migration, aucun commit ni déploiement.

---

## 2. Référence initiale (`ref`) et comparaison au passage final (`verified`)

| Contrôle | Référence (`ref`) | Passage final (`verified`) | Écart expliqué |
|---|---|---|---|
| `diagnostic-a06.mjs` | 3 OK / 0 KO / 0 IGNORÉ | **3 OK / 0 KO / 0 IGNORÉ** | Stable (A06 conservée). |
| `diagnostic-a07.mjs` | 3 OK / 0 KO / 0 IGNORÉ | **3 OK / 0 KO / 0 IGNORÉ** | Stable (A07 levée en 08, validée en revue externe). |
| `diagnostic-06.mjs` | 3 OK / 0 KO / 1 IGNORÉ | **3 OK / 0 KO / 1 IGNORÉ** | R2 ignoré par conception dans l’ancien diagnostic (remplacé par `diagnostic-06-reprise.mjs`). |
| `diagnostic-06-reprise.mjs` | 4 OK / 0 KO / 0 IGNORÉ | **4 OK / 0 KO / 0 IGNORÉ** | Stable (R1–R4). |
| `frontend/tests/*.test.mjs` | 60 OK / 0 KO / 0 IGNORÉ | **67 OK / 0 KO / 0 IGNORÉ** | +7 tests durables dans `realtime.test.mjs` (Y01, Y03, Y04, Y10, Y11, Y12, Y13, Y15). |
| `:inazuma-tcg:test` (PG 17.12) | 97 OK / 0 KO / 0 IGNORÉ | **103 OK / 0 KO / 0 IGNORÉ** | +6 tests dans `MarketRealtimeTest` dont le parcours intégré `lot09RealtimeDualInstanceBrowser` (4 parcours Chrome intégrés au total, comptés une seule fois dans la JVM). |
| Chrome simulés (hors JVM) | 4 OK / 0 KO | **5 OK / 0 KO** | +1 suite `realtime.sim.browser.mjs` (cas limites UI Y07/Y10/Y11/Y12/Y13) + 4 régressions 05–08. |
| Compilations & builds | OK | **3 OK / 0 KO** | `vue-tsc -b` (`4,775 s`), `vite build` hors `dist/` (`4,424 s`), `:site-backend:compileKotlin` (`14,350 s`). |

---

## 3. Commandes reproductibles (`verified`)

```powershell
# 1. Session locale Node 24.22.1 et Playwright hors ligne
$node24Dir = 'C:\Users\arthu\AppData\Local\JetBrains\IntelliJIdea2026.3\acp-agents\.runtimes\node\24.22.1'
$env:PATH = "$node24Dir;$env:PATH"
$env:MARKET_NODE_BIN = "$node24Dir\node.exe"
$env:PLAYWRIGHT_CORE_PATH = 'C:\Users\arthu\AppData\Local\Temp\fusiontools\node_modules\playwright-core'
$env:NODE_PATH = 'C:\Users\arthu\AppData\Local\Temp\fusiontools\node_modules'
$env:MARKET_BROWSER_FRONTEND = 'D:\DEV\JAVA\Perso\EythurWebsite\frontend'
$env:MARKET_LOT09_VISUALS_DIR = 'D:\DEV\JAVA\Perso\EythurWebsite\docs\marche\marche-lot-09\visuels-tmp'

# 2. Diagnostics externes et tests durables Node (JUnit XML UTF-8)
node --test --test-reporter=spec --test-reporter-destination=stdout --test-reporter=junit --test-reporter-destination="$vLogs\diag-a06.xml" docs/marche/marche-lot-07/diagnostic-a06.mjs
node --test --test-reporter=spec --test-reporter-destination=stdout --test-reporter=junit --test-reporter-destination="$vLogs\diag-a07.xml" docs/marche/marche-lot-08/diagnostic-a07.mjs
node --test --test-reporter=spec --test-reporter-destination=stdout --test-reporter=junit --test-reporter-destination="$vLogs\diag-06.xml" docs/marche/marche-lot-06-reprise/diagnostic-06.mjs
node --test --test-reporter=spec --test-reporter-destination=stdout --test-reporter=junit --test-reporter-destination="$vLogs\diag-06-reprise.xml" docs/marche/marche-lot-06-reprise/diagnostic-06-reprise.mjs
node --test --test-reporter=spec --test-reporter-destination=stdout --test-reporter=junit --test-reporter-destination="$vLogs\node-durable.xml" frontend/tests/*.test.mjs

# 3. Compilation TypeScript + Build Vite hors dist/ (depuis frontend/)
node node_modules/vue-tsc/bin/vue-tsc.js -b
node node_modules/vite/bin/vite.js build --outDir "%TEMP%\lot09\build-verified"

# 4. Parcours Chrome simulés (depuis frontend/, avec shim local.cjs)
node --require "%TEMP%\reprise05\local.cjs" tests/realtime.sim.browser.mjs
node --require "%TEMP%\reprise05\local.cjs" tests/trade.sim.browser.mjs
node --require "%TEMP%\reprise05\local.cjs" tests/auction.sim.browser.mjs
node --require "%TEMP%\reprise05\local.cjs" tests/market.browser.mjs
node --require "%TEMP%\reprise05\local.cjs" tests/fusion.browser.mjs

# 5. Suite JVM complète + :site-backend:compileKotlin sur PG 17.12 jetable (127.0.0.1:55928 vérifié avant/après)
$env:INAZUMA_TEST_PG_PORT = '55928'
.\gradlew.bat --offline :inazuma-tcg:test --rerun
.\gradlew.bat --offline :site-backend:compileKotlin --rerun
```

---

## 4. Matrice de recette Y01–Y16

| Cas | Nature de preuve | État initial & déclencheur | Résultat attendu & observé | Mesures & preuves | Limites |
|---|---|---|---|---|---|
| **Y01** | Réelle Ktor/PG (`MarketRealtimeTest.y01AuthUrlTokenRejectionExpiryAndIsolation`) + Réelle Chrome (`realtime.browser.mjs`) + Unitaire Node (`realtime.test.mjs`) | Sans JWT, jeton en query string (`?token=...`), JWT expirant à +1 s, changement de route (`Market → Collection → LineupEditor`), déconnexion, aller-retour `A → B → A`. | Rejet `401` sans JWT, rejet `400` jeton URL, coupure automatique à expiration JWT, 1 seule connexion SSE conservée sur les changements de route (`connectCount=1`), zéro boucle sur `401`/`403`, réponses tardives de `A` écartées après `A → B → A`, zéro fuite privée. | JVM `2,190 s` OK ; Node `154,64 ms` OK ; Chrome `connectCount === 1` vérifié avant/après navigation. | JWT synthétiques locaux (hors serveur Auth distant). |
| **Y02** | Réelle 2×Ktor + PG 17.12 (`MarketRealtimeTest.y02DualInstanceCommitRollbackReplayEchoAndPrivacy`) | Deux instances Ktor Netty isolées (`scopedBroker` distinct) sur le même PG 17.12 ; commit, rollback forcé, rejeu idempotent même `operationId`, passage en décision privée, écho `NOTIFY`. | 1 seul effet par destinataire malgré l’écho (`echoDedup > 0`), 0 trame sur rollback et sur rejeu idempotent, `ad.access_lost` vers tiers sans réserve/pseudo anonyme/UUID tiers, `ad.updated` maintenu pour habilités. | JVM `2,293 s` OK ; `lot09RealtimeDualInstanceBrowser` : `echoDedup=14` (`ktor-1`) et `5` (`ktor-2`), `relayReceived=29` sur chaque nœud. | Relais testé en session directe locale (pooler distant en mode transaction non testé). |
| **Y03** | Réelle Ktor/PG (`MarketRealtimeTest.y03RelayDropReconnectAndResync`) + Unitaire Node (`realtime.test.mjs`) | Coupure forcée de la connexion SQL `LISTEN` (`forceDropConnection()`), écriture pendant coupure, reconnexion relais, fragments UTF-8 multi-octets, trames multiples par morceau, CRLF, commentaires, doublons et versions inversées. | Reconnexion automatique du relais (`relayReconnects >= 1`), émission `resync (relay_reconnected)`, état final identique à PostgreSQL ; parseur UTF-8 et dédoublonneur borné 100 % conformes, versions obsolètes ignorées. | JVM `2,575 s` OK ; Node `2,11 ms` + `0,52 ms` OK. | Reconnexion réseau réelle WAN non testée. |
| **Y04** | Réelle Chrome→2×Ktor→PG (`lot09RealtimeDualInstanceBrowser`, `R07`) + Unitaire Node (`realtime.test.mjs`, `marketSync.test.mjs`) | Grille Marché sur Delta (Ktor #2) avec annonces actives et annonce programmée #5 ; disparition/clôture des annonces 1–4, ouverture programmée #5, rafale de prix/versions. | Encarts mis à jour en place sans saut, emplacements neutres (« Annonce retirée de cette liste ») conservés avec annonce #5 intacte, bandeau discret d’actualisation (« La liste a été mise à jour sur le serveur »), caches masqués purgés, favoris non poussés en direct, actualisation explicite rétablit la liste. | Captures `R07` bureau/mobile inspectées ; Node `122,64 ms` OK. | Pagination 3 pages filtrées vérifiée en Node (`marketSync.test.mjs` + `realtime.test.mjs`) et stabilité visuelle sur Chrome réel. |
| **Y05** | Réelle Chrome→2×Ktor→PG (`lot09RealtimeDualInstanceBrowser`, `R01`) | Alpha (Ktor #1) vendeur enchère #1 (`reserve=100`, `autoReject=false`), Beta (Ktor #2) enchérisseur, Gamma & Epsilon (Ktor #1) concurrents ; horloge à +1750 s puis +1770 s et +1795 s. | Beta mise 30 → Alpha voit 30 (`288 ms`) ; Gamma mise 35 anonyme → saisie intacte de Beta suit 37, prolongation #1 (+60 s), toast « Enchère dépassée » (`72 ms`), libération solde, zéro pseudo ; Beta personnalise à 38 par `+`, Epsilon mise 42 → saisie `38` préservée et bouton désactivé, prolongation #2 (+60 s), aucune soumission auto. | `R01` bureau/mobile inspectées ; latences `288 ms` et `72 ms` sans `syncMarket()`. | Horloge contrôlée sur serveur embarqué. |
| **Y06** | Réelle Chrome→2×Ktor→PG (`lot09RealtimeDualInstanceBrowser`, `R02`) + SQL | Enchère #1 sous réserve (`50 < 100`, `autoReject=false`) arrive à échéance (+1860 s + sweep) ; Delta tiers observe la grille ; Alpha décide d’accepter la vente sur Ktor #1. | Entrée en `AWAITING_DECISION` : Alpha voit les boutons de décision (`R02`), Delta perd immédiatement l’accès (`188 ms`, zéro donnée privée), Alpha accepte → Beta reçoit toast « Enchère remportée » (`115 ms`), solde/inventaire/composition Alpha (`lineup 6` détaché et invalidé) vérifiés en SQL, zéro lien mort ni doublon. | `R02` bureau/mobile ; latences `188 ms` et `115 ms` ; SQL vérifié (`auction_sale`, `user_card 100 → Beta`, `lineup 6 is_valid=false`). | Cas refus vendeur + rôle `AUCTION_UNSOLD` vérifiés dans `AuctionTest`, `y13AndY14` et `realtime.test.mjs`. |
| **Y07** | Réelle Chrome→2×Ktor→PG (`lot09RealtimeDualInstanceBrowser`) + Simulation Chrome (`realtime.sim.browser.mjs`, `S02`) + JVM (`TradeTest`) | Échange #2 avec offre `PENDING` de Beta (Ktor #2) et validation/refus/retrait ; en simulation `S02`, changement de disponibilité d’un exemplaire sélectionné via `inventory.changed` **sans** changement de version de l’annonce cible. | Mise à jour directe des états/offres ; en `S02`, confirmation active immédiatement neutralisée et sélection revalidée (`confirmCount === 0`, motif indisponible affiché) malgré version d’annonce inchangée ; retraits et `clearOthers` silencieux. | `S02` bureau/mobile inspectées ; `realtime.sim.browser.mjs` `6,71 s` OK ; `LineupService`/`DebugService` couvrent `clearOthers`/`fuse`/`removePlayer` silencieux. | Scénario d’indisponibilité d’exemplaire à version d’annonce constante démontré en simulation Chrome (`S02`), distingué du transport réel. |
| **Y08** | Réelle Chrome→2×Ktor→PG (`lot09RealtimeDualInstanceBrowser`, `R03`) | Beta (Ktor #2) ouvre l’éditeur sur son offre `PENDING` de l’échange #2 ; Alpha (Ktor #1) valide l’offre de Beta. | Éditeur et confirmation de Beta immédiatement fermés sans perdre les autres offres ni l’ancre, modale explicative de concurrence affichée + toast « Offre validée » (`342 ms`). | `R03` bureau/mobile inspectées ; latence inter-instances `342 ms`. | Refus individuel non terminal et préservation des replis vérifiés en sus dans `trade.sim.browser.mjs` et `trade.test.mjs`. |
| **Y09** | Réelle Chrome→2×Ktor→PG (`lot09RealtimeDualInstanceBrowser`) + JVM (`TradeTest`, `MarketNavigationTest.x13AndX14`) | Échange #2 avec 2 offres validées (Beta + Gamma) à `end_at` (+3600 s) → `AWAITING_DECISION` privée ; Gamma retire sa validée → passage à 1 validée (aucune cession immédiate) ; avancement à `decision_at` (+7200 s) → acceptation auto de Beta. | Delta perd accès immédiatement ; après retrait Gamma, échange attend `decision_at` ; à `decision_at`, transfert atomique vérifié en SQL (`card 101 → Beta`, `card 140 → Alpha`, `is_locked=false`), notification `TRADE_COMPLETED` persistée avant suppression de l’annonce. | Assertions SQL complètes dans `MarketRealtimeTest.kt` + `x13AndX14` + `TradeTest` (cas zéro validée clôture immédiate). | Horloge contrôlée pour les échéances. |
| **Y10** | Réelle Chrome→2×Ktor→PG (`R05`) + Simulation Chrome (`realtime.sim.browser.mjs`) + Unitaire Node (`realtime.test.mjs`, `market.test.mjs`) | Diodes vendeur et participant hors pagination et hors connexion (`Home.vue`), consultation du détail, seconde occurrence, deux appareils, `localStorage` levant `SecurityError` et changement de compte. | Diode Accueil allumée dès alerte ou avis en attente (`R05`), extinction locale uniquement après ouverture du détail (pas sur simple grille/sync), rallumage sur nouvelle occurrence, repli mémoire sans exception si `localStorage` indisponible (`0,34 ms`). | `R05` bureau/mobile ; `realtime.test.mjs` `0,34 ms` OK ; `realtime.sim.browser.mjs` OK. | Stockage indisponible exercé en Node et Chrome simulé. |
| **Y11** | Réelle Chrome→2×Ktor→PG (`lot09RealtimeDualInstanceBrowser`, `R04`) + Simulation Chrome (`realtime.sim.browser.mjs`, `S03`) + Unitaire Node (`realtime.test.mjs`) | Beta navigue sur `Collection` puis `LineupEditor` (`/inazuma/teambuilder/5`, `Equipe Beta`), saisit `Equipe Beta Modifiee` sans sauvegarder ; Alpha (Ktor #1) annule l’échange #3. En `S03`, 3 refus terminaux et 1 suppression silencieuse sur `Collection`. | Toast « Annonce annulée » reçu en `91 ms` sur `LineupEditor` sans changer de page et **sans écraser** `Equipe Beta Modifiee` (`R04`) ; zéro ligne `market_notification` créée pour l’annulation ; sur `Collection` (`S03`), refus regroupés en « 3 offres refusées », zéro toast sur suppression silencieuse ; aucun récapitulatif sur `Home` (`R05`). | `R04`, `R05`, `S03` bureau/mobile inspectées ; latence `91 ms` ; SQL confirme 0 notice d’annulation. | Groupement de 3 refus simultanés exercé en Node + Chrome simulé (`S03`). |
| **Y12** | Réelle Chrome→2×Ktor→PG (`lot09RealtimeDualInstanceBrowser`, `R05`, `R06`) + Simulation Chrome (`realtime.sim.browser.mjs`, `S01`) + Unitaire Node (`realtime.test.mjs`) | Beta se déconnecte pendant le règlement de l’échange #2 (annonce supprimée) puis ouvre deux appareils sur `Home` puis Device 1 ouvre `Market`. En `S01`, onglet masqué (`hidden`) + arrivée concurrente `903` pendant récapitulatif `[901, 902]`. | Sur `Home`, diode allumée et zéro récapitulatif (`R05`) ; à la première ouverture de `Market`, récapitulatif unique affichant « Échange réalisé » (`R06`) maintenu ouvert jusqu’au clic « Fermer » ; en `S01`, onglet caché n’acquitte pas et `903` reste non acquitté jusqu’à la présentation suivante. | `R05`, `R06`, `S01` bureau/mobile inspectées ; Node `186,68 ms` OK ; SQL confirme `market_notification` supprimé après rendu. | Interruption de rendu en onglet masqué exercée en Chrome simulé (`S01`) + Node. |
| **Y13** | Réelle Chrome→2×Ktor→PG (`lot09RealtimeDualInstanceBrowser`) + Réelle Ktor/PG (`y13AndY14`) + Simulation Chrome (`realtime.sim.browser.mjs`) + Unitaire Node (`realtime.test.mjs`) | Beta Device 1 (Ktor #2) et Beta Device 2 (Ktor #1) ; Device 1 ouvre Market et acquitte les IDs présentés ; test HTTP d’IDs étrangers mélangés et compte tiers ; test échec réseau de `POST /notices/ack` + reprise. | Acquittement Device 1 propage `notices.changed` + `alerts.changed` vers Ktor #1 et éteint la diode Accueil sur Device 2 en `589 ms` sans réapparition ; IDs étrangers/inconnus ignorés sans fuite (ligne tierce intacte en SQL) ; sur panne réseau, seul le sous-ensemble présenté est retenté. | JVM `1,638 s` OK ; latence croisée `589 ms` ; Node `186,68 ms` OK ; audit de `100` trames SSE brutes sans fuite. | Fenêtre de simultanéité (< ~300 ms avant commit du 1er ack) documentée dans l’architecture et la synthèse. |
| **Y14** | Réelle Ktor/PG (`MarketRealtimeTest.y13AndY14NoticesAckSecurityAndExactSevenDayExpiry`) | Avis daté à `T0` testé à `T0 + 7j − 1 s`, à la borne exacte `T0 + 7j`, puis à `T0 + 7j + 1 s` + purge arrière-plan `deadlines.sweep()` sans aucun client connecté. | Visible et diode active à `7j − 1 s` ; exclu dès la borne exacte `7j` en lecture `/notices` et dans `hasPendingNotices` de `/alerts` ; purgé physiquement en SQL par `sweep()` sans connexion cliente ; `is_locked = false` sur la carte concernée. | JVM `1,638 s` OK ; assertions SQL avant/après purge. | Horloge serveur injectée en test. |
| **Y15** | Réelle Ktor/PG (`MarketRealtimeTest.y15BurstSlowReaderIsolationAndCleanShutdown`) + Unitaire Node (`realtime.test.mjs`) | Rafale de 20 commits consécutifs avec un lecteur SSE rapide et un lecteur lent saturé (`queueCapacity=4`), suivi d’arrêt propre du serveur Ktor. | Lecteur rapide reçoit la rafale en `44 ms` sans blocage ; lecteur lent coalescé en `resync (buffer_overflow)` (`slowCoalesce=1`) ; `0` connexion SQL métier retenue (`hikariActive=0`) ; arrêt Ktor `< 3 s` et `activeSessions=0` ; aucune boucle au repos. | JVM `1,055 s` OK ; Node `122,64 ms` OK ; métriques dual-instance `hikariActive=0/3`. | Charge de production multi-milliers de clients hors portée du banc local. |
| **Y16** | Réelle + Simulation + Builds (`verified`) | Rejeu complet de toutes les suites 02–08, diagnostics A06/A07/06/06-reprise, Node, JVM/PG 17.12, 5 Chrome simulés, `vue-tsc`, `vite build` hors `dist/`, `:site-backend:compileKotlin`. | **100 % vert** : diagnostics 13 OK / 1 IGNORÉ motivé, Node 67/67, JVM 103/103, Chrome simulés 5/5, builds 3/3. | `marche-09-tests.csv` (`502` lignes, `0` doublon, rapproché des XML UTF-8). | Aucun contrôle distant. |

---

## 5. Parcours intégré réel Chrome → 2×Ktor Netty → PostgreSQL 17.12 (`lot09RealtimeDualInstanceBrowser`)

### Règle stricte de non-tricherie respectée

Sur l’intégralité de la fenêtre de preuve dans `frontend/tests/realtime.browser.mjs`, **aucun** appel à `syncMarket()`, **aucune** injection synthétique d’événement, **aucun** rechargement de page, **aucune** navigation de secours ni clic sur « Actualiser » n’est déclenché pour provoquer les propagations attendues. Les navigateurs ouvrent de vrais flux `fetch(..., { Accept: 'text/event-stream' })` vers deux instances Ktor Netty distinctes (`ktor-1` et `ktor-2`, brokers strictement isolés via `scopedBroker`, proxy Vite HTTP non bufférisé pour Chrome PNA), reliées exclusivement par PostgreSQL 17.12 `LISTEN`/`NOTIFY`.

### Chronologie mesurée (`commit → réception SSE → rendu DOM → acquittement`)

| Étape | Trajet réel | Durée totale mesurée (ms) | Preuve visuelle / SQL |
|---|---|---:|---|
| 1. `Y05-bid1-cross-instance` (mise 30) | Beta (`Ktor #2`) → PG `NOTIFY` → Alpha (`Ktor #1`) | **288 ms** | Prix 30 affiché sur Alpha sans rechargement |
| 2. `Y05-outbid-extension1-toast` (surenchère anonyme 35 + prolongation #1) | Gamma (`Ktor #1`) → PG `NOTIFY` → Beta (`Ktor #2`) | **72 ms** | Saisie intacte suit 37, toast « Enchère dépassée », puis saisie personnalisée `38` préservée face à 42 (`R01`) |
| 3. `Y06-private-decision-and-delta-purge` (passage en décision privée) | Sweep (`Ktor #1`) → PG `NOTIFY` → Alpha (`Ktor #1`) & Delta (`Ktor #2`) | **188 ms** | Décision vendeur sur Alpha (`R02`), purge immédiate chez Delta tiers |
| 4. `Y06-auction-won-live-toast` (acceptation vente enchère #1) | Alpha (`Ktor #1`) → PG `NOTIFY` → Beta (`Ktor #2`) | **115 ms** | Toast « Enchère remportée » en direct ; SQL : `user_card 100 → Beta`, `auction_sale` créée, `lineup 6` détaché (`is_valid=false`) |
| 5. `Y08-trade-edit-interrupted-cross-instance` (validation offre pendant édition) | Alpha (`Ktor #1`) → PG `NOTIFY` → Beta (`Ktor #2`) | **342 ms** | Éditeur fermé, modale de concurrence + toast « Offre validée » (`R03`) |
| 6. `Y11-cancel-toast-on-lineup-editor` (annulation volontaire échange #3) | Alpha (`Ktor #1`) → PG `NOTIFY` → Beta sur `LineupEditor` (`Ktor #2`) | **91 ms** | Toast « Annonce annulée » sur `LineupEditor`, saisie `Equipe Beta Modifiee` intacte (`R04`), `0` notice persistée |
| 7. `Y13-cross-device-ack-home-diode-off` (récapitulatif hors ligne + acquittement croisé) | Beta Device 1 (`Ktor #2`) `POST /notices/ack` → PG `NOTIFY` → Beta Device 2 (`Ktor #1`) | **589 ms** | Diode Accueil allumée (`R05`), récapitulatif unique à l’ouverture du Marché (`R06`), diode éteinte sur Device 2, ligne `market_notification` supprimée en SQL |

### Métriques serveur et réseau (`METRICS_JSON` & audit SSE)

- **`ktor-1`** : `activeSessions=2`, `dispatched=43`, `echoDedup=14`, `relayReceived=29`, `relayState=CONNECTED`, `relayReconnects=0`, `resyncEmit=0`, `slowCoalesce=0`, `hikariActive=0/3`.
- **`ktor-2`** : `activeSessions=2`, `dispatched=59`, `echoDedup=5`, `relayReceived=29`, `relayState=CONNECTED`, `relayReconnects=0`, `resyncEmit=0`, `slowCoalesce=0`, `hikariActive=0/3`.
- **Audit des 100 trames SSE observées** : `0` occurrence de pseudonyme anonyme, de prix de réserve, d’`autoReject` ou d’UUID tiers ; `0` erreur console et `0` erreur page sur les 4 contextes Chrome.

---

## 6. Simulations Chrome ciblées (séparées des preuves réseau réelles)

`frontend/tests/realtime.sim.browser.mjs` (`6,705 s`, 0 erreur console/page, 0 débordement à `1440×900` et `375×812`) couvre les cas limites d’interface difficilement reproductibles de façon déterministe en réseau réel :
- `S01` (Y12/Y13) : récapitulatif figé `[901, 902]` alors que `903` arrive en cours d’affichage, onglet masqué (`hidden`) qui n’acquitte pas, échec réseau sur `POST /notices/ack` suivi d’une reprise strictement limitée aux IDs présentés `[901, 902]`.
- `S02` (Y07) : événement `inventory.changed` rendant un exemplaire sélectionné indisponible **sans** changer la version de l’annonce cible → neutralisation immédiate de la confirmation et revalidation automatique.
- `S03` (Y11) : groupement des refus terminaux (« 3 offres refusées ») et silence absolu sur suppression automatique d’offre sur la page `Collection`, sans changement de page.

---

## 7. Incidents intermédiaires rencontrés et corrigés

1. **`try1` (`y02`) — Bug réel backend** : `removedAds` dans `MarketTransactions.kt` incluait `explicitAdRemoved` lors du passage `ACTIVE → AWAITING_DECISION`, supprimant `ad.updated` pour les participants habilités. Corrigé en distinguant suppression physique (`events.topic == "removed"`) et perte d’accès tiers (`ad.access_lost` avec `excludeRecipients = authorized`).
2. **`try1`–`try2` (Chrome PNA & proxy Vite)** : Chrome bloque les appels directs cross-port vers `127.0.0.1:<ktorPort>` (Private Network Access) et `req.on('close')` coupait les requêtes GET dans le proxy de test. Corrigé par un proxy streaming non bufférisé (`/ktor1/api`, `/ktor2/api`) nettoyant uniquement sur `res.on('close')`.
3. **`try1`–`try3` (`y13AndY14`)** : `keepaliveMs` à 5 s dépassait l’attente de 3 s sur expiration JWT (réglé à `300 ms` dans le test) et l’assertion globale `NOT EXISTS(is_locked)` comptait une carte verrouillée préexistante de `core.sql` (ciblé sur la carte `100` de l’enchère testée).
4. **`try3`–`try5` (`lot09RealtimeDualInstanceBrowser`)** : ajustement de l’horloge de test pour prouver deux prolongations distinctes à 60 s (`+1770 s` et `+1795 s`) et routage des référentiels `/recent` et `/appearances` (zéro erreur console atteint dès `try6`).
5. **Défauts UX/visuels détectés à l’inspection des captures `try6`** :
   - `R06` : l’écho `notices.changed` déclenché par l’acquittement de Device 1 vidait `recapNotices` et refermait le récapitulatif en ~120 ms → corrigé dans `marketRealtimeStore.ts` pour conserver les entrées de `presentedNoticeIds` jusqu’au clic « Fermer ».
   - `R01-mobile` & `S03-mobile` : les avis en haut à droite recouvraient l’en-tête/onglets à 375 px → ancrage bas d’écran mobile (`bottom-3 right-3 sm:bottom-auto sm:right-5 sm:top-5`) dans `MarketToastHost.vue`.
   - `R07` : durée de l’annonce programmée #5 portée à `180 m` afin qu’elle reste active sur la grille stable de Delta à côté des emplacements neutres.
6. **Régressions détectées sur suites 05–08 et `try7`** :
   - `trade.sim.browser.mjs` tentait une connexion SSE sur `VITE_API_BASE_URL` distant → garde fixture dans `apiStream.ts` (`403 stream_unavailable`) + arrêt propre `auth_stopped`.
   - `market.browser.mjs` attendait un `syncMarket` sur `online` lorsque SSE n’est pas connecté → repli conservé dans `Market.vue` dès que `realtimeStore.status !== 'connected'`.
   - `fusion.browser.mjs` (mock `api.ts` sans `ApiError`) → extraction du bus léger `marketSignalStore.ts` importé par les 5 vues hors marché.
   - `try7` (`LineupPostgresTest.lifecycle` et `R04`) : garde `refs.hasOffers` ajoutée dans `LineupService.fuse` et `DebugService.change` pour préserver la compatibilité avec le schéma pré-marché de `LineupPostgresTest`, et ajout du modèle `5000000001` (`core.sql`) dans `realtime.browser.mjs` pour charger la composition `Equipe Beta` réelle dans `LineupEditor` (`R04`).

---

## 8. Rapprochement CSV et nettoyage final

- **`marche-09-tests.csv`** généré directement depuis les rapports JUnit XML UTF-8 (`ref`, `try1`–`try7`, `verified`) et les durées mesurées : **502 lignes**, **0 doublon**, **0 double comptage** des 4 parcours Chrome intégrés dans la JVM (`verified` : 14 diagnostics dont 1 IGNORÉ motivé, 67 Node, 103 JVM, 5 Chrome simulés, 3 builds = **192 lignes**, 191 OK / 0 KO / 1 IGNORÉ).
- **Nettoyage** : tous les clusters PostgreSQL jetables (`55921`..`55928`) arrêtés par `pg_ctl -m fast -w stop` et répertoires temporaires supprimés ; répertoire temporaire `visuels-tmp` retiré après empaquetage dans `marche-09-visuels.zip` ; `frontend/dist` et migrations historiques vérifiés intacts ; zéro port de test résiduel en écoute.
