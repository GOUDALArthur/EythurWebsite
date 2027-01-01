# Inazuma TCG · Reprise ciblée du lot 12C — Recette avant/après, traces et campagnes

---

## 1. Reproduction avant correction vs validation après correction (Défauts 1 et 2)

Les régressions `R01a..R01c` (Défaut 1) et `R02a..R02c` (Défaut 2) ont été écrites et exécutées sur PostgreSQL `17.12` jetable **avant** toute modification du code produit (`before-fix-repro`, `6/6` échecs attendus), puis rejouées sur l’arbre final (`final-jvm`, `9/9` succès dans `MarketLot12cRepriseTest`, `169/169` JVM au total).

| Test | Résultat AVANT correction (`before-fix-repro`) | Résultat APRÈS correction (`final-jvm`) | Preuves ZIP |
|---|---|---|---|
| `R01a_cancelWithValidatedMixedOfferAndHttpAndReplay` | **ECHEC** (`3.828 s`) : HTTP `POST /trades/{id}/cancel` renvoie `409 {"code":"unavailable"}` au lieu de `200`. | **OK** (`1.466 s`) : HTTP `200`, rejeu idempotent `200`, `is_locked=f`, `sale_available_at IS NULL` pour `b`, `R=0, I=0, D=2` intact, délai vendeur `72 h` sur `a`, événements post-commit `cancelled` + `inventory`. | `preuves/before-fix-repro/xml/TEST-com.example.inazuma.service.MarketLot12cRepriseTest.xml` → `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cRepriseTest.xml` |
| `R01b_directPendingAcceptAndValidatedMixedAcceptWithCompetingMixedValidated` | **ECHEC** (`1.613 s`) : `MarketConflict: unavailable` lors de l’acceptation directe d’une `PENDING` en présence d’une concurrente mixte validée. | **OK** (`1.324 s`) : (1) acceptation directe `PENDING` + libération concurrente mixte (`2` joueurs + `71×2` imputés) ; (2) acceptation gagnante mixte `VALIDATED` + libération perdante mixte (`2` joueurs + `71×3` imputés sur tranche `2`) et perdante joueur + rejeu idempotent. | idem |
| `R01c_decisionExpirySweepWithMixedValidatedAndIndividualControlsAndRollbackAndIncoherence` | **ECHEC** (`3.367 s`) : `expected:<0> but was:<1>` (`sweep()` échoue sur `unavailable`, annonce non clôturée). | **OK** (`1.460 s`) : expiration décision via `sweep()` + rejeu `wake=false` ; `REJECT`/`WITHDRAW` individuels témoins ; échec SQL injecté en cours de libération → rollback complet puis réessai ; verrou joueur corrompu rejeté (`card_engaged`). | idem |
| `R02a_manualTradeAcceptOverflowPreservesCalendarOtherChoicesAndNormalExpiry` | **ECHEC** (`1.497 s`) : `Manual capacity overflow must NOT create a market_settlement_block`. | **OK** (`1.255 s`) : `capacity_exceeded`, `version` intacte, `0` blocage, `1` incident `MANUAL_TRADE_ACCEPT` tracé ; rejet puis expiration normale via `sweep()` ; second scénario où une concurrente validée gagne automatiquement à `end_at`. | idem |
| `R02b_manualDecisionTradeAndBelowReserveAuctionOverflowAndExplicitRetryAfterCorrection` | **ECHEC** (`1.686 s`) : `Manual trade decision overflow must NOT block market_settlement_block`. | **OK** (`1.269 s`) : échange privé `AWAITING_DECISION` → `capacity_exceeded` + incident tracé, `wake`/`sweep` ne rejoue jamais le choix rejeté avant ni après correction, nouvelle acceptation explicite réussit ; enchère sous réserve avant `decision_at` → `capacity_exceeded` + incident `MANUAL_AUCTION_ACCEPT`, expiration invendue normale à `decision_at` libérant les golds. | idem |
| `R02c_automaticTradeAndAuctionBlockedRecoveryAfterRestartAndRepeatedReadsNoLoop` | **ECHEC** (`2.563 s`) : `attemptCount=13` sur les deux annonces bloquées après 3 lectures répétées (tempête de 4 boucles dans `fresh()`). | **OK** (`1.354 s`) : échange automatique + enchère automatique bloqués (`attemptCount=1`, `offerId` renseigné sur échange, `null` sur enchère), 3e annonce réglée normalement ; 4 lectures répétées → `settlement_blocked` avec `attemptCount=1` stable ; redémarrage (`MarketDeadlines` neuf) sans boucle tout en réglant de nouvelles annonces ; `recoverBlocked` règle les deux de façon idempotente et retire les marqueurs. | idem |
| `R02d_migrationRepriseRollbackRaceAfterRollbackAndStaleMarkerNeverMasks` | *(Ajouté après delta SQL)* | **OK** (`2.105 s`) : backfill `20261230150000` sur blocage 12C existant, idempotence, RLS/grants `market_capacity_incident`, refus rollback `P0001` si blocage actif, retour local propre + réapplication ; course post-rollback (`beforeAutomaticBlockRecord`) recontrôlée sous verrou → `0` marqueur périmé ; marqueur périmé (version `0`) ne masque jamais l’échéance légitime. | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cRepriseTest.xml` |

---

## 2. Compléments de preuve (C13, C14, sonde 12C, 4 parcours de session 12B)

### 2.1 C13 — Barrières déterministes deux ordres (`R03`, `2.650 s`)
En plus du stress `race` conservé dans `MarketLot12cTest.C13`, `R03_C13_deterministicBarriersReverseMixedLotsAndBoosterCredit` impose les deux ordres déterministes (`adAB → adBA` puis `adBA → adAB`) via le verrou de graphe réel PostgreSQL `pg_advisory_xact_lock(20261225, 2)` :
- **Preuve d’attente effective :** observation SQL sur `pg_locks` (`NOT granted`) confirmant la file `observedWaiters = [1, 2]` avant `COMMIT` du verrou de barrière, en parallèle de l’ouverture booster `shop.openBooster(a, 1, opBoost)`.
- **Résultat dans les deux ordres :** `0` deadlock, `boosterFuture.get().success = true`, `1` reçu dans `booster_receipt`, stocks finaux exacts (`a`: `71 H=1`, `72 H=4 D=4` ; `b`: `72 H=1`, `71 H=4 D=4`), transferts joueurs `10,11 → b` et `30,31 → a`.

### 2.2 C14 — Distinction stricte entre transport réel et injection client
- **Preuve réelle HTTP + PostgreSQL 17.12 + `PostgresMarketRelay` SSE (`R04`, `2.010 s`) :**
  - Trois comptes : Alpha (vendeur), Beta (offrant mixte déconnecté SSE), Gamma (tiers connecté sans droits privés).
  - Pendant la coupure SSE de Beta : Alpha valide l’offre mixte de Beta sur `adVal` (réservant `71×1` → `F` passe de `2` à `1` → l’offre `PENDING` mixte `31 + 71×2` de Beta sur `adPrune` est physiquement supprimée en entier avec déverrouillage de `#31`), puis accepte `adVal`.
  - **Isolement du tiers Gamma :** zéro fuite de compteurs ou événements privés (`quantityObtained`, `quantityHeld`, `quantityBound`, `quantityConsumed`, `publishable`, `tradable`, `offer_validated`, `inventory.changed`, `notices.changed`) sur son flux SSE ; `403` sur `/api/inazuma/techniques/cards?userId=<Alpha>` ; zéro compteur personnel ou `nextAvailableAt` non nul sur `/techniques/cards` et `/catalog`.
  - **Convergence de Beta après reconnexion :** détail fermé `404`, favoris purgés de `adVal`, `MY_OFFERS` vide, stock privé exact (`71 H=1`, `73 H=1 P=0` avec `nextAvailableAt`), `/balance` & `/alerts` `200`, unique avis v2 lu et acquitté une seule fois.
- **Injection explicite dans la chaîne client réelle (`frontend/tests/marketRealtime12cReprise.test.mjs`, `1 608 ms`, Node 24) :**
  - Trames SSE **injectées** dans le `ReadableStream` de `useMarketRealtimeStore` + `useMarketStore` + `useMarketSignalStore` (vrais `createSseParser`, `EventDeduplicator`, stores Pinia) :
    1. Avis v2 mixte hors ligne `#901` → présenté dans le récapitulatif et acquitté **une seule fois** (`['901']`).
    2. Événement **dupliqué** (`id='evt-dup-1'` `toast` `offer_validated` émis deux fois) → `1` seul toast créé.
    3. Mise à jour vers version `6`, puis injection d’un événement de **version antérieure** (`id='evt-stale-3'`, `version='3' < '6'`) → la version reste `6` et le compteur `recheckCalls` n’augmente pas.
    4. Invalidations privées (`inventory.changed`, `balance.changed`, `alerts.changed`) + `ad.access_lost` + `resync` → incrément `inventoryVersion`, relectures autoritatives `balance`/`alerts`, disparition/neutralisation de l’annonce fermée.

### 2.3 Banc de session local complet (`final-session`, PG `17.12` `id=7725111780306287216`, `6/6` verts)
Tous les scripts exécutables (`session_reprise.py`, `SqlExec12c.java`, `probe12c.mjs`, `opening.mjs`, `oldpack.mjs`, `historic.mjs`) sont livrés sous `banc/` dans `marche-12c-reprise-sources.zip`.

| Parcours | Durée | Preuves vérifiées (navigateur Edge + Ktor + PG `17.12`) | Artefacts ZIP |
|---|---:|---|---|
| **`learning`** | `6 178 ms` | Perte de réponse simulée après commit sur `PUT technique-learnings` (carte `302` de Beta), rejeu auto même clé UUID (`calls[0] == calls[1]`), stock `2→1`, lié `1→0`, consommé `1`, jetons `2→0`, `403` sur tiers, DOM `x1`. | `preuves/final-session/learning.json`, `learning.png`, `learning.log` |
| **`check`** | `9 310 ms` | Marché 11B Edge (`alpha=2000`, `beta=777`), prévol CORS `200`/`403`, arrêt du relais PG (`oldPid != newPid`) + `relay_reconnected` + `resync`, coupure HTTP SSE + reconnexion. | `preuves/final-session/check.json`, `check.log` |
| **`opening`** | `8 092 ms` | Deux refus `403/403` (`expectedUserId` absent puis erroné, SQL inchangé) ; commit booster Alpha (`391c6961…`, `2000→2040`, `1` jeton, `1` reçu) avec réponse bloquée → bascule A→B (`beta`) puis `TypeError` → **zéro** retry et **zéro** débit Beta → retour B→A (`alpha`) + clic `Reprendre l’ouverture` → même UUID sans double effet → ouverture volontaire Beta (`2ce941e7…`, nouvelle clé, `777→817`, `1` jeton). | `preuves/final-session/opening.json`, `opening.png`, `opening.log` |
| **`oldpack`** | `7 410 ms` | Seconde ouverture volontaire Beta (`817→857`, `2` jetons) → réinjection clé historique Beta (`2ce941e7…`) dans `sessionStorage` → `Reprendre l’ouverture` → reçu historique `817` rejoué en animation → à la fermeture, relecture serveur affichant **`857`** et **`2`** jetons, SQL strictement inchangé. | `preuves/final-session/oldpack.json`, `oldpack.png`, `oldpack.log` |
| **`historic`** | `5 319 ms` | Second apprentissage volontaire Beta sur `302` (`2→0` jetons, `1→0` manuscrit, progression `0→1`, consommé `2`) → réinjection 1re clé historique dans `sessionStorage` → `Reprendre l’apprentissage en attente` → reçu renvoie `masteryProgress=0`, DOM conserve l’état autoritatif (progression `1`, `Aucun manuscrit possédé`), SQL inchangé. | `preuves/final-session/historic.json`, `historic.png`, `historic.log` |
| **`probe12c`** | `4 472 ms` | Sonde 12C réelle (`33` appels HTTP, `33` trames SSE Alpha, `32` trames SSE Beta, `0` compteur stock sur SSE) : clichés SQL `00_initial` → `01` vente enchère technique (`71×1`, `30` g, `auction_sale_technique`) → `02` échange technique pur (`71×2 ↔ 72×2`) → `03` échange mixte (`#401+71×2 ↔ #402+72×1`), filtres `family=PLAYER|TECHNIQUE` sans doublon, `3` avis v2 par compte. | `preuves/final-session/live-12c-proof.json`, `probe12c.log` |

---

## 3. Passages initiaux, intermédiaires et totaux des campagnes finales

### 3.1 Passages initiaux et intermédiaires conservés (strictement séparés)
| Passage | Résultat | Constat / cause racine corrigée |
|---|---|---|
| `before-fix-repro` | `0 / 6` (`MarketLot12cRepriseTest`) | Reproduction fidèle avant correction des défauts 1 (`R01a/b/c`) et 2 (`R02a/b/c`, dont `attemptCount=13`). |
| `interm-after-fix-targeted-2` | `21 / 24` (`3` échecs setup test) | `R02a` (plafond résiduel entre cas 1 et 2), `R02d` (`ad_trade` manquant sur ad `999`), `R04` (`nextAvailableAt: null` sérialisé en JSON). |
| `interm-after-fix-targeted-3` | `21 / 24` (`3` échecs) | `R02d` (`ROLLBACK` après `P0001`), `R04` (`quantityPublishable` au lieu de `quantityDelayed`), `C14` (attente trame `resync` dans `framesA`). |
| `interm-after-fix-targeted-4` | `24 / 24` | Validation ciblée verte (`9/9` reprise + `15/15` 12C). |
| `interm-node-1` | `25 / 26` (`1` échec `marketRealtime12cReprise`) | Nom d’export store `loadTab`/`currentTabMemory.slots` dans le nouveau test Node 24. |
| `interm-jvm-1` | `168 / 169` (`1` échec `TradeTest.t12ForeignLock`) | Détection d’une régression de code d’erreur (`unavailable` au lieu de `card_engaged` sur verrou corrompu dans `releaseValidations`) → corrigée dans `MarketCards.kt`. |
| `interm-session-1..7` & `interm-session-pre-final` | Mises au point des nouveaux scripts navigateur reconstruits (`opening`, `historic`, `oldpack`), puis rejeu final après la correction `t12ForeignLock`. | Archivés pour traçabilité intégrale. |

### 3.2 Campagnes finales séquentielles sur l’arbre final unique (100 % vertes)

| Campagne | Référence 12C | Résultat reprise final | Explication de l’écart |
|---|---:|---:|---|
| **JVM complet** (`final-jvm`, PG `17.12` `id=7725104682775532960`) | `160` (`20` XML) | **`169 / 169`** (`21` XML, `585 444 ms`) | `+9` tests `MarketLot12cRepriseTest` (`R01a..c`, `R02a..d`, `R03`, `R04`) ; `160/160` tests 12C/12B/11B inchangés et verts. |
| **Compilations Kotlin, fat JAR & garde relais** | `OK` | **`OK`** (`jarCount=1`, `market.conf` + `profile.conf`, relais manquant `exit=1`) | Identique. |
| **Méthodes historiques séparées** (`final-legacy`, PG `17.12` `id=7725107572991839312`) | `9` | **`9 / 9`** (`legacy0`..`legacy8`) | Identique. |
| **Tests Node 24** (`final-node-builds-sims`, Node `24.22.1`) | `118` (`19` TAP) | **`119 / 119`** (`20` TAP) | `+1` test `marketRealtime12cReprise.test.mjs` (injection client doublon + version périmée + resync + v2 ack). |
| **Builds frontend séparés** (copies propres, routeur intact) | `2` | **`2 / 2`** (`npm run build` `21 528 ms`, `vite build` `9 687 ms`) | Identique. |
| **Simulations navigateur Edge** | `4` | **`4 / 4`** (`market`, `auction`, `trade`, `realtime`) | Identique. |
| **Banc de session local** (`final-session`, PG `17.12` `id=7725111780306287216`) | `3` | **`6 / 6`** (`learning`, `check`, `opening`, `oldpack`, `historic`, `probe12c`) | `+3` parcours navigateur 12B (`opening`, `oldpack`, `historic`) complétant `learning`, `check` et `probe12c`. |
