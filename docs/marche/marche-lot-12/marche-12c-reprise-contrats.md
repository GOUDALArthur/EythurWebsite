# Inazuma TCG · Reprise ciblée du lot 12C — Contrats transactionnels, capacités et récupération

---

## 1. Ordre transactionnel strict de `MarketCards.releaseValidations`

La libération collective d’offres validées (`TradeService.finish` lors d’une annulation, d’une acceptation directe `PENDING`, d’une acceptation `VALIDATED` ou d’une expiration de décision sans choix) exécute strictement deux phases dans la même transaction physique (`graph = true`) sous verrous globaux acquis par `prepare(ad, lots)` (verrou de graphe → propriétaires triés → références → `user_card FOR UPDATE` → `inventory_technique FOR UPDATE`) :

1. **Phase 1 — Vérification intégrale des deux familles avant toute écriture :**
   - Relecture et verrouillage `SELECT id, user_id FROM trade_offer WHERE ad_id=? AND id IN (...) AND state_id=2 ORDER BY id FOR UPDATE` ; rejet `selection_changed` au moindre écart de liste ou d’auteur.
   - Pour chaque lot (joueur seul, technique seul ou mixte), appel de `verify(lot, ad, null)` **avant** tout déverrouillage `user_card.is_locked = false` :
     - Contrôle joueur : propriété `user_id = lot.owner`, verrou `is_locked = true`, absence dans `to_sell`, exclusivité dans `to_form` pour `lot.offer` (aucune autre offre `VALIDATED`). Toute incohérence de verrou (`unavailable`) est normalisée en `card_engaged` (préservant la compatibilité historique de `TradeTest.t12ForeignLock`).
     - Contrôle technique : `current.reserved >= qty`, `current.held - current.bound >= current.reserved`, quantité persistée exacte dans `to_form_technique`.
     - Contrôle d’imputations : toute ligne `technique_allocation` liée à `lot.offer` doit appartenir à `lot.owner`, porter une quantité strictement positive et un modèle appartenant au lot, avec `SUM(allocation) <= qty`.
   - Vérification agrégée par `(owner, technique_card_id)` sur l’ensemble du lot collectif (`sumQty <= current.reserved`).
2. **Phase 2 — Libération atomique des deux familles après validation complète :**
   - Déverrouillage des `user_card` avec prédicat de propriété/exclusivité/verrou et contrôle `released.size == totalPlayerCards`.
   - Libération des allocations techniques via `TechniqueStock.releaseValidated(model, offerId, depart = false)` (supprime `technique_allocation` sans recréditer `H` ni les tranches `technique_delay`).
   - Passage atomique `UPDATE trade_offer SET state_id=3 WHERE id IN (...) AND state_id=2 RETURNING id` (contrôle de cardinalité exacte).
   - `refs.changed(this)` et invalidation `inventory` pour chaque auteur distinct.
   - Toute erreur en cours de phase 2 provoque le rollback PostgreSQL complet (aucun déverrouillage partiel, aucune perte d’imputation ni de réservation).

---

## 2. Matrice des décisions manuelles et automatiques face au dépassement de capacité

| Contexte | Nature de la commande | Comportement transactionnel | Persistance technique | Calendrier & balayage (`candidates()`) | Reprise / suites autorisées |
|---|---|---|---|---|---|
| **`POST /trades/{id}/offers/{oid}/accept`** (`ACTIVE` avant `end_at` ou `AWAITING_DECISION` avant `decision_at`) | **Volontaire / facultative** | Rollback atomique complet (`409 capacity_exceeded`). Version, état, offres et stocks strictement intacts. | Ligne non bloquante dans `market_capacity_incident` (`source='MANUAL_TRADE_ACCEPT'`, `ad_id`, `offer_id`, `actor`, `recipient`, `card`, `qty`, `state`, `version`) + log `WARN`. **Zéro écriture dans `market_settlement_block`.** | **Strictement préservé.** L’annonce reste éligible au balayage à `end_at` / `decision_at`. | Rejet/retrait de l’offre, acceptation d’une autre offre, expiration normale, ou nouvelle tentative manuelle explicite après correction. **Jamais rejouée automatiquement.** |
| **`POST /auctions/{id}/accept`** (`AWAITING_DECISION` sous réserve avant `decision_at`) | **Volontaire / facultative** | Rollback atomique complet (`409 capacity_exceeded`). Golds immobilisés et stock vendeur intacts. | Ligne non bloquante dans `market_capacity_incident` (`source='MANUAL_AUCTION_ACCEPT'`) + log `WARN`. **Zéro écriture dans `market_settlement_block`.** | **Strictement préservé.** L’annonce reste éligible au balayage à `decision_at` (clôture invendue normale si silence). | Refus manuel, expiration invendue à `decision_at` (restituant les golds), ou nouvelle acceptation explicite après correction. **Jamais rejouée automatiquement.** |
| **`wake` / `sweep` sur échange échu** (`end_at` ou `decision_at` avec **exactement 1** offre `VALIDATED`) | **Automatique obligatoire** | Rollback atomique complet. Tous les engagements restent intacts (aucune troncature ni annulation). | Après rollback, recontrôle sous verrou global (`lockRoot` + `findCurrentAutomaticOverflow`). Si l’overflow automatique est toujours vrai, upsert dans `market_settlement_block` avec `(ad_id, offer_id, ad_state_id, ad_version, due_at, attempt_count)`. Sinon, suppression de tout marqueur périmé. | Exclue de `candidates()` **uniquement** tant que `(ad_id, state_id, version, due_at)` correspond exactement au marqueur. Les autres annonces continuent de se régler normalement. | Lectures répétées (`fresh`) et commandes tardives (`guarded`) court-circuitent sur `409 settlement_blocked` sans relancer `handler` ni incrémenter `attempt_count`. Reprise explicite via `recoverBlocked(adId)` après correction. |
| **`wake` / `sweep` sur enchère échue** (`ACTIVE` à `end_at` avec réserve atteinte) | **Automatique obligatoire** | Rollback atomique complet. Golds bloqués et technique réservée strictement intacts. | Identique : recontrôle sous verrou après rollback, puis upsert dans `market_settlement_block` (`offer_id = NULL`, `ad_state_id = 2`, `ad_version`, `due_at = end_at`). | Exclue de `candidates()` uniquement pour ce quadruplet exact. | Identique : pas de boucle ni d’inflation sur lectures répétées ou redémarrage ; reprise explicite et idempotente via `recoverBlocked(adId)`. |
| **Mutation ou transition ultérieure légitime** (`revise`, changement d’état/version/échéance) | **Changement de portée** | `MarketTx.revise(ad)` supprime explicitement toute ligne `market_settlement_block` de `ad_id`. | Aucun marqueur périmé ne peut survivre. | Même si un marqueur obsolète subsistait en base, la jointure `blk.ad_state_id = ad.state_id AND blk.ad_version = ad.version AND blk.due_at = $column` dans `candidates()` garantit qu’il ne masque jamais une nouvelle échéance légitime. | Traitement normal immédiat. |

---

## 3. Delta SQL de reprise (`20261230150000`) et retour local

### 3.1 Migration additive et idempotente (`migrations/20261230150000_market_settlement_scope_12c.sql`)
- Vérifie la présence de `public.market_settlement_block`, `public.ad` et `public.technique_card`.
- Étend `market_settlement_block` avec `offer_id bigint NULL`, `ad_state_id bigint NOT NULL`, `ad_version bigint NOT NULL`, `due_at timestamptz NOT NULL` (avec backfill automatique depuis `ad` pour toute ligne 12C existante avant pose du `NOT NULL`) et crée l’index `market_settlement_block_scope(ad_id, ad_state_id, ad_version, due_at)`.
- Crée `market_capacity_incident(id, ad_id, offer_id, source, actor_user_id, recipient_user_id, technique_card_id, required_quantity, ad_state_id, ad_version, detected_at)` + index `market_capacity_incident_ad(ad_id, detected_at DESC)`.
- **Sécurité :** `ENABLE ROW LEVEL SECURITY`, `REVOKE ALL` sur `PUBLIC, anon, authenticated, service_role` (table et séquence), garde de contrôle d’absence de privilège hérité pour `anon`/`authenticated`, `GRANT SELECT, INSERT, UPDATE, DELETE` et `GRANT USAGE, SELECT` sur la séquence à `service_role`.

### 3.2 Retour local (`rollback/20261230150000_market_settlement_scope_12c.sql`)
- Gardé par identité de cluster jetable (`inazuma_market_disposable`, `127.0.0.1`, port `55432`/`55434`, base de test/banc).
- Verrouille `market_settlement_block` en `ACCESS EXCLUSIVE` et lève `P0001` (`12C reprise rollback refused: active settlement block exists`) tant qu’un blocage automatique actif existe.
- Supprime `market_capacity_incident`, l’index `market_settlement_block_scope`, puis les 4 colonnes ajoutées sur `market_settlement_block`, restaurant exactement le schéma 12C antérieur sans toucher aux compteurs 12B ni aux engagements.

---

## 4. Procédure exécutable de diagnostic et récupération locale

1. **Inspection des blocages automatiques actifs :**
   - Appel Kotlin `deadlines.blockedAds()` ou SQL :
     ```sql
     SELECT ad_id, offer_id, reason, recipient_user_id, technique_card_id,
            required_quantity, ad_state_id, ad_version, due_at, attempt_count, last_attempt_at
     FROM market_settlement_block
     ORDER BY detected_at, ad_id;
     ```
2. **Inspection des incidents manuels non bloquants (traçabilité exploitation) :**
   - Appel Kotlin `deadlines.capacityIncidents(adId)` ou SQL :
     ```sql
     SELECT id, ad_id, offer_id, source, actor_user_id, recipient_user_id,
            technique_card_id, required_quantity, ad_state_id, ad_version, detected_at
     FROM market_capacity_incident
     ORDER BY id;
     ```
3. **Correction sur fixture locale & reprise idempotente :**
   - Corriger la capacité du bénéficiaire sur fixture locale (ex. ramener `quantity_obtained` sous `Int.MAX_VALUE - required_quantity`).
   - Déclencher `deadlines.recoverBlocked(adId)` (exécute `wakeOutcome(adId, forceRetry = true)` : supprime la barrière de blocage dans la transaction de règlement, règle atomiquement l’échange ou l’enchère, supprime l’annonce — entraînant la disparition définitive du marqueur — et retourne `true`).
   - **Vérification du retrait effectif du marqueur et idempotence :**
     - `SELECT count(*) FROM market_settlement_block WHERE ad_id = <adId>` vaut `0`.
     - Un second appel `deadlines.recoverBlocked(adId)` retourne `false` sans double transfert, sans double vente et sans double avis.
     - Si `recoverBlocked(adId)` est invoqué **avant** correction de capacité, la transaction échoue atomiquement, le blocage reste en place (`attempt_count + 1`) et la méthode retourne `false`.
