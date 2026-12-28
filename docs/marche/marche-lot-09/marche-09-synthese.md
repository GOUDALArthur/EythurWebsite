# Marché des transferts · Lot 09 · Synthèse

**Verdict proposé** — **À relire** (chaîne temps réel authentifiée SSE + relais PostgreSQL `LISTEN`/`NOTIFY` double instance démontrée de bout en bout entre sessions Chrome indépendantes sur Ktor Netty et PostgreSQL 17.12 réels, sans aucun appel `syncMarket()` forcé, rechargement ni injection sur la fenêtre de preuve ; Y01–Y16, régressions 02–08, diagnostics A06/A07 et revue visuelle bureau/mobile complets).

**Date** — 27 décembre 2026 · **Révision de départ** — `HEAD cd406939319b1caf1dea9b3960ffd2f46c666ae0` avec l’état de travail réel des lots 07 et 08 préservé (empreinte initiale de `git status --porcelain=v1 -uall | git hash-object --stdin` = `ec13b36acfaffd3ea208b22e771e9368580f0b21`).

---

## 1. Validation externe du lot 08 et levée de la réserve A07

- **Lot 08 validé en revue externe** et **réserve A07 levée** sur les scénarios demandés, consignés dans [marche-suivi.md](../marche-suivi.md) et recontrôlés dans le passage final `verified` (`diagnostic-a06.mjs` **3/3 OK**, `diagnostic-a07.mjs` **3/3 OK**, `marketMutation.test.mjs` et `trade.sim.browser.mjs` OK).
- **Limite A07 conservée** : en cas de rechargement complet du document (F5) pendant une indisponibilité persistante du stockage (`sessionStorage`) suivie d’un retour de lisibilité, la mémoire JS (`consumedOpIds`) est réinitialisée ; l’idempotence serveur (`market_command`) et le contrôle de version empêchent néanmoins tout double effet.

---

## 2. Périmètre livré pour le lot 09 (Temps réel, diodes et avis)

### Backend (`backend-root/inazuma-tcg`, `site-backend`)

- **Traçabilité et producteurs réels (`MarketTransactions.kt`, `MarketNotifications.kt`, `MarketCards.kt`, `AuctionService.kt`, `TradeService.kt`, `LineupService.kt`, `DebugService.kt`)** — Chaque transition métier (publication, ouverture, enchère, prolongation, décision privée, vente/invendu, création/édition/validation/refus/retrait/acceptation/rejet en bloc d’offre, annulation volontaire, suppression indirecte `clearOthers`, fusion `fuse`, destruction debug `removePlayer` et acquittement/purge d’avis) produit des signaux internes structurés avec capture des destinataires avant suppression (`AdVisibilitySnapshot`) et préservation intégrale des `Invalidation` et `MarketEvents` existants. Zéro diffusion avant `COMMIT`, après `ROLLBACK` ou lors d’un rejeu idempotent.
- **Transport SSE authentifié et avis temporaires (`MarketRealtimeRoutes.kt`, `HTTP.kt`)** —
  - `GET /api/inazuma/market/events` (`auth-jwt`, rejet `400` de tout jeton en URL, `Cache-Control: private, no-store, no-cache, no-transform`, `X-Accel-Buffering: no`, enregistrement session avant la trame initiale `connected`, keepalive léger et coupure proactive à expiration JWT).
  - `GET /api/inazuma/market/notices` (lecture pure sans effet, `private, no-store`, filtre strict sujet + `created_at > now() - 7j`, tri stable `created_at ASC, id ASC`, pagination bornée à `100` + `hasMore`, champ `role` sur `AUCTION_UNSOLD` tout en préservant les clés exactes de `AUCTION_WON`/`AUCTION_SOLD`/`TRADE_COMPLETED`).
  - `POST /api/inazuma/market/notices/ack` (`1..100` identifiants `bigint` positifs en chaînes décimales, suppression idempotente stricte sur `(user_id, id)`, ignore silencieusement les identifiants étrangers/inconnus/expirés, diffuse `notices.changed` + `alerts.changed` aux autres sessions du sujet).
- **Relais interprocessus PostgreSQL `LISTEN`/`NOTIFY` (`MarketRealtime.kt`, `InazumaModule.kt`)** — `pg_notify('inazuma_market_events', ?)` transactionnel borné à `<= 7 000 octets UTF-8` (découpage / coalescence `resync`), remise locale post-commit avec dédoublonnage d’écho (`4 096` `batchId`), session JDBC dédiée hors du pool métier Hikari à 3 connexions (`hikariActive = 0`), reconnexion exponentielle avec dispersion (`200 ms → 5 s`) et `resync (relay_reconnected)`, file bornée `Channel(64)` non bloquante par session (coalescence `buffer_overflow` sur lecteur lent) et arrêt propre avec Ktor.

### Frontend (`frontend/src/lib/api`, `frontend/src/modules/inazuma-tcg`)

- **Flux SSE unique, reprise et `A → B → A` (`apiStream.ts`, `utils/marketRealtime.ts`, `services/marketRealtimeService.ts`, `stores/marketRealtimeStore.ts`, `views/InazumaLayout.vue`)** — Une seule connexion SSE authentifiée par `InazumaLayout` monté (conservée lors des navigations vers `Home`, `Market`, `Collection`, `BoostersHome`, `Fusion`, `TeamBuilder`, `LineupEditor`), parseur UTF-8 fragmenté/multi-trames/CRLF, dédoublonneur borné, reconnexion progressive avec dispersion (zéro boucle sur `401`/`403`), reprise sur `online`/`visibilitychange`, réconciliation après connexion et annulation par époque sur changement de compte (`A → B → A`).
- **Synchronisation ciblée, grilles stables et écrans hors marché (`stores/marketSignalStore.ts`, `stores/marketStore.ts`, `views/Market.vue`, `MarketTradeOfferEditor.vue`, `MarketPublish.vue`, `Collection.vue`, `BoostersHome.vue`, `Fusion.vue`, `TeamBuilder.vue`, `LineupEditor.vue`)** — Bus léger `marketSignalStore` (`balanceVersion`, `inventoryVersion`, `lineupsVersion`) évitant tout couplage vers `marketStore` depuis les écrans hors marché ; préservation des modifications non sauvegardées de `LineupEditor` ; revalidation et neutralisation de confirmation dans `MarketTradeOfferEditor` sur changement d’inventaire même à version d’annonce inchangée ; mises à jour coalescées en place sur les encarts chargés, emplacements neutres + bandeau discret sur ajout/disparition/réordonnancement, purge immédiate des données interdites et absence de push direct sur le compteur de favoris.
- **Diodes, avis globaux et récapitulatif temporaire (`MarketToastHost.vue`, `MarketRecapDialog.vue`)** — Diode jaune contrastée sur l’accueil (`Home.vue`, alertes + résultats en attente, sans ouverture automatique du récapitulatif), sur les onglets personnels et les annonces (hors pagination, extinction participant locale après consultation du détail uniquement, dégradation mémoire si `localStorage` indisponible). Avis non bloquants visibles sur toutes les pages du module (groupement des refus terminaux, suppressions/retraits silencieux, positionnement mobile bas d’écran 375 px). Récapitulatif unique à la première ouverture du Marché figeant le sous-ensemble effectivement rendu (`flush: 'post'`), préservant les arrivées concurrentes, retentant uniquement les IDs présentés et synchronisant les autres appareils sans fermer le dialogue encore lu par l’utilisateur.

---

## 3. Résultats mesurés (`verified`)

| Catégorie | Référence (`ref`) | Passage final (`verified`) | Détail |
|---|---|---|---|
| **Diagnostics externes (Node 24.22.1)** | 13 OK / 0 KO / 1 IGNORÉ | **13 OK / 0 KO / 1 IGNORÉ** | `diagnostic-a06` 3/3, `diagnostic-a07` 3/3, `diagnostic-06-reprise` 4/4, `diagnostic-06` 3/4 + 1 IGNORÉ motivé (R2). |
| **Tests durables Node (Node 24.22.1)** | 60 OK / 0 KO / 0 IGNORÉ | **67 OK / 0 KO / 0 IGNORÉ** | +7 tests `realtime.test.mjs` (Y01, Y03, Y04, Y10, Y11, Y12, Y13, Y15) + 60 régressions 02–08 intactes. |
| **Suite JVM + PostgreSQL 17.12 jetable** | 97 OK / 0 KO / 0 IGNORÉ | **103 OK / 0 KO / 0 IGNORÉ** | +6 tests `MarketRealtimeTest` dont `lot09RealtimeDualInstanceBrowser` (4 parcours Chrome intégrés comptés une seule fois dans la JVM : `localBrowser`, `lot07AuctionBrowser`, `lot08TradeBrowser`, `lot09RealtimeDualInstanceBrowser`). |
| **Chrome simulés (hors JVM)** | 4 OK / 0 KO | **5 OK / 0 KO** | `realtime.sim.browser.mjs` (6,71 s) + `trade.sim.browser.mjs` (12,11 s), `auction.sim.browser.mjs` (5,80 s), `market.browser.mjs` (17,66 s), `fusion.browser.mjs` (43,04 s). |
| **Compilations & builds** | OK | **3 OK / 0 KO** | `vue-tsc -b` (`4,78 s`), `vite build` hors `dist/` (`4,42 s`, 391 modules), `:site-backend:compileKotlin` (`14,35 s`). |
| **Visuels inspectés** | — | **20 PNG (1440×900 & 375×812)** | 14 PNG réels Ktor/PG (`R01`–`R07`) + 6 PNG simulés (`S01`–`S03`), 0 erreur console/page, 0 débordement horizontal. |

### Mesures clés temps réel (`verified`)

- **Latences inter-instances réelles (Chrome → Ktor #1 ↔ PG `LISTEN`/`NOTIFY` ↔ Ktor #2 → Chrome, sans `syncMarket()`)** : surenchère distante + prolongation `72 ms` à `288 ms`, entrée en décision privée + purge tiers `188 ms`, avis de vente gagnée `115 ms`, interruption d’édition d’offre d’échange `342 ms`, avis d’annulation sur `LineupEditor` `91 ms`, acquittement croisé éteignant la diode Accueil sur second appareil `589 ms`.
- **Relais, dédoublonnage et ressources** : `ktor-1` (`relayReceived=29`, `echoDedup=14`, `dispatched=43`, `hikariActive=0/3`), `ktor-2` (`relayReceived=29`, `echoDedup=5`, `dispatched=59`, `hikariActive=0/3`), `100` trames SSE auditées sans fuite d’identité anonyme, réserve ou UUID tiers.
- **Rafale et lecteur lent (Y15)** : 20 commits consécutifs → lecteur rapide servi en `44 ms`, lecteur lent coalescé en `resync (buffer_overflow)` (`slowCoalesce=1`), `0` connexion SQL métier retenue, arrêt propre Ktor `< 3 s` (`activeSessions=0`).

---

## 4. Prérequis, limites et vérifications non réalisées

- **Prérequis distant `LISTEN`/`NOTIFY` non vérifiable localement** — Un pooler PostgreSQL distant en mode transaction (ex. PgBouncer / Supabase Transaction Pooler) ne garantit pas la persistance d’une session `LISTEN`. En déploiement multi-instance, `PostgresMarketRelay` doit disposer d’une connexion JDBC en mode session (connexion directe ou pooler mode session). En l’absence d’écoute disponible, l’instance continue de traiter les commandes HTTP, le planificateur d’échéances et la diffusion locale intra-instance sans blocage, avec convergence par `resync` à la reconnexion.
- **Fenêtre de simultanéité multi-appareils à l’ouverture du Marché** — Si deux appareils du même compte ouvrent le Marché simultanément dans la fenêtre de quelques centaines de millisecondes précédant le commit du premier `POST /notices/ack`, les deux peuvent présenter le même récapitulatif ; les deux acquittements restent idempotents et `notices.changed` synchronise immédiatement les sessions dès validation.
- **Limite A07 conservée** — Rechargement complet du document pendant une indisponibilité persistante du stockage (`sessionStorage`) non récupérable en mémoire JS (protégé côté serveur par `market_command`).
- **Banc local exclusif et éléments non vérifiés** — PostgreSQL 17.12 jetable (`127.0.0.1`, arrêté et purgé après chaque passage), JWT et pseudonymes synthétiques, référentiels hors marché simulés en navigateur, horloge contrôlée sur serveur embarqué. Aucun accès Supabase ou Auth distant, aucun proxy HTTP/TLS de production testé, aucun changement de schéma ni migration, `frontend/dist` préservé, aucun commit ni déploiement. Recette transversale finale réservée au lot 10.
