# Recette locale de la reprise ciblée du lot 06 · 26 décembre 2026

## Point de départ, environnement et isolation

- **Révision de départ** — `HEAD 22e9c87c1692d7924fc18162c6731f218c1fb5b1` (arbre de travail propre au démarrage). Inventaire initial, copie avant modification (`frontend/src`, `frontend/tests`, `backend-root/inazuma-tcg/src`, `docs/marche` hors archives) et journaux conservés hors dépôt sous `%TEMP%\lot06reprise`. Les livraisons antérieures (`marche-lot-05`, `marche-lot-05-reprise`, `marche-lot-06`), `diagnostic-06.mjs`, `frontend/dist` et les migrations restent intacts.
- **Versions** — JDK 21.0.6, Gradle 8.14.9 (`--offline`), Node 24.22.1, Vite 6.4.1, `vue-tsc` + TypeScript, Chrome local via `playwright-core` en cache, PostgreSQL 17.12 (binaire isolé `m04-9c2a76`, distinct du binaire 19.0 présent dans `fusiontools`).
- **Base jetable vérifiée** — `initdb` neuf UTF8 locale `C` avec `trust` local, `listen_addresses='127.0.0.1'`, `port=55907`, `cluster_name='inazuma_market_disposable'`. Avant toute écriture de rôle, `Verify.java` (JDBC) a confirmé la version `PostgreSQL 17.12`, le répertoire `%TEMP%\lot06reprise\db`, le nom de cluster, l’adresse `127.0.0.1` et l’unique présence des bases `postgres,template0,template1`, puis créé les rôles synthétiques `anon`, `authenticated`, `service_role BYPASSRLS` et `market_inherited` accordé à `authenticated`. Aucun accès Supabase ou Auth distant.

## Reproduction avant modification (§1) et résultat après correction

Exécuté avant toute édition depuis la racine du dépôt sous Node 24.22.1 :

```powershell
node --test frontend/tests/market.test.mjs frontend/tests/publication.test.mjs
node --test docs/marche/marche-lot-06-reprise/diagnostic-06.mjs
```

| Suite / cas | Avant modification | Après correction (`verified`) |
|---|---|---|
| `market.test.mjs` + `publication.test.mjs` | **9 OK / 0 KO** | **12 OK / 0 KO** (dont 3 nouveaux cas R4) |
| `diagnostic-06.mjs` (original intact) | **0 OK / 4 KO** (R1–R4 reproduits) | **3 OK / 0 KO / 1 IGNORED** (R1, R3, R4 OK ; R2 ignoré uniquement parce que `handleManualRefresh` ne force plus `syncMarket({ forceFullRefresh: true })` en publication) |
| `diagnostic-06-reprise.mjs` (copie adaptée pour le branchement R2) | — | **4 OK / 0 KO / 0 IGNORED** |
| Suite durable Node (`frontend/tests/*.test.mjs`) | 31 OK (livraison initiale) | **44 OK / 0 KO / 0 IGNORED** (8 fichiers dont `marketMutation.test.mjs` et extensions R1/R2/R4) |

## Commandes exécutées (passage `verified`)

```powershell
# Racine (Node 24.22.1)
node --test frontend/tests/*.test.mjs
node --test docs/marche/marche-lot-06-reprise/diagnostic-06.mjs
node --test docs/marche/marche-lot-06-reprise/diagnostic-06-reprise.mjs

# Frontend (build hors dist/)
npm.cmd run build -- --outDir "%TEMP%\lot06reprise\build-verified"

# Backend + Chrome intégré (Ktor + PostgreSQL 17.12 sur 127.0.0.1:55907)
.\gradlew.bat --offline :inazuma-tcg:test --rerun :site-backend:compileKotlin

# Chrome simulé (marché + composants partagés Collection/Fusion/Lineup/Transfert)
node tests/market.browser.mjs
node --require "%TEMP%\reprise05\local.cjs" tests/fusion.browser.mjs
```

## Séparation intégration vs simulation et échecs intermédiaires

- **Preuves intégrées (Chrome → Ktor Netty → PostgreSQL 17.12)** — `MarketNavigationTest.localBrowser` (compté une seule fois parmi les 94 tests JVM) lance Ktor sur loopback avec deux JWT synthétiques (`d` vendeur, `b` second compte) transmis sur `stdin`, les vraies routes `/api/inazuma/market/*`, les décodeurs Ktor et les assertions SQL finales (`ad`, `to_sell`, `user_card`, `lineup_player`, `user_data`). Seuls la session JWT, les référentiels hors marché et les images statiques locales sont simulés. Toutes les captures `15-ktor.png` et `P-*.png` (19 PNG) proviennent de ce banc intégré.
- **Preuves simulées** — `market.browser.mjs` hors `MARKET_KTOR_PORT` (20 PNG dont `S-r2-inventaire-actualise.png` et `S-r4-repli-horaire.png` sous contexte Playwright `timezoneId: 'Europe/Paris'`) et `fusion.browser.mjs` (Collection, Fusion, `PlayerCardTransfert`, `LineupEditor`) utilisent des réponses HTTP simulées alignées sur les contrats Ktor. Les tests unitaires/store Node (`marketSync.test.mjs`, `marketMutation.test.mjs`, `publication.test.mjs`) utilisent Pinia réel et des doubles minimaux réseau/DOM.
- **Échecs intermédiaires conservés dans le CSV** — `try1`/`try2` sur `market.browser.mjs` simulé (capture d’ancre remise à `scrollY=0` par l’auto-scroll Playwright lors du clic sur `tab-PUBLISH`, corrigé en cliquant sans auto-scroll préalable), `try1`/`try2` sur `fusion.browser.mjs` (forme DTO `cells`/`eligibility` de `LineupEditor` incomplète dans la fixture), `try1`/`try2`/`try3` sur `MarketNavigationTest` (`409 cannot_cancel` vs `403`, `403 forbidden` sur souhait en décision, ordre de chargement R1 après `page.reload()` et sélection explicite du modèle `canBeFullArt=true` dans le catalogue Ktor). Tous les journaux intermédiaires sont conservés dans le CSV et dans `preuves/`.

## Matrice de recette P01–P16

| ID | Niveau de preuve | Tests / traces / captures | Résultat |
|---|---|---|---|
| **P01** | Chrome intégré + simulé | `localBrowser` (`P-choix.png`), `market.browser.mjs` simulé : deux choix, affichage progressif, changement de type dans les deux sens, vérification des corps POST sans champ étranger (`P06` logs). | OK |
| **P02** | Chrome intégré + simulé | `localBrowser` (`P-motifs.png`, verrou `#20`, délai `#21`, carte en composition sans indicateur), `market.browser.mjs` simulé : 1 libre, 1 indisponible, 5 dont 1 libre, **expiration du délai en direct** dans `UserCardList` ouvert (déblocage après 1,6 s pendant que le verrou reste désactivé), choix du bon `cardId` après tri et relecture. | OK |
| **P03** | Chrome intégré + JVM | `localBrowser` (`P-lot.png`, `P-lot-pied.png`) : enchère 1 carte, échange 1 puis 16/16, blocage du 17e, retrait à la limite puis ajout ; `TradeTest.t01` (rejet doublon et dépassement). | OK |
| **P04** | Chrome intégré + Node + JVM | `publication.test.mjs`, `AuctionTest.e01`/`e03`, `localBrowser` (`P-prix.png`, `9007199254740993` et `9223372036854775807`, et annonce 4 à prix égaux `100`/`100` avec `autoReject=false` après vérification du défaut `true` ; `market.browser.mjs` simulé avec `42`/`42` et `autoReject=true`). | OK |
| **P05** | Chrome intégré + Node + JVM | `localBrowser` (`P-badges.png`) : cumul des 3 cosmétiques (`Foil` + `Prismatique` + `Full Art`), masquage de `Full Art` sur modèle 104 (`canBeFullArt=false`), double badge `UP` + `MAX`, clic actif effaçant les deux sans altérer cosmétiques ni quantité, `MAX` seul ; `TradeTest.t02`. | OK |
| **P06** | Chrome intégré + Node | `publication.test.mjs` (3 + 13 = 16, refus de 17 sans écraser, égalité stricte des 5 drapeaux), `localBrowser` (`P-programme.png`, `P-edition.png`, `P-souhaits-infobulle.png`) : quantités 1 et 2 contrôlées dans l’infobulle statique du détail (`x2` affiché, aucune pastille pour 1) selon le §15, suppression complète. | OK |
| **P07** | Node + Chrome (`Europe/Paris`) + JVM | `publication.test.mjs` (R4 25/10/2026 simple & double occurrence, 29/03/2026 02:30 refusé, UTC ordinaire, minuit/secondes/limites variables), `localBrowser` (`P-programme.png`, `P-confirmation-5.png`, réduction automatique `24:00 → 23:00`), Chrome `Europe/Paris` (`S-r4-repli-horaire.png`, `23:40` et `20:30` avec conservation `UTC+1` jusqu’au POST `beginAt`), `AuctionTest.e01`, `TradeTest.t01`. | OK |
| **P08** | Chrome intégré + simulé + Node | `localBrowser` : abandon de confirmation puis contrôle Ktor/SQL avant publication (`myAdsCount=0`, `lockedCount=1` initial inchangé, offre `PENDING` de `d` intacte), **rechargement réel `page.reload()`** (`P-reprise-rechargement.png`) ; simulé : brouillon corrompu (`Brouillon illisible`), remise à zéro, stockages inaccessibles tolérés sans plantage. | OK |
| **P09** | Chrome intégré + simulé + Node | `localBrowser` : anonymat mémorisé par compte et confidentialité JSON tiers sur annonce 3 (aucun `sellerName`, `reservePrice`, `autoReject`, `resaleCooldownHours`) ; `marketMutation.test.mjs` et `market.browser.mjs` : changement A → B → A pendant un envoi en vol et isolation stricte. | OK |
| **P10** | Chrome intégré + SQL + JVM | `localBrowser` : enchère immédiate (id 3), enchère égale (id 4), échange programmé 16 cartes (id 5) ; contrôles SQL (`3` annonces `d`, `18` cartes verrouillées, composition `lineup_player` intacte, `SCHEDULED` visible par tiers `b`), `TradeTest.t01` refuse l’offre prématurée. | OK |
| **P11** | JVM + Chrome simulé | `MarketNavigationTest.p11ConcurrentPublication` (atomicité transactionnelle sur lot concurrent, zéro verrou partiel) ; `market.browser.mjs` (`S-r2-inventaire-actualise.png`) : disponibilité modifiée pendant confirmation, saisie conservée et confirmation neutralisée. | OK |
| **P12** | Chrome intégré + Node + JVM | `localBrowser` (`P-reprise-rechargement.png`) : double clic bloqué, réponse perdue après écriture Ktor, rechargement réel sans auto-renvoi, rejeu explicite avec exactement même `operationId` et corps, unicité SQL ; `marketMutation.test.mjs` (R3 départ/remontage, refus certain, expiration, panne de lecture isolée) ; `AuctionTest.e13`. | OK |
| **P13** | Chrome intégré + Node | `localBrowser` (`P-annonces-3.png`, `P-retour-public.png`, `P-annonces-5.png`) : `aria-selected` vérifié après fin de transition, retour public avec bandeau discret et actualisation sans doublon ; `marketSync.test.mjs` (R1 vide, `MY_ADS` paginé trié + panne lecture isolée, `MARKET` filtré 3 pages inclus/exclu, R2 non destructif). | OK |
| **P14** | Chrome intégré + JVM + simulé | `localBrowser` (`P-edition.png`, `P-souhaits-infobulle.png`) : modification puis vidage des souhaits, vérification du détail et de l’infobulle de grille, refus HTTP 403/409 ; `p14AndP15SellerConflictsAndCooldown` (perte de `canEditWishes` en décision) et Chrome simulé (fermeture éditeur et retrait du bouton). | OK |
| **P15** | Chrome intégré + JVM + simulé | `localBrowser` (`P-annulation-delai.png`, `P-conflit-reserve.png`, `P-annulation.png`) : délai certain `72 h` issu du serveur, **réserve atteinte par `b` pendant la confirmation d’annulation** -> refus `409` sans libérer la carte ni l’or de `b`, dialogue fermé et bouton `Annuler l’annonce` retiré ; annulation confirmée d’annonce 6 purgée sans avis d’erreur imprévue ; `p14AndP15SellerConflictsAndCooldown`, `AuctionTest.e08`/`e09`, `TradeTest.t07`/`t10`. | OK |
| **P16** | JVM + Node + Builds + Chrome | Passage `verified` complet : **94/94 JVM** (dont A04, N01–N15, `localBrowser`, `p14AndP15SellerConflictsAndCooldown`), **44/44 Node** (dont D1–D5, R1–R4), **4/4 diagnostic adapté**, `:site-backend:compileKotlin` OK, `vue-tsc -b && vite build` OK (5,34 s hors `dist/`), `market.browser.mjs` (18,44 s) et `fusion.browser.mjs` (42,27 s couvrant **Collection, Fusion, `PlayerCardTransfert` et `LineupEditor`**), navigation clavier et tactile vérifiée dans les deux parcours de publication. | OK |

## Contrôles visuels et nettoyage

- Les 19 captures intégrées (`15-ktor.png` et `P-*.png`) et les nouvelles captures simulées (`S-r2-inventaire-actualise.png`, `S-r4-repli-horaire.png`) ont été inspectées visuellement (1440×900 et 375×812). Les anomalies relevées lors de l’inspection (`hover-zoom` sur les cartes souhaitées dans `P-edition.png`, chevauchement partiel des badges `UP`/`MAX` dans `P-badges.png` et pastille de quantité recouvrant les statistiques) ont été corrigées puis recontrôlées sur le passage final `verified`.
- **Arrêt et vérification post-tests** — `Verify.java` après les tests a confirmé l’unique présence de `postgres,template0,template1` sur le cluster jetable 17.12. Arrêt propre confirmé par `pg_ctl -m fast stop` (`serveur arrêté`, code 0) et journal PostgreSQL (`database system is shut down`). Vérification TCP : `0` port en écoute sur `55907`, `5491` et `5488`. Aucun commit, aucun déploiement, aucune donnée réelle ni accès distant.
