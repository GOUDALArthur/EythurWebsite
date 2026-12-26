# Lot 02 · Fondations métier et intégration à l’existant

**Objectif** — Livrer les services communs du marché et adapter les opérations existantes qui touchent les golds ou les exemplaires. Prouver avec PostgreSQL et les parcours applicatifs qu’une opération concurrente ne peut compromettre ni le solde réservé, ni une carte engagée, ni l’intégrité d’une cession.

Le lot 02 comprend trois étapes successives dans une même mission. Tester chacune avant de poursuivre. En cas d’interruption, noter la dernière étape vérifiée dans le suivi pour permettre une reprise ciblée.

## 1. Entrées et limites

- Lire les `AGENTS.md` applicables, `docs/marche/marche-suivi.md`, `marche-ide.md` §§2 à 9 et 19 à 22, `marche-architecture.md` §§2 à 6, `marche-lot-01/marche-01-recette.md` et `docs/marche-deploiement.md`. Résoudre ces chemins depuis le dépôt ou le dossier de documentation réellement utilisé. Respecter les décisions fonctionnelles du cahier des charges.
- Relire les deux scripts homonymes `migrations/20261225154404_market.sql` et `rollback/20261225154404_market.sql` sous `backend-root/inazuma-tcg/`, ainsi que `MarketPostgresTest.kt`. Le SQL fixe le contrat de persistance. Vérifier les changements depuis le lot 01 dans l’arbre de travail, y compris les fichiers non suivis. Préserver les travaux existants.
- La revue des trois pièces du lot 01 permet d’ouvrir le développement local du lot 02. Le retour arrière a été rapporté comme testé. Son code et le journal IDE sont à contrôler sur place. Conserver les réserves existantes dans le suivi.
- Livrer du code Kotlin de production, les adaptations minimales des consommateurs Vue existants, la configuration, les tests et une transmission documentée. Réutiliser Ktor, Exposed, les transactions et l’assemblage manuel existants. Éviter les abstractions sans appelant identifiable ni test pertinent.
- Utiliser uniquement PostgreSQL local jetable pour les essais. Vérifier la cible effective avant toute exécution, y compris au lancement de l’application et des tâches planifiées. Ne toucher à aucune base distante. Préserver les migrations acquises. Si une correction SQL est indispensable, isoler le défaut par un test et documenter explicitement la correction versionnée proposée.
- Sont réservés aux lots suivants les commandes complètes d’enchère et d’échange, les écrans du marché, les routes de participation, le transport SSE, les diodes et les notifications graphiques. Ne pas créer de route publique de transfert ou de réservation générique, de moteur de match ni de dotation initiale. Aucun commit ni déploiement.

## 2. Contrôle de reprise du lot 01

Utiliser la procédure du dépôt pour établir une référence locale. Vérifier les rapports XML réels. La recette précédente indiquait 12 tests dans MarketPostgresTest et 9 autres tests du module, tous réussis. Consigner séparément les échecs déjà présents.

| Point issu de la revue SQL | Vérification locale demandée |
|---|---|
| `market_acquire` alimente `user_card_owner`. Les écritures dans cette table activent `market_activity` après la reprise initiale. | Sur base neuve migrée, acquérir un exemplaire hors marché, sans annonce. Vérifier le refus du retour après commit, puis sur une autre base le comportement après annulation de la transaction d’acquisition. Réutiliser une preuve existante si elle couvre précisément ces cas. Documenter la fin de la fenêtre de retour. Garder la protection. |
| Les fonctions agissent avec les droits de l’appelant. La recette a utilisé un rôle de service distinct du propriétaire. | Exécuter les parcours avec un rôle local représentatif, documenter ses droits sur tables, séquences et fonctions. Rejouer création, cession et fusion. Ne pas déduire le rôle JDBC distant de ces essais. |
| `ad.version` et `trade_offer.version` démarrent à 1. Aucun déclencheur ne les incrémente automatiquement. | Identifier un responsable applicatif unique pour les révisions et horodatages. Prouver qu’une confirmation devenue obsolète est détectable. |
| La clé de `market_command` ne subsiste pas après purge. | Définir comment le serveur reconnaîtra une demande périmée après suppression de la ligne. Tester ce contrat avant les lots 03 et 04. |

Un écart critique doit être isolé avec sa reproduction. Poursuivre les tâches indépendantes. Ne contourner ni la garde de retour ni les droits pour obtenir un test vert.

## 3. Étape A · Types, transactions et soldes

### 3.1. Contrats de données et configuration

- Partir de `InazumaModule.kt`, `InazumaDatabaseFactory`, `InventoryEntities.kt`, des DTO et des dépôts concernés. Mapper `locked_gold`, `sale_available_at` et les objets SQL nécessaires aux services communs. Conserver les UUID externes et les dates absolues. Éviter les dates de création figées au démarrage du processus.
- Aligner les bigint utilisés sur Long de bout en bout, y compris identifiants, montants et compteurs concernés. Rechercher les conversions réductrices et débordements dans les calculs, conversions JSON et agrégats. Garantir une représentation exacte dans le navigateur, par exemple des chaînes décimales pour les nouveaux contrats. Préserver les clients existants ou adapter ensemble les producteurs et consommateurs concernés. Tester au-delà de la capacité de Int et de la précision entière de JavaScript. Documenter ce qui reste hors périmètre.
- Charger les constantes du cahier des charges depuis la configuration serveur suivant les conventions du projet. Fournir un accès typé aux limites et à l’heure, avec leurs unités et leurs valeurs par défaut. Valider leur cohérence au démarrage. Séparer durée de validité technique des commandes et durée de conservation des avis.
- Conserver les correspondances SQL des états d’annonce 1/2/3 et d’offre 1/2/3/4. Centraliser la traduction des codes, refuser une valeur inconnue et éviter la duplication des constantes. Pour les lectures d’exemplaires, produire les motifs d’indisponibilité selon l’opération sans divulguer à un tiers le propriétaire précédent ou la réserve du vendeur. Les règles d’accès s’appuient sur le sujet authentifié.

### 3.2. Une transaction par opération

Définir explicitement l’isolation sur les opérations concernées. L’audit signale un pool Hikari de trois connexions et une isolation par défaut différente de celle utilisée par `LineupService.write`. Réutiliser le contexte transactionnel courant, sans seconde transaction autonome pour ses effets secondaires.

1. Identifier les ressources nécessaires. Stabiliser les dépendances entre cartes, offres et annonces avant de les modifier. Partir de l’ordre de l’architecture §4 et documenter tout ajustement.
2. Prendre les verrous des propriétaires de manière déterministe et sans doublons, puis les lignes d’annonces, sous-types, offres, comptes, exemplaires et stocks concernés dans un ordre identique entre services. Coordonner fusion et sauvegarde des compositions. Ne jamais acquérir un verrou commun après un verrou qu’il doit précéder.
3. Relire les données après attente, y compris l’heure effective, les versions et les droits. Écarter les objets périmés en cache. En cas de ressource découverte tardivement, reprendre dans un ordre sûr. Aucune attente réseau ou utilisateur dans la transaction.
4. Si un refus arrive après une écriture, annuler tous les effets de la commande. Distinguer une transition déjà due qu’il faut faire aboutir d’une commande devenue tardive qui doit être refusée. Ne jamais valider une mutation partielle en retournant simplement un booléen.
5. Traduire les violations attendues selon la contrainte réelle, dont 23505, 23503 et 23514. Une erreur d’intégrité inconnue reste diagnostiquable côté serveur. Prévoir des reprises bornées de la transaction entière pour 40001 et 40P01, sans réémettre les effets après commit. Ne transmettre ni cause SQL brute, ni données privées au client.

**Mesure demandée.** Évaluer le verrou consultatif commun proposé au lot 00 sur des opérations en concurrence puis indépendantes. Relever le nombre de connexions, les scénarios, les attentes et le débit, avec une référence comparable. Conserver la solution la plus simple qui protège les invariants. Éviter de sérialiser tous les utilisateurs sans justification mesurée. Ne pas augmenter le pool pour masquer une attente.

### 3.3. Service de golds

Centraliser le calcul du disponible et les écritures dans le chemin de transaction des comptes. Rechercher tous les débits, y compris les contrôles réservés aux administrateurs. Retrouver la provenance du premier crédit si elle existe. Un profil absent conserve le traitement actuel tant que le contrat de création reste inconnu.

| Opération | Résultat atomique attendu |
|---|---|
| Consulter | Retourner total, immobilisé et disponible cohérents. Le disponible vaut `gold - locked_gold`. |
| Dépenser D | Vérifier le disponible avant débit. Les gains ultérieurs ne financent pas rétroactivement la dépense. |
| Réserver M | Vérifier les fonds libres puis augmenter uniquement la réservation du compte concerné. |
| Changer de meilleur enchérisseur | Libérer la réservation précédente et engager la nouvelle dans la même transaction. Une erreur laisse l’ancienne intacte. |
| Libérer M | Diminuer uniquement la réservation justifiée. Préserver les autres engagements. |
| Régler M | Diminuer total et réservation de l’acheteur, créditer une fois le vendeur. Aucun effet de marché sur token ou badge. |

Une réservation ou une libération doit correspondre à un engagement identifié. La somme immobilisée seule ne prouve pas l’origine des fonds. Définir le contrat interne que le lot 03 appellera avec une annonce et un meilleur montant relus sous verrou. Vérifier l’égalité avec les engagements encore ouverts, décision comprise, dans les tests.

Adapter `BoosterService.openBooster` et ses consommateurs `BoostersHome.vue` et `BoosterPack.vue`. Le prix réellement dû après évolution doit être comparé au disponible avant tout gain. Éviter qu’un refus laisse une récompense, une évolution ou un débit partiel. Préserver les autres règles de la boutique. Contrôler aussi les écritures absolues et relatives de `DebugService` et leurs droits. Ne jamais réduire le total en dessous du montant engagé.

## 4. Étape B · Exemplaires et intégration des parcours existants

### 4.1. Règles partagées

- Vérifier les lots par ensemble d’identifiants distincts, sous verrou. Deux exemplaires d’un même modèle sont distincts. Distinguer propriété actuelle, historique, verrou d’engagement et délai. Le délai bloque une publication mais laisse possible une proposition. Vérifier les deux sens d’une cession et refuser tout le transfert si un exemplaire est incompatible.
- À la prise d’un verrou de marché ou lors d’une cession directe, supprimer les autres offres PENDING intersectant les exemplaires, en entier, avec leurs associations. Protéger l’offre en cours de traitement. Conserver les REJECTED après évolution ou cession. Si une carte est détruite, le déclencheur SQL nettoie les offres PENDING et REJECTED correspondantes. Capturer les références utiles avant la suppression. Aucun avis spécifique de suppression automatique.
- Prouver l’origine d’un verrou via `to_sell` ou une offre VALIDATED et `to_form` avant sa libération. Ne jamais lever un verrou inexpliqué. Vérifier l’absence d’engagement incompatible entre les deux tables, y compris si plusieurs commandes ciblent la même carte.
- Effectuer la cession sur la ligne existante. Modifier ensemble propriétaire, date effective d’obtention, favori remis à faux, verrou justifié et nouvelle date de disponibilité. Conserver l’identifiant, le modèle, les matchs, les apprentissages et les effets. Laisser `market_acquire` inscrire le propriétaire et `detach_lineup_card` retirer les placements et invalider les équipes. Ne pas dupliquer ces écritures en Kotlin.
- Centraliser la règle des 72 heures du cahier des charges §7. Couvrir les acquisitions des deux côtés, les annulations même programmées, l’échec d’une enchère, l’échange sans offre conservée et la disparition des offres pendant la décision. Le refus ou le retrait chez l’offrant ne doit pas effacer un délai antérieur. Distinguer date de clôture effective et ancienne échéance.
- Réviser les versions et `updated_at` des offres qui restent visibles après une mutation pertinente. Garantir une version cohérente du détail d’annonce. Prévenir toute confirmation d’une sélection devenue obsolète. Définir les effets sur les offres avant d’appeler une fonction SQL pouvant les faire disparaître.

### 4.2. Points d’entrée à contrôler

| Parcours existant | Comportement à préserver ou à corriger |
|---|---|
| `UserCardRepository.insertUserCards`, acquisitions normales et debug | Une ligne de propriété par exemplaire via le déclencheur, date réelle et aucune duplication applicative. |
| `UserCardService.learnTechnique` | Vérifier le verrou avant d’utiliser un manuscrit ou des tokens. Ne laisser aucun effet si le refus intervient après une lecture concurrente. |
| `UserCardService.transferTechniques` | Contrôler source et cible, conserver les règles d’apprentissage existantes et rafraîchir les statuts et offres des deux côtés. |
| `LineupService.fuse`, `LineupRepository.applyFusion` | Vérifier cible et donneurs. Préserver le recalcul Kotlin propre à la fusion et la protection SQL. Ne pas propager l’historique des donneurs au bénéficiaire. |
| `DebugService.setMastery` et suppression de joueur | Empêcher les modifications sous verrou, recalculer les badges dérivés et vérifier la destruction avec les déclencheurs réels. |
| Favoris, enregistrement et duplication d’équipes | Autoriser ces opérations sur un exemplaire verrouillé possédé. Une cession concurrente ne doit pas laisser de placement chez l’ancien propriétaire. |
| Matchs | Localiser le chemin réel d’incrément. S’il manque, proposer et tester l’opération interne atomique, sans effet à la simple consultation d’une équipe ni nouvelle route. |

## 5. Étape C · Échéances, répétitions et événements

**Temps.** Implémenter les calculs communs depuis une horloge serveur contrôlable en test. Respecter les bornes initiales, la minute de précision, les paramètres typés et la formule de décision du §4. La dernière échéance effective fait foi. Après attente sous verrou, lire l’heure réelle pour décider de l’admissibilité. L’heure de début de transaction peut être antérieure à l’échéance alors que la commande arrive trop tard.

**Traitements autonomes.** Fournir l’infrastructure de reprise au démarrage et de traitement par lots bornés, liée au cycle de vie Ktor. Prévoir des gestionnaires de transition branchables par les lots 03 et 04. Relire la racine, son état et ses dates à chaque réveil, ignorer une racine disparue, et traiter chaque transition atomiquement. Une transition sans gestionnaire ne doit rien consommer, libérer ou supprimer. Éviter les boucles de réveil sans progrès et les connexions conservées pendant les pauses. Vérifier l’arrêt propre et les réveils concurrents. Aucun règlement fictif en production.

**Répétition des commandes.** Exploiter `market_command` dans la transaction métier. Associer l’auteur authentifié, l’opération, la demande normalisée et sa validité. Pour une même demande déjà validée, restituer uniquement une réponse minimale encore autorisée. Refuser une demande divergente sous la même clé. Rendre les répétitions concurrentes sûres. Après purge, une ancienne demande ne doit pas redevenir une création valide. Documenter et tester le mécanisme de validité choisi. Une date librement remplacée par le client ne suffit pas à établir l’ancienneté de la clé.

**Événements et avis.** Enregistrer avant nettoyage les résultats durables du §20 dans `market_notification` au sein de la transaction avec un identifiant stable par événement et destinataire. Prévoir la lecture privée, l’acquittement ciblé et la purge des avis expirés à sept jours. Distinguer expiration des commandes et expiration des avis. Ne diffuser les invalidations éphémères qu’après commit, jamais après rollback. Une panne de diffusion ne doit pas rejouer le paiement. Prévoir une relecture des avis après reconnexion. L’affichage, la diffusion entre instances et les diodes appartiennent au lot 09.

## 6. Recette et critères de sortie

Utiliser la procédure locale du lot 01 avec sa vérification de cible. Exécuter les suites existantes et les nouveaux tests, puis compiler le serveur. Tester et compiler aussi les consommateurs frontend touchés en préservant les sorties locales existantes. Pour les courses, synchroniser deux connexions indépendantes par barrières, borner les attentes et vérifier les valeurs finales depuis une autre transaction. Les tests de services doivent appeler le vrai code de production. Les données de départ et les gestionnaires de test peuvent être synthétiques.

| ID | Preuve attendue |
|---|---|
| A1 | Profil absent, zéro disponible, montants de 5 000 000 000 et aller-retour JSON d’un identifiant supérieur à 2⁵³. Pas d’arrondi ni de débordement silencieux. |
| A2 | Sur 100 golds, réserver 30 puis 40. Disponible 30, dépense de 31 refusée. Libérer 30 puis vendre à 40. Acheteur à 60 dont 0 immobilisé, vendeur crédité de 40. Tester un second engagement conservé. |
| A3 | Dépense de la boutique et réservation concurrentes, prix modifié, récompense qui masquerait l’insuffisance et deux commandes debug. Aucun gain avant financement et aucune dépense des fonds réservés. |
| A4 | Comparer les commandes sur ressources partagées et indépendantes. Relever attente, débit et éventuelles reprises sur le pool de trois connexions. Vérifier qu’aucun événement intermédiaire ne sort. |
| B1 | Carte verrouillée utilisable en match et en équipe, favori modifiable. Match 7 → 8 puis cession. Apprentissage, transfert de chaque côté, fusion et destruction interdits sans consommation. |
| B2 | Deux engagements concurrents d’une même carte. Un seul aboutit. Nettoyage intégral des offres concurrentes PENDING, maintien des refus, aucune levée de verrou étranger. |
| B3 | A → B → C, puis tentative de retour à A sur un membre d’un lot. Annulation intégrale des deux côtés, placements et apprentissages compris. Sauvegarde d’équipe concurrente testée. |
| B4 | Mutation d’un exemplaire libre, détection de version périmée, maintien d’un refus lors d’une cession et disparition à destruction. Tester l’échec après nettoyage et l’annulation de ses effets. |
| B5 | Rejouer chaque ligne de la matrice des délais du §7. Tester l’instant exact de disponibilité et la différence entre publication et proposition. |
| C1 | Programmation à 12 h, durées de 12 h et 12 h 01, limites 29/30 minutes, échéance prolongée, date de décision recalculée et commande qui franchit la borne pendant l’attente. |
| C2 | Ancien réveil devenu caduc, double exécution et redémarrage après plusieurs échéances avec gestionnaire de test. Vérifier la reprise après panne avant et après commit. |
| C3 | Rejeu concurrent, demande divergente, ancien appel après purge et erreur transactionnelle. Une seule mutation validée et aucun échec partiel enregistré comme succès. |
| C4 | Avis privés autonomes après nettoyage, même événement pour deux comptes, acquittement ciblé, expiration à sept jours, annulation volontaire sans avis durable et aucune diffusion sur rollback. |

### Transmission à l’issue du lot

Créer `marche-02-recette.md` à côté de cette fiche. Distinguer les commandes réellement exécutées, rapports XML et totaux, les cas ignorés, les mesures locales, les vérifications manquantes et l’impact concret de chacune. Ajouter les fichiers modifiés et le résultat de la revue du diff final, nouveaux fichiers compris.

Fournir au lot 03 une courte carte des services et signatures réels, leurs préconditions de transaction et de verrouillage, les responsabilités SQL/Kotlin, la convention de version, la validité des commandes, les erreurs, les événements et les paramètres. Documenter la compatibilité avec une base sans migration appliquée et l’ordre de déploiement nécessaire, sans déployer. Actualiser le suivi local en conservant les journaux antérieurs. Utiliser « À relire » si les preuves sont complètes ou « Partiel » avec le motif et la reprise précise. S’arrêter avant le lot 03.
