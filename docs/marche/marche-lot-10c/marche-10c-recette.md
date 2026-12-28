# Marché des transferts · Lot 10C · Consultation et ergonomie · Rapport de recette

## 1. État initial, sauvegardes, préservation et environnement vérifié

- **Dépôt et révision :** `D:\DEV\JAVA\Perso\EythurWebsite`, `HEAD cd406939319b1caf1dea9b3960ffd2f46c666ae0`, arbre reçu avec `213` entrées suivies/non suivies (`git status --porcelain=v1 -uall | git hash-object --stdin` = `f6aa79e1c34f5d648476bb262072d83b3a0cb889`). Aucun commit, reset, nettoyage global, accès distant (Supabase/Auth/MCP), déploiement ni modification des migrations historiques.
- **Préservation vérifiée :** `frontend/dist` (`64` fichiers, `0` changement), `docs/marche/marche-lot-10/marche-10-couverture.csv` (SHA-256 strictement inchangé), toutes les pièces 00–10B (incluant `marche-10b-*` d’origine), et les parcours V/E + contrôles 10B.
- **Sauvegarde et empreintes :** sauvegarde hors dépôt réalisée avant toute modification dans `%TEMP%\ey10c-bench\backup\state-initial.zip` (`18 856 999` octets), `git-status-initial.txt`, `git-diff-initial.patch` et `meta/initial.json` (`699` fichiers source/docs + `64` fichiers `dist` hachés SHA-256). Le diff exact depuis l’état reçu (`meta/lot10c.patch`) et les empreintes finales comparables (`meta/final.json`) sont archivés dans `marche-10c-sources.zip`.
- **Banc local jetable vérifié :**
  - **JDK :** `OpenJDK 21.0.6+7-LTS` (Temurin).
  - **Node :** `v24.22.1` JetBrains (`C:\Users\arthu\AppData\Local\JetBrains\IntelliJIdea2026.3\acp-agents\.runtimes\node\24.22.1\node.exe`), `registerHooks=function`, hérité dans les processus enfants (`CHILD=v24.22.1`, prouvé dans `reports/*/node-check.txt`).
  - **Navigateur :** Chrome local via `playwright-core` (`%TEMP%\fusiontools\node_modules\playwright-core`), résolution externe bloquée (`--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1 --no-proxy-server`).
  - **PostgreSQL :** `PostgreSQL 17.12` jetable (`@embedded-postgres/windows-x64`), cluster dédié `cluster_name=inazuma_market_disposable`, écoute exclusive `127.0.0.1:55943`, `DATADIR=C:/Users/arthu/AppData/Local/Temp/ey10c-bench/data`, identité vérifiée avant et après par `VerifyPg.java`.
- **Doublures documentées :** session Supabase Auth doublée uniquement au niveau de `frontend/src/lib/api/supabase.ts` par un JWT HS256 synthétique local (`authStore.ts`, `router/index.ts`, `api.ts`, `apiStream.ts`, `InazumaLayout.vue`, vues et stores exécutés sans modification) ; résolveur de pseudonymes local (`Alpha`, `Beta`, `Gamma`, `Delta`) ; `isAdmin = false` ; horloge serveur contrôlée (`/test-control/clock`) et mutations concurrentes réelles via routes métier serveur (`/test-control/mutation`) ; proxy Vite transparent servant aussi les images locales.

### Commandes reproductibles

```powershell
# Vérification du banc jetable
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10c-bench\run-10c.ps1" -Phase bench-check -Mode test -TestFilter "*MarketNavigationTest.n01BalanceAndAuth"

# Test unitaire Node C1 réponse tardive non avortée
& "C:\Users\arthu\AppData\Local\JetBrains\IntelliJIdea2026.3\acp-agents\.runtimes\node\24.22.1\node.exe" --test frontend/tests/lot10cC1LateSearch.test.mjs

# Preuves avant correction sur l’état produit reçu non modifié
$env:MARKET_10C_COLLECT_ALL='1'
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10c-bench\run-10c.ps1" -Phase before-fix-6 -Mode test -TestFilter "*MarketLot10cTest*"
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10c-bench\run-10c.ps1" -Phase before-fix-c3c4-4 -Mode test -TestFilter "*MarketLot10cTest.c3AndC4ReadabilityTooltipsKeyboardTouchAndHome"

# Vérification stricte post-correction sur 10C
$env:MARKET_10C_COLLECT_ALL='0'
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10c-bench\run-10c.ps1" -Phase after-fix -Mode test -TestFilter "*MarketLot10cTest*"

# Passage final unique verified (toutes suites front + builds + toutes suites JVM 01–10C)
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10c-bench\run-10c.ps1" -Phase verified -Mode front
powershell -ExecutionPolicy Bypass -File "$env:TEMP\ey10c-bench\run-10c.ps1" -Phase verified -Mode full-jvm -StrictHome375 1
```

## 2. Bloc C1 · Recherche, tris et chargement (**Démontré**)

### 2.1 Jeu de données synthétiques (`MarketLot10cTest.c1AndC2SearchSortThreePagesAndStableReturn`)

- **62 annonces mixtes** réparties sur **3 pages réelles** (`24 + 24 + 14`, limite serveur `24`) :
  - Égalités exactes de tri : annonces `#7` (enchère) et `#8` (échange 1 carte) à `+36 min`, annonces `#9..#12` à `+40 min`, prix égaux `200` (`#2`, `#5`, paires `#10..#22`) et `300`.
  - Annonces personnelles (`isMine=true` pour A) : `#5`, `#24`, `#55`, `#62`.
  - Annonces programmées (`SCHEDULED`, `begin=+1800 s`) : `#60`, `#61`, `#62` (en fin de `TIME_ASC`).
  - Annonce inéligible par antériorité pour A (`user_card_owner`) : `#2` (`#201`).
  - Enchères avec mise (`#1` `150`, `#6` `120`, `#54` `130`) et sans mise (`#2`, `#5`, `#7`, etc.).
  - Échanges de 1 carte (`#8`, `#24`, `#52`, `#53`, `#55`) et de **16 cartes** (`#4`, cartes `204..219` dont la 16e `#219` est le modèle `#104` `rarity_id=NULL`, Foil+Prismatique+MAX masqué hors éventail).
  - Piège faux positif (`#3`) : Mark Evans (`#101`) Foil + Axel Blaze (`#102`) Prismatique + souhait sur modèle `#105` (uniquement souhaité).
  - Modèle catalogue sans aucune annonce (`#106`, `Modele Sans Resultat`) et visuels distincts par page (`?m=101` haut page 1, `?m=109` carte `#23` bas page 1 hors écran, `?m=107` page 2, `?m=108` page 3).

### 2.2 Observations, anomalies avant/après et preuves

| Cas | Nature de preuve | Avant correction (`before-fix-6`) | Après correction (`verified`) | Pièce exacte |
|---|---|---|---|---|
| 3 pages successives (`24 → 48 → 62`) + fin de liste | Chrome réel + Ktor + PG | IDs DOM = réponses serveur (`1..24`, `25..48`, `49..62`), `0` doublon, `60..62` programmées en fin, `Fin de la liste` visible | Identique (`http=148`, `imgs=12`) | `reports/verified/audit/c1-c2-proof.json`, `verified/C1-01-page3-end-of-list-1440x900.png` |
| Chargement différé des visuels | Trace réseau Chrome/Vite + DOM | **KO produit :** `m107/m108=false`, mais carte `#23` bas page 1 (`m=109`) chargée immédiatement avant défilement (`m109LoadedBeforeScrollToBottomOfPage1=true`, `27` `<img>` montés, `lazyImgs=0`) | **OK :** `MarketCardThumb.vue` (`lazy` + `IntersectionObserver`, `rootMargin: 250px`) activé sur `MarketAdCard.vue` → `m109=false`, `m107=false`, `m108=false`, `11` `<img>` initiaux montés, puis chargement effectif au défilement | `reports/before-fix-6/audit/c1-c2-proof.json` vs `reports/verified/audit/c1-c2-proof.json` |
| Sélection catalogue (`#106` vide, `#105` souhait seul, `#104` 16e masquée, réouverture recherche) | Chrome réel + Ktor + PG | **KO produit :** après sélection `#105` par `@mousedown.prevent`, le champ garde le focus et ne rouvre plus `[role="listbox"]` sur clic/saisie | **OK :** `MarketFilterBar.vue` rouvre sur `@click`/`@input` et gère `focusout` ; `#106 → vide`, `#105 → vide`, `#104 → ["4"]` | `reports/verified/audit/c1-c2-proof.json` |
| Rejet faux positif Mark Evans + Prismatique, filtres cumulés §12, possession `MISSING`, bornes prix, 6 tris §13 | Chrome réel + Ktor + PG + réutilisation JVM | `#3` rejeté, `#4` seul retenu (`["4"]`) ; `MISSING` + `[100..200]` + `PRICE_ASC` → `["60","54"]` (`#1` possédée exclue). Réutilisation vérifiée de `MarketNavigationTest.n04AndN05`, `n06`, `n07`, `continuationAcrossWindows` et `market.test.mjs` | **OK** (`C1-02-filters-cumulative-sort-1440x900.png`) | `reports/verified/junit-xml/TEST-com.example.inazuma.service.MarketNavigationTest.xml`, `reports/verified/audit/c1-c2-proof.json` |
| Réponse tardive après changement de recherche | Chrome réel (délai proxy `650 ms` sur `type=TRADE`) + Node `marketStore` non avorté | Bascule rapide `Échanges → Enchères` : aucune contamination par `TRADE` ; Node `lot10cC1LateSearch.test.mjs` prouve l’ignorance d’une promesse résolue tardivement sans annulation | **OK** (`lot10cC1LateSearch.test.mjs` OK + Chrome OK) | `reports/verified/verified-durable.xml`, `reports/verified/audit/c1-c2-proof.json` |
| Filtre public isolé des onglets personnels + tris indépendants | Chrome réel + trace HTTP Ktor | Avec `modelId=106` actif (0 résultat public), `MY_ADS` (`PRICE_DESC` → `["5","62","55","24"]`), `MY_OFFERS` (`LOT_DESC` → `["54","6"]`), `FAVORITES` (`TIME_DESC` → `["52","4","1"]`), 0 `modelId=` dans les requêtes personnelles ; retour sur `MARKET` conserve `#106` | **OK** | `reports/verified/audit/c1-c2-proof.json` |

## 3. Bloc C2 · Grille stable et navigation de retour (**Démontré**)

Chronologie vérifiée sur `c1AndC2SearchSortThreePagesAndStableReturn` (`reports/verified/audit/c1-c2-proof.json`) :

1. **Retour sur page 3 (62 annonces chargées, cible `#52`, voisines réelles `["51","53"]`, première visible `#45` à `-114 px`, `scrollY=4640`, `targetTop=260`) :**
   - Après ouverture puis fermeture du détail `#52` : `tab=tab-MARKET`, `sort=TIME_ASC`, `loadedCount=62`, `scrollY=4640`, `targetTop=260`, `neighbors=["51","53"]`, `activeElementAdId="52"`.
   - Après passage dans l’éditeur d’offre (`Faire une offre`) puis abandon (`Annuler l'offre`, **`0` requête POST**) et fermeture : `scrollY=4640`, `targetTop=260`, `neighbors=["51","53"]`, `activeElementAdId="52"`.
   - Après sortie vers `/inazuma/home` (historique navigateur sans remonter avant démontage) puis retour par `home-market-button` : `loadedCount=62`, `scrollY=4640`, `targetTop=260`, `neighbors=["51","53"]` (`C2-01-return-page3-restored-1440x900.png`).
   - Isolation par compte : session B conserve `TIME_ASC` et `0` filtre actif ; contexte Chrome neuf pour A sans copie de `sessionStorage` revient à `TIME_ASC` et `0` filtre.
2. **Modifications concurrentes en direct depuis session B/C sous `PRICE_ASC` :**
   - *Fenêtre de propagation spontanée (aucun appel `syncMarket`, aucun événement injecté, aucun clic Actualiser) :* enchère C à `999` sur `#6` (`120 → 999` mis à jour en place), publication B `#63` (`50 golds`), annulation B de `#7`.
   - *Observations spontanées sur A :* ordre exact des emplacements **strictement inchangé** (`["6","60","54","1","62","7","2","5",...]`), `#6` affiche `999`, `#7` devient emplacement neutre `Annonce retirée de cette liste` (clic inopérant), bandeau discret `market-pending-refresh` affiché (`C2-02-spontaneous-stable-order-and-tombstone-1440x900.png`).
   - *Phase de rafraîchissement volontaire :* clic sur `Actualiser la grille` → nouvel ordre `["63","60","54","1","62","2","5","10",...]`, `#63` en tête, `#7` disparu, `#6` reclassé, `0` doublon.
3. **Disparition de la fiche ouverte vs décision privée + diodes hors écran :**
   - Fiche `#53` ouverte sur page 3 (voisines `["52","54"]`) puis annulée par B : fermeture immédiate, **`closedNoticeCount=1`**, données interdites purgées, retour sur la grille sans défilement manuel du pilote avec focus sur la voisine survivante **`#54`** (`C2-03-disappear-neighbor-return-1440x900.png`).
   - Contraste décision privée : A mène l’enchère `#1` à `200` (sous réserve `500`, `autoReject=false`), fiche ouverte ; horloge avancée à `+1805 s` + `sweep` → la fiche **reste ouverte** et bascule en place à `Décision en attente`, `0` `market-closed-notice` (`C2-04-private-decision-kept-open-1440x900.png`).
   - Diodes hors écran : dès la page 1 (avant chargement des pages 2–3, `#54` et `#55` absents du DOM), `tab-diode-MY_ADS=true` (offre sur `#55` page 3) et `tab-diode-MY_OFFERS=true` (dépassement sur `#54` page 3).

## 4. Bloc C3 · Lisibilité des aperçus et des détails (**Démontré**)

### 4.1 Priorité 10A · `TechniqueLearntDisplay` (courte `4` et longue `100` segments)

Mesures relevées dans `reports/before-fix-c3c4-4/audit/c3-c4-proof.json` vs `reports/verified/audit/c3-c4-proof.json` (nombre de composants `displayCount=2` et de segments `4` et `100` vérifiés **avant** toute assertion, niveaux `1` (`2/4`) et `2` (`64/100`), premier segment visible à `scrollLeft=0` et 100e segment visible après défilement horizontal `scrolledLeft=401..597 px`) :

| Contexte | Barre | Avant (`before-fix-c3c4-4`) | Après (`verified`) | Capture inspectée pleine taille |
|---|---|---|---|---|
| Enchère · `1440×900` | Courte (`4`) | `scrollW=69 / clientW=45`, `visibleHeight=0`, `visibleRatio=0` (coupée `31→0` par `overflow-x-auto`) | `scrollW=45 / clientW=45`, `visibleRatio=1.0`, `clippingAncestors=[]` | `verified/C3-02-auction-tech-desktop-long-tooltip-1440x900.png` |
| Enchère · `1440×900` | Longue (`100`) | `scrollW=813 / clientW=412`, `visibleHeight=0`, `visibleRatio=0` | `scrollW=813 / clientW=412`, `scrolledLeft=401`, `visibleRatio=1.0`, `clippingAncestors=[]` | `before-fix/C3-02` vs `verified/C3-02` |
| Enchère · `375×812` | Courte (`4`) / Longue (`100`) | `visibleHeight=0`, `visibleRatio=0` sur les deux | `visibleRatio=1.0`, `clippingAncestors=[]`, `scrolledLeft=522` | `before-fix/C3-03` vs `verified/C3-03` |
| Échange inspecté · `1440×900` | Courte (`4`) / Longue (`100`) | `visibleHeight=0`, `visibleRatio=0` sur les deux | `visibleRatio=1.0`, `clippingAncestors=[]`, `scrolledLeft=597` | `before-fix/C3-06` vs `verified/C3-06` |
| Échange inspecté · `375×812` | Courte (`4`) / Longue (`100`) | `visibleHeight=0`, `visibleRatio=0` sur les deux | `visibleRatio=1.0`, `clippingAncestors=[]`, `scrolledLeft=572` | `before-fix/C3-07` vs `verified/C3-07` |
| Collection · `PlayerCardDetail` | Non-régression autre page | `tooltipVisible=true` | `tooltipVisible=true`, rendu Collection/Fusion intact (`fusion.browser.mjs` OK) | `verified/C3-13-collection-detail-non-regression-1440x900.png` |

### 4.2 Autres contrôles C3 vérifiés et inspectés à taille réelle

- **Aperçus mixtes (`C3-01` bureau & 375 px) :** enchère bleue (`#1`), perso jaune + diode à contour sombre (`#5`), inéligible grisée consultable (`#2`, bouton enchérir désactivé), échange violet 3 cartes (`#3`), échange violet 16 cartes (`#4`, `+13`), échange violet 1 carte (`#6`). Lueurs discrètes, aucune métadonnée exclue visible, isolement clic favori / souhaits / encart vérifié.
- **Détail enchère (`C3-04` bureau & 375 px) :** fond flouté `backdrop-blur-sm`, carte agrandie, bulles d’historique, prix jaune en tête puis blanc après dépassement par C (`200`), saisie personnalisée `350` préservée après nouvelle surenchère D (`220`). Décision vendeur sous réserve réutilisée et confirmée dans `auction.browser.mjs` (`U13/U14`) et `MarketLot10bTest`.
- **Échange 16 cartes, souhaits et 3 sections (`C3-05`, `C4-05`, `C3-10`, `C3-11`) :** 16 cartes consultables jusqu’à la 16e (`Modele Cache 16e`) avec `.hover-zoom`, souhaits statiques (`hasHoverZoom=false`, quantité `1` sans pastille, quantité `2` avec `x2`), 3 grilles dans l’ordre `VALIDATED` (verte, dépliée, offre 16 cartes `+13`), `REJECTED` (rouge, repliée), `PENDING` (grise, auto-dépliée pour A avec son offre personnelle jaune en tête ; repliée initialement pour le vendeur B). Offres consultables en infobulle statique sans nouvelle modale. Éditeur à droite (`C3-10`) et modale d’interruption concurrente lors d’une validation par B (`C3-11`).
- **Comparaison 16v16 (`C3-08` bureau & 375 px) :** libellés `Vous cédez` / `Vous recevez`, 16 cartes de chaque côté, accès défilable à la 16e carte et aux boutons `Annuler` / `Confirmer`. **Bureau `1440×900` :** côte à côte (`givenRect.right=708 < receivedRect.left=732`, `top=211`). **Mobile `375×812` :** empilement vertical confirmé (`givenRect.bottom=549 < receivedRect.top=573`, constat 10A) — écart de mise en page mobile signalé pour arbitrage design, sans refonte arbitraire.
- **Publication (`C3-09`, `C3-12`) :** exemplaires `#1`/`#3` verrouillés (`🔒 Verrouillé`, désactivés), `#4` en délai (`🕒 Encore 120 min`, infobulle native `title`, désactivé), `#2` sélectionnable ; éditeur de souhaits avec `UP` + `MAX` superposés en haut à droite (clic sur actif efface les deux sans changer la quantité `2`, `Full Art` masqué si `canBeFullArt=false`) ; confirmation abandonnée conservant le formulaire. Complété par la réutilisation vérifiée de `localBrowser`, `publication.test.mjs`, `trade.browser.mjs` et `trade.sim.browser.mjs`.

## 5. Bloc C4 · Souris, clavier, tactile et accueil (**Démontré**)

- **Clavier réel par `Tab` + `Entrée` / `Échap` (sans `.focus()`, `C4-03`) :** depuis `/inazuma/home`, `Tab` atteint `home-market-button` avec `:focus-visible` et contour doré visible (`3px solid`), `Entrée` ouvre `/inazuma/market` ; récapitulatif fermé ; `Tab` atteint `#market-model-search`, saisie + `Tab` + `Entrée` sélectionne le modèle (après correctif `MarketFilterBar.vue`) ; `Tab` + `Entrée` ouvre la fiche `#1`, `Échap` ferme la fiche et ramène le focus sur `[data-ad-id="1"]` ; `Tab` dans `MarketPersonalCopiesTooltip` + `Échap` ferme la liste et ramène le focus sur `personal-copies-trigger` (après correctif) ; `Tab` depuis `trade-offer-preview` accède directement à `offer-action-edit-3` dans l’infobulle téléportée.
- **Minuteries souris (`C4-04`, `C4-05`) :**
  - `UserCardList` (`MarketPersonalCopiesTooltip`) : sortie sans rejoindre → fermé après `420 ms` (`> 300 ms`) ; sortie puis entrée à **`250 ms`** et maintien **`380 ms`** (`> 300 ms`) → reste ouvert, puis se ferme à la sortie (`420 ms`).
  - Infobulle d’offre (`MarketTradeOfferCard`) : transfert à **`250 ms`**, maintien **`380 ms`**, clic sur `Valider` exécutant la validation réelle côté serveur Ktor (`200`), clic simple sur l’aperçu n’ouvrant aucune modale.
- **Contexte tactile émulé `375×812` (`hasTouch: true, isMobile: true`, vrais `.tap()`, `C4-06`, `C4-07`, `C4-08`) :**
  - Tap `home-market-button` → Marché → tap icône souhaits `#4` (infobulle ouverte sans ouvrir la fiche, fermeture par second tap) → tap `#4` → défilement vers la 16e carte (`trade-lot-card-15`) et tap pour l’inspecter (`Modele Cache 16e`) → **`0` requête POST** pendant toute la consultation.
  - Tap `offer-touch-toggle` → infobulle 16 cartes `Gamma` → tap `Accepter` → confirmation 16v16 → tap `Confirmer` → acceptation exécutée sur Ktor (`+4` POST : `operations`, `accept`, etc.).
  - *Distinction explicite :* ces mesures relèvent d’une **émulation tactile Playwright** (événements tactiles synthétiques en viewport `375×812`), distincte d’un simple redimensionnement bureau mais ne remplaçant pas un terminal tactile physique.
  - *Constat visuel pleine taille (`C4-07`) :* le tap sur la 16e carte déclenche le `:hover` persistant de `.hover-zoom` (`scale: 1.6`, feuille partagée `cardLight.css`), chevauchant partiellement le haut du panneau d’inspection sans bloquer la lecture ni la fermeture.
- **Diagnostic accueil `375×812` et isolement des `+331 px` (`C4-01`, `C4-02`) :**
  - `1440×900` : `docOverflowPx=0`, `marketButton=288×225 px`, diode interne (`x=282, y=670, 16×16`).
  - `375×812` : `marketButton=345×76 px` (`titleLeftClearance=138 px`, `titleRightClearance=138 px`), diode interne (`x=320, y=660, 16×16`), `#top-div` `right=364 px`, `#bot-div` `right=360 px` (`homeContentExceedsViewport=false`).
  - Cause isolée des **`+331 px`** (`docScrollWidth=706 px`) dans **`MainHeader.vue`** (hors module Marché) : `header.scrollWidth=706 px` (`display: flex` sans `flex-wrap`), `#header-title` (`left=8..106`, `98 px`), `nav` (`left=136..490`, `354 px`, **`+115 px`** : `Pick'em` `right=390`, `Inazuma Eleven TCG` `right=490`), `.auth-links` (`left=490..706`, `217 px`, **`+331 px`** : `Mon profil` `right=569`, `Déconnexion` `right=706`). Incidence : les liens de droite nécessitent un défilement horizontal global, mais le bouton Marché et le contenu de `Home.vue` restent intégralement visibles dans `375 px`.
- **Avis empilés, récapitulatif et confirmation neutralisée (`C4-09`, `C4-10`) :** récapitulatif d’entrée Marché inspecté bureau & 375 px (`C4-09`) ; `3` avis empilés en direct inspectés bureau & 375 px (`C4-10`) ; confirmation neutralisée après reconnexion réutilisée et repassée en `verified` dans `MarketRealtimeTest.lot09RealtimeDualInstanceBrowser` (A09b) et `realtime.test.mjs` (`70+` assertions).

## 6. Incidents, récapitulatif des passages (`marche-10c-tests.csv`) et nettoyage

- **Incidents consignés (aucun masquage) :**
  1. `c1c2-initial` (`KO`) : graine de test initiale `player_card #104` (`rarity_id=NULL`) mise à `is_available=true` faisant échouer `PlayerCardRepository.getAvailableCards()` (alignée sur `is_available=false` comme `MarketNavigationTest`).
  2. `before-fix` à `before-fix-5` / `before-fix-c3c4` à `before-fix-c3c4-3` (`KO`) : mises au point successives du jeu d’essai (`event_id`, horodatage de `#225` hors top-3 récents de `Home.vue`, sélecteurs `＋ Carte`, `getByRole('button', { name: 'Échanges' })`, ouverture Collection par `.player-grid`, fermeture tactile souhaits par second tap, retour par historique `goBack()`).
  3. `before-fix-6` et `before-fix-c3c4-4` (`KO` attendus sur état produit reçu) : preuves complètes des 4 anomalies produit avant toute correction.
  4. `verified-1` (`117/118`, `1 KO` sur `c3AndC4ReadabilityTooltipsKeyboardTouchAndHome`) : sous charge de la suite complète, `MarketRecapDialog` asynchrone s’est ouvert pendant la boucle `Tab` faute d’attente explicite dans le script de test ; corrigé par `waitFor({ state: 'visible' })` sur `[data-testid="market-recap-dialog"]` avant `Tab` (zéro modification produit), puis passage final unique **`verified`** exécuté sur l’état figé (`118/118` JVM + `78/78` Node + `13/13` diagnostics + `1` ignoré R2 + `5/5` Chrome simulé + `3/3` builds).
- **Cohérence CSV / XML :** `marche-10c-tests.csv` regroupe `364` lignes issues directement des XML et `checks.csv` (`218` lignes sur le passage final `verified`, aucun double comptage des 9 intégrations Chrome dans la JVM).
- **Nettoyage vérifié :** cluster PostgreSQL `17.12` jetable arrêté par `pg_ctl -m fast stop`, répertoire `%TEMP%\ey10c-bench\data` supprimé après contrôle du chemin et de `PG_VERSION` (`DATA_EXISTS=False`, `PG_PROCS=0`, `OPEN_TEST_PORTS=0`).
