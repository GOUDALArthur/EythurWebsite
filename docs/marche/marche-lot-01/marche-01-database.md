# Lot 01 · Schéma PostgreSQL et migrations du marché

**Résultat attendu** — Le dépôt contient une migration versionnée, un retour arrière protégé, des tests d’intégration exécutables et un relevé de leurs résultats. L’agent les éprouve sur PostgreSQL local jetable. Le projet Supabase distant reste inchangé.

## 1. Point de départ

Lire les `AGENTS.md` applicables, le [suivi local](marche-suivi.md), l’[architecture](marche-architecture.md) §§1–4 et 7, puis le [cahier des charges](marche-ide.md) §§2–9, 20–22. Le cahier des charges fixe les comportements. L’architecture relie ces règles aux symboles du dépôt. Cette fiche délimite l’exécution du lot 01.

La revue du lot 00 autorise la préparation et la vérification isolées du lot 01. Conserver le journal existant, y compris les réserves du lot 00. Les documents peuvent se trouver hors du dépôt. Résoudre leur emplacement à partir des fichiers fournis à l’IDE.

### Décisions de revue

| Point | Décision pour ce lot |
|---|---|
| Historique des migrations incomplet | Déterminer le point de départ par les objets réels et leurs définitions. Ne pas rejouer teambuilder ou fusion sur une structure qui les contient déjà. |
| 14 entités métier et deux ajouts techniques proposés | Retenir le référentiel des types d’avis et le registre privé de commandes de l’architecture. Documenter séparément ces deux choix techniques. |
| Droit de modifier le verrou | Retirer ce droit au client et démontrer que la favorisation personnelle fonctionne toujours. Protéger aussi l’initialisation de la nouvelle réservation monétaire. |
| Modèles Kotlin et configuration | Aligner les types SQL sur le schéma réel. Reporter les changements applicatifs, le passage à Long et les paramètres métier au lot 02. Les tests Kotlin sont inclus ici. |
| Verrou consultatif global proposé | Le garder comme hypothèse du lot 02 à mesurer avec le pool de trois connexions. Les contraintes du lot 01 doivent fonctionner entre deux connexions SQL indépendantes. |
| Compte absent et dotation initiale inconnue | Aucun crédit, montant ou profil inventé. Conserver les UUID externes sans clé étrangère vers user_data. |

## 2. Contrôler le point de départ

1. Relever le HEAD, l’état de travail et les fichiers existants à préserver. L’audit portait sur `9749bd1` avec de nombreux fichiers modifiés et non suivis. Examiner les différences pertinentes depuis l’audit. Ne faire ni nettoyage, ni réinitialisation, ni commit automatique.
2. Sous `backend-root/inazuma-tcg/`, examiner les migrations `20261221_teambuilder.sql` et `20261223112526_fusion.sql`, le retour de fusion, `LineupPostgresTest.kt`, `lineup-fixture.sql` et les consignes de recette du dépôt.
3. Recontrôler via le MCP la correspondance avec « Inazuma TCG » et les seules métadonnées utiles. Comparer les signatures des objets, colonnes, droits effectifs, politiques, contraintes et déclencheurs au §3 de l’architecture. Aucune lecture de ligne métier distante. Aucun DDL, DML, déploiement ou changement du registre distant.
4. Si le MCP est inaccessible, continuer à partir des preuves locales et de l’audit. Consigner ce qui reste à confirmer. En cas de divergence, déterminer l’effet sur le schéma proposé. Ne masquer aucun conflit avec une création conditionnelle qui accepterait un objet incompatible.
5. Avant tout test créant ou détruisant une base, vérifier que la connexion pointe exclusivement vers un cluster local jetable dédié au test. Isoler les identifiants de test de la configuration applicative. En cas de doute, préparer les scripts et poursuivre les contrôles sans toucher à la cible incertaine.

## 3. Livrables dans le dépôt

| Emplacement relatif au module | Contenu |
|---|---|
| `migrations/` | Migration horodatée selon les conventions de fusion, transactionnelle, avec préconditions explicites. |
| `rollback/` | Retour correspondant, transactionnel, refusant de supprimer un état métier acquis. |
| `src/test/resources/` | Jeu de données synthétiques et prérequis SQL représentatifs du schéma, des rôles et des permissions réelles. |
| `src/test/kotlin/inazuma/service/` | Tests PostgreSQL dédiés au marché, selon les conventions de la suite existante. |
| Documentation du dépôt | Procédure reproductible, contrôles avant déploiement, limites du retour et reprise après échec. Indiquer les chemins exacts dans le suivi. |

Ne modifier ni l’historique des migrations antérieures, ni les services de production, ni les composants Vue. Préférer des compléments de test ciblés à la modification des jeux de données d’autres fonctionnalités. Ne pas construire les API, le planificateur, la diffusion temps réel ou les moteurs de transaction dans ce lot.

## 4. Concevoir la migration

### 4.1. Compatibilité et ressources existantes

- Vérifier les prérequis et identifier précisément les écarts bloquants. En présence de soldes négatifs sur la base de test, échouer avec diagnostic et annuler intégralement. Conserver sans les réattribuer les verrous préexistants. Prévoir un contrôle agrégé avant toute mise en service pour les cas sans origine connue.
- Ajouter `user_data.locked_gold` de type bigint, obligatoire, initialisé à 0, avec la contrainte `0 <= locked_gold AND locked_gold <= gold`. Préserver les soldes et l’insertion légitime des profils existants. Un client ne doit pouvoir ni fixer une réservation positive à la création du profil ni modifier les soldes ou réservations directement.
- Ajouter `user_card.sale_available_at` de type timestamptz nullable, sans délai rétroactif. Réutiliser `is_locked`. Examiner les droits de table, de colonne et hérités. Préserver la modification de `is_favorite` par le propriétaire. Interdire au client toute modification de `is_locked`, `sale_available_at` ou du propriétaire, y compris combinée à une modification de favori. Ne pas élargir les accès existants.
- Préserver `detach_lineup_card` et `fuse_card`. Vérifier leurs effets avec les nouveaux objets. Aucun second mécanisme de suppression des placements.

### 4.2. Objets à livrer

Reprendre les colonnes du §3 du cahier des charges et les clés, contraintes, index et versions techniques du §3 de l’architecture. Les identifiants d’exemplaires et modèles ainsi que les montants sont des bigint. Les dates absolues utilisent timestamptz.

| Groupe | Objets et garanties structurantes |
|---|---|
| Propriété | `user_card_owner` avec unicité par couple exemplaire et propriétaire. Supprimer l’historique uniquement à la destruction de l’exemplaire. |
| Référentiels | `ad_state`, `trade_offer_state`, `market_notification_type`. Identifiants stables, libellés uniques et valeurs initiales contrôlées. Documenter les identifiants utilisés dans les index partiels. |
| Annonces | `ad`, `ad_auction`, `ad_trade`. Une version pour détecter les modifications concurrentes. Dates cohérentes, décision renseignée exactement pendant la phase correspondante. Un seul sous-type obligatoire par annonce à la validation de la transaction. |
| Publication et mises | `to_sell` avec unicité de l’exemplaire engagé. `bid` rattaché à une enchère avec unicité du montant par enchère. Prix positifs, réserve au moins égale au départ, prix courant initialement NULL, refus automatique actif par défaut. |
| Propositions | `trade_offer` avec version, dates et unicité partielle par auteur et échange sur PENDING et VALIDATED réunis. `to_form` unique par couple, sans unicité globale sur l’exemplaire. Plusieurs refus et offres non traitées partageant des cartes restent possibles. |
| Souhaits et favoris | `trade_wish` unique par échange, modèle et cinq indicateurs non nuls. Quantité positive. Autoriser les quatre combinaisons UP/MAX. `favorite_ad` unique par utilisateur et annonce, sans date. |
| Résultats | `auction_sale` autonome, avec modèle, prix, cinq indicateurs et date, sans référence à l’annonce, à l’exemplaire ni aux participants. `market_notification` autonome avec clé stable par événement et destinataire, type, date et contenu minimal. |
| Rejeu des commandes | `market_command` privé, clé composée auteur et UUID d’opération, empreinte de la demande, résultat minimal et expiration indexée. Indépendant de la suppression d’une annonce. Limiter les données au nécessaire pour répondre à une répétition. |

### 4.3. Invariants et limites de responsabilité

- **Propriétaires.** Installer le déclencheur et initialiser l’existant dans une même transaction protégée contre les écritures concurrentes. Reprendre uniquement `id`, `user_id` et `obtained_at` vers `user_card_id`, `user_id` et `acquired_at`. Prouver l’égalité exacte des ensembles à la reprise. Enregistrer toute insertion et tout changement effectif de propriétaire. Un simple UPDATE sans changement ne crée rien. Un retour à un ancien propriétaire fait échouer la transaction entière. Ne pas neutraliser cette erreur par un conflit ignoré.
- **Spécialisation.** Contrôler l’état final de chaque annonce encore présente, y compris lors de la suppression d’un enfant seul. Accepter une création parent puis enfant dans la même transaction et la suppression complète de la racine. Sérialiser sur la racine concernée. Interdire la réaffectation d’un enfant.
- **Destruction.** Refuser la destruction d’une carte verrouillée, publiée ou liée à une proposition validée. Pour une destruction autorisée, supprimer intégralement les offres PENDING ou REJECTED concernées avant la disparition de l’exemplaire, y compris via la fusion. Une cession conserve les offres refusées. Ne pas dépendre de l’ordre avec le déclencheur de composition.
- **Nettoyage.** La suppression d’une annonce emporte les enfants temporaires. Elle ne modifie ni les propriétaires, ni les exemplaires, ni les ventes, ni les avis, ni les commandes. Dans les lots 03–04, le règlement, la libération des ressources et les résultats précéderont cette suppression dans la même transaction.
- **Limites configurables.** Distinguer les contraintes structurelles des paramètres d’équilibrage. Garantir les quantités positives en SQL. Le serveur contrôlera sous verrou les limites configurées des lots et des sommes de souhaits, initialement 16. Éviter un plafond SQL divergent de la configuration. Ne pas figer à 24 h la durée finale après prolongation.
- **Rejeu.** La clé unique protège les commandes tant que leur ligne existe. Documenter pour le lot 02 le contrôle de validité de la requête même après purge et le refus d’une même clé portant une demande différente. Ne pas assimiler cette durée technique aux sept jours des avis.
- **Accès.** Activer RLS sur les nouvelles tables et retirer les accès clients superflus sur tables, séquences et fonctions internes, y compris les droits hérités de PUBLIC. Préserver les accès légitimes existants. Tester le chemin serveur avec un rôle représentatif distinct du propriétaire de test. Documenter les privilèges attendus du rôle JDBC réel sans supposer qu’il est connu.
- **Index.** Couvrir les réveils par phase, la recherche par vendeur ou participant, la recherche inverse des exemplaires, les favoris, la possession par modèle et les avis et commandes à expirer. Réutiliser les index de clés existants. Justifier chaque index complémentaire par la requête cible et examiner les plans sur volumes synthétiques suffisants.

## 5. Recette isolée

Préparer deux chemins indépendants. Le premier reconstruit localement les prérequis puis applique les migrations historiques pertinentes et celle du marché. Le second part d’une reproduction synthétique du schéma actif, objets de fusion et de composition déjà présents, puis applique uniquement le marché. Reproduire les particularités absentes de `lineup-fixture.sql`, notamment `user_data`, la nullabilité, les privilèges de colonne, RLS et les déclencheurs. N’importer aucune donnée réelle.

| Test | Vérification demandée |
|---|---|
| 01 · Installation | Deux chemins, bases vides et préremplies. Comparer objets, clés, contraintes, index, droits et référentiels obtenus. Préserver les données antérieures. |
| 02 · Échec contrôlé | Prérequis absent, colonne incompatible ou solde négatif. Vérifier le refus explicite, l’absence d’état partiel et la possibilité de reprendre après correction de la fixture. |
| 03 · Réservations | Tester zéro, totalité, dépassement, valeur négative et montant supérieur à la capacité d’un Int. Vérifier que les valeurs existantes de gold, token et badge restent intactes à l’installation. |
| 04 · Droits effectifs | Client propriétaire, tiers, anonyme et rôle serveur. Exécuter de véritables opérations sous ces rôles, contrôler refus ou zéro ligne et relire le résultat. Vérifier favori autorisé, verrou et délai protégés, tables et fonctions privées inaccessibles. |
| 05 · Propriété | Insertion, réécriture du même propriétaire, A → B → C, retour à A refusé. Contrôler dates, conservation des apprentissages, des matchs et du modèle, absence de détachement résiduel après rollback. |
| 06 · Compositions et fusion | Déplacement réel entre comptes, placements dans plusieurs équipes, équipe témoin intacte. Tester fusion réussie, refusée et annulée après mutation. Le donneur supprimé emporte les offres entières concernées. |
| 07 · Spécialisation | Zéro ou deux enfants à la validation, mauvais type de parent, suppression isolée et suppression complète. Forcer les contrôles différés ou atteindre un vrai commit. |
| 08 · Ensembles | Deux offres actives du même auteur interdites, plusieurs refus permis. Carte commune entre offres non traitées permise, doublon interne interdit, seconde publication impossible. Vérifier variantes de souhaits et doublons stricts. |
| 09 · Nettoyage | Supprimer une annonce complète préalablement dénouée dans la fixture. Vérifier les cascades et la conservation des résultats. Deux destinataires d’un événement possibles, doublon pour le même destinataire refusé. Tester le registre de commandes après suppression. |
| 10 · Concurrence | Deux connexions et transactions indépendantes avec synchronisation déterministe et temps d’attente borné. Tester publication double, unicité partielle et insertion autour de l’initialisation des propriétaires. Vérifier les états finaux après commit et rollback. |
| 11 · Retour | Installation, retour avant activité, réapplication. Comparer le schéma et les permissions initiaux. Après activité, vérifier le refus du retour destructeur et l’absence de modification partielle. |
| 12 · Non-régression | Rejouer les tests PostgreSQL teambuilder et fusion ainsi que les vérifications de compilation pertinentes. Relever les erreurs préexistantes séparément. |

Sous Windows, partir des commandes Gradle du §6 de l’architecture. Vérifier notamment `INAZUMA_TEST_PG_PORT` et le rapport de tests. Une tâche verte avec des cas PostgreSQL ignorés ne valide pas cette recette. Donner les décomptes exécutés, réussis, échoués et ignorés. Si le cluster manque, rechercher d’abord un moyen local isolé compatible avec le dépôt. À défaut, livrer les scripts et tests, préciser les commandes de reprise et marquer le lot partiel.

## 6. Retour arrière et transmission

Le retour se limite à une installation sans activité. Vérifier les réservations, délais, engagements, résultats persistants, commandes et historiques ajoutés. L’absence d’annonces ne prouve pas l’absence d’activité. Si l’état initial ne peut plus être établi, refuser le retour et documenter la correction en avant ou la restauration coordonnée. Ne jamais effacer les anciens verrous ni remplacer les permissions initiales par des droits génériques.

Créer ou compléter `marche-01-recette.md` à côté de cette fiche. Dans ce rapport, distinguer la validation locale et les conditions d’une future bascule distante. Celle-ci devra notamment tenir compte du rôle JDBC effectif, des données à contrôler, de la restauration testée, des écritures suspendues et de la disponibilité du serveur compatible. Aucun déploiement dans cette conversation.

Pour le lot 02, transmettre les contrats SQL exacts, les responsabilités des déclencheurs, les rôles, les identifiants stables, le traitement des conflits et les cas qui restent applicatifs. Signaler en particulier le débit des boosters avant les gains, les opérations debug, la compatibilité bigint, les contrôles d’apprentissage sous verrou et l’origine encore inconnue du crédit initial.

Mettre à jour uniquement les entrées pertinentes du suivi local, conserver le journal du lot 00 et y ajouter la transmission du lot 01. Indiquer les fichiers réellement touchés, les commandes et résultats, les limites et la prochaine action. Marquer « À relire » si la recette est complète, sinon « Partiel » avec le motif. Contrôler le diff final et les nouveaux fichiers. S’arrêter avant le lot 02.
