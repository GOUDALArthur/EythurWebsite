# Marché · Complément de validation du lot 09

## Décision de revue

Conserver la reprise. A09 est levée sur Collection et LineupEditor dans les scénarios démontrés. Le lot 09 reste partiel. Traiter en priorité A09b, puis solder les contrôles ci-dessous. Ne pas relancer une refonte du temps réel ni démarrer le lot 10.

Lire les AGENTS.md applicables, marche-ide.md §§19–22, marche-suivi.md, marche-architecture.md, les fiches du 09 et de sa reprise, et marche-09-reprise-recette.md. Reprendre le banc local avec Node 24.22.1, Chrome, deux serveurs Ktor et PostgreSQL 17 jetable vérifié, JWT et données synthétiques. Réutiliser les scripts bench si disponibles. Vérifier les destinations avant écriture. Aucun accès distant, changement de schéma, migration, commit ou déploiement. Sauvegarder hors dépôt l’état de départ avec fichiers suivis et non suivis, empreintes et diff. Respecter les livraisons existantes, le travail local et dist. Restituer uniquement le delta du complément et les références nécessaires.

## 1. A09b · Inventaire d’un éditeur déjà ouvert

Dans les sources de la reprise, marketRealtimeStore.ts (328–344, 426–440) appelle reconcileResources sur connected. invalidateResources réveille useMarketSignalStore. Dans le marché, syncMarket recharge entre autres le catalogue, les montants et la fiche. Or MarketPublish.vue (142–148) et MarketTradeOfferEditor.vue (530–542) observent useMarketStore().inventoryVersion, un autre compteur. Dans marketStore.ts (1386–1401) celui-ci évolue sur inventory.changed et resync. Un connected ordinaire après perte d’un événement n’emprunte pas ce chemin. Le catalogue des modèles ne suffit pas pour réévaluer les exemplaires. La version de l’annonce cible peut rester identique.

### Diagnostic avant modification

Copier temporairement frontend/tests/realtime.test.mjs sous un nom distinct et inédit, dans le même dossier. Ajouter un saut de ligne et diagnostic-a09b.txt en UTF-8. Exécuter node --test sur cette copie depuis la racine du dépôt avec Vue et Pinia réels du projet, et conserver la trace avant/après. Ne supprimer que la copie créée. Porter le contrôle dans la suite durable.

La revue externe a exécuté les stores TypeScript de la reprise sous Node 24.24.0, avec Vue et Pinia simplifiés et le transport simulé des tests. Les 69 tests existants passent. Le contrôle supplémentaire échoue. Le triplet [compteur interne, compteur externe, lectures du solde] évolue de [0,1,1] à [0,2,2]. Il isole un signal manquant. Seule la vérification d’interface ci-dessous permet de conclure sur l’expérience réelle.

### Deux parcours Chrome intégrés avant et après

1. **Offre.** Sur le premier appareil, ouvrir une offre en création, sélectionner un exemplaire libre et atteindre la confirmation. Interrompre seulement son flux SSE, en gardant la page visible, les requêtes HTTP possibles et LISTEN connecté. Sur un autre contexte du même compte, immobiliser cet exemplaire sur une autre annonce par une action métier valide. Prouver l’état SQL et l’absence de changement de version de l’annonce cible. Reprendre uniquement le flux. Tester aussi le sélecteur d’exemplaires ouvert. Attendre une relecture effective, vérifier le statut d’indisponibilité, l’invalidation de la confirmation et l’absence de POST métier obsolète. La sélection doit pouvoir être corrigée.
2. **Publication.** Refaire sur une confirmation de publication et un exemplaire distinct, sans navigation, événement online ou visibilitychange qui masquerait l’absence du signal. Conserver les données de brouillon encore valides. Une carte indisponible ne doit pas permettre la soumission. Vérifier que la correction autorise ensuite une action valide explicite et unique.

Conserver séparément le comportement avant correction, y compris si un des parcours fonctionne déjà. Ne pas laisser un test négatif envoyer une transaction invalide sur des données autres que synthétiques. Contrôler le cas sans changement d’inventaire et les réponses lentes. Aucune soumission, perte silencieuse de saisie ou réouverture automatique. Une panne de revalidation doit conserver une voie de reprise et empêcher la confirmation périmée.

### Piste de correction à vérifier

Sur une copie temporaire, une action du store marché incrémentant inventoryVersion, appelée dans la branche marché de reconcileResources juste avant l’unique syncMarket, a fait passer les 70 contrôles isolés avec le triplet final [1,2,2]. Cette expérience ne vérifie ni les effets des watchers Vue ni la compilation. Choisir la solution minimale conforme au dépôt. Préserver le traitement de resync et inventory.changed, éviter de multiplier les relectures et les demandes de clés d’opération. Ne pas appeler deux fois syncMarket. Si les éditeurs utilisent désormais un autre signal, prouver l’effet équivalent par les deux tests d’interface et expliquer le changement de diagnostic. Vérifier les réponses concurrentes et mesurer le nombre d’appels avant/après. Garder les tests A09 externes.

## 2. Contrôles complémentaires à fermer

Réutiliser les parcours de la reprise, ajouter des assertions aux endroits pertinents. Chaque ligne donne lieu à une conclusion et à des références vérifiables.

| Priorité | Contrôle attendu |
|---|---|
| Y03 | L’écriture pendant la panne LISTEN est prouvée côté serveur. Utiliser la même barrière avec un navigateur sur le nœud privé d’écoute et une fiche publique déjà ouverte. Modifier un prix sur l’autre nœud pendant la coupure. Après libération, constater le rattrapage de la fiche dans le DOM avant toute publication de contrôle. Joindre état SQL, trame resync et lecture applicative résultante. |
| Y10 | Sans avis durable parasite, créer les alertes vendeur et participant au-delà de la page chargée des onglets concernés. Vérifier la diode d’onglet sans chargement de la page contenant l’annonce. Consultation du détail, maintien côté vendeur jusqu’au traitement, extinction locale côté participant puis second dépassement sur la même annonce et rallumage dans le DOM. Vérifier aussi A → B → A sur ce navigateur sans fuite de lectures. Conserver le test à deux appareils. |
| Y08 | Refuser une seule offre sur une annonce active avec d’autres offres. Maintenir fiche, ancre et replis manuels des sections survivantes, vérifier le nouvel état de l’offre et les actions restantes. Le retrait distant déjà testé ne couvre pas ce refus. |
| Y12–Y13 | Retarder le composant ou le montage de la présentation puis quitter le marché avant rendu. Contrôler zéro tentative d’acquittement et présence en base. À la réouverture, montrer puis acquitter uniquement le contenu présenté. Pour 101 résultats contrôlés, vérifier les identifiants réels rendus et soumis, absence de perte ou doublon et stock final vide. Le test Node actuel ferme une première fenêtre puis en ouvre une seconde. Respecter le récapitulatif unique du §20, y compris si la lecture ou les ACK sont réalisés en lots de 100. Distinguer les résultats déjà présents à l’ouverture des nouvelles arrivées concurrentes. Ne jamais acquitter d’avance une page non rendue. |
| Y01, Y05, Y11, Y15 | Ajouter aux tests existants des démontages/remontages du layout et une observation bornée après 401/403. Vérifier un seul flux, puis zéro hors module. Contrôler les soldes intermédiaires des enchérisseurs actifs avant et après dépassement. Vérifier à 375 px les cibles utiles avec plusieurs avis visibles. Répéter coupure et retour au premier plan, contrôler convergence et absence de multiplication des flux et requêtes. |

La simulation de visibilité, la file interne non drainée et les deux Netty dans une JVM doivent garder ces qualifications. La mise en veille physique de Windows, la saturation d’une véritable liaison WAN et la qualification de l’infrastructure distante ne sont pas des prérequis à la validation locale. Conserver le statut de la preuve entre processus distincts si elle n’est pas effectuée. Ne pas revendiquer deux JVM distinctes sans preuve.

## 3. Règles de preuve

- Pendant les fenêtres de preuve, aucun syncMarket déclenché par le pilote, événement métier injecté, rechargement, changement de route, clic Actualiser ni autre mutation de secours. Les actions métier, coupures contrôlées et changements d’écran prévus pour tester le cycle de vie sont autorisés dans leurs étapes dédiées.
- Comparer les assertions DOM, les états serveur et les appels réseau avec des attentes bornées. Distinguer une tentative envoyée d’une réponse terminée. Ne pas déduire d’un seul compteur que l’interface est correcte. Mesurer les coûts sur les fenêtres pertinentes. Expurger les traces.
- Garder comme référence les 104 JVM dont quatre intégrations Chrome, 69 Node, 13 diagnostics réussis et un ancien R2 ignoré avec reprise réussie, cinq simulations Chrome et trois builds. Exécuter les tests ciblés avant/après puis une passe finale complète sur les sources livrées. Rapprocher libellés, statuts et passages des XML et journaux. Ne pas compter deux fois les intégrations.
- Référencer les preuves de reprise inchangées au lieu de réécrire les seize scénarios. Consigner ce qui est démontré, ce qui a échoué et ce qui reste non exécuté. Si un contrôle fonctionnel manque, maintenir le statut Partiel et expliquer l’obstacle précis. Aucun besoin d’attendre une validation intermédiaire pour réparer et retester dans le périmètre.

## 4. Sept sorties

1. marche-09-complement-synthese.md — décisions, résultats, réserves et limites du banc.
2. marche-09-complement-recette.md — A09b avant/après, assertions et traces du §2, mesures, suites et nettoyage.
3. marche-09-complement-tests.csv — passages distincts, échecs intermédiaires conservés, dernier passage verified.
4. marche-suivi.md — historique, état d’A09 et A09b, reste à faire.
5. marche-architecture.md — signaux des éditeurs, reprise, acquittement et limites.
6. marche-09-complement-sources.zip — fichiers concernés complets, références, diff réel depuis la reprise, tests, deux documents transverses, scripts du banc, XML, journaux et mesures expurgées.
7. marche-09-complement-visuels.zip — index et captures utiles des nouveaux parcours, dont confirmations, sélecteurs, diodes, récapitulatif et écran mobile.

Vérifier l’intégrité des archives, arrêter les services du banc et restituer les sept chemins. S’arrêter à la fin du complément 09.
