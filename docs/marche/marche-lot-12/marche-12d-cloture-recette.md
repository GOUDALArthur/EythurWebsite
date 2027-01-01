# Inazuma TCG · Clôture locale du lot 12D · Recette et preuves

## 1. Traçabilité arbre figé ↔ campagnes ↔ captures

- **Empreinte du manifeste des sources finales :** `manifeste-sources.json` dans [marche-12d-cloture-sources.zip](marche-12d-cloture-sources.zip) a pour SHA-256 **`9a6a71282a22ea1afdcaf3b63d3d4599ae7d8e2b0985f3635d6b909e7a01503f`**. Cette empreinte exacte est enregistrée dans `run_meta.json` de **chaque** campagne finale (`jvm_final`, `jvm_legacy_final`, `node_final`, `e2e_d01_d02_d03`, `e2e_d05_pure_tech_trade`, `e2e_d04_d05_regression`, `bench_6_journeys`).
- **Vérification PostgreSQL 17.12 :** chaque campagne accédant à PostgreSQL vérifie avant toute requête SQL le binaire `17.12`, `cluster_name = inazuma_market_disposable`, `127.0.0.1`, le port (`55432` ou `55434`), `system_identifier` issu de `pg_control`, le répertoire jetable, le rôle `postgres` et la liste exacte des rôles et bases (`verify.log`, `verify_cloture.log`), puis consigne la libération complète dans `cleanup.json` (`remaining: []`, `removed: true`).
- **Séparation stricte des preuves :**
  - Les parcours réels UI (`e2e_d01_d02_d03`, `e2e_d05_pure_tech_trade`, `e2e_d04_d05_regression`) utilisent le client Vite réel, le serveur Ktor réel, PostgreSQL 17.12 et 2 à 3 contextes Edge authentifiés distincts.
  - Les simulations navigateur (`node_final`), la suite JVM (`jvm_final`, `jvm_legacy_final`) et la sonde de confidentialité/403 (`probe12c_confidentialite_403`) sont comptabilisées et titrées séparément.

---

## 2. D03 — Panneau d’apprentissage `PlayerCardDetail` et bornage de la jauge

### 2.1 Comparaison Avant / Après (édition `#208`, `H=2, R=2`, `token=10`, `step_one=50`, `step_two=100`)

| Critère mesuré | Avant correction (`avant_d03`, arbre reçu) | Après correction (`e2e_d01_d02_d03`, arbre figé `9a6a7128…`) | Preuves |
|---|---|---|---|
| **Message (tout réservé, `#208` `H=2, R=2`)** | « Aucun manuscrit possédé. » *(faux)* | **« Tous vos manuscrits sont réservés sur le marché. »** (`data-learning-empty-kind="all_reserved"`) | `preuves/avant_d03/trace.json`, `preuves/e2e_d01_d02_d03/trace.json` |
| **Actions quand tout est réservé** | `0` bouton consommer, `0` `PUT`, `0` dépense | `0` bouton consommer, `0` `PUT`, `0` dépense *(assertions conservées)* | `preuves/e2e_d01_d02_d03/trace.json` |
| **Jauge `1440×900` (50 segments, niv. 1/1)** | `panelRect=[727..913]` (`186 px`), `maxRectRight=1157`, **`overflowRightPx = +244,0 px`**, **`intrudesNeighborPx = +224,0 px`** | `panelRect=[727..913]` (`186 px`), `maxRectRight=893`, **`overflowRightPx = -20,0 px`**, **`intrudesNeighborPx = -40,0 px`**, `overflow-x: visible` | `visuels/avant/avant-1440-beta-d03-all-reserved-panel.png`, `visuels/final/D01_D02_D03/final-1440-beta-d03-all-reserved-panel.png` |
| **Jauge `1920×1080` (50 segments, niv. 1/1)** | `panelRect=[959,8..1160,9]` (`201,1 px`), `maxRectRight=1389,8`, **`overflowRightPx = +228,9 px`**, **`intrudesNeighborPx = +208,9 px`** | `panelRect=[959,8..1160,9]` (`201,1 px`), `maxRectRight=1141,8`, **`overflowRightPx = -19,1 px`**, **`intrudesNeighborPx = -39,1 px`**, `overflow-x: visible` | `visuels/avant/avant-1920-beta-d03-all-reserved-panel.png`, `visuels/final/D01_D02_D03/final-1920-beta-d03-all-reserved-panel.png` |
| **Nom long + 100 segments (`step_two=100`, niv. 2/5)** | Police écrasée / jauge 100 segments débordante | Nom long (`Frappe Stellaire Interdimensionnelle de la Comète Dorée Ultime`) replié proprement (`headingOverflowRightPx = -17 px`), 100 segments et 5 dorés tous visibles (`overflowRightPx = -20 px` à `1440`, `-19,1 px` à `1920`) | `visuels/final/D01_D02_D03/final-1440-beta-d03-long-name-gauge.png` |

### 2.2 Cas séparés vérifiés pour D03

1. **Zéro détenu** (`Tir du Phénix Vide`, édition `#211`, `H=0, R=0`) : affiche « Aucun manuscrit possédé. » (`emptyKind="none_owned"`), `0` bouton de consommation (`final-1440-beta-d03-zero-held-panel.png`).
2. **Tout réservé** (`Tir Glacial de la Tempête`, édition `#208`, `H=2, R=2`, `token=10`) : affiche « Tous vos manuscrits sont réservés sur le marché. » (`emptyKind="all_reserved"`), `0` bouton de consommation, `0` `PUT`, `0` dépense (`final-1440-beta-d03-all-reserved-panel.png`, `final-1920-beta-d03-all-reserved-panel.png`).
3. **Libération temps réel depuis un second onglet sans rechargement** : annulation de l’annonce `#901` (1 unité de `#208`) depuis un second onglet `Mes annonces` → le panneau resté ouvert bascule automatiquement sur la carte `#208` avec `×1` et `1` bouton activé, sans rechargement (`final-1440-beta-d03-released-live-x1.png`).
4. **Autre édition libre** (`Défense du Blizzard`, édition `#212` `H=2, R=2` + édition `#213` `H=1, R=0`) : seule l’édition libre `#213` s’affiche avec `×1` et bouton consommable ; aucun message d’état vide (`final-1440-beta-d03-other-edition-free.png`).
5. **Unité liée consommable sans double soustraction** (`Frappe Liée D03`, édition `#215` `H=2, R=1, B=1`, `quantityLearnable=1`, `token=10`) : `×1` utilisable (`final-1440-beta-d03-bound-usable.png`) ; après confirmation `PUT .../technique-learnings/215` (`200`), SQL vérifie `H=2→1`, `B=1→0`, `C=0→1`, `B+C=1`, `R=1`, `token=10→8`, `mastery_level=1`, et le panneau passe immédiatement à « Tous vos manuscrits sont réservés sur le marché. » pour la dernière unité restante réservée (`final-1440-beta-d03-after-bound-consumed.png`).
6. **État exact inconnu** : couvert en tests unitaires (`frontend/tests/market12d.test.mjs`, `resolveLearningEmptyState` + câblage `PlayerCardDetail.vue`) → renvoie « Aucun manuscrit utilisable pour le moment. » (`kind="unknown"`), jamais « Aucun manuscrit possédé. ».
7. **Autres usages de `TechniqueLearntDisplay`** : `MarketAdDetailModal` (testé par `MarketLot10cTest.c3AndC4ReadabilityTooltipsKeyboardTouchAndHome` et `e2e_d01_d02_d03`, défilement horizontal de 100 segments intact, `overflowModalPx = -861,5 px`) et `UserCardList`/`UserCardRow` (`overlapsNeighbor = false`).

---

## 3. D05 — Échange intégralement technique réglé depuis l’interface (`e2e_d05_pure_tech_trade`)

**Distinction stricte :** ce parcours est exécuté intégralement depuis l’interface sur deux contextes navigateur authentifiés (`AlphaE2E` et `BetaE2E`). Les fixtures préparent uniquement les catalogues et stocks de départ (`#220`, `#221` = deux éditions distinctes de la **même technique `#20` `Éclair Solaire de Raimon`**, et `#222` = technique `#21` `Main Céleste Suprême`). Aucune action de marché n’est exécutée par SQL ou appel direct. La sonde `probe12c_reprise.mjs` (`probe12c_confidentialite_403`) est comptée séparément comme vérification de confidentialité et de refus `403`.

### 3.1 Déroulé UI tracé (30 clics, 162 échanges HTTP expurgés)
1. **Publication (`BetaE2E`) :** onglet `Publier` → `Échange` → famille `Techniques` → ajout `#220` (`Éclair Solaire de Raimon · Raimon Origine`) ×3 (`0 joueur · 3 techniques`) → `Publier` → `Confirmer` (`POST /api/inazuma/market/trades` `200`, annonce `#1`, réservation SQL `reserved=3`).
2. **Refus même édition puis proposition multi-éditions (`AlphaE2E`) :** ouverture annonce `#1` → `Faire une offre` → famille `Techniques` → `#220` est affichée « Déjà dans le lot adverse » et son bouton d’ajout `[data-testid="tech-add-220"]` est **désactivé** (`final-1440-alpha-d05-same-edition-refused.png`). Sélection de l’édition distincte **`#221 ×3`** (même technique `#20`, `Aliea Édition`) et **`#222 ×2`** (`Main Céleste Suprême`), total `0 joueur · 5 techniques`. Comparaison côte à côte (`Vous cédez 5` vs `Vous recevez 3`, `final-1440-alpha-d05-pure-tech-offer-confirm.png`) et confirmation (`POST /api/inazuma/market/trades/1/offers` `200`, offre `#1`).
3. **Acceptation et règlement (`BetaE2E`) :** onglet `Mes annonces` → annonce `#1` → ouverture de la section `PENDING` et de l’infobulle de l’offre `#1` → `Accepter` → comparaison côte à côte (`Vous cédez 3` vs `Vous recevez 5`, `final-1440-beta-d05-pure-tech-accept-confirm.png`) → `Confirmer` (`POST /api/inazuma/market/trades/1/offers/1/accept` `200`).

### 3.2 Instantané SQL Avant / Après (`01_before_publish.json` → `04_after_settlement.json` → `05_after_reload_post_ack.json`)

| Élément contrôlé | Avant publication | Après règlement & acquittement | Verdict |
|---|---|---|---|
| **Annonce & offres** | `ad=0` | `ad=0`, `to_sell_technique=0`, `trade_offer=0`, `to_form_technique=0` (annonce `#1` fermée) | **OK** |
| **Beta `#220` (cédé ×3)** | `H=5, O=5, R=0`, `obtained_at=2026-06-01T11:00+02` | `H=2, O=5, R=0, B=0, C=0`, `obtained_at` inchangée | **OK** |
| **Beta `#221` (reçu ×3, déjà connu)** | `H=1, O=1, R=0`, `obtained_at=2026-06-01T12:00+02` | `H=4, O=4, R=0, delayed=3`, `obtained_at` conservée, délai `72,000 h` (`2027-01-03T03:34:05+01`) | **OK** |
| **Beta `#222` (reçu ×2, nouvelle ligne)** | absent (`0`) | `H=2, O=2, R=0, delayed=2`, `obtained_at` initialisée, délai `72,000 h` (`2027-01-03T03:34:05+01`) | **OK** |
| **Alpha `#220` (reçu ×3, déjà connu)** | `H=3, O=3, R=0`, `obtained_at=2026-05-15T10:00+02` | `H=6, O=6, R=0, delayed=3`, `obtained_at` conservée, délai `72,000 h` (`2027-01-03T03:34:05+01`) | **OK** |
| **Alpha `#221` (cédé ×3)** | `H=4, O=4, R=0` | `H=1, O=4, R=0, delayed=0` | **OK** |
| **Alpha `#222` (cédé ×2)** | `H=4, O=4, R=0` | `H=2, O=4, R=0, delayed=0` | **OK** |
| **Golds & blocages** | Alpha `2000 (0)`, Beta `777 (0)` | Alpha `2000 (0)`, Beta `777 (0)` *(strictement inchangés)* | **OK** |
| **Ventes & joueurs** | `auction_sale=0`, `auction_sale_technique=0`, `user_card=3` | `auction_sale=0`, `auction_sale_technique=0`, `user_card` et `user_card_owner` identiques | **OK** |
| **Avis v2 & acquittement unique** | `0` avis | 2 avis `TRADE_COMPLETED` v2 (`payloadVersion=2`, `models=[]`), `POST /api/inazuma/market/notices/ack` exécuté **1 fois** par compte (ID distinct chacun), table `market_notification` vide, zéro réaffichage après rechargement | **OK** |
| **Convergence des deux collections** | — | `Collection → Techniques` vérifiée sur Alpha (`#220`: Détenues 6 / Publiables 3 + délai 72 h, `#221`: 1/1, `#222`: 2/2) et Beta (`#220`: 2/2, `#221`: 4/1 + délai 72 h, `#222`: 2/0 + délai 72 h), `0` icône cassée | **OK** |

Preuves complètes : `preuves/e2e_d05_pure_tech_trade/clicks.json`, `http_trace_redacted.json`, `01_before_publish.json`..`05_after_reload_post_ack.json`, `trace.json`.

---

## 4. Non-régression complète et échecs intermédiaires séparés

### 4.1 Suites et parcours finaux sur l’arbre figé (`9a6a7128…`)
- **`jvm_final` :** **169 / 169 OK** (21 XML, 0 échec, 0 ignoré), fat JAR vérifié (`market.conf`, `profile.conf`), contrôle négatif `LOCAL_DB_INAZUMA_RELAY_URL` absent validé (`negative.json` : `exit=1, missingRelay=true`), `cleanup.json` propre.
- **`jvm_legacy_final` :** **9 / 9 OK** (2 XML : `MarketCoreTest.acquisitionGuard` + 8 cas `MarketPostgresTest`), `cleanup.json` propre.
- **`node_final` :** **128 / 128 OK** dans 21 TAP (126 de référence + 2 nouveaux tests D03 dans `market12d.test.mjs`), `npm run build` (`vue-tsc -b && vite build`, `18,6 s`), `vite build` (`3,9 s`) et **4 / 4** simulations navigateur Edge (`market.browser`, `auction.sim.browser`, `trade.sim.browser`, `realtime.sim.browser`).
- **6 parcours de banc (`bench_6_journeys`) :** **6 / 6 OK** (`learning` `7,2 s`, `check` `11,5 s` via `tools/market11b/check.mjs`, `opening` `9,4 s`, `historic` `6,1 s`, `oldpack` `4,6 s`, et la sonde de confidentialité/403 `probe12c_confidentialite_403` `4,6 s`).
- **Non-régression D01, D02, D04, D05 & `375×812` :**
  - `e2e_d01_d02_d03` (`36,1 s`) : D01 (pagination `24→33`, collision `#201`, `Foil` purgé sur `TECHNIQUE`, ouverture `Enter`, détail enchère technique sans réserve ni bloc joueur, favori `0→1`), D02 (preuve DOM `+2` et `×14`, blocage `CAPACITY` sur `#207` puis levée à `×1`), contrôle `375×812` (bouton actif `rgb(234, 179, 8)` / `aria-pressed="true"` cohérent avec le panneau affiché après stabilisation des transitions) et tous les cas D03.
  - `e2e_d04_d05_regression` (`24,9 s`) : D04 (délai `12 s` sans mutation `Publiables : 0 → 3`, conflit concurrent `[200, 409]`, purge `PENDING` hors ligne sur annonce ouverte), D05 (vente technique `#206` à `55`, vente joueur `#302` sous réserve acceptée en UI à `35`, échange mixte 3 comptes libérant `#304` + `#209` de Gamma, retour joueur `#301` bloqué `INCOMPATIBLE`).

### 4.2 Échecs intermédiaires conservés séparément
1. **`jvm_pass1` (`164/169`, 5 échecs) :**
   - `MarketLot10cTest.c3AndC4ReadabilityTooltipsKeyboardTouchAndHome` : notre première version de `TechniqueLearntDisplay.vue` appliquait `flex-wrap: wrap` par défaut, ce qui empêchait le défilement horizontal attendu sur la barre 100 segments dans `MarketAdDetailModal`. Corrigé proprement par la prop opt-in `wrap` (activée sur `PlayerCardDetail.vue`, `false` par défaut ailleurs), sans toucher au test.
   - `MarketNavigationTest` (`localBrowser`, `lot08TradeBrowser`, `lot07AuctionBrowser`) et `MarketRealtimeTest.lot09RealtimeDualInstanceBrowser` : omission de `VITE_SUPABASE_AUTH_URL` / `VITE_SUPABASE_AUTH_ANON_KEY` dans le lanceur `run_jvm_final.py`. Corrigé et rejoué à **169/169** en `jvm_final`.
2. **Incidents de pilotes E2E/banc archivés séparément :**
   - `e2e_d05_pure_tech_trade_incident1..3` (nom de colonne `type_id` sur `market_notification`, lecture de `adId` depuis l’instantané SQL car `POST /trades` répond `{ok:true}`, préfixe `/api` dans le filtre HTTP).
   - `e2e_d01_d02_d03_incident1..2` (`data-testid="market-detail-modal"`, isolation du cas 4 sur la technique dédiée `#13`/`#215`).
   - `e2e_d04_d05_regression_incident1` (`begin_at < end_at` lors de l’avance d’échéance).
   - `bench_6_journeys_incidents` (`historic_incident1` : encodage URL `?instance=302`, `oldpack_incident1` : paramètres query `?operationId=&expectedUserId=`, `opening_incident1` : attente de l’initialisation du solde Alpha).

---

## 5. Index des captures (`visuels/` dans `marche-12d-cloture-sources.zip`)

| Fichier | Scénario | Taille | Compte | Constat |
|---|---|---|---|---|
| `visuels/avant/avant-1440-beta-d03-all-reserved-panel.png` | Avant D03 | `1440×900` | Beta | Faux message « Aucun manuscrit possédé. » + jauge dépassant de `+244 px` |
| `visuels/avant/avant-1920-beta-d03-all-reserved-panel.png` | Avant D03 | `1920×1080` | Beta | Faux message « Aucun manuscrit possédé. » + jauge dépassant de `+228,9 px` |
| `visuels/final/D01_D02_D03/final-1440-beta-d03-zero-held-panel.png` | D03 | `1440×900` | Beta | Zéro détenu : « Aucun manuscrit possédé. », jauge bornée |
| `visuels/final/D01_D02_D03/final-1440-beta-d03-all-reserved-panel.png` | D03 | `1440×900` | Beta | Tout réservé (`#208` `H=2, R=2`) : « Tous vos manuscrits sont réservés sur le marché. », 50 segments bornés (`-20 px`) |
| `visuels/final/D01_D02_D03/final-1920-beta-d03-all-reserved-panel.png` | D03 | `1920×1080` | Beta | Tout réservé (`#208` `H=2, R=2`) : texte exact, 50 segments bornés (`-19,1 px`) |
| `visuels/final/D01_D02_D03/final-1440-beta-d03-long-name-gauge.png` | D03 | `1440×900` | Beta | Nom long + jauge 100 segments (niv. 2/5) bornés dans le panneau |
| `visuels/final/D01_D02_D03/final-1440-beta-d03-released-live-x1.png` | D03 | `1440×900` | Beta | Retour à `×1` sans rechargement après annulation depuis un second onglet |
| `visuels/final/D01_D02_D03/final-1440-beta-d03-other-edition-free.png` | D03 | `1440×900` | Beta | Autre édition libre (`#213` `×1` affiché alors que `#212` est tout réservé) |
| `visuels/final/D01_D02_D03/final-1440-beta-d03-bound-usable.png` | D03 | `1440×900` | Beta | Unité liée non réservée (`#215` `H=2, R=1, B=1`) utilisable (`×1`) |
| `visuels/final/D01_D02_D03/final-1440-beta-d03-after-bound-consumed.png` | D03 | `1440×900` | Beta | Après consommation liée : dernière unité réservée → message « Tous vos manuscrits sont réservés sur le marché. » |
| `visuels/final/D01_D02_D03/final-1440-beta-d03-collection-techniques.png` | D03 | `1440×900` | Beta | `Collection → Techniques` sans icône cassée |
| `visuels/final/D01_D02_D03/final-375-alpha-offer-editor-tech.png` | 375×812 | `375×812` | Alpha | Bouton `Techniques` actif (`rgb(234, 179, 8)`) cohérent avec le contenu après stabilisation |
| `visuels/final/D05/final-1440-alpha-d05-same-edition-refused.png` | D05 pur tech | `1440×900` | Alpha | Refus de la même édition `#220` (« Déjà dans le lot adverse ») avant sélection de `#221` (même technique `#20`) |
| `visuels/final/D05/final-1440-alpha-d05-pure-tech-offer-confirm.png` | D05 pur tech | `1440×900` | Alpha | Comparaison côte à côte (`5` cédés `#221 ×3 + #222 ×2` vs `3` reçus `#220 ×3`) |
| `visuels/final/D05/final-1440-beta-d05-pure-tech-accept-confirm.png` | D05 pur tech | `1440×900` | Beta | Modale d’acceptation vendeur avec comparaison complète des deux lots |
| `visuels/final/D05/final-1440-alpha-d05-notice-v2.png` | D05 pur tech | `1440×900` | Alpha | Avis v2 reçu après règlement (acquitté une unique fois) |
| `visuels/final/D05/final-1440-beta-d05-notice-v2.png` | D05 pur tech | `1440×900` | Beta | Avis v2 vendeur après règlement (acquitté une unique fois) |
| `visuels/final/D05/final-1440-alpha-d05-collection-converged.png` | D05 pur tech | `1440×900` | Alpha | Convergence collection Alpha (`#220`: 6/3 + délai 72 h, `#221`: 1/1, `#222`: 2/2) |
| `visuels/final/D05/final-1440-beta-d05-collection-converged.png` | D05 pur tech | `1440×900` | Beta | Convergence collection Beta (`#220`: 2/2, `#221`: 4/1 + délai 72 h, `#222`: 2/0 + délai 72 h) |

---

## 6. Réserve maintenue sur une ancienne base 12C peuplée

Le refus de certification sur une base 12C déjà peuplée comportant des marqueurs historiques non requalifiés dans `market_settlement_block` demeure intégralement maintenu (couvert en non-régression par `MarketLot12cRepriseTest.R02d` dans `jvm_final`). Avant toute migration peuplée, suspendre écritures/travailleurs et auditer sur copie :

```sql
SELECT b.ad_id, b.reason, b.recipient_user_id, b.technique_card_id,
       b.required_quantity, b.detected_at, b.last_attempt_at, b.attempt_count,
       a.state_id, a.version, a.begin_at, a.end_at, a.decision_at
FROM public.market_settlement_block AS b
JOIN public.ad AS a ON a.id = b.ad_id
ORDER BY b.ad_id;
```

## 7. Vérification indépendante depuis une extraction neuve

Depuis une extraction neuve de [marche-12d-cloture-sources.zip](marche-12d-cloture-sources.zip), exécuter :

```powershell
python verify.py
```

Le vérificateur contrôle les empreintes SHA-256 de l’archive (`manifeste-archive.json`), la correspondance de l’empreinte `manifeste-sources.json` dans chaque `run_meta.json` final, l’absence de secrets ou binaires indésirables, les liens Markdown, la réconciliation exacte CSV ↔ XML (169 + 9 + 169) ↔ TAP (128), `cleanup.json`, `visuels/index.json`, et applique `patch.diff` (`git -c core.autocrlf=false apply --check` puis `apply`) sur une copie neuve de `originaux/` en vérifiant l’identité bit-à-bit de chaque fichier final.
