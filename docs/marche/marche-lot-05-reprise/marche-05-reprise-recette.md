# Recette locale de la reprise 05 · 26 décembre 2026

## Point de départ

HEAD `6423c04a7cc0d17e96aa92a1c2e6270954484f00`. Inventaire initial de 49 chemins, copie hors arbre des fichiers déjà modifiés ou non suivis et diff Git binaire. Le fichier MarketTransactions.kt était propre et sa base est récupérable à HEAD. Le diff de reprise compare les contenus de départ, y compris les ajouts locaux. Première livraison, diagnostic, images non suivies, dist et migrations préservés. Le journal et les contrats sont dans [le suivi](../marche-suivi.md) et [l’architecture](../marche-architecture.md).

Depuis la racine, Node 24.22.1, avant correction du store, dans cet ordre.

```powershell
node --test frontend/tests/market.test.mjs
node --test docs/marche/marche-lot-05-reprise/diagnostic-05.mjs
node --test frontend/tests/marketSync.test.mjs
```

Six succès, cinq échecs du diagnostic, puis cinq échecs reproduits avec Pinia. Le diagnostic initial est intact. Après correction, le double de service Pinia répond aussi à recheckMarketAds et au rechargement du catalogue. Les modèles unitaires ne portent que les champs utilisés. Les contrôles Vue dans market.browser.mjs passent par le service et des projections complètes simulées. Les contrats HTTP réels sont testés séparément.

| Cas | Avant | Assertion après |
|---|---|---|
| D1 | 1,2,2,3 | 1,2,3 en DOM et Pinia. Version maximale dans une page et progression après une page entièrement connue. |
| D2 | Détail fermé | Décision maintenue, aucun avis, retrait public. Résolution immédiate de la fiche puis relecture, et fiche retenue jusqu’après relecture. Enchère et échange depuis le public en Chrome. |
| D3 | 70 encore en mémoire | 72 sur 96 avant suppression, disparition de 70 et voisins 69 et 71 contigus parmi les cartes restantes. |
| D4 | Une copie restaurée | Zéro copie après purge avant ou après réponse. Une lecture ultérieure autorisée peut la rétablir. |
| D5 | Version finale 2 | Version 3 pour les deux ordres, non-régression au-delà de 2⁵³, favori à version égale et ancien compte ignorés. |

## Exécution

JDK 21.0.6, Gradle 8.14.9 offline, Vite 6.4.1, Chrome local via playwright-core en cache. PostgreSQL 17.12 lancé avec initdb UTF8 locale C, écoute 127.0.0.1:55858, cluster_name=inazuma_market_disposable. Contrôle JDBC du nom, de l’adresse et du répertoire avant création des rôles synthétiques anon, authenticated, service_role BYPASSRLS et market_inherited accordé à authenticated. La première tentative de navigation signalait le rôle anon absent. La première compilation signalait une collision de nom Window, résolue par MarketWindow. Un binaire 19 détecté au démarrage a été arrêté avant les tests. La recette utilise exclusivement 17.12.

Variables du processus local INAZUMA_TEST_PG_PORT=55858, MARKET_BROWSER_FRONTEND pointant sur frontend, PLAYWRIGHT_CORE_PATH sur le module local, MARKET_VISUALS_DIR sur un dossier temporaire, NODE_PATH sur les modules en cache pour Fusion. Le préchargement local.cjs fourni impose la résolution locale à Chrome Fusion. Commandes suivantes depuis les répertoires indiqués.

```powershell
# backend-root
.\gradlew.bat --offline :inazuma-tcg:test --tests "*MarketNavigationTest"
.\gradlew.bat --offline test :site-backend:compileKotlin --rerun-tasks
.\gradlew.bat --offline :inazuma-tcg:test --rerun :site-backend:compileKotlin
# racine
node --test frontend/tests/*.test.mjs
# frontend
npm.cmd run build -- --outDir "$env:TEMP/reprise05/build3"
node tests/market.browser.mjs
node --require "$env:TEMP/reprise05/local.cjs" tests/fusion.browser.mjs
```

## Couverture et niveau de preuve

- **A04, N01–N03** — TradeTest.a04, n01BalanceAndAuth, n02FourTabsMatrix, n03Favorites et n03RepeatClosureRace. Le CSV antérieur rapporte 0,936 s en échec pour a04_green puis un succès verified. Aucune trace détaillée exploitable du premier échec retrouvée. Les deux passages complets de cette reprise ont donné chacun six courses réussies avec fav_ok puis cancel_ok et contrôle des cascades. Aucun constat sur le mécanisme de l’ancien échec.
- **N04–N07** — n04AndN05CatalogSearchAndSingleCopyFilters, n06PricesAndSorting, n07PaginationSnapshotAndSecurity et continuationAcrossWindows. Même exemplaire sur le lot complet, carte 16, prix absents et exacts, égalités, page morte, changement de rang, autre compte rejeté, expiration avec voisin et cache vidé. Six tris sur douze annonces à prix égal avec borne cinq, quatre pages de trois et curseur nul uniquement à la quatrième. Le repli sans ancre valide repart du début. La mémoire serveur est limitée à 512 fenêtres de 10 000 identifiants pendant cinq minutes, avec une clé de continuation et une ligne de détection supplémentaire pendant la lecture. Les pages visitées restent en mémoire côté client.
- **N08–N11** — Chrome simulé avec trois chargements, ancre et voisin, navigation aller-retour, reconnexion, favoris, anonymat, diode, détail, gestes tactiles, contrôles indépendants et réponses croisées. n09AndN11HttpSummaryAndAccessLoss vérifie en HTTP les deux décisions, y compris les appartenances par identifiants pour le participant et la réponse vide pour un tiers. Un test Pinia avance l’horloge de quatre secondes après un incident sans nouvel événement. Un autre distingue une annonce repoussée hors de tête d’une sortie de filtre. Le contrat de filtre de prix est vérifié sur Ktor.
- **N12–N13** — n12AndN13DiodesAndNotices et parcours simulé pour les diodes et changements de compte. Les tests Node isolent les stockages. Pas de service de notification distant.
- **N15** — Deux passages de 92 tests JVM chacun sans échec, erreur ni omission, 28 tests Node, compilation Kotlin et vue-tsc, Vite et Fusion réussis. Avertissements de dépréciation Gradle 9 et appel sûr superflu dans PositionDTO.kt. Les temps CSV sont en secondes. localBrowser est compté une seule fois dans chaque passage JVM.
- **Intégration** — localBrowser démarre Netty sur loopback avec un JWT de test éphémère transmis sur l’entrée standard. Les requêtes marché du navigateur passent par un relais Playwright/Node vers les vraies routes authentifiées Ktor, avec vérification HTTP, ouverture puis relecture du détail et requête ids. Le transport de session habituel, les référentiels hors marché et Auth externe ne sont pas exercés. Les 18 autres captures marché utilisent le simulateur. Celui-ci limite volontairement les premières pages à douze pour le défilement, et simule les courses avec des pages de 24. Il vérifie modèle et Foil sur la même carte du lot complet. Les autres combinaisons de filtres sont prouvées côté serveur.
- **Inspection** — 19 captures examinées en planche, 1440×900 et 375×812. La flèche ne flotte plus sur les commandes. Les encarts mobiles centrés montrent le pied, le favori, le prix long sur deux lignes et les souhaits au toucher. Les vues 10 et 08 montrent le haut puis la fin de l’échange de 16 cartes. Les vues 14 et 11 distinguent maintien et retrait. Aucun message d’erreur console ou page sur les parcours marché.

## N14 · Mesures du passage verified

150 annonces, 75 enchères puis 75 échanges, dix lots de seize, 300 cartes en vente. Une assertion SQL contrôle la propriété. Comptage des exécutions MarketTx.query sous horloge contrôlée, hors gestion de transaction, SET LOCAL et EXPLAIN. Temps observés sur un passage instrumenté et taille JSON UTF-8 hors en-têtes HTTP. Les lignes page2 à page4 reprennent le curseur. La quatrième page contient trois enchères et 21 échanges. Le plan complet figure dans preuves/N14.txt, avec la première série chronométrée séparément.

```text
N14 auctions ms=6.577 SQL=3 bytes=10636 items=24
N14 page2 ms=4.6 SQL=2 bytes=10646 items=24
N14 page3 ms=4.2153 SQL=2 bytes=10653 items=24
N14 page4 ms=5.0674 SQL=4 bytes=12210 items=24
N14 filtered ms=17.2962 SQL=5 bytes=7614 items=15
N14 alerts ms=5.3604 SQL=4 bytes=103 items=null
N14 check1 ms=11.1572 SQL=6 bytes=26602 items=60
N14 check61 ms=11.8711 SQL=8 bytes=17578 items=36
```

La revalidation de 96 identifiants utilise deux appels et 14 lectures groupées pour 44 180 octets, soit 23,0283 ms cumulées dans cet essai. Les deux lectures supplémentaires du groupe mixte portent sur les souhaits et offres. Ces coûts excluent la tête de classement, le catalogue, le solde, les alertes et la fiche éventuelle. Le filtre cumulatif utilise joueur 2, équipe 2, Foil, UP et prix décroissant. EXPLAIN ANALYZE reprend le SQL préparé et ses paramètres, avec 5,557 ms de planification et 11,685 ms d’exécution. Aucun chiffrage de production ni mesure du poids réseau des images.

## Fin de recette

Les contrôles finaux ont retrouvé uniquement postgres, template0 et template1. Arrêt confirmé par pg_ctl et les journaux. Les répertoires temporaires %TEMP%/reprise05/db et %TEMP%/reprise05/data restent sur disque, le contrôle d’exécution ayant rejeté leur suppression récursive. Aucun service lancé pour la recette ne doit être réutilisé. Arrêt après remise du 05.
