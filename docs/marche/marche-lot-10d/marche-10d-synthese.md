# Marché des transferts · Lot 10D · Synthèse de la recette finale locale

**Date :** 28 décembre 2026  
**Révision Git :** `HEAD cd406939319b1caf1dea9b3960ffd2f46c666ae0` (état de travail reçu préservé, empreinte initiale `ebfdbc7600c77fa6ad8caa41ef98858dc5bf803b`, `frontend/dist` intact sur 64 fichiers `d09a9be43de1387e67e5dcbdbbad6f264d52af0992642e97d76a32af2c010640`).  
**Verdict local proposé pour le 10D :** **`À relire`** *(preuves locales complètes sur l’ensemble du périmètre local ; aucune bascule distante effectuée ; le Marché n’est pas auto-validé et reste soumis à la revue externe et aux arbitrages listés ci-dessous).*

---

## 1. Bilan global de la réconciliation des 220 références

La réconciliation intégrale du modèle initial (`marche-lot-10/marche-10-matrice-modele.csv`, 220 références parentes conservées à l’identique sur leurs 6 premières colonnes) a été conduite par groupes dans `marche-10d-couverture.csv`, sans reconduction automatique des statuts du premier lot 10 ni des règles de `bench/matrix.py`.

### 1.1 Répartition des 220 références parentes

| Groupe | Sections CDC | Parents | Démontré | Partiel | Échec | Non exécuté | Hors périmètre | Sous-lignes |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| Groupe 1 | §§1–8 | 78 | 74 | 4 | 0 | 0 | 0 | 14 |
| Groupe 2 | §9 (dont 18 cas) | 19 | 18 | 1 | 0 | 0 | 0 | 2 |
| Groupe 3 | §§10–16 | 61 | 58 | 3 | 0 | 0 | 0 | 6 |
| Groupe 4 | §§17–22 | 62 | 59 | 3 | 0 | 0 | 0 | 6 |
| **Total parents** | **§§1–22** | **220** | **209** | **11** | **0** | **0** | **0** | **28** |

### 1.2 Synthèse des 28 sous-lignes (`ID.n`)

| Statut sous-lignes | Nombre | Détail |
|---|---:|---|
| **Hors périmètre** | 5 | `C01-03.1` (enchères par lot), `C01-03.2` (enchères automatiques), `C01-03.3` (commissions), `C01-03.4` (historique personnel affiché, distinct du suivi interne `user_card_owner`), `C01-03.5` (estimations et graphiques de prix). Toutes prouvées absentes du schéma, des routes et de l’UI (`MarketLot10dTest.d03ExclusionsAndRetentionAudit`), avec repère CDC §1 L11. |
| **Démontré** | 12 | `C01-03.6` (conservation des données de vente `auction_sale` sans colonne utilisateur/annonce/carte après suppression de `ad` et `user_card`) et les 11 volets locaux démontrés des parents composites (`C02-02.1`, `C07-04.1`, `C07-05.1`, `C08-01.1`, `C09-19.1`, `C10-01.2`, `C11-05.1`, `C15-11.1`, `C18-08.1`, `C19-01.1`, `C20-02.1`). |
| **Partiel** | 11 | Les 11 volets exacts portant les réserves documentées ci-dessous (`C02-02.2`, `C07-04.2`, `C07-05.2`, `C08-01.2`, `C09-19.2`, `C10-01.1`, `C11-05.2`, `C15-11.2`, `C18-08.2`, `C19-01.2`, `C20-02.2`). |

---

## 2. Synthèse du complément ciblé (§3) et des suites finales (`verified`)

### 2.1 Complément ciblé §3 exécuté en premier

| Point §3 | Résultat | Preuve principale (`verified`) |
|---|---|---|
| **§3.1 Défilement tactile réel CDP & tap aux coordonnées** | **Démontré** (en émulation Chrome CDP) | `MarketLot10dTest.d01TouchScrollZoomComparisonAndSettlement` + `d01-complement-proof.json` (`card16BeforeDrag.visibleRatio=0`, `modalScrollTop=0` → 2 glissements CDP `Input.dispatchTouchEvent` → `modalScrollTop=1595`, `visibleRatio=1`, `hitMatches=true`, tap aux coordonnées `(275,302)` → inspection `Modele Cache 16e`, sans `scrollTop`/`scrollIntoViewIfNeeded`). |
| **§3.2 Lecture des deux lots 16v16 (envoi & acceptation)** | **Démontré** (bureau côte à côte ; 375 px empilé signalé en réserve visuelle) | Envoi et acceptation 16 contre 16 vérifiés à la molette souris (`1440×900`, `layout="side-by-side"`) et par glissements tactiles CDP (`375×812`, `layout="stacked-vertical"`, 6 + 3 drags). Intersection fenêtre + ancêtre défilant (`visibleRatio=1`) et `elementFromPoint` (`hitMatches=true`) sur les deux 16es cartes (`Offre Carte 16e` / `Modele Cache 16e`) et sur `Confirmer`/`Annuler`. |
| **§3.3 Zoom persistant tactile (C4-07)** | **Anomalie reproduite, corrigée localement et vérifiée** | État reçu (`before-fix-3`) : `scale=1.6`, `translate=0px -16px`, `overflowsRightPx=+15`, `overlapsInspection=true` (`191×17 px`). Après correctif isolé dans `MarketCardThumb.vue` (`verified`) : `hasHoverZoomClass=false`, `scale=none`, `translate=none`, `overflowsRightPx=-28`, `overlapsInspection=false`, fermeture tactile CDP de l’inspection OK, zoom souris bureau `1.6` préservé, bascule hybride tactile → souris (`none` → `1.6`) prouvée, zéro édition sur `cardLight.css`/`Collection`/`Fusion`, débordement `+331 px` de `MainHeader.vue` conservé séparément. |
| **§3.4 Preuve du règlement après confirmation** | **Démontré** | Consultation = `0` mutation métier (`dbAfterConsultMatchesBefore=true`), abandon = `0` mutation (`dbAfterAbandonMatchesBefore=true`), confirmation = exactement `POST /api/inazuma/market/trades/2/offers/1/accept` HTTP `200` `{"ok":true}` (distingué des POST annexes `/operations` et `/notices/ack`), 16+16 exemplaires échangés entre B et D, 32 verrous libérés, 32 délais posés, clôture `ad=2`, témoin C inchangé, avis `TRADE_COMPLETED` vérifiés via trigger passif d’audit et vues UI actualisées. |
| **§3.5 Retour état non trivial (filtres actifs + tri personnalisé)** | **Démontré** | `MarketLot10dTest.d02NonTrivialReturnWithActiveFilterAndCustomSort` + `d02-nontrivial-return-proof.json` : 3 pages (`56` annonces) avec filtres actifs `Échanges` + `Foil` et tri `TIME_DESC`, ancre `#5` à `top=260` (`scrollY=4643`, voisines `#6`/`#4`) conservée après fermeture (`4643/260`, focus `ARTICLE #5`), abandon d’offre (`4643/260`, focus `ARTICLE #5`) et sortie accueil/réentrée (`4644/259`, focus `BODY`/`null` consigné séparément). |

### 2.2 Rejeu final complet (`verified`) sur l’état figé

Base de comparaison 10C : 118 JVM (9 Chrome), 78 Node, 13 diagnostics + 1 ignoré, 5 Chrome simulés, 3 builds.  
Écart 10D justifié : **`+3` tests JVM** (`MarketLot10dTest.d01`, `d02`, `d03`, dont `+2` intégrations Chrome réelles).

| Catégorie | Attendu (10C + 10D) | Exécuté `verified` | OK | KO | IGNORÉ |
|---|---:|---:|---:|---:|---:|
| JVM (dont 11 intégrations Chrome comptées 1 fois) | 121 | 121 | 121 | 0 | 0 |
| Node durable | 78 | 78 | 78 | 0 | 0 |
| Diagnostics Node historiques (`06`, `06-reprise`, `a06`, `a07`) | 14 | 14 | 13 | 0 | 1 *(ancien R2 remplacé)* |
| Chrome simulé (`realtime.sim`, `trade.sim`, `auction.sim`, `market`, `fusion`) | 5 | 5 | 5 | 0 | 0 |
| Compilations / builds (`vue-tsc -b`, `vite build` hors `dist/`, `:site-backend:compileKotlin`) | 3 | 3 | 3 | 0 | 0 |
| **Total passage `verified`** | **221** | **221** | **220** | **0** | **1** |

Toutes les tentatives 10D terminées (`bench-check`, `before-fix`, `before-fix-2`, `before-fix-3`, `after-fix`, `after-fix-2`, `verified`) représentent **237 résultats** consignés dans `marche-10d-tests.csv` et conservés sous `reports/<passage>/` dans `marche-10d-sources.zip`.

---

## 3. Anomalies rencontrées, corrections et conséquences

### 3.1 Anomalie produit reproduite et corrigée dans le périmètre

- **Zoom tactile persistant après tap sur carte du lot (C4-07 / §3.3)** — Sur l’état reçu (`before-fix-3`), la règle `:hover` globale de `cardLight.css` restait active après tap tactile à `375×812`, agrandissant la 16e carte à `scale(1.6)` avec un débordement droit de `+15 px` et un recouvrement de `191×17 px` sur le panneau d’inspection.
- **Correction isolée (`frontend/src/modules/inazuma-tcg/components/MarketCardThumb.vue`)** — Suivi local réactif `marketTouchMode` (initialisé par `matchMedia('(hover: none), (pointer: coarse)')` et mis à jour en temps réel par écouteurs capture `pointerdown`/`pointermove` ref-comptés). En mode `touch`, `disable-hover` est activé localement et `.market-card-thumb--hoverable` est retiré ; un pointeur `mouse`/`pen` restaure immédiatement le zoom `1.6`.
- **Conséquences maîtrisées** — Aucune modification de `cardLight.css`, `PlayerCardBasic.vue`, `PlayerCardFullArt.vue`, `Collection.vue`, `Fusion.vue` ou `TechniqueCard.vue`. Non-régression complète validée (`fusion.browser.mjs`, `C3-13`, `D04`, bascule hybride tactile → souris et rejeu complet `verified`).

### 3.2 Incidents de mise au point du banc (non produit)

Les échecs intermédiaires des passages `before-fix` (3 KO), `before-fix-2` (3 KO), `before-fix-3` (2 KO hors reproduction C4-07) et `after-fix` (2 KO) relevaient exclusivement de la mise au point des jeux de test synthétiques 10D (`rarity_id` nul sur 2 modèles synthétiques, attente HTTP `400 invalid_lot` vs `409`, tiroir de filtres laissé ouvert dans `d02`, filtrage WebSocket HMR Vite, assertion SQL post-ACK sur compte B déjà acquitté en direct, et champ `ineligibleByHistory` exposé sur `GET /ads` vs `canBid=false` sur `GET /auctions/{id}`). Tous les détails figurent au rapport de recette §5 et dans `marche-10d-tests.csv`.

---

## 4. Distinction entre arbitrages visuels, réserves produit et prérequis distants

### 4.1 Décisions et arbitrages requis auprès de l’utilisateur

1. **Empilement vertical des deux lots 16v16 à 375 px (`C15-11`, `C18-08`)** — Arbitrage visuel uniquement : sur bureau (`1440×900`), les deux lots sont strictement côte à côte (`side-by-side`). À `375 px`, `MarketTradeLotComparison.vue` passe en empilement vertical (`grid-cols-1 md:grid-cols-2`) pour la lisibilité, sans impact sur les transactions. Valider cette adaptation mobile ou demander un autre gabarit.
2. **Débordement `+331 px` de `MainHeader.vue` à 375 px sur l’accueil** — Hors périmètre Marché (composant global du site, `headerScrollWidth=706` vs `375 px` ; `Home.vue` reste contenu dans `360 px` et l’accès tactile au Marché fonctionne sans masquer le débordement). À arbitrer hors lot Marché.
3. **Libellé du bouton d’accueil (`C10-01`)** — Arbitrage visuel mineur : `Home.vue` affiche « Marché » (alors que l’en-tête de la page affiche « Marché des transferts »). Valider le libellé court ou demander « Marché des transferts » sur le bouton d’accueil.
4. **Absence de création initiale de `user_data` avec premier crédit (`C02-02`)** — Aucun `UserDatas.insert` ni montant initial n’existe dans le dépôt ; `GET /api/inazuma/market/balance` répond explicitement `404` (`missing_profile`) sans inventer de crédit. Décider si ce provisionnement relève d’un déclencheur Auth/Supabase distant ou d’une évolution ultérieure.
5. **Absence de moteur de match dans le dépôt (`C07-04`, `C07-05`, `C09-19`)** — Seuls `LineupService.requireMatchTeam` et le chemin serveur commun `played()` existent et sont démontrés (incrément `7 → 8` sous verrou puis cession). Confirmer l’acceptation de cette couverture conforme à Z06.

### 4.2 Prérequis distants et limites matérielles du banc local (avant toute bascule)

- **Schéma, rôle JDBC et données distantes (`marche-deploiement.md`)** — Autorisation distincte, vérification des agrégats de données réelles (soldes négatifs, `is_locked`, profils `user_data` manquants, badges incohérents), vérification des droits effectifs du rôle JDBC sous RLS, sauvegarde/test de restauration avant application unique de `migrations/20261225154404_market.sql`.
- **Relais temps réel multi-instances (`C19-01`)** — `PostgresMarketRelay` (`LISTEN inazuma_market_events`) exige une connexion JDBC **mode session** (incompatible avec un pooler transactionnel PgBouncer/Supabase Transaction Pooler) et un reverse-proxy sans mise en tampon SSE (`X-Accel-Buffering: no`). En local, le temps réel a été démontré entre deux instances Netty partageant une JVM, tandis que le redémarrage physique inter-processus a été démontré sur deux PID JVM OS distincts en B2.
- **Auth Supabase réelle & charge réelle** — En local, le JWT, le résolveur de pseudonymes et les référentiels hors marché navigateur sont doublés ; à valider avec Supabase Auth réel en pré-production.
- **Appareil physique, veille OS et limite A07 (`C08-01`, `C11-05`, `C20-02`)** — Le tactile 10D utilise des événements CDP réels (`Input.dispatchTouchEvent`) mais reste émulé ; la veille physique OS, le throttling WAN et la limite documentée A07 (rechargement complet pendant une indisponibilité persistante de `sessionStorage`/`localStorage`) restent consignés.

---

## 5. Résumé des contrôles automatisés et propreté

- `python ../marche-lot-10/controle-matrice.py marche-10d-couverture.csv` : vérifié (code de sortie `1` attendu en présence de statuts ouverts `Partiel`, zéro erreur structurelle).
- `python controle-10d.py` : vérifié sur les archives définitives (code de sortie `1` attendu en présence des 11 statuts `Partiel`, zéro erreur de structure, de CRC, de rapprochement XML/CSV ou de chemin `sources/`/`visuels/`).
- Banc local jetable intégralement nettoyé : `DATA_EXISTS=False`, `PG_PROCS=0`, `PORT_55944=0`, aucun accès distant, aucun commit, aucun reset, `frontend/dist` et toutes les livraisons 00–10C intacts.

**Arrêt à la remise pour revue externe.**
