# Lot 04 · Moteur des échanges de cartes joueurs

L’objectif est de conclure ou d’abandonner un échange de deux lots de cartes sans client connecté, avec un résultat unique, même si deux utilisateurs agissent simultanément. Le lot livre les opérations serveur et les preuves de leur fonctionnement. Il commence par une vérification ciblée de la version reçue des lots 02 et 03.

## 1. Reprise

Lire les AGENTS.md applicables, le [suivi](../marche-suivi.md), le [cahier des charges](../marche-ide.md) §§2 à 4, 6 à 9 et 15 à 22, l’[architecture](../marche-architecture.md) §§4 à 6 et les recettes [02](../marche-lot-02/marche-02-recette.md) et [03](../marche-lot-03/marche-03-recette.md). Les règles métier du cahier des charges et les signatures réelles du dépôt font référence. Retrouver la procédure locale de test dans marche-deploiement.md.

Relever l’état initial, y compris les fichiers non suivis et les modifications locales. Protéger ces travaux. Utiliser uniquement des comptes synthétiques et un PostgreSQL local jetable vérifié. Aucun accès aux bases distantes, aucune donnée réelle, aucune retouche des migrations historiques. Aucun commit ni déploiement.

Limiter les changements au moteur serveur, à ses intégrations, à ses tests et à sa documentation. Les listes, la gestion générale des favoris, les écrans Vue, la diffusion SSE, les diodes et les récapitulatifs visuels restent aux lots 05 à 09. Préparer les données et les événements qui leur seront nécessaires.

## 2. Vérifications préalables des lots 02 et 03

### État de la revue

La revue des sources retrouve le verrou transactionnel commun, les verrous propriétaires ordonnés, le rejeu avant la recherche de l’annonce, les événements après commit et le contrôle de disparition des annonces clôturées. Pour les enchères, la date de la mise et la prolongation emploient désormais le même instant après attente. La lecture vérifie de nouveau le droit et la version après résolution des pseudonymes. E11 à E14 couvrent notamment le règlement, le retour arrière, le rejeu après suppression et les réponses HTTP privées.

La recette fournie rapporte 52 tests serveur réussis dont 15 scénarios d’enchères, 9 tests Node réussis et aucun test ignoré. La revue externe a porté sur les extraits de code et rapports transmis. Rejouer la référence dans le dépôt complet et lire les XML avant modification. Ne pas additionner les tests de la référence et ceux de la suite finale.

### R1 · Garantir qu’une enchère admise reste payable

Dans `GoldService.kt` lignes 53 à 71, la prise de tête contrôle le disponible acheteur. Le crédit vendeur passe par `Math.addExact` au règlement. Dans `AuctionTest.e03` lignes 162 à 170, le vendeur possède zéro gold avant la mise maximale. Avec un gold de plus, le crédit dépasse le domaine de Long. La transaction est annulée et un nouveau réveil dans le même état échoue à son tour.

- Reproduire sur la version locale avec une réserve atteinte. Vérifier également deux ventes du même vendeur dont chaque montant est représentable séparément et un crédit intervenant après la prise de tête.
- Vérifier les chemins réels de crédit. Si aucune borne globale déjà garantie ne rend le cas impossible, préserver la capacité de crédit sous les verrous existants. Une solution consiste à vérifier que le solde total du vendeur et la somme des meilleures mises encore susceptibles de lui être versées tiennent dans bigint. Pour une nouvelle tête, remplacer la précédente dans ce calcul, sans la cumuler deux fois. Inclure les décisions sous réserve. Calculer dans un domaine élargi et appliquer la même garantie aux autres crédits, y compris les ajustements de test et les gains hors marché. Respecter l’ordre de verrouillage. Une lecture indicative ne suffit pas.
- Refuser une écriture incompatible avant qu’elle ne produise un engagement impossible à régler. Garder un conflit métier générique sans divulguer le solde ni les autres ventes du vendeur. Préserver la tête précédente, les fonds, la version, la fin et les avis. Conserver la vente à la limite exacte. Aucun écrêtage, plafond arbitraire, crédit partiel ou annulation automatique d’une vente acquise. Documenter le traitement des données préexistantes éventuelles sans intervention distante.

### R2 · Maintenir le traitement des autres échéances

`MarketDeadlines.kt` lignes 106 à 141 sélectionne les premières échéances de chaque phase à chaque passage. L’exception d’une annonce est isolée dans la boucle. Si toutes les places d’une phase sont occupées par les mêmes échecs persistants, les suivantes peuvent attendre indéfiniment. La purge précède aussi toute sélection.

Reproduire avec une taille de lot de 1 et deux annonces échues dans la même phase. Provoquer une erreur persistante ciblée sur la première. Faire progresser la seconde en un nombre borné de passages, puis retirer la cause et conclure la première une seule fois. Préserver la limite de travail par passage, la reprise après redémarrage et le traitement des nouvelles échéances. Une pagination ordonnée avec reprise cyclique est une piste. Une panne de purge ne doit pas neutraliser toutes les clôtures. Journaliser assez de contexte technique pour retrouver l’échéance en erreur sans données personnelles. Tester également une enchère et un échange dans la même phase dès que les deux moteurs sont disponibles.

### R3 · Éviter la disparition temporaire d’une annonce accessible

`AuctionDetail.kt` lignes 50 à 55 et 110 à 117 renvoie actuellement `missing_ad` quand l’échéance est passée avant le traitement de la transition. Le contrat 03 le documente. Le §19 du cahier des charges demande de maintenir la fiche d’un participant qui conserve ses droits.

Tester un GET à l’ouverture programmée puis au passage en décision, sans balayage préalable. Si le comportement est confirmé, terminer la transaction de lecture, libérer ses verrous, faire avancer la racine par le mécanisme commun puis relire avec contrôle complet des droits. Borner les tentatives. Ne jamais réveiller dans une transaction de lecture déjà ouverte. Couvrir aussi la transition pendant la résolution des pseudonymes. Seuls les lecteurs toujours autorisés retrouvent la nouvelle phase. L’absence et la perte d’accès gardent la même réponse 404. Appliquer ce contrat au détail des échanges.

Isoler R1 à R3 dans la restitution, avec preuves avant et après correction. Ne modifier que ce qui est confirmé. Conserver l’historique de recette. Documenter les changements de contrat. La revue du lot 02 reste favorable. Marquer le lot 03 validé après vérification des réserves et des non-régressions. Le lot 04 dépend techniquement du 02. Si un point propre aux enchères reste ouvert, le consigner et poursuivre les travaux indépendants. Corriger le socle partagé avant de s’appuyer sur lui.

## 3. Contrat du moteur des échanges

### 3.1. Intégration et autorisations

Raccorder le moteur dans le périmètre authentifié de `/api/inazuma/market`. Réutiliser la même instance de MarketDeadlines, le même registre de commandes et les mêmes règles pour les deux types. Enregistrer TRADE avant le démarrage du travailleur. Conserver le fonctionnement des enchères. Ne pas créer un second traitement périodique ni une seconde route d’émission de clés.

| Opération | Acteur et conditions |
|---|---|
| Publier | Utilisateur authentifié du module, lot possédé et disponible, début immédiat ou programmé, durée, anonymat et souhaits facultatifs. |
| Lire le détail | Utilisateurs du module en programmation et en ouverture. En décision, vendeur et auteurs encore validés uniquement. |
| Remplacer les souhaits | Vendeur, annonce programmée ou active. Accepter une liste vide. |
| Vérifier une sélection | Demandeur pour ses propres exemplaires. Retourner les indisponibilités et le motif d’ensemble déjà refusé sans exposer de tiers. |
| Créer une offre | Tiers éligible sur annonce active, aucune offre PENDING ou VALIDATED personnelle en cours sur cette annonce. |
| Modifier | Auteur de l’offre PENDING pendant l’ouverture, composition différente. |
| Retirer | Auteur de l’offre PENDING ou VALIDATED pendant l’ouverture, ou VALIDATED pendant la décision. |
| Valider | Vendeur sur PENDING pendant l’ouverture. Plusieurs offres validées sont admises. |
| Accepter ou refuser | Vendeur sur PENDING ou VALIDATED pendant l’ouverture, uniquement sur VALIDATED en décision. |
| Annuler | Vendeur tant que l’annonce existe et que la phase autorise encore une action. |

Déduire l’acteur du JWT. Vérifier le rattachement de l’offre à l’annonce et le type de l’annonce. Accepter uniquement les champs du contrat. Transmettre les bigint sous forme de chaînes décimales exactes et les dates en instants absolus. Documenter méthodes, chemins, corps, réponses et conflits. Garder les réponses privées hors cache partagé.

Chaque mutation utilise la clé de `POST /operations` et MarketCommands.execute avec une opération distincte, l’annonce, l’offre si applicable, les versions attendues et les valeurs normalisées. Un lot est un ensemble, rejeter les doublons avant de trier. Un rejeu identique valide rend uniquement `{"ok":true}`, même après suppression. Une clé divergente ou expirée ne réexécute rien. Aucune nouvelle action implicite après un conflit de version.

À l’intérieur de la commande, utiliser les mécanismes guarded et current, y compris la sélection entrante pour les verrous. Contrôler les droits avant de communiquer un conflit de version. Exiger la version de l’annonce examinée et celle de toute offre ciblée. Vérifier l’instant après attente. Une commande tardive ne s’applique jamais à une nouvelle phase par accident. Traiter l’échéance indépendamment puis réévaluer les droits. Préserver les verrous du graphe, des propriétaires, des annonces, des comptes et des cartes dans l’ordre du socle.

### 3.2. Publication et souhaits

Appliquer le calendrier commun depuis l’heure effective de publication T. Début entre T et T + 12 h, durée minimale 30 min, fin au plus tard T + 24 h. Utiliser les paramètres serveur et le même format de programmation à la minute que les enchères. Verrouiller le lot annoncé dès publication via MarketCards.publish. Une annonce programmée est consultable sans participation. Seuls les souhaits sont modifiables. Aucune prolongation d’échange.

Chaque lot contient de 1 à 16 exemplaires distincts. Plusieurs exemplaires d’un même modèle sont permis. Les deux limites sont indépendantes. Les souhaits représentent de 0 à 16 cartes au total, toutes quantités cumulées. Contrôler les modèles dans le catalogue complet, les quantités positives et le total sans débordement. Fusionner par modèle et combinaison exacte des cinq booléens. Respecter la disponibilité de Full Art sur le modèle. Foil, Prismatique et Full Art sont cumulables. Les quatre combinaisons de UP et MAX sont possibles. Un booléen faux n’exclut rien. Aucun souhait ne conditionne l’éligibilité ou le classement des offres.

### 3.3. Intégrité des propositions

Vérifier propriétaire, disponibilité, absence de verrou et historique des propriétaires dans les deux sens, pour le lot entier. Une seule incompatibilité bloque l’opération. Le délai de remise en vente interdit la publication, tout en permettant de proposer la carte dans une offre. Refaire ces contrôles lors de la validation et du transfert en reconnaissant les verrous légitimes.

- PENDING ne verrouille rien. Un même exemplaire peut figurer dans plusieurs offres non traitées sur des annonces différentes. Une édition conserve l’id et created_at, remplace le lot, actualise updated_at et les versions. Un changement d’anonymat peut accompagner le changement du lot. L’anonymat seul et le réordonnancement seuls ne constituent pas une modification.
- À la création comme à l’édition, comparer exclusivement les ensembles de user_card_id à **tous** les refus encore conservés du même auteur sur cette annonce. Les cosmétiques, l’apprentissage et l’anonymat ne changent pas le résultat. Un autre exemplaire du même modèle suffit à différencier une offre. Un retrait physique ne crée pas de refus.
- Avec MarketCards.validate, verrouiller l’intégralité de l’offre et supprimer intégralement les autres PENDING partageant au moins une carte, même sur une autre annonce. Appliquer aussi ce nettoyage à la publication et à la cession directe. Préserver l’offre traitée et les refus. Réviser toutes les annonces affectées. Vérifier les versions réellement modifiées par CardReferences.changed avant d’ajouter une révision.
- Utiliser MarketCards.releaseOffer pour le refus définitif ou le retrait physique. Libérer uniquement les verrous détenus par l’offre concernée. Ne jamais recréer une concurrente supprimée. Un refus reste consultable avec les caractéristiques actuelles, y compris après cession, sans révéler le nouveau propriétaire. La destruction physique d’un exemplaire supprime l’offre entière, y compris un refus.
- Vérifier qu’une action concurrente sur un exemplaire après l’échéance ne peut pas fausser le décompte des offres conservées à end_at avant le passage du travailleur. Tester notamment une publication qui supprimerait la dernière PENDING échue. Conserver le délai prévu au §7 du cahier des charges et l’ordre des verrous.

### 3.4. Deux échéances et règlement

L’ouverture est inclusive à begin_at et exclusive à end_at. À end_at, refuser d’abord toutes les PENDING. Compter ensuite uniquement les VALIDATED. Une soumission, une modification ou un retrait arrivé à la borne ne peut pas réécrire l’état à arbitrer.

| Offres validées | À end_at | Pendant la décision après une action | À decision_at |
|---|---|---|---|
| Aucune | Clôturer sans transaction | Clôturer immédiatement sans transaction | Clôturer sans transaction |
| Une | Accepter automatiquement | Attendre une action ou la fin du délai | Accepter automatiquement |
| Plusieurs | Entrer en décision | Maintenir la décision | Tout refuser et clôturer sans transaction |

Calculer decision_at par Window.decision sur la fin initiale, avec le minimum entre la durée d’ouverture et les 2 h configurées. Un réveil tardif rattrape toutes les échéances dépassées. Pendant la décision, les retraits et refus révoquent immédiatement l’accès de l’auteur sortant. Le vendeur peut encore accepter une offre, la refuser ou annuler l’annonce. Toute acceptation explicite autorisée conclut immédiatement. À la borne exacte, le traitement automatique prime.

**Échange réussi.** Capturer les modèles et les destinataires. Refuser les autres offres actives et libérer les autres validations avant MarketCards.transfer. Préserver l’état de l’offre choisie jusqu’à ce que le service ait vérifié son engagement. Dans le socle reçu, proposal accepte PENDING et VALIDATED, requireReleased rejette toute autre validation. Si ACCEPTED est utilisé, le positionner après ces vérifications dans la même transaction, sans historique résiduel. Ne pas valider artificiellement une PENDING avant son acceptation directe.

Transférer les deux lots dans une seule transaction. Garder les identifiants, matchs, caractéristiques et apprentissages. Contrôler les nouvelles appartenances dans user_card_owner, le retrait des compositions, leur invalidité, le favori réinitialisé, la date d’obtention et la libération des verrous. Remplacer tout délai antérieur sur chaque carte acquise par 72 h configurables à partir de la clôture effective. Aucun mouvement de gold, token ou badge et aucune ligne dans auction_sale.

**Sans échange.** Libérer les engagements puis appeler MarketCards.unsold avec le bon motif avant la suppression des éléments nécessaires au calcul. Appliquer le délai vendeur pour une annulation volontaire même programmée, un échec avec offres conservées à end_at, ou une fin sans transaction pendant la décision. Aucun nouveau délai vendeur à expiration initiale sans offre conservée, y compris si toutes ont été retirées ou supprimées avant la fin. Un refus ou retrait ne modifie aucun délai préexistant de l’offrant.

**Fin commune.** Enregistrer les résultats avant suppression de l’annonce, puis supprimer la racine en dernier. Contrôler la disparition des dépendances temporaires et favoris. Éviter les notifications de passage en décision si la même transaction clôture l’annonce. Conserver les invalidations des autres annonces touchées. Garantir l’absence d’effet partiel et de seconde cession lors d’une reprise.

### 3.5. Consultation et notifications

Retourner le lot, les souhaits, la phase, les dates, les versions, les favoris agrégés et personnels, les offres visibles par état, les droits et les indicateurs personnels. Prévoir les caractéristiques et techniques nécessaires aux futurs détails. Permettre à l’auteur de présélectionner les exemplaires de sa propre offre modifiable. Réserver les identifiants privés d’exemplaires à leurs propriétaires autorisés. Pour tester une sélection ou un refus identique, privilégier un contrôle groupé qui ne divulgue aucun historique d’autrui.

Résoudre uniquement les pseudonymes des intervenants identifiés, par lots hors transaction métier, puis revérifier droits et version. Omettre complètement le pseudo des anonymes. Ne jamais transmettre d’identifiant de compte, d’identité d’acquéreur ultérieur, de valeur confidentielle ou d’objet interne dans les DTO, erreurs et événements destinés au client. Les favoris ne confèrent aucun droit.

Préparer les événements autorisés après commit pour offre reçue, validée, refusée, passage en décision, annulation et changements de données. Le retrait et la suppression automatique restent silencieux, tout en invalidant les données obsolètes. Grouper les refus automatiques liés à une clôture pour éviter les doublons. Seul l’échange conclu génère ici deux avis durables TRADE_COMPLETED, de même event_id, un par participant. Pour chacun, models contient les modèles reçus et given les modèles cédés, doublons conservés. Réutiliser la conservation de sept jours et l’acquittement après présentation. Aucun transport réseau supplémentaire dans ce lot.

## 4. Recette obligatoire

Exécuter les parcours avec les services de production, les migrations existantes, un PostgreSQL local isolé et une horloge contrôlée. Distinguer les préparations SQL des commandes testées. Utiliser des connexions indépendantes pour les courses, prouver l’attente ou l’ordre effectif, puis vérifier les effets depuis une autre connexion. Associer à chaque ligne un ou plusieurs tests identifiables.

| ID | Scénario et résultats à établir |
|---|---|
| T01 | Publication immédiate et programmée, 29 et 30 min, +12 h et fin à T + 24 h puis dépassement. Lots de 0, 1, 16, 17 cartes, doublons d’id, modèles identiques, carte étrangère, engagée ou en délai. Consultation programmée, verrou immédiat et ouverture à la borne. |
| T02 | Souhaits vides, cumul et fusion exacte, total 16 puis 17, quantité non positive, modèle inconnu, Full Art indisponible, quatre couples UP/MAX. Remplacement et suppression pendant programmation et ouverture. Offre recevable sans correspondance. |
| T03 | Auto-participation, incompatibilité sur la dernière carte dans chacun des deux sens, carte en délai dans une offre, annonce visible mais participation impossible. Une seule offre ouverte par auteur et par annonce, y compris en course. |
| T04 | Modification PENDING avec remplacement du lot et anonymat, identité et date de création stables, refus d’un changement d’ordre ou d’anonymat seul. Plusieurs refus, comparaison au plus ancien et au dernier à la création et à l’édition. Retrait et nouvelle offre identique possibles en l’absence de refus identique. |
| T05 | Plusieurs PENDING partagent un exemplaire sur des annonces distinctes. Validation, publication ou cession directe supprime intégralement les concurrentes concernées. Préserver les refus et les offres sans intersection. Vérifier les versions des parents, le silence et l’absence de restauration après libération. |
| T06 | Évolution d’une carte proposée, progression en match d’une carte verrouillée, lecture de refus après changement de propriétaire. Destruction par fusion dans une PENDING et un refus. Versions, horodatage, suppression intégrale et absence de fuite. |
| T07 | Refus et retrait de PENDING et VALIDATED. Seuls les bons verrous sont libérés. Annulation programmée, active et en décision. Distinguer zéro offre, toutes retirées avant la fin, refus conservé, PENDING à la fin et suppression concurrente après la borne. Relire les délais des deux côtés. |
| T08 | Acceptation explicite d’une PENDING puis d’une VALIDATED avec d’autres offres engagées. Lots asymétriques et cas 16 contre 16. Vérifier les transferts, historiques propriétaires, placements, délais, inventaires, soldes et deux avis réciproques. |
| T09 | À end_at, cas de zéro, une ou plusieurs VALIDATED en présence de PENDING. Avec une validée et trois PENDING, conclure immédiatement. Vérifier les annonces courtes et longues, l’absence de prolongation et le calcul depuis la fin prévue. |
| T10 | Pendant la décision, deux offres puis une par refus ou retrait. Aucune cession immédiate. Acceptation automatique à decision_at, variante refus explicite de la dernière, variante zéro par retrait, variante plusieurs à la fin. Révocation des droits après chaque sortie. |
| T11 | Courses entre validation et édition, deux validations partageant une carte, retrait et acceptation, deux acceptations, annulation et échéance. Vérifier les versions, l’unicité de l’issue, les propriétaires et les verrous restants. Inclure une interaction enchère/échange. |
| T12 | Erreur injectée après mouvement des lots avant commit, redémarrage après les deux bornes, deux travailleurs et échec d’un diffuseur après commit. Aucun effet fantôme, aucun doublon. Rejouer R2 avec les deux types. |
| T13 | Rejeu simultané et réponse perdue après création, modification, retrait et clôture. Clé divergente, expirée après purge, ordre des cartes changé, version obsolète. Aucun effet supplémentaire ni lecture de données privées par rejeu. |
| T14 | HTTP avec JWT local, session absente, tiers, vendeur, auteur sortant et auteur restant. Vérifier le JSON brut, grands entiers, anonymat, faux rattachement d’offre, actions interdites, accès direct, favori devenu inaccessible et transition pendant résolution des pseudos. Rejouer R3. |
| T15 | Vérifier les destinataires et le contenu des événements éphémères et durables, l’absence de doublons et de liens périmés, les modèles répétés, la reprise après absence, l’acquittement privé et l’expiration à sept jours. |
| T16 | Mesurer sur le pool de référence des commandes indépendantes et concurrentes, puis un arbitrage comportant de nombreuses offres. Relever volumétrie, nombre de requêtes si observable, médiane, P95, tentatives, succès, conflits, reprises et débit utile. Surveiller en particulier les révisions répétées et les lectures par offre. |

Le scénario E15 initial sur une même annonce a mesuré 108 demandes dont 72 conflits attendus. Les 379 demandes/s représentent environ 126 mises abouties/s sur cette fenêtre. Garder les deux mesures séparées. Ne pas supprimer le verrou exclusif commun ni augmenter le pool sur la seule foi de cette mesure locale. En cas de coût excessif, documenter d’abord le chemin en cause et préserver les invariants.

## 5. Sortie attendue

- Créer `marche-04-recette.md` à côté de la fiche. Distinguer référence, R1 à R3, T01 à T16 et non-régression. Fournir commandes, versions, résultats réels, assertions, erreurs éventuelles, noms des tests et limites. Examiner les XML et les tests ignorés. Exécuter compilation serveur, suites PostgreSQL et Node, puis les vérifications frontend de référence réalisables hors ligne. Signaler les simulations.
- Documenter le contrat HTTP exact, les droits par phase, la gestion des versions, les événements et les points d’intégration des lots suivants. Actualiser le suivi et son journal sans en écraser les entrées. Actualiser l’architecture si le contrat ou une décision change. Distinguer le statut final du 03 de celui du 04.
- Fournir `marche-04-synthese.md` et `marche-04-sources.zip` avec chemins relatifs. Inclure les sources créées ou modifiées, les éventuelles corrections des lots précédents, les tests, les fixtures et les extraits de configuration nécessaires sans secret. Joindre les XML de test pertinents après contrôle des données sensibles ou un relevé anonymisé par test. Lister les fichiers supprimés et distinguer le travail préexistant du diff de cette intervention.
- Contrôler le diff, les fichiers non suivis et le nettoyage du PostgreSQL jetable. Mettre le lot 04 « À relire » si les preuves sont complètes ou « Partiel » avec le motif et la reprise précise. S’arrêter avant le lot 05.
