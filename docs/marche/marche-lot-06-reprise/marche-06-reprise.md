# Marché des transferts · Reprise ciblée du lot 06

**Décision de revue** — Conserver la livraison du 06. Statut « Partiel ». Corriger les quatre écarts ci-dessous et compléter les contrôles manquants avant de passer au 07. Le lot 05 reste validé. Préserver les tests D1–D5 et les jeux de référence.

## 1. Point de départ et reproduction

Lire les AGENTS.md applicables, le suivi, l’architecture, le cahier des charges, la fiche du 06 et sa recette. Partir de l’état de travail actuel, fichiers non suivis compris. Faire un inventaire et une copie initiale hors dépôt des fichiers visés. Conserver les pièces de la première livraison. Ne pas restaurer une révision, nettoyer le dépôt ou écraser le dist existant. Conserver les migrations et le schéma. Travailler avec les services locaux, un PostgreSQL jetable vérifié et des données synthétiques. Aucun accès distant, commit ou déploiement.

Le CSV comporte 93 succès JVM dont un parcours Chrome avec Ktor, 31 Node et deux Chrome simulés au passage verified. Les échecs try1 à try3 correspondent aux essais antérieurs du navigateur. Les deux créations demandées, le rejeu à corps identique et le contrôle de concurrence P11 ont des preuves exploitables. Garder le banc existant et compléter les assertions.

Avant les modifications, depuis la racine du dépôt sous Node 24, exécuter dans cet ordre et garder les sorties.

```sh
node --test frontend/tests/market.test.mjs frontend/tests/publication.test.mjs
node --test docs/marche/marche-lot-06-reprise/diagnostic-06.mjs
```

En revue externe, les neuf premiers tests réussissent et les quatre diagnostics échouent sur les sources livrées. Le diagnostic utilise les vrais modules TypeScript, des doubles minimaux pour Vue, Pinia et le réseau, et une horloge locale Europe/Paris pour R4. Il n’ouvre aucun navigateur et n’accède à aucune base. R2 contrôle l’appel effectué par le bouton sur la révision reçue. R4 teste la capacité à sélectionner une seconde occurrence, avec la signature actuelle de maximum.

Conserver cette preuve initiale intacte. Porter les quatre cas dans les tests durables du projet avec le vrai store et les composants. Si la correction change une signature ou le point de raccordement, adapter une copie du diagnostic et documenter la différence. Un scénario ignoré après changement de branchement ne vaut pas une réussite. Ne pas ajouter de dépendance de production au diagnostic.

## 2. Quatre corrections

### R1 · Marché public resté vide après une publication réussie

**Cas observé.** Charger Marché public vide, publier une enchère visible, arriver sur Mes annonces où elle apparaît puis revenir à Marché. Les lectures de première page suivent MARKET → MY_ADS → MY_ADS. La grille publique reste vide et aucun indicateur d’actualisation ne s’allume.

Dans marketStore.ts, showPublished reconstruit MY_ADS. setTab, vers la ligne 550, synchronise avant de changer activeTab. syncMarket, vers la ligne 907, compare donc la tête de la liste de départ. La revalidation par identifiants ignore les résultats encore inconnus. La description de l’architecture est incomplète sur ce point.

- Vérifier le périmètre de destination avec son tri et ses filtres quand il est réutilisé. Préserver les protections de compte, de génération et de perte de droits. Ne jamais présenter l’annonce sous un filtre auquel elle ne correspond pas.
- Si la grille était vide, la relire ou proposer immédiatement l’actualisation pertinente. Sur grille déjà parcourue, conserver les emplacements et l’ancre, signaler discrètement le renouvellement puis l’appliquer sur demande. Garder l’indication associée à la bonne liste. Ne pas réinitialiser toutes les vues après publication.
- Tester le cas vide, une grille personnelle paginée triée, une grille publique filtrée avec au moins trois pages et une publication exclue par le filtre. Vérifier également l’absence de doublon après mise à jour et l’indépendance d’une erreur de lecture après succès.

### R2 · Le bouton Actualiser du formulaire réinitialise la liste cachée

**Cas observé.** Depuis une liste de deux pages, mémoriser l’ancre 2 et un défilement de 840 px puis passer en publication. Dans Market.vue, handleManualRefresh appelle syncMarket avec forceFullRefresh sur activeTab qui est resté la liste précédente. La deuxième page disparaît, l’ancre devient nulle et le défilement mémorisé revient à zéro. L’inventaire de MarketPublish ne fait pas partie de cette actualisation.

- En publication, faire agir Actualiser sur les disponibilités et paramètres utiles du formulaire. Réutiliser la lecture groupée et préserver la saisie. Ne pas perdre les pages, les tris, les filtres ou l’ancre de la vue masquée. Ne pas envoyer de commande métier au rafraîchissement.
- Si une sélection est devenue inéligible, la rendre identifiable et conserver les autres champs. Une confirmation devenue obsolète doit être neutralisée. N’autoriser qu’une réponse de lecture pertinente pour le compte et le formulaire courants.
- En navigateur, cliquer sur le vrai bouton avec un stock différent côté serveur et vérifier les appels, les états visibles, puis le retour à l’ancre. Refaire le test après une lecture en erreur et une reprise.

### R3 · Un succès tardif reste proposé au renvoi

**Cas observé.** Dans marketMutation.ts, keep enregistre l’intention. Après le POST, un composant démonté rend valid() faux. Le retour anticipé précède la suppression de l’intention et la gestion du succès. Simuler le départ vers un autre onglet après émission du POST, résoudre avec {"ok":true}, puis rouvrir le formulaire du même compte. « Reprendre le même envoi » est encore proposé. La preuve porte sur l’état du client. Aucun doublon serveur n’a été observé.

- Dissocier le traitement d’un résultat certain du cycle de vie de l’écran. Associer chaque envoi au compte d’origine, au périmètre et à son operationId. Consommer seulement l’intention correspondante. Ne jamais effacer une commande plus récente ou un brouillon modifié depuis l’envoi. Ne jamais réécrire le stockage d’un autre compte.
- Si le formulaire reste actif, conserver le retour prévu à Mes annonces. Si le joueur l’a quitté, éviter de lui imposer un changement d’écran tardif. Invalider les lectures concernées pour la prochaine consultation du bon compte. Un accusé reçu après remontage doit également résoudre l’état affiché par la nouvelle instance.
- Pour une issue inconnue, conserver le rejeu explicite avec la même clé et le même contenu tant qu’ils restent valides. Distinguer une perte de réponse, un refus certain, une expiration et une panne de relecture. Ne jamais réémettre automatiquement au montage. Quand une reprise vendeur est proposée, identifier clairement l’action concernée, notamment pour l’annulation.
- Tester départ et retour avant ou après la réponse, A → B → A, intention plus récente, refus certain, perte réelle de réponse avec rechargement complet et expiration. Vérifier sur Ktor/PostgreSQL l’unicité des effets. Couvrir aussi la modification des souhaits et l’annulation qui partagent le même module.

### R4 · Programmation pendant le changement d’heure

**Cas observé.** Le 25 octobre 2026 à Paris, à 01 h 10 UTC, il est 02 h 10 après le passage à l’heure d’hiver. Le prochain 02 h 30 est à 01 h 30 UTC, dans 20 minutes. Date.parse de la chaîne locale choisit 00 h 30 UTC, déjà passée. maximum renvoie −1 au lieu de 1 420 minutes. MarketPublish.vue calcule également le début par Date.parse. Les bornes natives du champ datetime-local peuvent être ambiguës pendant le repli.

- Centraliser la conversion. Résoudre les instants compatibles avec le fuseau local et les bornes serveur. Si un seul instant est valide, l’utiliser. Si les deux sont valides, permettre de distinguer les deux occurrences dans ce seul cas, par exemple par leur décalage UTC. Refuser une heure inexistante sans la déplacer silencieusement.
- Utiliser l’instant retenu pour la durée maximale, la réduction automatique, le brouillon, le dialogue et le POST. Adapter la validation si l’heure ou le fuseau ont changé à la restauration. Ne pas ajouter de contrôle permanent aux dates ordinaires.
- Tester sous Europe/Paris le 25 octobre 2026, le saut du 29 mars 2026 à 02 h 30, puis un cas ordinaire sous UTC. Contrôler le beginAt transmis, la durée de 23 h 40 dans le cas ci-dessus et le rejet d’un instant hors plage. Si les deux occurrences sont admissibles, vérifier la conservation du choix jusqu’à la confirmation.

## 3. Compléments de recette du 06

Reprendre P01 à P16 en conservant les preuves valides. Relier chaque résultat au test, à la trace ou à la capture correspondante. Prioriser R1 à R4. Les regroupements suivants évitent de multiplier les parcours.

| Scénarios | Compléments attendus |
|---|---|
| P01–P03 | Expiration du délai en direct dans la liste ouverte, distinction du verrou persistant et retrait à la limite du lot. Vérifier le choix du bon exemplaire après tri et relecture. |
| P04–P06 | Prix égaux avec les deux positions du refus automatique en navigateur. Cumuler les trois cosmétiques, masquer Full Art si indisponible, vérifier UP et MAX, fusion et suppression. Contrôler les quantités 1 et 2 dans l’infobulle statique du détail selon le §15. |
| P07–P09 | R4, passage de 24:00 à une durée réduite après programmation, rechargement réel du document, brouillon invalide et stockage inaccessible. Avant confirmation, prouver l’absence de verrou, de publication et de suppression d’offre. Vérifier le changement de compte pendant l’envoi. |
| P10–P13 | R1 à R3, deux publications intégrées, rejet atomique en concurrence, même clé et corps en reprise, succès suivi d’une panne de lecture. Contrôler l’ancre à l’écran et les actions disponibles. |
| P14–P15 | Modifier puis vider les souhaits, vérifier le détail et l’infobulle de grille. Faire atteindre la réserve par un second compte pendant la confirmation d’annulation. Le serveur doit refuser la commande périmée sans libérer les ressources. Après relecture, retirer le bouton et fermer ou neutraliser le dialogue. Vérifier aussi la perte du droit de modifier les souhaits pendant l’édition. |
| P16 | Rejouer les suites 05 et 06, compilations et parcours intégrés. Tester les composants partagés dans Collection, Fusion, compositions et transfert. Vérifier la navigation au clavier et au tactile dans les deux parcours de publication. |

Pour les captures, attendre la fin des transitions de couleur et vérifier aria-selected. Sur P-annonces-2, la grille personnelle est visible pendant que « Publier une annonce » paraît encore sélectionné. Distinguer une capture prématurée d’un défaut persistant. Montrer le lot et le pied de formulaire à taille lisible. Contrôler les deux badges ensemble et la lecture de la quantité. Garder l’interface aérée. Pour l’annulation volontaire, remplacer « peut s’appliquer » par une indication certaine du délai de remise en vente selon le §7 et la configuration serveur. Ne pas figer une valeur non exposée par le contrat.

## 4. Attendus en sortie

Écrire les fichiers de reprise sous docs/marche/marche-lot-06-reprise/ et maintenir les documents transverses à leur emplacement habituel. Garder les sorties initiales. Réunir les sept éléments suivants.

| Fichier | Contenu |
|---|---|
| marche-06-reprise-synthese.md | Verdict proposé, causes et corrections R1–R4, limites restantes. |
| marche-06-reprise-recette.md | Résultats avant et après, matrice P01–P16, commandes, intégration, simulations, contrôles en base, versions et nettoyage. |
| marche-06-reprise-tests.csv | Une ligne par test, passage, catégorie, suite, nom, durée, unité, statut. Garder les échecs, les ignorés et le dernier passage complet verified. |
| marche-suivi.md | Historique préservé, état réel du 06 et prochaine action. |
| marche-architecture.md | Gestion des onglets et ancres, commandes en vol, changements de compte et résolution des dates. |
| marche-06-reprise-sources.zip | Fichiers complets nécessaires à la revue, tests, données synthétiques, inventaire et diff depuis le début de la reprise, fichiers non suivis compris. Joindre les preuves et les deux documents transverses actualisés. |
| marche-06-reprise-visuels.zip | PNG bureau et mobile indexés avec dimensions, état, type de services et cas. Couvrir notamment le retour public, l’inventaire actualisé, la reprise après rechargement, la programmation, les souhaits et les conflits vendeur. |

Vérifier l’intégrité des archives, l’absence de secrets, de comptes réels, de dépendances et de bases locales. Arrêter les services lancés pour la recette. Ne déclarer « À relire » que si les corrections et les preuves sont complètes. Sinon garder « Partiel » et préciser ce qui reste à faire. Terminer après la restitution de la reprise 06.
