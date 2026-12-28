# Marché · Complément de validation du lot 09 · 28 décembre 2026

**Verdict proposé — À relire (validation locale complète du complément 09 ; limites de topologie et prérequis distants conservés).**

## Décisions et périmètre

Les livraisons antérieures (lots 00 à 08, lot 09 initial, reprise 09 et `frontend/dist`) sont conservées intactes. Aucune refonte du transport temps réel, aucune migration ni modification de schéma, aucun accès distant, aucun commit et aucun déploiement n’ont été effectués. Tous les contrôles ont tourné exclusivement sur le banc local jetable vérifié (Node `24.22.1`, Chrome via `playwright-core`, deux serveurs Netty/Ktor locaux et PostgreSQL `17.12` jetable `inazuma_market_disposable` sur `127.0.0.1:55939`, données et JWT synthétiques).

## Résultats A09b (éditeurs ouverts pendant une perte SSE)

1. **Reproduction avant correction.**
   - **Diagnostic Node (`before.log`)** : sur copie temporaire de `frontend/tests/realtime.test.mjs` + `diagnostic-a09b.txt` avec Vue et Pinia réels du projet, 9 réussites / 1 échec ; le triplet `[market.inventoryVersion, signals.inventoryVersion, lectures solde]` passe de `[0, 1, 1]` à `[0, 2, 2]`, confirmant l’absence de réveil interne du compteur observé par les éditeurs.
   - **Chrome intégré avant correction (`pre`, `vis-pre/a09b.json`)** : sur **Offre** (carte `22`, annonce cible `62` version `1` constante) et **Publication** (carte `21`, annonce `62` version `1` constante), après coupure SSE seule, immobilisation SQL sur un autre contexte et reconnexion SSE, les deux confirmations restent ouvertes (`confirmationOpen: true`), zéro appel `GET /inazuma/market/inventory` n’est déclenché et les cartes restent affichées disponibles (`Retirer #2` / `Retirer #1`).
2. **Correction minimale retenue.**
   - `marketStore.ts` expose `invalidateInventory()` (incrémentant `inventoryVersion`), appelé dans `marketRealtimeStore.ts#reconcileResources()` dans la branche marché juste avant l’unique appel `syncMarket()`. Les chemins `resync` et `inventory.changed` restent intacts et `syncMarket()` n’est appelé qu’une fois.
   - `MarketPublish.vue` réutilise `rules` lors d’une relecture déclenchée par `inventoryVersion` (`load(true)` : zéro appel `POST /operations` superflu), bloque la soumission pendant `loading`, invalide immédiatement une confirmation ouverte pendant le chargement ou en cas d’erreur, conserve le brouillon valide et conserve le bouton de reprise `Réessayer la lecture` (`load()`).
   - `MarketTradeOfferEditor.vue` conserve le sélecteur ouvert (`UserCardList`) monté pendant une relecture (`loadingInventory && stock.length === 0`), relance la vérification des candidats si le dialogue est ouvert, protège `inFlightBatch` / `inFlightExact` et les réponses avortées (`signal.aborted`), et bloque la soumission pendant le chargement ou une erreur d’inventaire.
   - `Market.vue` évite le double rafraîchissement de `MarketPublish` au `visibilitychange` quand le flux SSE est connecté (`realtimeStore.status !== 'connected'`).
3. **Vérification après correction.**
   - **Diagnostic Node (`after.log`) et suite durable (`realtime.test.mjs`)** : 10/10 réussis, triplet `[0, 1, 1]` → `[1, 2, 2]`, un seul flux actif.
   - **Chrome intégré (`verified3`, `vis-verified3/a09b.json`)** : pour **Offre** et **Publication** à version d’annonce cible constante (`1→1` puis `2→2` en SQL, relais `CONNECTED`), la seule reconnexion SSE déclenche exactement `1` appel `GET /inazuma/market/inventory`, `0` appel `POST /operations` sur publication, ferme la confirmation (`confirmationOpen: false`), marque la carte `🔒 Verrouillé`, désactive la soumission et n’envoie aucun POST métier obsolète. Le sélecteur ouvert (`A09b-selecteur.png`) grise la copie et ignore une réponse lente antérieure arrivée après la relecture fraîche ; le cas sans changement d’inventaire préserve le brouillon (`00:45`, anonyme) sans réouverture automatique ; la panne de revalidation (`__failInventory`) ferme la confirmation, bloque l’envoi et permet la reprise explicite puis une soumission valide unique (`POST /trades/62/offers` = 200 et `POST /market/trades` = 200). Aucune régression sur `Collection` et `LineupEditor` (A09).

## Résultats des compléments §2

| Priorité | Statut | Synthèse vérifiée |
|---|---|---|
| Y03 | **Démontré (Chrome + double Netty + barrière LISTEN)** | Fiche publique `#1` ouverte sur Ktor #1 (`10 golds`), relais LISTEN suspendu (`RECONNECTING`), mise `30` sur Ktor #2 (SQL `30`, DOM `10 golds`), libération sans publication de contrôle → trame `resync (relay_reconnected)`, `GET /auctions/1` 200 et DOM mis à jour à `30`. |
| Y10 | **Démontré (Chrome réel hors pagination + 2 appareils)** | Sans avis durable (`notices=0`), diodes `MES ANNONCES` et `MES OFFRES` allumées alors que l’annonce cible n’est pas dans les 24 encarts chargés ; maintien côté vendeur à la consultation jusqu’à validation ; extinction locale côté participant à la consultation puis rallumage DOM au 2e dépassement sur `#30` ; bascule `Delta → Gamma → Delta` sans fuite de lectures. Test 2 appareils conservé. |
| Y08 | **Démontré (Chrome réel)** | Refus individuel de l’offre Delta sur échange actif `#66` (avec Gamma `VALIDATED` et Epsilon `PENDING`) : fiche ouverte (`ACTIVE`), ancre `[scrollY, grid.top]` et replis manuels `aria-expanded` préservés, offre Delta en `REJECTED`, actions `Accepter` / `Valider` / `Refuser` conservées sur Epsilon. |
| Y12–Y13 | **Démontré (Chrome réel + Node)** | Montage asynchrone de `MarketRecapDialog` retardé puis sortie du marché avant rendu → `0` tentative ACK et `101` lignes intactes en SQL. À la réouverture : `101` identifiants rendus dans un récapitulatif unique, acquittés en 2 lots exacts `[100, 1]` sans perte ni doublon, stock SQL final `0`. Test Node durable vérifie aussi l’arrivée concurrente d’un 102e avis conservé hors du lot figé de 101. |
| Y01, Y05, Y11, Y15 | **Démontré dans le cadre local qualifié** | 2 démontages/remontages du layout (`activeStreamCount` `0` hors module / `1` dedans), observation bornée `1 500 ms` après 403 et 401 (0 boucle), soldes intermédiaires des 3 enchérisseurs vérifiés à chaque dépassement, cibles utiles à `375 px` cliquables (`elementFromPoint`) avec 5 avis empilés visibles, répétition coupure + `visibilitychange` convergente (`1` lecture `/balance` par cycle). |

## Bilan du passage final `verified`

- **JVM (`verified3`, PG 17.12 jetable vérifié avant/après)** : **104/104 OK** (`0` échec, `0` erreur, `0` ignoré), incluant les 4 parcours Chrome intégrés (`localBrowser`, `lot07AuctionBrowser`, `lot08TradeBrowser`, `lot09RealtimeDualInstanceBrowser`, comptés une seule fois).
- **Node durable (`final2`)** : **70/70 OK** (69 de la reprise + A09b durable, dont Y13 101+102 concurrent et Y01 1 500 ms après 401/403).
- **Diagnostics (`final2`)** : **13 OK / 1 IGNORÉ** (A06 3/3, A07 3/3, 06-reprise 4/4, ancien 06 3/4 + R2 ignoré).
- **Simulations Chrome (`final2`)** : **5/5 OK** (`realtime.sim`, `trade.sim`, `auction.sim`, `market`, `fusion`).
- **Compilations (`final2`)** : **3/3 OK** (`vue-tsc -b`, `vite build` hors `dist/`, `:site-backend:compileKotlin --rerun`).

## Limites et qualifications conservées

- **Topologie locale** : les deux serveurs Netty et leurs deux brokers partagent une seule JVM (deux processus JVM OS distincts non exécutés).
- **Simulations qualifiées** : le retour de visibilité (`visibilitychange`) est simulé par événement DOM sur transport réel ; la saturation de lecteur lent (`y15`) repose sur une file interne non drainée (`Channel(4)`), sans throttling TCP WAN ni mise en veille physique Windows.
- **Prérequis distants non vérifiés** : aucune exécution contre Supabase/Auth distant ; le relais `PostgresMarketRelay` exige en production une connexion PostgreSQL en mode session (incompatible avec un pooler en mode transaction seul).
- **Lecture du récapitulatif complet (`recap=1`)** : `GET /notices` reste plafonné à 100 par défaut ; `GET /notices?recap=1` retourne l’ensemble des avis non expirés (fenêtre 7 jours par compte) pour garantir le récapitulatif unique du §20 tout en découpant `POST /notices/ack` en lots stricts de 100.
- **Réserves antérieures conservées** : limite A07 sur rechargement complet pendant indisponibilité persistante de `sessionStorage`, et fenêtre de simultanéité multi-appareils avant commit du premier ACK.

Voir la [recette détaillée](marche-09-complement-recette.md) et le [relevé des tests](marche-09-complement-tests.csv). Arrêt avant le lot 10.
