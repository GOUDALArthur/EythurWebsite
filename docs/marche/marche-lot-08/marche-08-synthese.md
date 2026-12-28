# Marché des transferts · Lot 08 · Synthèse

**Verdict proposé** — **À relire** (preuves complètes, réserve **A07 levée** séparément avec diagnostics avant/après et tests durables, parcours intégrés Chrome → Ktor → PostgreSQL 17.12 et non-régression 04–07 vérifiés).

**Date** — 26 décembre 2026 · **Révision de départ** — `HEAD cd406939319b1caf1dea9b3960ffd2f46c666ae0` avec l’arbre de travail livré au lot 07 préservé (empreinte initiale `953cb5cbda73890bd7d0ed63b9cfdf0f3fce1745`).

---

## 1. État du lot 07 et levée de la réserve A07

- **Lot 07** — Confirmé en revue externe avec levée d’A06 et ouverture de la réserve **A07**. Consigné dans [marche-suivi.md](../marche-suivi.md) comme « 07 validé avec réserve A07 », puis réserve A07 levée séparément après preuves.
- **Diagnostic A07 avant correction** — `diagnostic-a06.mjs` : **3/3 OK** ; `diagnostic-a07.mjs` : **2 OK / 1 KO** (`lecture-interrompue` échoue : une commande confirmée réapparaît comme proposition de renvoi lorsque `sessionStorage.getItem`/`removeItem` échoue pendant l’acquittement puis redevient lisible).
- **Correctif A07 (`utils/marketMutation.ts`)** —
  1. Distinction stricte entre lecture impossible (`{ status: 'unreadable' }`) et absence vérifiée (`{ status: 'ok', intent: undefined }`).
  2. `removeMatchingIntent` vérifie `(account, scope, operationId)` avant suppression et exige la lecture de vérification post-suppression : toute erreur de lecture, de suppression ou de vérification retourne `false` et conserve `operationId` dans `runtime.consumedOpIds` (borné à 64 entrées par périmètre, et 256 runtimes inactifs max par document).
  3. Lorsque le stockage redevient lisible (`resolveEffectiveIntent`), le nettoyage de l’intention déjà consommée est retenté immédiatement avant de purger `consumedOpIds` (permettant ensuite à `pruneRuntime` de libérer la mémoire).
  4. Préservation intégrale d’une intention plus récente (ne supprime jamais un autre `operationId`), du rejeu explicite strictement identique pour une issue réellement inconnue (sans aucun rejeu automatique), et de l’isolation entre comptes (`A → B → A`).
- **Diagnostic A07 après correction (`verified`)** — `diagnostic-a07.mjs` : **3/3 OK** ; `diagnostic-a06.mjs` : **3/3 OK** ; portage durable dans `frontend/tests/marketMutation.test.mjs` (dont un cas dédié sur commande d’échange `trades/{id}/offers/{offer}/validate`) et vérification en Chrome réel (`trade.sim.browser.mjs`).

---

## 2. Périmètre livré pour le lot 08 (Offres et décisions d’échange)

- **Classification explicite des mutations (`utils/marketMutation.ts`, `stores/marketStore.ts`, `MarketSeller.vue`)** — Abandon de la détection par simple suffixe `/reject`. `classifyMutationPath(scope, path)` distingue explicitement type (`AUCTION`/`TRADE`), cible (`adId`, `offerId`), action (`trade_offer_create`/`edit`/`withdraw`/`validate`/`reject`/`accept`, `trade_wishes`, `trade_cancel`, etc.) et caractère terminal (`closesAdForActor`). Un refus d’offre d’échange (`trade_offer_reject`) ou un retrait (`trade_offer_withdraw`) ne purge jamais l’annonce localement sur le suffixe : il impose une relecture des droits (`syncMarket()`), qui ne ferme la fiche que si le serveur confirme la perte d’accès ou la clôture (ex. dernier refus/retrait en `AWAITING_DECISION`).
- **Présentation des offres (`MarketAdDetailModal.vue`, `MarketTradePanel.vue`, `MarketTradeOfferCard.vue`)** —
  - À gauche : lot vendeur complet de 1 à 16 cartes trié par rareté décroissante puis Full Art / Foil / Prismatique avec zoom Collection et inspection des techniques, infobulle des souhaits accessible par icône (cartes statiques, quantité sous la carte uniquement > 1), actions vendeur du 06 (`MarketSeller.vue`) ou bouton « Faire une offre » / « Annuler l'offre ».
  - À droite : trois grilles empilées sans titre visible (`VALIDATED` vert atténué dépliée, `REJECTED` rouge atténué repliée, `PENDING` gris repliée), masquage des sections vides, aucune section `ACCEPTED`, offres personnelles en tête et en jaune (y compris refus multiples), ouverture automatique des sections contenant une offre personnelle et conservation des replis manuels lors des relectures.
  - Aperçus d’offres en éventail de 3 cartes max (`+x` uniquement pour les exemplaires masqués, 16 → `+13`), sans clic ouvrant de modale. Infobulle interactive téléportée et bornée dans la zone visible (défilement jusqu’à 16 cartes, cartes statiques, pseudonyme uniquement si public, maintien 300 ms au survol/focus, accès tactile explicite, fermeture Échap par couche, une seule infobulle active à la fois). Boutons d’action avec SVG Bootstrap (`bi-cash-stack`, `bi-check-lg`, `bi-x-lg`, `bi-pencil-square`, `bi-trash3`) dans l’infobulle.
- **Composition, édition et sélection (`MarketTradeOfferEditor.vue`, `MarketTradeLotComparison.vue`, `ConfirmationDialog.vue`, `utils/trade.ts`)** —
  - Éditeur à droite sans aucun brouillon persisté (`sessionStorage` vierge côté offres, brouillon de publication du 06 intact).
  - Réutilisation de `PlayerCardSelector` → `UserCardList` : tous les modèles possédés (indépendants des souhaits), 1 à 16 exemplaires distincts en chaînes décimales exactes (`> 2^53` pris en charge), vérification d’éligibilité **avant** tout ajout automatique d’un exemplaire unique, découpage par paquets ≤ 16 sur les modèles très possédés (20 exemplaires → `[16, 4]`), séparation stricte des appels de candidats (`previouslyRejected` ignoré sur les paquets) et de la vérification exacte du lot choisi (`POST T/selection` dédupliqué, état « vérification en cours » distinct du refus antérieur).
  - Règles d’éligibilité : cartes verrouillées exclues (`🔒`), délai de remise en vente autorisé en offre d’échange, incompatibilité d’ancien propriétaire signalée par `⛔` + « Cet exemplaire ne peut pas être proposé dans cet échange. » sans fuite d’identité ni d’historique, contrôle de l’autre sens (`compatible=false`), blocage des ensembles antérieurement refusés (indépendant de l’ordre, motif au survol/focus).
  - Création et édition `PENDING` : présélection par `userCardId`, reprise exacte de `myAnonymous` (y compris `false`), préférence commune par compte pour une nouvelle offre, interdiction d’enregistrer un ensemble d’exemplaires inchangé même après changement de visibilité.
  - Confirmations (`ConfirmationDialog.vue` en largeur adaptée `wide`) : deux lots complets côte à côte sur bureau et empilés à 375 px pour création, édition et acceptation manuelle ; confirmation obligatoire pour le retrait ; validation et refus directs sans confirmation.
  - Concurrence : perte du droit d’édition ou clôture pendant l’édition → fermeture immédiate de l’éditeur et de toute confirmation périmée + modale explicative prioritaire sur l’avis générique de fermeture ; changement de version sans perte de droit → maintien de l’éditeur, annulation d’une confirmation périmée et revérification ; refus absolu d’accepter une version d’offre différente de celle examinée.
- **Correction mobile 375 px de la fiche d’enchère du 07** — Ajout de `min-w-0` sur les colonnes et conteneurs flex de `MarketAdDetailModal.vue` et `MarketAuctionBidPanel.vue` + `size="1"` sur le champ de mise, supprimant le bord droit serré à 375 × 812 (vérifié en capture `S00`).

---

## 3. Résultats de vérification (`verified`)

| Catégorie | Résultat `verified` | Détail |
|---|---|---|
| **Diagnostics externes (Node 24.22.1)** | **13 OK / 0 KO / 1 IGNORÉ** | `diagnostic-a06.mjs` 3/3, `diagnostic-a07.mjs` 3/3, `diagnostic-06-reprise.mjs` 4/4, `diagnostic-06.mjs` 3 OK / 1 IGNORÉ (R2). |
| **Tests durables Node (Node 24.22.1)** | **60 OK / 0 KO / 0 IGNORÉ** | Couvre A06, A07, R1–R4, D1–D5, U03–U15, X02, X05–X08, X12, X15–X16, fusion, placements, publication. |
| **Suite JVM + PostgreSQL 17.12 jetable** | **97 OK / 0 KO / 0 IGNORÉ** | Inclut les 3 parcours intégrés Chrome → Ktor → PostgreSQL (`localBrowser`, `lot07AuctionBrowser`, `lot08TradeBrowser`), `x13AndX14DecisionLifecycleAndCooldowns`, `TradeTest` (A04, T01–T16), `AuctionTest`, `MarketCoreTest`, `MarketNavigationTest` (17/17). |
| **Chrome simulés (distincts de la JVM)** | **4 OK / 0 KO** | `trade.sim.browser.mjs`, `auction.sim.browser.mjs`, `market.browser.mjs`, `fusion.browser.mjs` (Collection, Fusion, Transfert, LineupEditor). |
| **Compilations & builds** | **2 OK / 0 KO** | `vue-tsc -b && vite build` hors `dist/` (`9,62 s`), `:site-backend:compileKotlin` OK. |
| **Visuels inspectés** | **24 PNG (1440×900 & 375×812)** | 14 PNG Ktor/PostgreSQL + 10 PNG simulations ; 0 débordement horizontal (y compris 768×1024 et enchère 07 à 375 px). |

---

## 4. Limites connues et réserves conservées

- **Rechargement complet pendant indisponibilité persistante du stockage (A07)** — La protection anti-résurrection `consumedOpIds` vit dans la mémoire du document tant que le stockage reste illisible. Si `sessionStorage` refuse durablement la suppression puis que l’utilisateur force un rechargement complet du document (F5) alors que le stockage redevient lisible ensuite, la mémoire JS est réinitialisée et l’entrée non effacée côté navigateur ne peut plus être distinguée d’une intention pendante (le serveur reste néanmoins idempotent via `market_command` pendant `validMinutes` et rejette tout conflit de version/état ensuite). Dès que le stockage redevient lisible **avant** un rechargement complet, le nettoyage différé supprime effectivement la clé.
- **Environnement de test local** — PostgreSQL 17.12 local jetable exclusivement (`127.0.0.1:55913`, vérifié avant/après puis arrêté, 0 port résiduel). Authentification par JWT synthétiques locaux, résolveur de pseudonymes synthétique, référentiels hors marché simulés en navigateur, horloge de test sur le serveur embarqué et relectures explicites `syncMarket()` déclenchées entre comptes (le temps réel SSE et les avis/récapitulatifs relèvent du lot 09).
- **Aucun changement de schéma ni migration**, aucun accès Supabase/Auth distant, `frontend/dist` préservé, aucun commit ni déploiement.
