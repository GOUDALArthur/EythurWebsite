# Marché · Reprise ciblée du lot 09

**Verdict externe — Partiel.** Conserver la livraison. Corriger le rattrapage et compléter les preuves avant le lot 10. Les références de lignes concernent la livraison initiale. Un chemin manquant dans les tests ne démontre pas à lui seul une panne fonctionnelle.

## Cadre

Relire les AGENTS.md applicables, marche-09-realtime.md en entier, marche-ide.md §§19–22, le suivi, l’architecture, les sorties 09 et les tests cités. Maintenir les contraintes du 09, dont Node 24.22.1, Chrome, deux Ktor et PostgreSQL jetable contrôlé, données synthétiques, aucun accès distant, migration, commit ou déploiement. Sauvegarder l’état réel initial, y compris les travaux non commités. Préserver les pièces du 09 et les sources des lots précédents. Établir le diff depuis cet état. Garder les contrôles valides. Ne pas assouplir une assertion pour obtenir un passage vert.

La référence vérifiée dans les rapports est de 103 JVM, 67 Node, 13 diagnostics réussis et un ancien R2 ignoré, 5 Chrome simulés et 3 builds. Les 502 lignes incluent les tentatives. Distinguer assertions, commentaires et captures.

## A09 · Rattrapage après rupture du flux navigateur

Dans marketRealtimeStore.ts, le traitement de resync vers les lignes 344–354 incrémente les trois compteurs de marketSignalStore. La branche connected vers 405–428 relit alertes et avis, mais ne réveille pas ces trois consommateurs à la reconnexion. Collection.vue surveille inventoryVersion. Une rupture SSE sans rupture SQL peut donc laisser une vue montée périmée.

1. Depuis la racine, créer une copie temporaire de frontend/tests/realtime.test.mjs dans le même répertoire et y ajouter diagnostic-a09.txt en UTF-8 avec un saut de ligne. Lancer node --test sur cette copie avec Vue et Pinia du projet. Archiver avant et après puis retirer seulement la copie temporaire. Le test externe a obtenu [0,0,0] avant et après avec Vue et Pinia simulés. Son attente de 500 ms est indicative. Vérifier la cause, remplacer ce délai par une attente bornée de l’état attendu dans les tests durables.
2. En Chrome réel, laisser Collection montée, couper uniquement le flux de ce client, conclure sur l’autre instance une opération modifiant les données, puis rétablir le flux. Garder le relais SQL connecté. Sans autre mutation, vérifier l’inventaire dans le DOM et le solde contre SQL. Refaire sur LineupEditor avec une carte cédée et une saisie locale conservée. Contrôler les sélecteurs ouverts et confirmations périmées.
3. Corriger au niveau partagé si confirmé. Rattraper aussi les événements perdus entre lecture initiale et abonnement. Éviter les relectures redondantes, les flux multiples et les retours tardifs entre comptes. Un mécanisme équivalent aux compteurs est recevable avec preuve DOM et SQL. Distinguer reconnexion SSE, reprise LISTEN et retour de veille.

## Matrice de revue et compléments

Chaque ligne exige un lien test → assertion exacte → résultat → pièce jointe. Réutiliser les preuves valides déjà acquises en indiquant le lot et le périmètre. Ajouter les contrôles manquants dans les suites durables. Les tests de moteur ne prouvent pas la mise à jour des autres écrans.

| Cas | Constat et travail demandé |
|---|---|
| Y01 | realtime.test.mjs 207–258 s’arrête sur B après la réponse tardive de A. Reconnecter réellement A avant de résoudre la première réponse A, vérifier données, avis et compteurs. Prouver déconnexion, remontages et un seul flux, couvrir 401 et 403. |
| Y02 | Conserver les assertions de commit, rollback, rejeu, écho et tiers de MarketRealtimeTest. Préciser que le banc lance deux serveurs Netty avec brokers distincts dans une JVM. Pour revendiquer deux processus, démontrer le franchissement entre deux JVM distinctes sur PostgreSQL commun. |
| Y03 | MarketRealtimeTest.kt 426–449 publie après relay_reconnected. Suspendre la reprise de LISTEN via une barrière de test, attester la coupure, committer pendant celle-ci, puis rétablir et vérifier convergence sans action supplémentaire. Couvrir aussi la fenêtre d’abonnement, les versions inversées isolées et A09. |
| Y04 | R07 montre le bandeau final. Le test Node de rafale utilise deux encarts. Prouver sur trois pages filtrées réellement chargées prix, insertion, début programmé, perte d’accès, favoris et caches masqués. Comparer ordre, ancre et défilement avant/après, puis tester séparément Actualiser. |
| Y05 | Conserver les deux prolongations et le bouton +. Ajouter la saisie clavier personnalisée face à une surenchère distante. Vérifier les dates exactes et les soldes sur les clients concernés. |
| Y06 | MarketRealtimeTest.kt 681–701 confirme deux ventes. Ajouter le refus vendeur sous réserve en direct, les deux rôles AUCTION_UNSOLD, restitution des golds, propriété inchangée, zéro vente pour cette annonce et absence de doublon après reconnexion. |
| Y07 | Couvrir création et édition pendant observation, validation, refus, retrait volontaire et suppression indirecte silencieuse. Distinguer la simulation S02 du parcours réel. |
| Y08 | R03 démontre l’interruption d’édition. Ouvrir aussi une confirmation d’acceptation, modifier ou retirer l’offre à distance et prouver son invalidation, sans POST périmé. Tester le refus individuel avec ancre et replis préservés. |
| Y09 | realtime.browser.mjs vers 670 appelle reject par Alpha. Corriger le rapport qui décrit un retrait par Gamma. Tester séparément un vrai retrait, des PENDING à end_at, le passage à une puis l’échéance et un autre cas à zéro avant échéance. Vérifier les vues autorisées et exclues. |
| Y10 | R05 a déjà des résultats en attente. Isoler vendeur et participant sans avis durable. Vérifier hors pagination et hors connexion, grille puis détail, seconde occurrence, deux appareils, compte différent. Le test Node 405–413 vérifie surtout l’absence d’exception. Simuler une erreur réelle de stockage dans Chrome et prouver la consultation en mémoire. |
| Y11 | Conserver R04 et S03. Vérifier absence de persistance d’une annulation pour un absent et silence après suppression automatique. Examiner l’empilement sur R04 mobile et tester que les actions restent accessibles. |
| Y12 | Le commentaire hidden de realtime.sim.browser.mjs ne constitue pas un passage en arrière-plan. Contrôler visibilityState, zéro ACK et présence SQL pendant masquage ou démontage avant rendu, puis rendu effectif et ACK ciblé. Garder les arrivées concurrentes de S01. |
| Y13 | Conserver le croisement des deux appareils. Les mocks lèvent une erreur avant suppression. Couper aussi la réponse après commit SQL de l’ACK, vérifier le cas simultané et l’absence de rejeu après synchronisation. Tester 101 avis car la route plafonne à 100 et le store ne traite pas explicitement hasMore. Aucune perte, aucun ACK hors présentation et aucun avis bloqué. |
| Y14 | La preuve existante utilise −1 ms et la borne exacte, puis purge à la borne. Corriger les mentions −1 s et +1 s. Ajouter une lecture strictement après la borne avant purge et vérifier la diode puis la purge sans session. |
| Y15 | Le lecteur lent est une file interne non drainée. Garder cette preuve en la qualifiant. Ajouter interruptions répétées, veille et retour, convergence, mesures par session des requêtes, octets UTF-8, files, sessions SQL et intervalle au repos avec distinction des keepalives. |
| Y16 | Rejouer les suites et rapprocher réellement CSV, XML, logs, suites et statuts. Ne pas compter deux fois Chrome intégré. Expliquer tout écart de référence. |

## Qualité de preuve

Les sept durées du JSON initial sont des intervalles globaux autour d’actions. La mesure Y13 commence à l’ouverture du récapitulatif. Ne pas les décrire comme des latences isolées de commit ou d’ACK. Exporter une chronologie expurgée par opération avec repères action, commit observé ou borne après commit, réception SSE, rendu DOM, requête ACK et confirmation si applicables. Identifier l’horloge et l’incertitude. Ne pas soustraire des horloges non synchronisées. Fournir les extraits de trames et requêtes nécessaires, sans jeton ni donnée réelle. Documenter les phases non mesurables.

Pendant la fenêtre de propagation réelle, pas de syncMarket forcé, injection d’événement, rechargement, navigation de secours ni clic Actualiser. Les coupures contrôlées et actions métier sont autorisées. Vérifier les conditions initiales et finales par assertions, y compris les contrôles négatifs. Pour chaque sous-cas indiquer démontré, partiel, échoué ou non exécuté. Garder le lot partiel si une preuve obligatoire reste absente.

## Sept sorties

- marche-09-reprise-synthese.md avec verdict, corrections, réserves et prérequis.
- marche-09-reprise-recette.md avec A09 avant/après, matrice Y01–Y16 détaillée, commandes, preuves et limites.
- marche-09-reprise-tests.csv avec tous les passages dont les échecs et le dernier verified.
- marche-suivi.md avec historique et état de la reprise.
- marche-architecture.md avec corrections, topologie réelle et limites.
- marche-09-reprise-sources.zip avec sources et dépendances internes de référence dont utils/market.ts, diff, tests, deux documents transverses, XML, journaux, chronologies et mesures expurgées.
- marche-09-reprise-visuels.zip avec index, avant/après, vues bureau et mobile, rôle et nature réelle ou simulée.

Vérifier archives et nettoyage du banc. Rendre les chemins et s’arrêter avant le lot 10.
