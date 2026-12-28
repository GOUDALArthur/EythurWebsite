# Lot 10 · Rapport de recette du 28 décembre 2026

## Référence et reproduction

HEAD cd406939319b1caf1dea9b3960ffd2f46c666ae0, arbre reçu non propre, 39 fichiers suivis en écart dont quatre archives 06 déjà supprimées et travaux non suivis. Sauvegarde hors dépôt dans `%TEMP%/ey10-a451bb/state.zip`, status et diff initiaux conservés à côté. Voir meta/initial.json et final.json pour les SHA-256, meta/lot10.patch pour le delta depuis la sauvegarde. Aucun reset, commit, accès distant ou changement de migration. Le dist initial est conservé.

Banc Windows avec JDK 21.0.6, Node 24.22.1 JetBrains (process.execPath et registerHooks vérifiés, enfant node -v identique), Chrome via playwright-core, PostgreSQL 17.12. Dans les scripts, b désigne le répertoire absolu neuf du banc, lancé depuis la racine. Node est le premier du PATH et env.ps1 fixe MARKET_NODE_BIN. Adapter les emplacements des binaires locaux. Vérifier la disponibilité des ports et réserver le répertoire avant initialisation. Commandes utilisées sur copie dédiée uniquement.

```powershell
. "$b/env.ps1"
& "$pg/initdb.exe" -D "$b/data" -U postgres -A trust -E UTF8 --locale=C
& "$pg/pg_ctl.exe" -D "$b/data" -l "$w/postgres.log" -o "-h 127.0.0.1 -p 55939 -c cluster_name=inazuma_market_disposable" start
Test-LocalCluster
Test-LocalCluster init
& "$b/go.ps1" verified
& "$b/front.ps1" verified
```

Utiliser les suites en série pour reproduire sans conflit. Les lancements ont été décalés pendant cette recette avec chevauchement de processus. Le premier passage a rencontré le port 5491 occupé, voir reports/initial-market.log. La simulation finale passe avec 20 captures. Le script JVM exécute Gradle offline :inazuma-tcg:test --rerun. Le front exécute cinq XML Node, vue-tsc -b, Vite hors dist, cinq simulations et :site-backend:compileKotlin --rerun. Les deux appels Netty du banc temps réel partagent la JVM. Le pilote utilise des JWT locaux et des doublures de profil, référentiel, Auth et enveloppe API. Les scénarios simulés remplacent aussi les réponses métier. L’horloge et certains stocks des scénarios intégrés sont pilotés par le banc.

[Registre](marche-10-tests.csv) extrait des XML et de checks.csv, secondes XML et millisecondes du chronomètre de commande. Initial donne 104 JVM, 70 Node, 13 diagnostics, quatre simulations et trois builds réussis. Ancien R2 ignoré aux deux passages (branchement remplacé, R2 durable et clic navigateur). Before isole l’échec JVM de rétention. Target passe les 11 tests de realtime.test.mjs. Verified donne 104 JVM dont quatre Chrome, 71 Node, 13 diagnostics réussis, cinq simulations et trois builds réussis. Aucun retrait. Le test Y13/Y14 existant a été renforcé, un test Node ajouté et deux mesures Chrome introduites. Les chiffres 09 du suivi sont historiques, sans addition aux passages 10.

## Parcours et repères dans reports/verified et reports/*-verified

| Parcours | Observations et limites |
|---|---|
| Z01 | MarketPostgresTest.installationsAndCleanRollback croise vide et prérempli avec les deux variantes du schéma. Reprise de zéro ou six propriétaires avec date, références et retour comparé. balancesAndRollbackGuard et privateObjectsAndIndependentRollbackGuards protègent le retour après activité. effectiveRoles contrôle authenticated et anon, refus SQL 42501 et création locale user_data à gold et locked_gold nuls sur fixture. service_role BYPASSRLS et market_inherited créés localement. e14 et t14 exercent les grands identifiants. Aucun crédit réel déduit. |
| Z02 | market.browser.mjs simule l’entrée accueil, les onglets et la consultation. localBrowser passe par Ktor pour publier, reprendre après perte de réponse et modifier les souhaits. lot07AuctionBrowser et lot08TradeBrowser font agir d’autres comptes sur stocks préparés. Le routeur de test monte les vues, sans session Auth de production. Pas de continuité démontrée entre toutes ces opérations. |
| Z03 | MarketCoreTest.a2 engage 30 puis 40 sur 100, disponible 30, refus de 31, libération de 30 puis vente de 40. Acheteur 60/0, vendeur 40, second règlement refusé. e05 contrôle les autres comptes et e06 met deux mises de 45 en concurrence avec openBooster. |
| Z04 | c1 teste 29/30, 720 + 720 et dépassement, 99 → 104 et 150 → 158. e07 à T−60, T−20 puis T+25, fin T+40 puis T+85, réveil obsolète, rejeu et 41 refusé, rejet à T+85. Décision calculée dans c1 à début +3770 s. e09/e10 couvrent ventes, non-vente et décision, réserve visible du vendeur seul. |
| Z05 | t01–t05 couvrent lots, souhaits, ancien propriétaire et concurrence. t04 refuse à nouveau deux ensembles en création et édition. t09 traite une validée et trois non traitées. t10 maintient le verrou de 2 à 1, clôture à zéro, cède à une et maintient le propriétaire avec délai à plusieurs. t12Mixed traite le réveil tardif. |
| Z06 | b1–b5, t03, t06–t08 et destructionAndFusion couvrent compteur, verrous, apprentissage et délais. b3 conserve trois propriétaires, bloque le lot de retour et détache la composition. Le chemin played remplace une partie réelle. Pas de moteur de match vérifié. |
| Z07 | n04AndN05CatalogSearchAndSingleCopyFilters et n06PricesAndSorting contrôlent exemplaire commun, prix et tri. Pagination et purge par n07PaginationSnapshotAndSecurity et Node D1–D5/R1. vis-verified/grid.json et refus-individuel.png complètent l’ancre et les replis. Combinaisons de filtres et navigation non exhaustives. |
| Z08 | e04/e10, t06/t14, n03Favorites, y01 et y02 vérifient accès, champs privés, historique et isolation. Node R3 couvre A → B → A. Pseudonymes locaux. Aucun audit exhaustif de tous les objets imbriqués. |
| Z09 | c3, e13, t13, t11, r2 et t12Mixed exercent rejeu, versions, courses et reprise de tâches. e11 et t08 vérifient les effets de cession. Pas de redémarrage physique des processus ni bilan systématique du tiers pour chaque échec. |
| Z10 | a04, diagnostics a06/a07 et Node A09/A09b rejoués. vis-verified/audit.json consigne SQL 30, DOM 10 avant libération puis 30 après LISTEN. a09b.json montre les cibles aux versions 1 et 2 dans leurs scénarios respectifs, confirmation fermée et une lecture inventory chacune. Collection et LineupEditor ouverts. Aucun mécanisme de rafraîchissement ajouté aux fenêtres de propagation. |
| Z11 | Y10–Y14, deux appareils, diode hors page, masquage, ACK perdu après succès et remontage. Voir mesures et anomalie ci-dessous. |
| Z12 | lot07AuctionBrowser, lot08TradeBrowser et lot09RealtimeDualInstanceBrowser couvrent mises, décision, offres et actualisation des vues. Une vente et un échange entièrement réalisés à partir du dépôt jusqu’à la consultation des deux collections dans la même séquence restent à démontrer. Pas de garantie générale de zéro requête superflue au-delà des compteurs testés. |

## Rétention et volume

Avant, reports/before/TEST-com.example.inazuma.service.MarketRealtimeTest.xml échoue sur le maintien des deux lignes 1 et 104 après ACK mixte. À sept jours exactement l’avis expiré était encore supprimable. Après, le même test y13AndY14NoticesAckSecurityAndExactSevenDayExpiry passe en 2,052 s. À J+7 moins 1 ms l’avis reste lisible. À la borne il disparaît des lectures et alertes. L’ACK mixte ne supprime que le valide du compte, les deux signaux sont observés. Rejeu et ACK expiré seul réussissent avec ligne conservée et aucun de ces signaux pendant 400 ms. La purge supprime ensuite le reliquat. La correction ajoute le prédicat temporel dans le DELETE transactionnel.

Les traces vis-verified/cost-1.json et cost-101.json chronomètrent jusqu’à l’observation Playwright du DOM depuis la remise en visibilité ou le clic d’entrée. Un avis donne une lecture de 181 octets et 53 ms. Pour 101 avis, deux lectures de 11 675 puis 11 793 octets donnent 172 ms au total. Corps UTF-8 hors en-têtes, hors ACK ultérieurs. Ces points de départ diffèrent et ne mesurent ni SQL ni la peinture seule. recap101.json compare le lot et les ACK 100 + 1. Node Y13 garde l’arrivée 102 séparée. Z11 simule la perte du deuxième lot, observe 100, 1, 1 et contrôle l’arrêt lors du changement de compte. Pas de plafond ajouté. Si la charge l’exige, évaluer une lecture interne paginée sur un ensemble initial stable avant présentation unique.

## Inspection et portée

L’index des visuels sépare initial et verified. Inspection sur planche et examen pleine taille ciblé à 375 px. K02 montre deux exemplaires et le badge UP dans la bulle, K05 les deux actions de décision et la réserve vendeur, R04 quatre avis superposés lisibles avec fermeture, R05 une diode visible mais un bouton Marché étroit. U02 intégré exerce 250 ms, maintien 380 ms puis fermeture. X03 simulé exerce 240 ms puis 380 ms et Échap. Le focus du motif de refus et le tactile simulé ne couvrent pas toutes les commandes. Pas de revue pleine taille exhaustive. Les captures n’établissent pas l’atomicité.

Le [modèle rapproché](marche-10-couverture.csv) conserve les six champs, y compris les tableaux dont les cellules ont été comparées à la ligne du dépôt après neutralisation du gras. Contrôle Python depuis le lot, code 1, 220 références, aucune erreur structurelle. Les rapprochements par suite restent à relire condition par condition en particulier §§13, 16, 21 et 22. Une ligne partielle désigne une preuve connexe ou limitée, sans conclusion globale. Le guide existant dans docs/marche contient un ancien lien relatif vers la [recette 01](../marche-lot-01/marche-01-recette.md). Les originaux antérieurs restent intacts.

Banc revérifié, arrêté par pg_ctl et répertoire data dédié supprimé après contrôle du chemin absolu, de PG_VERSION et de l’absence de processus et de points de jonction. Sauvegarde et rapports temporaires conservés hors dépôt. Les prérequis distants et la limite A07 restent dans la [synthèse](marche-10-synthese.md).
