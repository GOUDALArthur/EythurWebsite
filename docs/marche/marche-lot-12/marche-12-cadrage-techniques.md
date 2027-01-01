# Inazuma TCG · Extension du marché aux cartes techniques

Cadrage consolidé après les réponses 324 à 338 · 29 décembre 2026  
Le marché est validé en développement local jusqu’au lot 11B. Aucune migration ni modification distante effectuée. La numérotation 12 est proposée pour cette extension indépendante.

## 1. Objet

Étendre le marché existant aux cartes techniques. Le vendeur peut publier une enchère ou un échange. L’offrant peut inclure des cartes techniques dans sa proposition. Le vendeur peut en souhaiter. La recherche, les aperçus, les détails, les favoris, les notifications, les échéances et le temps réel couvrent ces annonces dans le marché commun. La section 6 consigne les arbitrages du propriétaire du jeu. La section 7 précise la protection validée contre les prêts.

Le changement concerne les cartes techniques détenues en inventaire. Une technique apprise appartient à l’état d’un exemplaire joueur. La vendre indépendamment, transférer sa progression ou désapprendre une technique sont hors périmètre.

## 2. État constaté

Lecture du schéma public Supabase Inazuma TCG et des sources remises à la reprise du 11B.

| Élément | Rôle actuel | Incidence |
|---|---|---|
| user_card.id | Exemplaire joueur individuel | Conserver le verrou, le délai et la traçabilité par exemplaire. |
| technique_card.id | Modèle de carte technique | C’est la référence de marché. Plusieurs éditions d’une technique doivent pouvoir rester distinctes. |
| technique.id | Technique de jeu | Ne suffit pas pour identifier une carte à céder. |
| technique_learnt | Progression liée au joueur | Inchangée par un transfert de stock. |
| inventory_technique | Clé primaire (user_id, card_id), référence à technique_card.id | Conserver une ligne par couple et agréger les quantités. |
| quantity_obtained | Cumul alimenté lors des acquisitions | TechniqueCard.vue s’en sert pour reconnaître un modèle déjà obtenu. |
| quantity_held | Stock actuellement détenu, décrémenté par l’apprentissage | Les unités réservées restent détenues jusqu’au transfert. |
| obtained_at | Date unique de la ligne | Ne peut pas exprimer plusieurs dates de remise en vente. |
| to_sell, to_form | Liens vers user_card_id | Compléter les lots avec des lignes de techniques quantifiées. |
| trade_wish, auction_sale | Références à player_card_id et caractéristiques joueur | Représenter aussi les modèles techniques sans caractéristiques joueur fictives. |

Les deux quantités sont des smallint en base et des Int côté Kotlin. Le contrôle observé impose quantity_held ≤ quantity_obtained. Prévoir les bornes basses et vérifier l’élargissement des colonnes avant d’ajouter des acquisitions répétées au marché. Un cumul de 32 767 ne doit jamais provoquer une cession partielle.

## 3. Modèle proposé

Conserver ad, ad_auction, ad_trade, trade_offer, les enchères monétaires et leurs cycles de vie. Conserver les lignes joueur. Ajouter des lignes techniques en parallèle, en privilégiant des clés étrangères explicites. Noms indicatifs.

| Relation | Identité et données | Sens |
|---|---|---|
| to_sell_technique | ad_id, technique_card_id, quantity | Une ligne par modèle annoncé, y compris si le début est programmé. |
| to_form_technique | trade_offer_id, technique_card_id, quantity | Une ligne par modèle proposé. Seul l’état validé immobilise durablement la quantité. |
| trade_wish_technique | ad_id, technique_card_id, quantity | Modèle et quantité souhaités. Aucun effet sur l’éligibilité. |
| auction_sale_technique | identifiant, technique_card_id, quantity, prix total, sold_at | Ventes conclues sans identités. Quantité fixée à une unité. |
| Disponibilité différée | compte, modèle, quantité restante, échéance, éventuelle imputation à une réservation | Regrouper les unités ayant une même échéance. Protéger les stocks plus anciens. |

Chaque quantité est un entier strictement positif. Fusionner les répétitions d’un même modèle dans chaque lot avant de contrôler la limite cumulée. Un numéro identique de joueur et de technique n’indique aucune identité commune. Pour les lots uniquement techniques, vérifier que les requêtes ne supposent pas systématiquement une ligne joueur.

## 4. Stock, consommation et transferts

Pour un utilisateur et un modèle donnés, les quantités liées et réservées sont deux sous-ensembles disjoints du stock détenu. Calculer côté serveur les disponibilités suivantes.

| Opération | Quantité disponible |
|---|---|
| Apprendre | Détenu − réservé. Consommer les unités liées en priorité. |
| Proposer en échange ou lier pour une récompense | Détenu − réservé − lié. |
| Publier une annonce | Détenu − réservé − lié − unités encore sous délai parmi les unités libres. |

Les réservations correspondent aux annonces encore engagées et aux offres validées. Une nouvelle annonce doit aussi respecter le délai de remise en vente pour les unités concernées.

Privilégier les lignes engagées comme source de vérité pour le calcul des réservations. Sérialiser les mutations concernées sur les lignes d’inventaire et relire le stock utile dans la transaction. Vérifier les performances sur les listes. Si un compteur de réservation est retenu après étude, garantir sa concordance avec les engagements à chaque transition et contrôler les écarts par des tests. Aucune déduction double.

| Action | Effet attendu |
|---|---|
| Publication immédiate ou programmée | Réserver la quantité dès publication. Conserver le total détenu. |
| Création ou modification d’une offre non traitée | Contrôler la disponibilité du lot entier. Aucune réservation. |
| Validation | Vérifier à nouveau toutes les lignes et réserver le lot complet en une seule transaction. |
| Acceptation directe d’une offre non traitée | Vérifier et transférer atomiquement, même en cas d’apprentissage simultané. |
| Acceptation d’une offre validée | Utiliser sa propre réservation. Éviter de réclamer une seconde fois la même quantité. |
| Refus, retrait, annulation et clôture sans transaction | Libérer les seules réservations concernées. Respecter le cycle de vie des offres et les délais applicables. |
| Cession de q unités | Diminuer uniquement le détenu du cédant de q. Augmenter le détenu et le cumul du bénéficiaire de q. Créer sa ligne si elle est absente. Conserver la date initiale des lignes existantes et la ligne à stock nul. |
| Apprentissage | Consommer en priorité les unités liées, puis les autres unités non réservées. Comptabiliser chaque unité réellement consommée une fois. Garder la progression et les dépenses inchangées si l’opération échoue. |
| Stock devenu insuffisant | Réexaminer les offres non traitées de ce compte contenant ce modèle. Supprimer intégralement celles devenues impossibles. Ne jamais restaurer une offre supprimée. |

**Exemple.** Un utilisateur possède 5 cartes du même modèle dont 2 annoncées et 1 engagée dans une offre validée. Il peut encore en utiliser 2. Deux offres non traitées en demandant chacune 2 peuvent coexister sur des annonces différentes. S’il en consomme 1, il ne lui reste qu’une unité libre. Les deux offres à 2 deviennent impossibles. Une offre à 1 resterait valable.

Lors du dénouement, appliquer les mutations des deux lots, les golds éventuels, l’historisation et la clôture dans la transaction existante. Utiliser un ordre de verrouillage stable entre comptes et modèles. Gérer la création concurrente de la première ligne et le rejeu d’une commande. Recalculer les disponibilités sur l’état final de la transaction, sans annuler une offre sur la base d’un état intermédiaire.

### Délai de 72 h par quantité

Appliquer la matrice des événements du marché joueur à la seule quantité concernée, à partir de la clôture effective. Le délai limite la publication. Il laisse possibles l’apprentissage et la proposition en réponse à une annonce. Si 5 unités sont libres et que 2 sont achetées, 7 sont détenues et 5 restent immédiatement publiables. Convention proposée à vérifier au 12A. Après priorité absolue aux unités liées pour l’apprentissage, privilégier parmi les unités libres celles sous délai pour l’apprentissage, la liaison et les offres en commençant par celles dont l’échéance est la plus lointaine afin de conserver les libertés de publication. Une réservation identifie les quantités prises dans chaque tranche. Sa libération préserve l’échéance initiale tant qu’elle court. Une unité réservée et sous délai ne doit jamais être soustraite deux fois.

### Limites indépendantes

- Une enchère porte sur une seule carte, joueur ou technique. Un lot d’annonce d’échange et un lot de proposition contiennent chacun de 1 à 16 exemplaires. Par exemple, 2 joueurs et 14 exemplaires du même modèle technique remplissent le lot.
- Les souhaits facultatifs sont plafonnés à 16 modèles, toutes familles confondues. Un souhait de 14 exemplaires du même modèle technique occupe une seule place. Ne pas ajouter de plafond de 16 à la somme des quantités souhaitées. Respecter les bornes unitaires déjà en place et la gestion existante des critères d’un même modèle joueur. Ne pas réécrire cette évolution signalée comme déjà implémentée dans le dépôt courant.
- Compter les modèles sur une clé comprenant la famille et son identifiant. Le joueur numéro 8 et la technique numéro 8 occupent deux places dans les souhaits.

## 5. Parcours et contrôles

- Conserver les aperçus légers. Réutiliser TechniqueCard.vue, le compteur de quantité et les codes couleur existants. Un modèle à plusieurs unités occupe une vignette avec ×N. Le +N d’un éventail désigne les unités masquées, hors quantités déjà affichées.
- Dans la publication et la proposition, permettre de passer d’une famille de cartes à l’autre sans perdre la sélection. Présenter une ligne par modèle technique et un réglage de quantité borné. Aucun sélecteur d’exemplaire ni badge de progression joueur pour une technique.
- Distinguer les quantités détenue, liée, réservée et publiable dans le détail. PlayerCardDetail.vue doit afficher la quantité consommable. Une technique intégralement réservée reste connue dans la collection.
- Revoir InventoryTechniqueService.useCard, saveCards, les accès de DebugService, les DTO et les autres écritures d’inventaire. Préserver les parcours existants et la confidentialité des stocks des autres comptes.
- Vérifier les critères de recherche, le tri par rareté, les notifications et les mises à jour après réservation, consommation, transfert, abandon et reconnexion. L’affichage détaillé doit rester disponible pour une offre refusée après épuisement du stock.

## 6. Décisions actées

| N° | Règle |
|---|---|
| 324 | Une enchère porte sur une seule unité. |
| 325 | Toutes les combinaisons de familles sont autorisées de chaque côté, y compris les échanges exclusivement techniques et les lots mixtes. |
| 326 | 16 exemplaires par lot d’annonce ou de proposition. 16 modèles pour les souhaits. Préserver la modification déjà réalisée. |
| 327 | Autoriser les engagements multiples à concurrence du stock disponible. Supprimer uniquement les offres non traitées devenues impossibles. |
| 328 | Incrémenter les deux compteurs du destinataire, conserver le cumul du cédant et la date de première obtention de chaque ligne existante. |
| 329 | 72 h par quantité. Le délai limite la publication. |
| 330 | Conserver la traçabilité individuelle des cartes joueurs. Ne pas créer d’identité individuelle pour les techniques. Appliquer les dispositions 335 à 338 pour les collections. |
| 331 | Interdire un même technique_card.id dans les deux lots effectifs, même si les quantités diffèrent. Autoriser deux modèles distincts associés à la même technique.id. Aucun contrôle de ce type sur les souhaits indicatifs. |
| 332 | Après refus, comparer l’ensemble des identifiants joueur et les couples (modèle technique, quantité agrégée). Un changement de quantité suffit. L’ordre, le fractionnement et l’anonymat sont ignorés. Contrôler aussi les modifications d’une offre non traitée. |
| 333 | Marché commun, filtre de famille sur le marché public, recherche des deux familles, vœux techniques indicatifs, sélecteur commun, compteurs, couleurs et sobriété préservés. Un lot mixte correspond aux deux familles. |
| 334 | Conserver les règles de disponibilité actuelles. Aucun traitement nouveau pour une désactivation ultérieure. Le drapeau sert à préparer des sorties et à exclure les techniques de combo non destinées à l’obtention et à l’apprentissage. |
| 335 | Lier définitivement au compte les seules unités supplémentaires nécessaires lors de la récupération effective d’une récompense de collection. Elles restent utilisables pour l’apprentissage. |
| 336 | Compter les unités déjà consommées pour l’apprentissage dans la progression des collections. |
| 337 | Réutiliser la progression d’un modèle pour toutes les collections qui l’exigent. Les exigences de collections distinctes ne s’additionnent pas. |
| 338 | Conserver définitivement la découverte visuelle du modèle dès sa première acquisition, même après cession immédiate ou épuisement du stock. |

## 7. Protection des collections contre les prêts

### Découverte et récompense

La découverte repose sur `quantity_obtained > 0`. La ligne d’inventaire et son cumul subsistent quand le stock tombe à zéro. Un modèle que l’on a simplement possédé puis cédé reste visible dans la collection. Cette possession passée ne suffit pas à obtenir une récompense.

Le relevé Supabase du 29 décembre compte huit collections actives, aucune ligne active de collection_technique_composition et une ligne active de collection_technique_reward. Distinguer une carte exigée pour une collection d’une carte reçue comme récompense. Seule la première entre dans le calcul des unités à lier.

### Deux compteurs dans inventory_technique

- `quantity_bound` compte les unités détenues, incessibles et toujours consommables. Elles ne peuvent figurer dans aucune annonce ni proposition. Leur liaison les retire des tranches de délai éventuelles sans transférer ce délai à une autre unité.
- `quantity_consumed` cumule les unités réellement dépensées pour apprendre. Une cession, une réservation, un ajustement de stock, un transfert de progression ou un apprentissage échoué ne le modifient pas.
- Les deux compteurs sont non négatifs et commencent à zéro pour une première acquisition. La quantité liée plus la quantité réservée ne dépasse jamais le détenu. Le détenu plus le consommé ne dépasse jamais le cumul obtenu. Contrôler les bornes, y compris pour les outils d’administration.

Pour chaque modèle de carte technique exigé, agréger les quantités requises dans la collection concernée avant le calcul.

```text
progression acquise = quantity_consumed + quantity_bound
complément à lier = max(0, quantité exigée − progression acquise)
```

La liaison conserve le stock détenu. L’apprentissage d’une unité liée décrémente le détenu et le lié, puis incrémente le consommé dans la même transaction. La progression acquise reste ainsi constante. L’apprentissage d’une unité libre augmente la progression d’une unité. Deux modèles différents de la même technique conservent leurs propres compteurs.

| Étape pour un même modèle | Détenu | Lié | Consommé | Progression acquise | Cessible hors délai et réservation |
|---|---:|---:|---:|---:|---:|
| Acquisition de cinq unités | 5 | 0 | 0 | 0 | 5 |
| Récompense A exigeant trois unités | 5 | 3 | 0 | 3 | 2 |
| Apprentissage avec une unité liée | 4 | 2 | 1 | 3 | 2 |
| Récompense B exigeant cinq unités | 4 | 4 | 1 | 5 | 0 |
| Acquisition d’un doublon | 5 | 4 | 1 | 5 | 1 |

### Attribution et concurrence

La consultation d’une collection ne lie rien. À la demande de récompense, indiquer avant confirmation quels modèles et quantités deviendront incessibles. Côté serveur, verrouiller les lignes utiles dans un ordre stable, recalculer tous les compléments et vérifier le stock libre de chaque modèle. Si la liaison nécessaire augmente depuis la confirmation, demander une nouvelle confirmation. Une unité réservée ne peut jamais servir de complément.

Vérifier l’éligibilité et l’absence d’attribution antérieure, effectuer les liaisons, supprimer les offres non traitées devenues impossibles et enregistrer l’attribution de la récompense dans une transaction unique. Un échec ne doit laisser aucun changement partiel. Un rejeu de la même demande n’accorde aucune seconde récompense. Deux collections réclamées simultanément réutilisent la progression mise à jour par la première transaction.

### Reprise des données et périmètre

Étudier dès le 12A la reprise des consommations antérieures. Ne pas assimiler automatiquement `quantity_obtained − quantity_held` à des apprentissages. Une vente ou un ajustement administratif peut produire le même écart. Rechercher une source fiable par compte et par modèle, distinguer les valeurs prouvées des cas indéterminés et signaler les arbitrages éventuels avant migration. Ne pas remettre arbitrairement à zéro les consommations passées. La progression actuelle d’une technique ne suffit pas à identifier le modèle dépensé.

Le 12A reste documentaire. Prévoir les compteurs, les invariants et le suivi de l’apprentissage dès le 12B, avant les premières cessions de techniques. Si le dépôt ne comporte pas encore de parcours de récupération de récompense, définir son contrat et les tests associés. L’intégration du versement reste alors à réaliser avec cette fonctionnalité.

## 8. Découpage envisagé

| Étape | Travail | Preuves attendues |
|---|---|---|
| 12A | Audit du dépôt et des fixtures, MCD détaillé, invariants, contrats et stratégie de migration | Schéma, matrice des transitions, liste des accès au stock et des tests à adapter. Aucune écriture distante. |
| 12B | Migration sur base jetable, inventaire, compteurs de liaison et de consommation, apprentissage | Migration, retour arrière local, tests de bornes et de concurrence, intégrité des données existantes. |
| 12C | Enchères, échanges, souhaits, historique et temps réel | Tests des lots mixtes, expiration, retrait, refus, abaissement du stock, deux acquisitions concurrentes et rejeu. |
| 12D | Interface, collection et recette de bout en bout | Captures, parcours de deux comptes locaux, résultats automatisés et vérification des parcours joueurs inchangés. |

Ne pas rouvrir les lots précédents. Préparer une évolution additive à partir des sources en cours, en respectant les fichiers non suivis. La validation de ce cadrage ne donne aucune autorisation de migration distante.
