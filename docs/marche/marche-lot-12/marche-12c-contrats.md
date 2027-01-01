# Inazuma TCG · Lot 12C — Contrats techniques, données, transactions et récupération

---

## 1. Inventaire 12B réutilisé et delta SQL 12C

### 1.1 Structures 12B vérifiées et réutilisées sans modification
L’inventaire de la base 12B (`20261229120000_technique_stock.sql`) confirme que l’essentiel du schéma marché technique existait déjà et a été réutilisé tel quel sans recréer de table ni réinitialiser de compteur existant (décision 339) :
- `inventory_technique` (`user_id`, `card_id`, `quantity_obtained` `O`, `quantity` `H`, `quantity_bound` `B`, `quantity_consumed` `C`, `first_obtained_at`, `integer` non négatifs, contraintes `H <= O`, `B <= H`, `H + C <= O`).
- `technique_delay` (`id`, `user_id`, `card_id`, `expires_at`, `remaining`) et `technique_allocation` (`delay_id`, `offer_id`, `quantity`).
- `to_sell_technique` (`ad_id`, `technique_card_id`, `quantity`), `to_form_technique` (`offer_id`, `technique_card_id`, `quantity`), `trade_wish_technique` (`ad_id`, `technique_card_id`, `quantity`), `auction_sale_technique` (`id`, `technique_card_id`, `quantity`, `price`, `sold_at`).
- Fonctions SQL `technique_reserved`, `technique_delayed`, `technique_allocated`, `technique_check()` et table de reçus durables `technique_operation_receipt` + protections d’idempotence `market_operation`.

### 1.2 Delta SQL 12C (`migrations/20261230120000_market_techniques_12c.sql`)
Migration additive et idempotente, vérifiant d’abord la présence de toutes les tables et colonnes 12B avant création :
- **`market_settlement_block`** : trace durable d’un blocage technique au règlement (notamment dépassement tardif de capacité `O + q > Int.MAX_VALUE`) :
  - `ad_id bigint PRIMARY KEY REFERENCES ad ON DELETE CASCADE`
  - `reason text NOT NULL CHECK (btrim(reason) <> '')`
  - `recipient_user_id uuid NOT NULL`
  - `technique_card_id bigint NOT NULL REFERENCES technique_card`
  - `required_quantity integer NOT NULL CHECK (required_quantity > 0)`
  - `detected_at timestamptz NOT NULL DEFAULT now()`, `last_attempt_at timestamptz NOT NULL DEFAULT now()`, `attempt_count integer NOT NULL DEFAULT 1 CHECK (attempt_count > 0)`
  - Index `market_settlement_block_recipient(recipient_user_id, technique_card_id)`.
  - **Sécurité :** `ENABLE ROW LEVEL SECURITY`, `REVOKE ALL` sur `PUBLIC`, `anon`, `authenticated`, `service_role`, contrôle explicite d’absence de privilège hérité pour `anon`/`authenticated`, `GRANT SELECT, INSERT, UPDATE, DELETE TO service_role`.
- **`trade_offer_author_state`** : index `ON trade_offer(user_id, state_id, ad_id)` accélérant l’identification des offres `PENDING` d’un auteur lors d’une baisse de `F`.

---

## 2. Retour local et limites après premières opérations mixtes

Script : `backend-root/inazuma-tcg/rollback/20261230120000_market_techniques_12c.sql`.
- **Gardes obligatoires :** exécutable uniquement sur cluster jetable local (`cluster_name = 'inazuma_market_disposable'`, `127.0.0.1`, port `55432` ou `55434`, base de test/banc) avec écrivains arrêtés.
- **Garde de données :** verrouille `market_settlement_block` en `ACCESS EXCLUSIVE` et lève `P0001` (`12C rollback refused: active settlement block exists`) si au moins un blocage actif existe.
- **Effet :** supprime `trade_offer_author_state` et `market_settlement_block` sans toucher aux données 12B (compteurs `O/H/B/C`, `first_obtained_at`, reçus, annonces joueur, favoris, avis).
- **Limites après premières opérations mixtes ou techniques :**
  1. Le rollback SQL 12C ne supprime pas les lignes déjà créées dans `to_sell_technique`, `to_form_technique`, `trade_wish_technique`, `auction_sale_technique`, `technique_delay`, `technique_allocation` ni les avis `market_notice` en `payloadVersion: 2`.
  2. Revenir à un binaire applicatif 12B **après** la première création d’annonces ou d’avis techniques rendrait ces annonces illisibles (absence de `LEFT JOIN` sur `to_sell` en 12B) et empêcherait l’interprétation des champs `items`/`givenItems` v2.
  3. Un retour vers 12B en local n’est donc sans perte qu’**avant** toute opération technique/mixte, ou via restauration complète du cliché de base 12B antérieur.

---

## 3. Contrats HTTP et compatibilité

### 3.1 Règles communes d’entrée et de compatibilité
- **Chaînes décimales positives :** `techniqueCardId` et `quantity` sont fournis sous forme de chaînes décimales strictement positives (`^[1-9][0-9]*$`) ; zéro, négatif, décimal, scientifique ou dépassement de borne (`Int.MAX_VALUE` pour lots, `Long.MAX_VALUE` pour souhaits) sont rejetés (`400`, `invalid_request` / `invalid_lot` / `invalid_wishes`).
- **Liste blanche de champs :** tout champ inconnu est rejeté avant écriture.
- **Compatibilité joueur et empreintes d’idempotence :**
  - Les requêtes joueur historiques (`cardIds`, `wishes`) sans `techniques`/`techniqueWishes` conservent exactement leurs payloads, leur validation et leur empreinte `market_operation` (vérifié dans `C01`, `AuctionTest`, `TradeTest`).
  - L’empreinte d’idempotence inclut tous les paramètres significatifs (`cardIds`, `techniques`, `wishes`, `techniqueWishes`, prix, durée, `beginAt`, `anonymous`, `autoReject`, `action`, `offerId`, `version`). Un rejeu identique retourne la même réponse ; une clé réutilisée avec un paramètre modifié échoue (`409`, `command_conflict`).
- **Agrégation et doublons :**
  - Répétitions d’un même `techniqueCardId` dans un lot ou un souhait → quantités additionnées en contrôle de borne exact avant écriture (ex. `71×7 + 71×7 → 71×14`).
  - Doublon d’un même exemplaire joueur (`cardIds`) → rejeté (`400`).
- **Distinction identifiants :** `technique_card.id` (`techniqueCardId`, édition précise) ≠ `technique.id` (`techniqueId`, technique de base). La règle de chevauchement (décision 331) compare `techniqueCardId` entre les deux côtés effectifs : même édition des deux côtés interdite (même si quantités différentes), deux éditions distinctes de la même technique admises.
- **Sélecteurs et disponibilité :** `playerIds` reste absent ; les sélecteurs exposent uniquement `isAvailable = true` (`availableModels`, `availableTechniqueModels`).

### 3.2 Bornes de lots et souhaits
| Objet | Règle |
|---|---|
| **Enchère (`POST /auctions`)** | Exactement `1` unité : soit `cardIds` de taille 1 (sans `techniques`), soit `techniques` totalisant exactement `1` (sans `cardIds`). Jamais mixte, jamais vide, jamais `≥ 2`. |
| **Annonce d’échange (`POST /trades`) & Proposition (`CREATE`/`EDIT`)** | Somme `cardIds.size + sum(techniques.quantity)` dans `[1, 16]`. Toutes combinaisons admises (joueur seul, technique seul, mixte). |
| **Souhaits (`wishes` + `techniqueWishes`)** | Facultatifs et indicatifs (aucune obligation de correspondance). Au plus `16` clés distinctes toutes familles confondues : clés joueur `(PLAYER, modelId, foil, maxed)` selon `mergeWishes` + clés technique `(TECHNIQUE, techniqueCardId)`. Les quantités souhaitées ne consomment pas de place supplémentaire et sont bornées à `Long.MAX_VALUE`. |

### 3.3 Exemples HTTP (extraits réels du banc local `final-session/live-12c-proof.json`)

**Création d’une enchère technique (`POST /api/inazuma/market/auctions`) :**
```json
// Requête
{
  "operationId": "01a2c72f-9e60-894f-9de0-150cf4df7b9e",
  "techniques": [{ "techniqueCardId": "71", "quantity": "1" }],
  "startingPrice": "20",
  "reservePrice": "50",
  "durationMinutes": 30,
  "anonymous": false,
  "autoReject": false
}
// Réponse 200
{ "ok": true }
```

**Détail d’une enchère technique (`GET /api/inazuma/market/auctions/2`) :**
```json
{
  "id": "2",
  "version": "1",
  "state": "ACTIVE",
  "serverTime": "2026-12-30T12:41:56.835530Z",
  "beginAt": "2026-12-30T12:41:56.458648Z",
  "endAt": "2026-12-30T13:11:56.458648Z",
  "technique": {
    "techniqueCardId": "71",
    "techniqueId": "9",
    "quantity": "1",
    "name": "Main Celeste",
    "rarityId": "4",
    "elementId": "1",
    "typeId": "1",
    "imageUrl": "/images/techniques/71.png"
  },
  "canBid": true
}
```

**Création d’un échange mixte (`POST /api/inazuma/market/trades`) :**
```json
// Requête
{
  "operationId": "01a2c72f-a4fd-8e09-b6d4-55d866b2bb5b",
  "cardIds": ["401"],
  "techniques": [{ "techniqueCardId": "71", "quantity": "2" }],
  "techniqueWishes": [{ "techniqueCardId": "72", "quantity": "1" }],
  "durationMinutes": 60,
  "anonymous": false
}
// Réponse 200
{ "ok": true }
```

**Filtres publics (`GET /api/inazuma/market/ads`) :**
- Nouveaux paramètres query sur `tab=MARKET` uniquement :
  - `family=PLAYER|TECHNIQUE` (un lot mixte répond à `PLAYER` et à `TECHNIQUE`, sans doublon sur chaque requête).
  - `techniqueCardId=<id>`, `techniqueId=<id>`, `techniqueTypeIds=<id1,id2,...>`.
- **Même carte compatible :** les critères cumulés visant une carte (ex. `elementIds` + `rarityIds`) sont évalués sur une même carte (joueur ou technique) du lot ; deux cartes distinctes satisfaisant chacune un critère ne provoquent pas de faux positif (prouvé en `C14`).
- **Compteurs et tris :** `cardCount` compte les unités totales (`nb joueurs + sum(techniques.quantity)`), `LOT_ASC` / `LOT_DESC` trient sur ce total d’unités, `previewCards` agrège jusqu’à 3 vignettes (joueurs + techniques avec `quantity`).
- **Catalogue (`GET /api/inazuma/market/catalog`) :** ajoute `techniqueModels`, `ownedTechniqueCardIds`, `discoveredTechniqueCardIds` ; **aucun** compteur personnel (`O/H/B/C/R/D/I/F/P`).
- **Inventaire privé (`GET /api/inazuma/market/inventory`) :** ajoute `techniques[]` avec `obtained`, `held`, `bound`, `consumed`, `reserved`, `delayed`, `allocated`, `tradable`, `publishable`, `nextAvailableAt`.
- **Cartes techniques (`GET /api/inazuma/cards/techniques`) :** en public sans `userId`, aucun compteur personnel ni `nextAvailableAt` ; en privé pour le propriétaire (`userId` = sujet JWT), expose les quantités et `nextAvailableAt` ; `403` si `userId` appartient à un autre compte.

### 3.4 Signature `previously_rejected` (Décision 332)
Lors d’un `CREATE` ou `EDIT` d’offre sur une annonce `adId` par un auteur `u`, la signature normalisée est comparée aux offres `REJECTED` de `(adId, u)` :
- Liste triée croissante des `playerCardId` (éventuellement vide), **ET**
- Liste triée croissante des couples agrégés `(techniqueCardId, quantity)` (éventuellement vide).
- L’ordre de saisie, le fractionnement (`71×1 + 71×2` ≡ `71×3`) et le drapeau `anonymous` sont ignorés.
- Une quantité différente ou le remplacement d’un exemplaire change la signature.
- Indépendant entre auteurs et entre annonces ; détail d’une offre refusée toujours lisible même si le stock de l’auteur tombe à `H=0` (lecture `to_form_technique` indépendante de `inventory_technique`).

---

## 4. Avis versionnés (`market_notice`) et événements SSE

### 4.1 Versioning des avis
- **Avis joueur seul (v1 conservé) :** pas de champ `payloadVersion` (ou implicite v1), conserve strictement `models` (et `given` pour échange) afin de garantir la rétrocompatibilité totale des anciens avis et tests existants.
- **Avis impliquant au moins une technique (v2) :** `payloadVersion: 2`, champs quantifiés `items` et (pour échange) `givenItems`, chaque entrée portant `{ family: "PLAYER", modelId, quantity }` ou `{ family: "TECHNIQUE", techniqueCardId, quantity }`, tout en conservant `models` / `given` pour le volet joueur éventuel :
```json
{
  "payloadVersion": 2,
  "models": ["202"],
  "given": ["201"],
  "items": [
    { "family": "PLAYER", "modelId": "202", "quantity": "1" },
    { "family": "TECHNIQUE", "techniqueCardId": "72", "quantity": "1" }
  ],
  "givenItems": [
    { "family": "PLAYER", "modelId": "201", "quantity": "1" },
    { "family": "TECHNIQUE", "techniqueCardId": "71", "quantity": "2" }
  ]
}
```
- **Clés polymorphes côté client (`marketRealtime.ts`) :** `${family}:${id}` garantit qu’un joueur `#8` et une technique `#8` ne fusionnent jamais.

### 4.2 Flux SSE (`GET /api/inazuma/market/events`)
- Émission strictement **après commit** PostgreSQL via `NOTIFY` sur le relais dédié.
- **Routage strict par destinataire :**
  - Public : `ad.published`, `ad.updated`, `ad.closed`, `bid.placed` (sans aucun compteur de stock privé).
  - Privé (au seul propriétaire/participant autorisé) : `offer.received`, `offer.updated`, `offer.withdrawn`, `offer.validated`, `offer.rejected`, `notice.created`, `inventory.changed`, `balance.changed`.
  - Exemple de signal privé capturé (`final-session`) : `event: inventory.changed` / `data: {"scope":"inventory"}` — ne transporte aucun chiffre de stock ; le client relit l’état autoritatif via `GET /inventory`, `GET /notices`, `GET /ads/{id}` sans addition locale.
- Reconnexion, coupure du relais (`resync`), doublons d’événements et versions obsolètes convergent par relecture ; perte d’accès privé ferme l’accès au détail privé (`404` / masquage).

---

## 5. Matrice des cycles, mouvements de stock et délais

Notations : `H` détenu, `B` lié, `C` consommé, `R` réservé (`to_sell_technique` actif/programmé/décision + `to_form_technique` validé), `D` différé actif (`expires_at > at`), `I` part différée imputée active (`technique_allocation` sur tranche `expires_at > at`), `O` cumul obtenu.
Formules : **Apprendre** `H − R`, **Proposer/Réserver en réponse** `F = H − B − R`, **Publier** `P = F − (D − I)`.

| Opération | Effet `H / O / B / C` | Effet `R` | Effet `D / I` (priorité `expires_at DESC`) | Purge `PENDING` |
|---|---|---|---|---|
| **Publication (active ou programmée)** | Aucun | `+q` dès création (`0` nouveau débit à l’activation) | Exige `P >= q`, aucune imputation | Oui (`F` baisse de `q`) |
| **Création / édition `PENDING`** | Aucun | `0` | Exige `F >= q` | Non |
| **Validation (`PENDING → VALIDATED`)** | Aucun | `+q` | Impute `min(q, D−I)` sur tranches actives en `expires_at DESC` (`I` augmente) | Oui (`F` baisse de `q`) |
| **Retrait / refus d’offre `VALIDATED`** | Aucun | `-q` | Supprime ses `technique_allocation` (`I` baisse) sans recréditer `D` ni `H` | Non |
| **Annulation / invendu d’annonce** | Aucun | `-q` | Ajoute délai vendeur `72 h` depuis clôture effective (sauf fin active d’échange sans aucune ligne d’offre restante) | Non |
| **Acceptation directe (`PENDING`)** | Cédant `H -q` (`O,B,C,first_obtained_at` intacts) ; bénéficiaire `H +q, O +q` | `0` | Cédant consomme `D−I` en `expires_at DESC` ; bénéficiaire reçoit délai `72 h` sur `q` à l’instant commun | Oui côté cédant (`F` baisse de `q`) |
| **Acceptation validée (`VALIDATED`)** | Cédant `H -q` (`O,B,C,first_obtained_at` intacts) ; bénéficiaire `H +q, O +q` | `-q` (solde sa propre réservation) | Consomme `D` sur les tranches imputées de l’offre puis solde les allocations ; bénéficiaire reçoit délai `72 h` sur `q` | Non sur le lot déjà réservé (sauf autres sorties) |
| **Apprentissage libre (`B == 0`)** | `H -1, C +1` | `0` | Consomme `1` sur tranche libre (`D−I`) en `expires_at DESC` | Oui (`F` baisse de `1`) |
| **Apprentissage lié (`B > 0`)** | `H -1, B -1, C +1` | `0` | Aucun (`F` inchangé) | Non |
| **Liaison (`bind` fixture) / Ajustement baisse** | `B +k` ou `H -k` | `0` | Ajuste tranches si retrait sous délai | Oui (`F` baisse) |
| **Échéance d’une tranche (`expires_at <= at`)** | Aucun | `R` inchangé | Tranche et son imputation ignorées/purgées simultanément (`D` et `I` baissent ensemble) | Non |

- **Règle de purge des `PENDING` :** après toute baisse de `F`, chaque offre `PENDING` affectée de l’auteur est réévaluée **individuellement** contre l’état final complet (sans sommer les besoins entre offres). Les seules offres impossibles sont supprimées physiquement en entier (y compris leurs exemplaires joueur), sans jamais devenir `REJECTED` et sans restauration lors d’un crédit ultérieur. Si une annonce affectée est déjà arrivée à échéance (`protectExpiry`), l’opération échoue proprement (`MarketConflict`) sans mutation partielle.

---

## 6. Transaction commune, ordre de verrouillage et capacités

### 6.1 Ordre de verrouillage global (12A)
Toute écriture s’exécute dans une unique transaction physique PostgreSQL (sans `marketWrite` imbriqué). Les participants et dépendances sont découverts avant verrouillage, puis verrouillés dans un ordre strict et déterministe :
1. **Verrou de graphe** (`pg_advisory_xact_lock`, lorsque l’opération touche l’éligibilité/échéances multi-annonces).
2. **Annonces racines (`ad`)** triées par `ad_id ASC` (`FOR UPDATE`).
3. **Comptes (`users`)** triés par `user_id ASC` (`FOR UPDATE`) — couvre également les premières acquisitions concurrentes de lignes `inventory_technique` non encore existantes (évite tout deadlock d’insertion `ON CONFLICT`).
4. **Exemplaires joueur (`user_player_card`)** triés par `card_id ASC` (`FOR UPDATE`).
5. **Stocks techniques (`inventory_technique`)** triés par `(user_id ASC, card_id ASC)` (`FOR UPDATE`), suivis des tranches `technique_delay` correspondantes.
6. Relecture et vérification intégrale sous verrous avant tout débit/crédit ; reprises bornées sur conflit de sérialisation (`40001`).

### 6.2 Contrôle de capacité et procédure de récupération locale
- **À l’engagement (création, offre, enchère) :** vérification que pour chaque `(bénéficiaire, techniqueCardId)` recevant `q`, `O + q <= Int.MAX_VALUE` et `H + q <= Int.MAX_VALUE` (et `canBid = false` si l’enchérisseur ne peut pas recevoir). Rejet immédiat si capacité déjà saturée.
- **Au règlement (acceptation manuelle ou échéance automatique) :** vérification rejouée sous verrou avant tout transfert. Si un dépassement tardif survient (ex. crédit hors marché entre l’engagement et le règlement) :
  1. Levée de `CapacityOverflowException` → **rollback atomique complet** de la transaction métier (aucun débit/crédit de stock, d’or, de joueur, de délai, d’historique ou d’avis ; tous les engagements restent intacts).
  2. Enregistrement/mise à jour dans `market_settlement_block` (transaction autonome dédiée) : `ad_id`, `reason`, `recipient_user_id`, `technique_card_id`, `required_quantity`, `detected_at`, `last_attempt_at`, `attempt_count`.
  3. **Anti-boucle et non-blocage des autres annonces :** `MarketDeadlines.candidates()` exclut les `ad_id` présents dans `market_settlement_block`, permettant au balayage de traiter normalement toutes les autres annonces arrivées à échéance.
  4. **Procédure de récupération locale (après correction de capacité sur fixture/exploitation) :**
     - Corriger la capacité du bénéficiaire (ex. ajustement `inventory_technique` sur fixture locale).
     - Appeler `MarketDeadlines.recoverBlocked(adId)` (ou `wake(adId)` après levée du blocage), qui supprime la ligne `market_settlement_block` et rejoue le règlement dans la transaction atomique standard.
     - **Idempotence :** un second appel à `recoverBlocked(adId)` ou `wake(adId)` après règlement est sans effet (retourne `false`, aucun double transfert ni double avis).
  5. **Arbitrages restants :** aucun délai métier automatique, aucune annulation unilatérale et aucun déblocage destructif n’ont été inventés ; un arbitrage produit reste nécessaire si une résolution automatique après un certain délai est souhaitée en production.
