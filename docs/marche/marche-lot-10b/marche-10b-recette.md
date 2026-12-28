# Marché des transferts · Lot 10B · Robustesse et confidentialité · Rapport de recette

## 1. État initial, sauvegardes, préservation et environnement vérifié

- **Dépôt et révision :** `D:\DEV\JAVA\Perso\EythurWebsite`, `HEAD cd406939319b1caf1dea9b3960ffd2f46c666ae0`, arbre de travail reçu avec 201 entrées suivies/non suivies (`git status --porcelain=v1 -uall | git hash-object --stdin` = `f5b4b53de8839301858d3104370e0634ea52fdb0`). Aucun commit, reset, nettoyage global, accès distant (Supabase/Auth/MCP), déploiement ni modification des migrations historiques.
- **Préservation :** `frontend/dist`, `docs/marche/marche-lot-10/marche-10-couverture.csv`, les livraisons 00–10A (y compris les corrections `Home.vue` / `MarketAdDetailModal.vue` et les tests 10A) et `docs/marche/marche-architecture.md` sont préservés intacts. Aucun fichier de code produit (`src/main/**`, `frontend/src/**`) n’a été modifié.
- **Sauvegarde et empreintes :** sauvegarde hors dépôt créée avant intervention dans `%TEMP%\ey10b-bench\backup\state-initial.zip` (`34 427 188` octets) avec `git-status-initial.txt`, `git-diff-initial.patch` et `meta/initial.json` (`404` fichiers hachés SHA-256). Le patch exact depuis l’état reçu (`meta/lot10b.patch`) et les empreintes finales sur le même périmètre (`meta/final.json`) sont archivés dans `marche-10b-sources.zip`.
- **Banc local jetable vérifié :**
  - **JDK :** `OpenJDK 21.0.6+7-LTS` (Temurin).
  - **Node :** `v24.22.1` JetBrains (`C:\Users\arthu\AppData\Local\JetBrains\IntelliJIdea2026.3\acp-agents\.runtimes\node\24.22.1\node.exe`), `registerHooks=function`, hérité dans les processus enfants (`CHILD=v24.22.1`, `PATH` + `MARKET_NODE_BIN`, prouvé dans `reports/*/node-check.txt`).
  - **Navigateur :** Chrome local via `playwright-core` (`%TEMP%\fusiontools\node_modules\playwright-core`), résolution externe bloquée (`--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1 --no-proxy-server`).
  - **PostgreSQL :** `PostgreSQL 17.12` jetable (`@embedded-postgres/windows-x64`), cluster dédié `cluster_name=inazuma_market_disposable`, écoute exclusive `127.0.0.1:55942`, `DATADIR=C:/Users/arthu/AppData/Local/Temp/ey10b-bench/data`, identité vérifiée avant et après par `VerifyPg.java`.

### Commandes exécutées

```powershell
# B1 : référence 5x avant modification, preuve relais, contrôle unitaire ACK, répétition 5x post-correction, parcours V/E + 2 fautes contrôlées
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10b-bench\run-10b.ps1" -Phase b1-baseline -Mode test -TestFilter "*MarketRealtimeTest.y13AndY14NoticesAckSecurityAndExactSevenDayExpiry" -Repeat 5
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10b-bench\run-10b.ps1" -Phase b1-repro -Mode test -TestFilter "*MarketLot10bTest.b1ProvePreparationRelayRaceMechanism"
node --test frontend/tests/continuousAckCheck.test.mjs
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10b-bench\run-10b.ps1" -Phase b1-repeat -Mode test -TestFilter "*MarketRealtimeTest.y13AndY14NoticesAckSecurityAndExactSevenDayExpiry" -Repeat 5
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10b-bench\run-10b.ps1" -Phase b1-journeys -Mode test -TestFilter "*MarketContinuousJourneysTest*"
$env:MARKET_10B_FAULT_ACK='missing:A';  powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10b-bench\run-10b.ps1" -Phase b1-fault-missing -Mode test -TestFilter "*MarketContinuousJourneysTest.vContinuousAuctionJourney"
$env:MARKET_10B_FAULT_ACK='wrong_id:B'; powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10b-bench\run-10b.ps1" -Phase b1-fault-wrong-id -Mode test -TestFilter "*MarketContinuousJourneysTest.vContinuousAuctionJourney"

# B2 : redémarrage réel de processus OS JVM distincts
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10b-bench\run-10b.ps1" -Phase b2-restart-2 -Mode test -TestFilter "*MarketRestartRecoveryTest*"

# B3 & B4 : cas §9, atomicité Z09, confidentialité serveur/SSE, client late response et Chrome même contexte A -> B -> A
node --test frontend/tests/lot10bLateResponse.test.mjs
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10b-bench\run-10b.ps1" -Phase b3-b4-run-3 -Mode test -TestFilter "*MarketLot10bTest*"

# Passage final unique verified (toutes suites front + builds + toutes suites JVM 10A + 10B)
$env:MARKET_10B_FAULT_ACK=''
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10b-bench\run-10b.ps1" -Phase verified -Mode front
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10b-bench\run-10b.ps1" -Phase verified -Mode full-jvm -StrictHome375 1
```

## 2. Bloc B1 · Fiabilité des notifications (**Démontré**)

### 2.1 Analyse de `y13AndY14NoticesAckSecurityAndExactSevenDayExpiry` (ligne 643)

- **Origine relevée dans `marche-10a-sources.zip` (`verified-jvm-1`) :** `AssertionError` en ligne 643 de `MarketRealtimeTest.kt` (`device.received.none { notices.changed | alerts.changed }`) après l’exécution des ACK de répétition et expiré seul.
- **Constat sur l’existant (`b1-baseline` 5/5 OK, `b1-repro` KO instructif, puis `b1RelayOrderingAndAckEchoDeduplication` OK) :**
  - Dans `MarketRealtimeTest.kt`, la ligne 552 utilisait `MarketRealtimeDispatch.withBroker(inst.broker)` mais la préparation en ligne 620 (`marketWrite { notices.record(a, b) }`) omettait `withBroker`.
  - Sans `withBroker`, `marketWrite` émet un `pg_notify` (`notices.changed` avec `noticeIds=["<own>"]` et `alerts.changed`), mais n’appelle pas `inst.broker.publishLocal` : le `batchId` de préparation n’est donc pas inscrit dans `seenBatches` (`relay.receivedNotifyCount` incrémente de `+1` alors que `broker.echoDedupCount` reste inchangé `+0`, prouvé dans `b1RelayOrderingAndAckEchoDeduplication`). Sous charge JVM, ce `NOTIFY` non synchronisé peut être délivré par `PostgresMarketRelay` après `openSse` et `device.received.clear()`, déclenchant l’échec de la ligne 643.
  - À l’inverse, `MarketNotifications.acknowledge` (code serveur inchangé) n’émet `pg_notify` (`notices.changed` **sans** `noticeIds` + `alerts.changed`) que lorsque `DELETE ... WHERE created_at > ?` retourne au moins une ligne ; l’écho relais de l’ACK mixte est dédoublonné (`echoDedup +1`) et la répétition ainsi que l’ACK expiré seul n’émettent **0 `pg_notify`** et **0 événement SSE**.
- **Correction déterministe du test (`MarketRealtimeTest.kt`, exécution nouvelle) :** ouverture de `device` avant la préparation et séparation stricte en 4 phases indexées sans `received.clear()` ni pause allongée :
  - **Phase 1 · Préparation (`verified`) :** `prepBatchId=392dd098-e449-4861-94ee-a38f18bf184`, `own=105`, `foreign=104`, `expired=1`, `evNotice` contient `noticeIds=["105"]`, `relay=9`, `dedup=6`.
  - **Phase 2 · ACK mixte `[1, 105, 104]` :** `mixedBatchId=df7f3b11-be8f-4a8e-9aee-d9d1d874b108` (distinct), `evNotice` **sans** `noticeIds`, `relay=9→10`, `dedup=6→7`, SQL `count(*)=2` sur `(1, 104)` et `NOT EXISTS(id=105)`.
  - **Phase 3 · Répétition mixte :** `ok=true`, `relay=10` (inchangé), `events=[]`, SQL `(1, 104)` intact.
  - **Phase 4 · ACK expiré seul `[1]` :** `ok=true`, `relay=10` (inchangé), `events=[]`, `EXISTS(id=1)` et `liveId(A)=104`.
  - **Phase 5 · État SQL à 7 jours + 1 ms et purge sans client :** `EXISTS(TABLE market_notification)` avant purge, invisible sur `/notices` et `/alerts`, `activeSessionCount=0`, `deadlines.sweep()` → `NOT EXISTS(TABLE market_notification)` et carte `#100` déverrouillée.
- **Répétitions consignées :** `b1-baseline` 5/5 OK ; `b1-repeat` (5 initialisations indépendantes après correction) **5/5 OK** (`3,51 s`, `2,56 s`, `2,53 s`, `2,50 s`, `2,50 s`) ; `verified` en suite globale **OK**.
- **Limite explicite :** le XML `verified-jvm-1` du 10A ne journalisait pas `device.received`, rendant impossible la relecture rétroactive de la trame précise reçue lors de cet échec passé ; le mécanisme exact de course de préparation est néanmoins démontré et tout défaut serveur sur ACK/répétition/expiré est écarté.

### 2.2 Assertions d’acquittement dans `continuousAuction.browser.mjs` et `continuousTrade.browser.mjs`

- **Élimination de la course SQL/ACK (`MarketContinuousJourneysTest.kt`) :** table d’audit passive test-only `test_notice_audit` alimentée par déclencheur `AFTER INSERT ON market_notification` (capture atomique des IDs créés sans toucher au schéma de production ni ralentir la propagation SSE spontanée).
- **Assertion finale explicite (`frontend/tests/continuousAck.mjs#assertNoticeAckFlow`) :** vérifie pour chaque acteur attendu (A, B) l’ID et le type lus dans `GET /notices`, un `POST /notices/ack` `200 {"ok":true}` portant **cet identifiant exact**, la disparition de la ligne dans `market_notification` (vérifiée en JS et en Kotlin `verify("NOT EXISTS(TABLE market_notification)")`), et pour C : `0` ligne créée, `0` lecture non vide, `0` ACK, `0` trame SSE privée.
  - **Preuve `verified` V (`audit-V.json`) :** `A` lit `id=2` (`AUCTION_SOLD`, `amount=250`, `models=["101"]`), ACK `200 ["2"]`, disparu SQL ; `B` lit `id=1` (`AUCTION_WON`, `amount=250`, `models=["101"]`), ACK `200 ["1"]`, disparu SQL ; `C` = `0/0/0/0`.
  - **Preuve `verified` E (`audit-E.json`) :** `A` lit `id=1` (`TRADE_COMPLETED`, `given=["101","102"]`, `models=["103","104"]`), ACK `200 ["1"]`, disparu SQL ; `B` lit `id=2` (`TRADE_COMPLETED`, `given=["103","104"]`, `models=["101","102"]`, 0 fuite `Alpha`), ACK `200 ["2"]`, disparu SQL ; `C` = `0/0/0/0`.
- **Contrôles négatifs du banc (séparés du passage intégré réussi) :**
  1. Unitaire (`frontend/tests/continuousAckCheck.test.mjs`, **5/5 OK** en `b1-ack-unit` et `verified`) : vérifie l’échec explicite sur ACK manquant (A ou B), mauvais identifiant (`"999999"`), statut HTTP `500`, ligne persistante en SQL et fuite SSE vers C.
  2. Intégré sur Chrome réel (`b1-fault-missing` avec `MARKET_10B_FAULT_ACK=missing:A` → **KO** : `No successful POST /notices/ack with exact notice id=2 for actor A; observed status:503` ; `b1-fault-wrong-id` avec `MARKET_10B_FAULT_ACK=wrong_id:B` → **KO** : `No successful POST /notices/ack with exact notice id=1 for actor B; observed reqIds:["999999"]`).

## 3. Bloc B2 · Reprise après interruption du serveur (**Démontré**)

- **Test durable (exécution nouvelle) :** `MarketRestartRecoveryTest.b2RealProcessRestartRecoveryAcrossAllDeadlines` + exécutable dédié `MarketRestartProcessMain.kt`.
- **Mécanisme de démarrage et de réveil identifié :** `InazumaModule.kt:128` lance `val worker = deadlines.start(this)` (`MarketDeadlines.kt:168`) dans un coroutine `Dispatchers.IO` qui appelle `sweep()` **immédiatement au démarrage** (avant le premier `delay(rules.interval)` de `1 000 ms` issu de `market.conf`), puis `candidates()` et `wake(id)` qui boucle tant que `root.due <= root.effectiveAt` (jusqu’à 3 transitions avant en une transaction atomique).
- **Chronologie vérifiée (`reports/verified/b2-restart/b2-restart-proof.json`) :**
  1. **Processus 1 (`PID 34732`, port `62004`, horloge `17:30:00Z` → `18:05:00Z`)** connecté à `datname=market_test_f52328f4e7284324b0d969f9c07d0e0d`, `addr=127.0.0.1/32`, `port=55942`, `cluster=inazuma_market_disposable`, `user=service_role`. Préparation exclusivement via les routes HTTP métier (0 réécriture SQL d’états terminaux), 5 annonces sur exemplaires distincts + témoin C (`#30`, `6 000`, compo `#7`) :
     - **Ad 1 (Enchère `#100`, réserve `50`, `60 m`) :** `end_at=18:30:00Z`, mise `B=60` (≥ réserve) — `ACTIVE` avant arrêt.
     - **Ad 2 (Enchère `#101`, réserve `100`, `autoReject=false`, `30 m`) :** `end_at=18:00:00Z`, `decision_at=18:30:00Z`, mise `B=40` — **déjà `AWAITING_DECISION`** avant arrêt (basculée par le worker autonome à `18:05:00Z`).
     - **Ad 3 (Enchère `#102`, réserve `100`, `autoReject=false`, `60 m`) :** `end_at=18:30:00Z`, `decision_at` théorique `19:30:00Z`, mise `D=30` — `ACTIVE` avant arrêt (**traverse les deux échéances hors ligne**).
     - **Ad 4 (Échange `#103`, `60 m`) :** `end_at=18:30:00Z`, `decision_at` théorique `19:30:00Z`, 2 offres validées (`B #140`, `D #150`) + 1 offre `PENDING` (`E #160`) — `ACTIVE` avant arrêt (**traverse les deux échéances hors ligne**).
     - **Ad 5 (Échange `#104`, `30 m`) :** `end_at=18:00:00Z`, `decision_at=18:30:00Z`, 2 offres validées puis retrait de `D (#151)` en décision à `18:05:00Z` — **déjà `AWAITING_DECISION`** avec 1 seule offre validée restante (`B #141`).
  2. **Arrêt vérifié de Processus 1 :** `proc1.destroy()` + `waitFor`, `!proc1.isAlive`, connexion TCP sur `127.0.0.1:62004` refusée (`ConnectException`). Les 5 annonces restent intactes en base (`ad=5`, `auction_sale=0`, `market_notification=0`).
  3. **Démarrage Processus 2 (`PID 24856 ≠ 34732`, port `62011`, horloge `20:00:00Z`)** sur la **même base exacte** (`dbIdentity` strictement identique). **0 requête HTTP client envoyée à Processus 2.**
  4. **Rattrapage autonome observé en `427 ms` (`B2_T2_AFTER_RESTART_CATCHUP`) :**
     - `ad=0`, `ad_auction=0`, `ad_trade=0`, `to_sell=0`, `bid=0`, `trade_offer=0`, `to_form=0` (**aucune nouvelle fenêtre de décision calculée depuis `20:00:00Z`**).
     - **`auction_sale` :** exactement **1 ligne** (Ad 1 : modèle `101`, prix `60`, cosmétiques exacts, `sold_at=20:00:00Z`), **0** pour Ads 2–5.
     - **Soldes :** `A=5060/0`, `B=9940/0` (`40` de Ad 2 libérés sans débit), `D=8000/0` (`30` de Ad 3 libérés), `E=7000/0`, témoin `C=6000/0`.
     - **Cartes, verrous, délais (72 h depuis clôture effective `20:00:00Z`), propriétaires et compositions :** toutes les cartes déverrouillées (`bool_and(NOT is_locked)`) ; `#100 → B` (`72 h`, compo `#5` invalidée) ; `#101, #102, #103` restent à `A` (`72 h`) ; `#140 (B), #150 (D), #160 (E), #151 (D)` restent aux offrants avec `sale_available_at IS NULL` ; `#104 → B` et `#141 → A` (`72 h` chacun, compos `#6` et `#8` invalidées) ; témoin `C` (`#30`, favori, compo `#7` valide) intact.
     - **Avis :** exactement **8** `market_notification` (Ad 1 SOLD/WON, Ad 2 UNSOLD SELLER/BUYER, Ad 3 UNSOLD SELLER/BUYER, Ad 5 TRADE_COMPLETED A/B ; 0 pour Ad 4 ; 0 pour C et E).
  5. **Idempotence sur balayages ultérieurs (`B2_T3_AFTER_SUBSEQUENT_SWEEPS`) :** attente `2 600 ms` (> 2 cycles `poll-ms=1000`) → snapshots `auction_sale`, `market_notification`, `user_data`, `user_card` et `user_card_owner` strictement identiques.
- **Limites documentées par rapport au démarrage production (`Application.kt`) :** `MarketRestartProcessMain` reproduit le câblage exact d’`InazumaModule.kt` (`market.conf`, `MarketDeadlines.start`, `PostgresMarketRelay.start`, hooks d’arrêt), mais injecte une horloge de test fixe au démarrage (alors qu’en production `clock = null` lit `clock_timestamp()` PostgreSQL), un JWT HS256 synthétique et des pseudonymes en mémoire, sans démarrer `authModule()`, Resend ni Discord.

## 4. Bloc B3 · Cas métier du §9 et atomicité Z09 (**Démontré**)

### 4.1 Réutilisation vérifiée des 11 cas de `revue-10-section-09.csv`

| Réf. | Statut | Test et lignes vérifiés dans les sources actuelles | Assertion utile confirmée en `verified` |
|---|---|---|---|
| **C09-02** | Réutilisé (OK) | `TradeTest.kt:319–346` (`t10`) + `MarketNavigationTest.kt:1136–1172` (`x13AndX14DecisionLifecycleAndCooldowns`) | Retrait d’une des 2 validées en décision → vendeur garde la carte verrouillée, décision ouverte ; à `decision_at` transfert bilatéral unique (`#100→B`, `#140→A`) et libération. |
| **C09-03** | Réutilisé (OK) | `TradeTest.kt:290–317` (`t09`) | À `end_at + 1 s`, refus exact des 3 `PENDING` (`c, d, fifth`) puis acceptation immédiate de la validée (`#10→B`, `#21→A`). |
| **C09-04** | Réutilisé (OK) | `TradeTest.kt:319–346` (`t10`) + `MarketNavigationTest.kt:1160–1177` (`x13AndX14DecisionLifecycleAndCooldowns`) | 2 validées présentes à `decision_at` → clôture sans transaction, `#104` reste à `A` avec délai `72 h`, `#143` (`B`) et `#32` (`C`) libérées sans nouveau délai. |
| **C09-08** | Réutilisé (OK) | `MarketCoreTest.kt:384–399` (`c1`) | `rules.nextPrice(99) == 104L` et `rules.nextPrice(150) == 158L` (règle JVM exacte). |
| **C09-11** | Réutilisé (OK) | `MarketCoreTest.kt:264–281` (`b3`) | Historique `A → B → C` sur `#10` ; retour dans un lot `[3, 10]` vers `A` rejeté atomiquement, `[3, 10]` restent à `C` et `#11` reste à `A` verrouillée. |
| **C09-12** | Réutilisé (OK) | `TradeTest.kt:188–206` (`t06`) | Après cession de `#21`, l’offre refusée reste consultable (`matchesPlayed="2"`, 0 fuite d’identité) ; après destruction de `#22` par fusion, `NOT EXISTS(TABLE trade_offer)` et `NOT EXISTS(TABLE to_form)`. |
| **C09-14** | Réutilisé (OK) | `MarketCoreTest.kt:384–391` (`c1`) | `720+720` accepté (`24 h`), `720+721`, `721+30` et `0+29` rejetés, `0+30` accepté. |
| **C09-15** | Réutilisé (OK) | `TradeTest.kt:256–289` (`t08`) + `AuctionTest.kt:344–364` (`e11`) + `MarketCoreTest.kt:203–228` (`b1`) | Identité et apprentissages conservés, `lineup_player` supprimés et `lineup.is_valid = false` vérifiés distinctement sur vente et sur échange. |
| **C09-17** | Réutilisé (OK) | `MarketCoreTest.kt:110–127` (`a2`) | Sur `100`, réservations `30 + 40` → disponible `30`, dépense `31` refusée, libération `30` puis vente `40` → acheteur `60/0`, vendeur `40`, second règlement refusé. |
| **C09-18** | Réutilisé (OK) | `TradeTest.kt:139–163` (`t04`) | Après refus successifs de `A` puis `B`, soumission et édition de `A` (y compris réordonnée) et `B` rejetées avec `previously_rejected`. |
| **C09-19** | Réutilisé (OK) | `MarketCoreTest.kt:203–228` (`b1`) | Exemplaire `#10` verrouillé à 7 matchs, incrémenté via `played` à 8 puis cédé → `matches_played=8` conservé chez `B` (limite connue : chemin `played` sans moteur de match). |

### 4.2 Sept compléments exécutés (exécutions nouvelles en `MarketLot10bTest.kt` + rattachements)

| Réf. | Preuve nouvelle ou rattachée | Assertions observées (avant / après + témoin C) |
|---|---|---|
| **C09-05** | `b3_c09_05_lastWithdrawalInDecisionRevokesAccessAndSetsSellerCooldown` | Après retrait de B puis dernier retrait de D en décision : perte immédiate d’accès pour **D** (`GET /trades/1` → `404 missing_ad`, `MY_OFFERS` vide), clôture immédiate (`ad=0`), `#10` libérée avec délai `72 h` chez `A`, `#21`/`#40` libérées sans délai chez `B`/`D`, témoin `C` intact. |
| **C09-06** | `b3_c09_06_rejectedReorderedThenRealReplacementWithNewAnonymity` | Deux offres identifiées (`[21,22]` et `[200]`) refusées (`C09-18` préservé), rejet `previously_rejected` de `[22,21]` et `[200]`, puis **remplacement réel** `[21,201]` avec nouvel anonymat `anonymous=true` → vérifié en SQL (`is_anonymous=true`, `to_form=[21,201]`) et en HTTP (`B`: `myAnonymous=true`, `userCardId={21,201}` ; `A`: `username` absent, 0 `"Beta"`/`"Anonyme"`, anciennes offres refusées conservées identifiées). |
| **C09-07** | `b3_c09_07_startingEqualsReserveNoBidsCancelAndExpirySeparately` | 3 enchères `50 == 50` sans mise (`currentPrice=null`, `reserveReached=false`, `canCancel=true`). **(a)** Annulation volontaire Ad 1 OK (`#10` déverrouillée, `72 h`, 0 avis, 0 vente). **(b)** Échéance Ad 2 (`autoReject=true`) et Ad 3 (`autoReject=false`) → clôture sans vente (`auction_sale=0`), `#11`/`#12` restent à `A` (`72 h`, 1 seul propriétaire), soldes inchangés, 2 avis `AUCTION_UNSOLD` vendeur, témoin `C` intact. |
| **C09-09** | `b3_c09_09_concurrentBidsAndShopSpendReconcileBestBidsLockedAndDebit` | Course sur `B` (`gold=100`) entre 2 mises de `45` (Ad 1 `30 m`, Ad 2 `60 m`) et `openBooster(B, 1)` (`shopSucceeded=true`, `+19` net → `119`). Rapprochement exact : `sum(current_price)=90 == locked_gold`, `token=1`, `+1` carte. Règlement d’Ad 1 à `30 m` → `B=74/locked=45` (réservation Ad 2 préservée, 1 seul débit de `45`), `A=145`, `1` `auction_sale`, 2e balayage sans double débit, témoin `C` (`1000/0`) intact. |
| **C09-10** | `b3_c09_10_concurrentValidationsSharedCardWithUnsharedCardsEachLot` | Course `VALIDATE` entre Ad 1 (`[200, 201]`) et Ad 2 (`[200, 202]`) avec offres tierces préservées (`D #40` sur Ad 1, `B #203` sur Ad 3). Gagnant observé en `verified` : `Ad 1 / Offer 1`, perdant `Ad 2 / Offer 2` (`selection_changed`). Vérifications dynamiques : `Offer 2` et **tous** ses `to_form` (`#200` et `#202`) supprimés, `#200` et `#201` verrouillées, `#202` libre et déverrouillée, offres tierces `#40`/`#203` intactes, vues HTTP conformes, témoin `C` intact. |
| **C09-13** | Rattaché à **B2** (`MarketRestartRecoveryTest`) + réutilisation `AuctionTest.r2` & `TradeTest.t12Mixed` | Redémarrage réel multi-PID après les deux échéances + balayages répétés après erreur : 1 seule vente effective, 1 seule `auction_sale`. |
| **C09-16** | Rattaché à **B4** (`b4ConfidentialityRightsAndPrivateTransition`, `b4BrowserSameContextSessionSwitchAndLateResponse`, `lot10bLateResponse.test.mjs`) + réutilisation `auction.test.mjs` / `marketMutation.test.mjs` | Préférences locales isolées par compte sur même navigateur et zéro fuite d’identifiants confidentiels dans les réponses anonymes. |

### 4.3 Atomicité Z09

- **Réutilisés (passés en `verified`) :** perte de réponse / rejeu (`AuctionTest.e13`, `TradeTest.t13`, `MarketNavigationTest.localBrowser`, `marketMutation.test.mjs`), version obsolète (`e06`, `e14`, `t11`, `t14`), actions opposées (`e08`, `t11`), échec transactionnel (`e12`, `t12`, `MarketCoreTest.b2`).
- **Exécution nouvelle (`b3_z09_midTransactionFailureRollbackAndUniqueRetry`) :** déclencheur de panne injecté `BEFORE INSERT ON market_notification` (après transferts cartes/or/`auction_sale`/détachement composition) sur :
  1. **Règlement d’enchère (`deadlines.wake(1)`) :** exception `z09_injected_mid_tx_fault` → rollback complet vérifié en SQL (`ad#1` présent, `auction_sale=0`, `#10` toujours à `A` verrouillée et favorite, compo `#1` valide, `B=1000/30`), en HTTP (`GET /balance` B=`1000/30`), `0` événement émis, témoin `C` intact ; retrait du déclencheur → reprise unique OK (`wake=true` puis `false`), `1` `auction_sale`, `#10 → B`, compo `#1` invalidée.
  2. **Acceptation d’échange (`trade.mutate(..., ACCEPT)` avec `acceptOp`) :** exception → rollback complet y compris `market_command` (`NOT EXISTS(operation_id=acceptOp)`), `GET /trades/2` intact à la même version ; retrait du déclencheur → reprise avec le **même `acceptOp`** → `{"ok":true}` puis rejeu idempotent `{"ok":true}`, `#11 → B`, `#21 → A`, `0` `auction_sale`, `2` avis `TRADE_COMPLETED`, témoin `C` intact.

## 5. Bloc B4 · Confidentialité et droits effectifs (**Démontré**)

### 5.1 Matrice serveur HTTP + SSE + SQL (`b4ConfidentialityRightsAndPrivateTransition` · preuve serveur)

Archive brute expurgée : `reports/verified/b4-privacy/b4-server-privacy-proof.json`.

- **Publications et participations anonymes puis identifiées (A, B, C, D, E) :**
  - **Enchère #1 (anonyme par A, réserve `100`, `autoReject=false`, `#10` avec ancien propriétaire D) :** favori privé de B, mise anonyme C (`30`), mise identifiée B (`40`).
    - *Présence autorisée :* `A` reçoit `reservePrice="100"`, `autoReject=false`, `resaleCooldownHours=72` ; `B` reçoit `isFavorite=true`, `isLeading=true`, `bids[0].username="Beta"` ; `C` reçoit `myAnonymous=true` ; `D` reçoit `ineligibleByHistory=true` et `canBid=false`.
    - *Absence attendue :* `sellerName` absent partout (`0` `"Alpha"`, `0` `"Anonyme"`) ; `bids[1].username` absent partout (`0` `"Gamma"`) ; `reservePrice`/`autoReject`/`resaleCooldownHours` absents pour `B, C, D` ; `isFavorite=false` pour `C, D` (favori de B privé) ; `0` UUID, `0` `userId`, `0` `userCardId`, `0` `obtainedAt`.
  - **Enchère #2 (identifiée par A, réserve `50`) :** `sellerName="Alpha"` présent pour tous ; `reservePrice="50"` présent uniquement pour `A`.
  - **Échange #3 (anonyme par A, `#12` avec ancien propriétaire D) :** offre anonyme validée B (`#21`), offre identifiée validée E (`#50`), offre identifiée `PENDING` C (`#30`). `sellerName` et `username` de B absents (`0` `"Alpha"`, `0` `"Beta"`, `0` `"Anonyme"`) ; `Gamma`/`Epsilon` présents ; `myAnonymous` exposé uniquement au propre auteur ; `userCardId` exposé uniquement sur l’offre `PENDING` éditable de C.
  - **Échange #4 (identifié par A) :** `sellerName="Alpha"` présent pour tous, `resaleCooldownHours` réservé à A.
- **Transition publique → décision privée (`+1800 s`) → clôture :**
  - **Flux SSE :** `A` et `B` reçoivent `ad.updated (AWAITING_DECISION)` ; `C` (ancien enchérisseur dépassé sur #1 et offrant `PENDING` refusé sur #3) et `D` reçoivent uniquement l’invalidation publique légitime `ad.access_lost` (et `offer_rejected` propre à C), **jamais** `ad.updated (AWAITING_DECISION)` ni `toast:decision` ni champ privé.
  - **Listes, détail, `recheck` et actions :** #1 et #3 sortent de `MARKET` pour tous ; `C` perd #1 et #3 dans `MY_OFFERS` ; `GET /auctions/1`, `GET /trades/3`, `POST /auctions/1/bids|accept`, `POST /ads/1/favorite`, `POST /trades/3/offers` retournent **`404 missing_ad`** pour `C` et `D` ; `GET /ads?ids=1,3` retourne `2` items pour `B` et **`0` item** pour `C` ; `B` reçoit `403` sur `accept` et `409` sur `bid` ; `A` reçoit `409 cannot_cancel` sur `cancel` et `200` sur `accept`.
  - **Avis après suppression :** #1 et #3 supprimés (`404` pour tous) ; `A` et `B` reçoivent uniquement leurs avis autorisés (`AUCTION_SOLD`/`AUCTION_WON`/`TRADE_COMPLETED`) sans aucun pseudonyme ni UUID ; `C`, `D`, `E` reçoivent **0 avis**.

### 5.2 Même contexte navigateur `A → B → A` sans vider les préférences + réponse tardive

| Preuve | Nature (client / serveur / simulation) | Observations vérifiées |
|---|---|---|
| `b4BrowserSameContextSessionSwitchAndLateResponse` (`lot10bPrivacySession.browser.mjs`) | **Client Vue/Pinia réel + Serveur Ktor/PG réel** · **Doublures explicites :** `src/lib/api/supabase.ts` (`__testSwitchAuthSession` → vrai `authStore.ts` / `InazumaLayout.vue`) + latence `900 ms` simulée dans le proxy Vite local | **1 seul `BrowserContext` et 1 seule `Page`** (`localStorage` et `sessionStorage` jamais vidés). Session A (`5 000`) coche `Publier anonymement` (`true`, clé `market.anonymous.<A>`), lance `GET /auctions/1` (retenu `900 ms`) → bascule immédiate vers B (`10 000`) : `AbortController` avorte la requête de A, aucune contamination de modale ni de `reservePrice=200`, `Publier anonymement` reste `false` pour B, détail #1 côté B sans `Alpha`/`200`/`Anonyme` ; lance `GET /trades/2` (retenu `900 ms`) → bascule retour vers A (`5 000`) : requête tardive de B avortée (`clientAborted=true`), aucune contamination, préférence `Publier anonymement` de A restaurée intacte à **`true`** (`market.anonymous.<A>=true`). **3 captures ciblées inspectées :** `B4-01-session-A-before-switch-1440x900.png`, `B4-02-session-B-isolated-1440x900.png`, `B4-03-session-A-restored-after-B-1440x900.png`. |
| `frontend/tests/lot10bLateResponse.test.mjs` | **Client `marketStore.ts` réel (Node 24 + Pinia)** · **Simulation :** promesses de `marketService` résolues tardivement **sans annulation** | Même si une réponse tardive de A (`openAdDetail` avec `reservePrice="200"`, `balance="5000"`, `ads=["999"]`, `alerts` avec diode) résout **après** `ensureAccount('acct-B')` sans avoir été avortée au niveau réseau, le garde d’époque `session` de `marketStore` l’ignore totalement : `B` conserve `gold="10000"`, `openDetail=null`, `slots=["2"]`, `sellerAdIds=[]`, `hasPendingNotices=false`, et le retour `B → A` restaure le filtre `AUCTION` de A. |

## 6. Récapitulatif des passages (`marche-10b-tests.csv`) et nettoyage

- **Cohérence CSV / XML :** `marche-10b-tests.csv` contient `257` lignes d’exécution générées directement depuis les XML JUnit/Node et `checks.csv`, séparant chaque tentative (`b1-baseline-1..5`, `b1-repro`, `b1-ack-unit`, `b1-repeat-1..5`, `b1-journeys`, `b1-fault-missing`, `b1-fault-wrong-id`, `b2-restart-1`, `b2-restart-2`, `b4-late-unit-1`, `b4-late-unit-2`, `b3-b4-run-1`, `b3-b4-run-3` et `verified` ; l’essai interrompu `b3-b4-run-2` n’ayant pas produit de XML est consigné dans la synthèse). Aucun double comptage des 7 tests Chrome intégrés dans la JVM.
- **Passage final unique `verified` :** **116/116 JVM OK** · **77/77 Node durable OK** · **13/13 diagnostics OK + 1 IGNORÉ** (ancien R2) · **5/5 Chrome simulé OK** · **3/3 builds OK**.
- **Architecture vérifiée :** `docs/marche/marche-architecture.md` revérifié et conservé strictement inchangé.
- **Nettoyage vérifié :** cluster PostgreSQL 17.12 jetable arrêté par `pg_ctl -m fast stop`, répertoire `%TEMP%\ey10b-bench\data` supprimé après contrôle du chemin et de `PG_VERSION` (`DATA_EXISTS=False`), `PG_PROCS=0`, `OPEN_TEST_PORTS=0` (`55942`, `5491`, `5492`, `5494`, `5496`, `5497`, `5498`, `5499`).
