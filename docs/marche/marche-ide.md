# Inazuma TCG — Marché des cartes joueurs

Spécification pour l’agent IDE, consolidée après les réponses 1 à 323. Les conventions proposées pour les cas non précisés sont regroupées en section 22. Le présent document remplace les formulations contradictoires des versions antérieures.

## 1. Mission de l’agent IDE

Implémenter un marché entre utilisateurs pour valoriser les doublons et faciliter la complétion des collections. Limiter le périmètre aux cartes joueurs. Proposer deux types exclusifs d’annonces, l’enchère manuelle d’un exemplaire et l’échange de 1 à 16 exemplaires contre 1 à 16 autres, sans complément monétaire. Autoriser les doublons d’un modèle si les exemplaires sont distincts.

Lire les instructions du dépôt, examiner les parcours existants puis réutiliser leurs composants, services, règles métier et conventions de migration. Identifier tous les chemins de dépense, d’acquisition, de modification et de suppression d’exemplaires. is_locked a été prévu pour le marché et n’avait pas d’autre usage lors du cadrage. Livrer migrations versionnées, logique serveur, traitements autonomes, interface et tests. Distinguer les tests exécutés des vérifications restant à faire.

Exclure les enchères par lot, enchères automatiques, commissions, historique personnel, estimations et graphiques de prix. Conserver les données de ventes nécessaires aux futures statistiques.

### Repères de lecture

- Sections 2 à 9 — modèle, transactions et règles métier.
- Sections 10 à 17 — navigation, consultation et publication.
- Sections 18 à 20 — propositions, actualisation et notifications.
- Sections 21 et 22 — tests complémentaires et conventions retenues.

## 2. Intégration au schéma existant

Constats de lecture du schéma public d’Inazuma TCG, à revérifier dans le dépôt au moment de développer.

- user_card.id et player_card.id sont des bigint. Le premier désigne un exemplaire, le second un modèle. user_card.player_card_id les relie. Les identifiants utilisateurs sont des UUID externes. Utiliser l’identité authentifiée côté serveur.
- user_data porte gold, token et badge, tous bigint. Seul gold sert aux enchères. Ajouter locked_gold bigint NOT NULL DEFAULT 0. La ligne user_data est créée avec un premier crédit à l’ouverture du module. Conserver les UUID externes sans clé étrangère locale vers user_data.
- Réutiliser user_card.is_locked. Ajouter sale_available_at en timestamptz nullable. Utiliser les champs existants is_foil, is_prismatic, is_full_art, is_upgraded et is_maxed. Les cosmétiques expriment le résultat de fusion. Aucun niveau de fusion supplémentaire.
- technique_learnt.user_card_id référence l’exemplaire. Préserver son identité et ses apprentissages lors d’une cession.
- Le déclencheur existant detach_lineup_card intervient avant suppression ou changement de user_card.user_id. Lors d’un changement effectif, il supprime les placements de l’ancien propriétaire dans lineup_player puis renseigne lineup.is_valid à false et modified_at à now() sur les compositions affectées. Réutiliser ce comportement et tester son résultat. Ne pas dupliquer ces mutations.
- Aucun pseudonyme dans user_data. Identifier dans le code la source déjà autorisée pour les pseudonymes. Ne jamais utiliser un UUID comme substitut public.

## 3. Modèle cible

Conserver la spécialisation totale et exclusive de ad. Chaque sous-type reprend l’identifiant de son annonce. Identifiants de modèles et d’exemplaires compatibles avec les clés existantes, montants entiers positifs compatibles avec les soldes, dates absolues en timestamptz. Les tables de référence disposent de id et label.

| Entité | Attributs et contraintes métier |
|---|---|
| ad_state | Scheduled, Active, Awaiting_decision |
| ad | id, user_id, state_id, begin_at, end_at, decision_at nullable, is_anonymous. decision_at est la fin du délai supplémentaire. |
| ad_auction | ad_id, starting_price, reserve_price, current_price nullable, auto_reject |
| ad_trade | ad_id |
| to_sell | ad_id, user_card_id. Paire unique, cardinalité selon le type. |
| bid | id, auction_id, user_id, amount, created_at, is_anonymous. Unicité de (auction_id, amount). |
| trade_offer_state | Pending, Validated, Rejected, Accepted |
| trade_offer | id, ad_id vers ad_trade, user_id, state_id, created_at, updated_at, is_anonymous. Une seule offre PENDING ou VALIDATED par annonce et par auteur. |
| to_form | trade_offer_id, user_card_id. Paire unique. |
| trade_wish | id, ad_id vers ad_trade, player_card_id, quantity, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed |
| favorite_ad | Clé composée (user_id, ad_id), sans date. Suppression avec l’annonce. |
| user_card_owner | Clé composée (user_card_id, user_id), acquired_at. Un à plusieurs propriétaires par exemplaire, propriétaire actuel inclus. |
| auction_sale | id, player_card_id, price, is_foil, is_prismatic, is_full_art, is_upgraded, is_maxed, sold_at |
| market_notification | id, user_id, type_id, created_at, payload. Référence de type selon les conventions du projet. Données privées, indépendantes des annonces et limitées à sept jours. Voir section 20. |

Les associations d’exemplaires représentent des ensembles. Contrôler leur taille dans la transaction. Un refus ne réserve plus aucun exemplaire même si to_form conserve des références. Ne pas imposer une unicité globale sur les exemplaires des offres.

## 4. Calendrier commun

Externaliser les valeurs suivantes dans la configuration serveur. Durées libres à la minute. Pour une création à T, le début est compris entre T et T + 12 h. La fin initiale est comprise entre début + 30 min et T + 24 h. Une programmation de 12 h laisse au maximum 12 h de participation. Sans programmation, ouverture immédiate.

Si une décision est nécessaire, decision_at = end_at + min(2 h, end_at − begin_at). La programmation ne compte pas dans la durée d’ouverture. Sans prolongation, la durée totale peut atteindre 26 h. Les 24 h bornent la fin choisie à la publication. Le serveur peut ensuite prolonger une enchère selon la section 5. Calculer decision_at sur la dernière valeur effective de end_at, prolongations incluses. Calculer à partir des échéances prévues, même après un redémarrage tardif.

- Dès publication, même programmée, l’annonce est publique, ses cartes sont verrouillées et elle peut être suivie. Interdire toute participation avant begin_at et à partir de end_at.
- Le vendeur ne peut modifier ni les cartes annoncées, ni les prix configurés, ni les dates, ni la durée, ni son anonymat, ni le choix de refus automatique. Seuls les souhaits d’échange sont modifiables pendant la programmation et l’ouverture.
- Aucun plafond du nombre d’annonces par vendeur ou de participations sur des annonces distinctes. Interdire la participation à sa propre annonce.
- Pendant la décision, sortir l’annonce des listes publiques. Vérifier les droits à chaque lecture et action, y compris par lien direct.
- Clôturer automatiquement sans client connecté. Après traitement atomique, supprimer physiquement l’annonce et ses dépendances temporaires. Pas de conservation d’états terminaux d’annonce.

## 5. Enchères

### Solde et réservations

gold représente le total détenu. locked_gold cumule les meilleures enchères encore engagées, y compris pendant une décision sous réserve. Garantir en base 0 ≤ locked_gold ≤ gold. Afficher dans le marché le disponible suivi de la somme immobilisée entre parenthèses. Pour 100 000 gold dont 30 000 engagés, afficher **70 000 (30 000)**.

| Événement | Mise à jour atomique |
|---|---|
| Nouvelle meilleure proposition M | Contrôler M ≤ gold − locked_gold, ajouter M à locked_gold du nouvel enchérisseur et libérer le montant précédent chez l’ancien. |
| Libération sans vente | Soustraire uniquement la réservation concernée de locked_gold. Le total gold reste inchangé. |
| Vente au prix M | Soustraire M de gold et locked_gold chez l’acheteur. Ajouter M à gold chez le vendeur. Préserver les autres réservations. |
| Autre dépense D dans le jeu | Vérifier D ≤ gold − locked_gold au moment du débit, puis retirer D de gold uniquement. |

Adapter tous les chemins de dépense en gold, même hors marché. Sérialiser les modifications concurrentes d’un même solde. Ne jamais créditer gold lors d’une simple libération. Ne modifier ni token ni badge.

### Règles de participation

Un seul exemplaire. Réserve obligatoire, au moins égale au prix de départ. Le montant de la réserve et auto_reject restent confidentiels. Indiquer dans la fiche publique si la réserve est atteinte. auto_reject est activé par défaut et choisi par le vendeur à la publication.

current_price est nul avant la première enchère. Afficher alors le prix de départ, sans considérer la réserve comme atteinte. Première proposition au moins égale au prix de départ. Ensuite, pour un prix courant P, exiger au moins P + max(1, plafond(P × 5 %)). Externaliser les deux paramètres et utiliser un calcul exact. Accepter les montants supérieurs. Conserver toutes les propositions visibles jusqu’à la clôture, y compris les précédentes d’un même utilisateur.

Le meilleur enchérisseur ne peut pas se surenchérir. Une enchère est irrévocable. Seul le meilleur montant est immobilisé. Libérer immédiatement le précédent lors de son dépassement. Un utilisateur peut mener plusieurs enchères si son solde disponible suffit. Toutes les dépenses du jeu doivent respecter les réservations. Éviter tout double débit à la vente.

Le vendeur peut annuler avant atteinte de la réserve, y compris si le prix de départ égale la réserve et qu’aucune enchère n’existe. Libérer alors la monnaie. Aucune vente anticipée.

### Dernière minute et clôture

Dans la transaction qui accepte une enchère monétaire, verrouiller l’annonce puis relire son échéance et l’heure serveur effective t. Une participation exige begin_at ≤ t < end_at. Si moins de 60 secondes restent, fixer end_at à t + 60 secondes. À 60 secondes exactement, l’échéance est déjà correcte. Répéter à chaque nouvelle enchère acceptée dans la dernière minute. Une tentative invalide, un doublon de requête ou une enchère tardive ne prolonge rien. Aucun ajout fixe de 60 secondes à l’ancienne échéance.

Enregistrer ensemble le montant, les réservations et la nouvelle échéance. Diffuser la date effective après validation. Tout traitement planifié à l’ancienne échéance doit relire la date sous verrou et renoncer à clôturer prématurément. Aucune prolongation des échanges ou des délais de décision.

| Situation à end_at | Traitement |
|---|---|
| Aucune participation | Clôturer sans vente. |
| Réserve atteinte | Vendre automatiquement au meilleur montant. |
| Sous la réserve et auto_reject activé | Clôturer sans vente et libérer la monnaie. |
| Sous la réserve et auto_reject désactivé | Réserver l’accès au vendeur et au meilleur enchérisseur. Informer ce dernier du statut sans révéler la réserve. Maintenir les immobilisations. |

Pendant la décision, proposer au vendeur uniquement « Accepter la vente » et « Refuser la vente » pour le meilleur prix. Ne pas reprendre les commandes de traitement des échanges. L’acheteur ne peut pas se retirer. À expiration sans acceptation, libérer les ressources. Aucun frais. Pour toute vente effective, y compris sous réserve, enregistrer une seule ligne auction_sale avec le prix payé, les caractéristiques réelles et la date de vente. Conservation indéfinie sans identifiant d’annonce, d’exemplaire ou de participant. Aucun enregistrement pour un échange ou une vente échouée.

## 6. Échanges

### Souhaits

Ils sont facultatifs, indicatifs et indépendants de l’éligibilité des offres. Autoriser plusieurs critères pour un même modèle. Chaque quantité est positive. Fusionner les lignes identiques par modèle et critères en additionnant les quantités. Limiter le total à 16 indépendamment des deux lots. Un critère faux ne formule aucune exigence. Les trois cosmétiques se cumulent. Dans trade_wish, is_upgraded et is_maxed codent uniquement les badges choisis. Autoriser les quatre combinaisons. Un exemplaire MAX est aussi UP. N’en déduire aucune contrainte sur les boutons, ni aucun test de compatibilité des offres. Ne pas imposer un badge UP supplémentaire à un souhait MAX.

### Offres pendant l’ouverture

- Un utilisateur peut soumettre une offre même sans respecter les souhaits. Vérifier les deux sens du transfert. Une offre non traitée ne verrouille rien et peut être intégralement modifiée en conservant id et created_at. Son auteur peut également changer l’anonymat lors de cette modification. Actualiser updated_at à chaque changement, y compris après évolution d’un exemplaire.
- Le vendeur peut valider plusieurs offres, refuser définitivement une offre non traitée ou validée, ou accepter directement l’une ou l’autre. Accepter entraîne immédiatement l’échange et le refus des autres offres actives.
- Une validation verrouille tout le lot. Un refus libère ses verrous. Le retrait par l’auteur reste possible même après validation et entraîne une suppression physique définitive. Ne jamais restaurer les offres concurrentes supprimées.
- Conserver les offres refusées visibles tant que l’annonce est accessible. Après refus, une nouvelle offre doit différer par au moins un identifiant d’exemplaire de chacune des offres précédemment refusées de cet auteur sur cette annonce. Comparer exclusivement les ensembles de user_card_id, indépendamment de l’ordre, des caractéristiques, de la progression et de l’anonymat. Contrôler aussi les modifications pour éviter de recréer à l’identique une offre refusée.
- Une offre refusée demeure consultable avec les caractéristiques actuelles, y compris après évolution ou changement de propriétaire. Ne pas révéler le nouveau propriétaire. Si un exemplaire est physiquement supprimé, supprimer toute l’offre concernée.
- Le vendeur peut annuler l’annonce et refuser toutes les offres actives.

### Échéances et arbitrage final

À end_at, refuser d’abord toutes les offres non traitées. Compter ensuite uniquement les offres validées.

| Nombre | À end_at | Pendant la décision | À decision_at |
|---|---|---|---|
| 0 | Clôturer sans échange | Clôturer immédiatement sans échange | Clôturer sans échange |
| 1 | Accepter automatiquement | Attendre une action ou l’échéance | Accepter automatiquement |
| 2 ou plus | Ouvrir la décision | Maintenir la décision | Refuser toutes les offres restantes |

Le passage de deux offres à une en cours de décision ne déclenche jamais une transaction immédiate. À la dernière échéance, si une seule offre subsiste, elle est acceptée automatiquement. Cette règle prévaut sur toute formulation antérieure.

Conserver les verrous des offres validées. Le vendeur peut accepter, refuser individuellement ou annuler. L’offrant peut retirer son offre. Interdire toute création ou modification d’offre ou de souhait. Seuls le vendeur et les auteurs encore validés voient l’annonce et ses offres concurrentes. Révoquer immédiatement l’accès après refus ou retrait.

## 7. Intégrité des exemplaires et délais

- À chaque acquisition initiale, créer user_card_owner. Pour les exemplaires existants, initialiser uniquement le propriétaire courant avec obtained_at. À chaque cession, interdire un acquéreur déjà présent pour cet exemplaire. Supprimer l’historique à la destruction définitive. Ne pas propager l’historique des matériaux ou des apprentissages.
- Une incompatibilité sur un seul exemplaire bloque tout le lot. Garder les annonces visibles avec participation désactivée, en vérifiant les incompatibilités en lot. Afficher les exemplaires incompatibles comme indisponibles dans le sélecteur. Préserver l’anonymat.
- Verrouiller à la publication ou à la validation. Toute prise de verrou ou cession supprime intégralement les autres offres non traitées contenant au moins un exemplaire concerné. Supprimer aussi les offres non traitées affectées par une consommation en fusion, sans alerte spécifique. Préserver l’offre en cours de traitement.
- Un exemplaire verrouillé reste consultable, favorisable, utilisable en composition et en match. Interdire toute autre annonce, nouvelle offre, fusion, modification des caractéristiques ou transfert d’apprentissage le concernant. Distinguer les verrous déjà existants pour ne jamais libérer un verrou étranger à l’opération.
- Conserver matches_played lors de la cession et autoriser son incrémentation en match même sous verrou. Conserver user_card.id, les cosmétiques et les apprentissages. Réaffecter user_id, actualiser obtained_at, réinitialiser is_favorite, libérer le verrou du marché et inscrire le nouveau propriétaire. Tester le détachement des compositions.
- sale_available_at limite uniquement les nouvelles annonces, enchères et échanges inclus. Une carte en délai reste utilisable dans une proposition d’échange. Appliquer 72 h à partir de la clôture effective, durée configurable.

| Événement | Application des 72 h |
|---|---|
| Vente ou échange réussi | Nouveau délai complet sur chaque exemplaire acquis, des deux côtés d’un échange. Remplacer le délai antérieur. |
| Annulation volontaire, même programmée | Sur tous les exemplaires de l’annonce. |
| Enchère sans participation ou vente échouée | Sur l’exemplaire du vendeur. |
| Échange sans offre conservée à l’échéance initiale | Aucun délai, y compris si toutes ont été retirées ou supprimées. |
| Échange avec offres refusées ou non traitées à l’échéance, sans transaction | Sur les exemplaires du vendeur. |
| Disparition de toutes les offres pendant la décision | Clôture immédiate et délai sur le lot annoncé. |
| Offre retirée ou refusée | Aucun nouveau délai chez l’offrant. Ne pas effacer un délai antérieur. |

## 8. Présentation, préférences et confidentialité

Afficher la case « Publier anonymement ». Décochée à la première utilisation. Mémoriser localement par compte, sans stocker la préférence en base, le dernier choix explicite commun aux annonces, enchères et offres. Sur une même enchère, reprendre le premier choix de cet utilisateur et afficher la case désactivée. Lors d’une modification d’offre d’échange non traitée, initialiser la case avec sa valeur enregistrée et la laisser modifiable. Après retrait ou refus, permettre un nouveau choix sur une nouvelle offre.

Participation identifiée, afficher uniquement le pseudonyme. Participation anonyme, omettre complètement le pseudonyme et tout substitut, y compris « Anonyme ». Respecter ce choix même lors du dénouement. Filtrer les réponses serveur, y compris objets imbriqués et événements. Ne transmettre ni identifiants révélateurs ni informations confidentielles. Permettre à chacun de reconnaître ses propres actions au moyen de droits calculés.

Favoris privés par utilisateur, compteur agrégé public. Interdire ses propres annonces. Autoriser les annonces programmées et les annonces en décision encore accessibles. Conserver temporairement les favoris devenus inaccessibles en les excluant des résultats. Supprimer avec l’annonce.

## 9. Robustesse et recette minimale

Utiliser l’heure serveur. Sérialiser les opérations concurrentes sur annonces, exemplaires et soldes dans un ordre cohérent. Revalider droits, échéances, propriétés, antériorité, disponibilité et montants dans la transaction. Traiter atomiquement clôture, transferts, libérations, historiques et nettoyage. Prévoir la reprise des échéances manquées et les traitements répétés sans double effet. Vérifier aussi les chemins d’accès directs et les listes paginées.

| Cas à automatiser | Résultat attendu |
|---|---|
| Deux offres validées, une retirée pendant la décision | Aucune cession immédiate. Sans autre action, cession unique à decision_at. |
| Une validée et trois non traitées à end_at | Refus des trois puis acceptation immédiate de la validée. |
| Deux validées encore présentes à decision_at | Aucune transaction, refus, libération et délai vendeur. |
| Dernier retrait pendant la décision | Clôture immédiate, accès révoqué et délai vendeur. |
| Offre refusée puis même ensemble réordonné | Rejet. Tester ensuite un remplacement réel et le nouveau choix d’anonymat. |
| Prix de départ égal à la réserve sans participation | Annulation possible, aucune vente automatique. |
| Prix courant 99 puis 150 | Minimum suivant respectivement 104 puis 158. |
| Deux enchères concurrentes et une dépense simultanée | Un seul meilleur montant immobilisé par annonce, aucun découvert ni double débit. |
| Deux validations concurrentes sur un exemplaire commun | Une seule réussit, suppression intégrale de l’offre concurrente non traitée. |
| Transfert A vers B puis C, tentative de retour vers A | Refus de la transaction entière, y compris si la carte est dans un lot. |
| Offre refusée puis cession ou destruction d’un exemplaire | Maintien après cession, suppression intégrale après destruction. |
| Tâche de clôture rejouée ou serveur redémarré après les deux échéances | Une seule transaction éventuelle et un seul historique de vente. |
| Programmation à 12 h, durée 12 h puis 12 h 01 | Première acceptée, seconde refusée. Vérifier également 29 et 30 minutes. |
| Changement de propriétaire d’un joueur en composition | Identité et apprentissages conservés, placements retirés et compositions invalidées. |
| Deux comptes sur un navigateur | Préférences locales distinctes. Aucun identifiant confidentiel dans les réponses anonymes. |
| 100 gold, réservations de 30 et 40 | Disponible 30. Refuser une dépense de 31. Libérer 30 puis conclure la vente à 40. Résultat acheteur 60 gold et 0 immobilisé, vendeur crédité de 40. |
| Deux offres successivement refusées A puis B | Rejeter une nouvelle soumission de A, même réordonnée ou recréée par modification. |
| Exemplaire verrouillé à 7 matchs puis utilisé et cédé | Le compteur atteint 8 et reste à 8 après la cession. |

## 10. Marché des transferts — navigation

Utiliser « Marché des transferts » dans la navigation principale. Prévoir quatre onglets de consultation sans compteurs et un cinquième onglet « Publier une annonce » dans la même page. Mélanger enchères et échanges dans une même grille, sans sous-onglets. Réserver la recherche et tous les filtres, y compris le type, au marché public. Dans les trois autres onglets de consultation, seuls les tris sont disponibles. Ne jamais y appliquer un filtre mémorisé du marché public.

| Onglet | Contenu |
|---|---|
| Marché | Annonces publiques, y compris les siennes. |
| Mes annonces | Annonces du vendeur, y compris les publications programmées et les décisions en attente. |
| Mes offres | Participations encore consultables, y compris les enchères dépassées et les offres refusées tant que l’annonce reste publique. |
| Favoris | Annonces suivies auxquelles l’utilisateur a encore accès. |

Appliquer les droits de la section 4 dans chaque vue. Une participation refusée ne donne aucun droit d’accès à une annonce devenue privée.

Une diode jaune apparaît sur chaque annonce concernée et sur l’onglet personnel correspondant. Dans « Mes annonces », signaler une offre à traiter ou une décision attendue du vendeur. Dans « Mes offres », signaler une enchère dépassée, une offre d’échange validée ou refusée et l’entrée en décision pour un participant encore habilité. Calculer le signal d’onglet sur l’ensemble pertinent, y compris hors de la portion déjà chargée. Côté vendeur, éteindre après traitement de l’offre ou résolution de la décision. Côté participant, éteindre à la consultation du détail concerné. Une simple apparition dans la grille ne vaut pas consultation. L’onglet reste allumé tant qu’au moins une alerte subsiste. Un événement ultérieur rallume la diode. Ne pas ajouter de marqueur permanent de participation sur les annonces d’autrui.

## 11. Aperçus et accès au détail

Les illustrations sont l’élément principal. Préserver des espaces libres et un format commun à tous les aperçus. Éviter les lignes de métadonnées et les badges redondants.

| Élément | Rendu dans la grille |
|---|---|
| Exemplaire seul | Composant existant de carte avec cosmétiques, UP, MAX et interactions de survol. |
| Lot | Éventail de trois exemplaires au maximum. Indiquer +x uniquement pour les exemplaires non visibles. |
| Enchère | Prix courant ou, avant la première participation, prix de départ. |
| Échange avec souhaits | Petite icône ouvrant une infobulle au survol ou au focus. Prévoir un accès tactile. |
| Temps | Décompte avant ouverture puis bascule automatique vers le temps restant. Aucune accentuation à l’approche du terme. Pendant la décision, utiliser decision_at. |
| Couleur | Fond et légère lueur périphérique bleus pour les enchères, violets pour les échanges, jaunes pour ses propres annonces quel que soit leur type. Préserver le contraste de la diode jaune sur fond jaune, par exemple avec un fin contour sombre. |
| Participation impossible | Griser l’aperçu en cas d’inéligibilité tout en laissant consulter le détail. Distinguer une annonce personnelle d’une annonce inaccessible à la participation pour ancien propriétaire. |
| Favoris | Commande discrète pour les annonces d’autrui, sans total affiché dans la grille. |

Ordonner l’éventail par rareté décroissante, puis à rareté égale par présence des cosmétiques dans l’ordre Full Art, Foil, Prismatique. Pour les combinaisons, comparer successivement ces trois booléens. Stabiliser les égalités. Garder les rendus et animations du composant existant sur les exemplaires visibles.

Exclure de l’aperçu le libellé du type, le pseudonyme, le nombre de favoris, l’atteinte de la réserve, les nombres d’enchères et d’offres reçues ou validées, ainsi que tout indicateur de possession d’une carte souhaitée. Le compteur public de favoris et les informations publiques détaillées restent consultables dans la fiche. Ne pas ajouter de raccourci de participation.

Hors commandes dédiées, un clic sur l’encart, y compris sur une carte, ouvre le détail de l’annonce. Isoler les interactions de favorisation et d’infobulle pour éviter une ouverture involontaire. Dans le détail, permettre d’inspecter chaque exemplaire, y compris les niveaux et progressions exactes de ses techniques. Respecter les restrictions d’identité et de confidentialité. Rendre les informations de type et de propriété accessibles aux lecteurs d’écran sans ajouter de libellé visuel à la grille.

## 12. Recherche et filtres

Créer le filtrage du marché. Aucun mécanisme existant de filtrage dans la collection ou les sélecteurs de cartes joueurs ne doit être présumé. La saisie textuelle sert à sélectionner un modèle précis dans tout le catalogue de cartes joueurs du jeu, même s’il est absent de la collection personnelle ou des annonces. Rechercher ensuite par identifiant de modèle parmi les cartes proposées uniquement. Ne pas étendre cette recherche aux souhaits.

- Filtres cumulables sur le type d’annonce, le joueur, l’équipe, le poste, l’élément, la rareté, l’extension, les cosmétiques Foil, Prismatique et Full Art, les statuts UP et MAX, et la possession actuelle du modèle. Inclure la possibilité de limiter aux modèles absents. Aucune distinction selon une détention passée.
- Prix minimal et maximal pour les enchères sur le prix affiché. Distinguer les contraintes d’annonce et les critères d’exemplaire.
- Pour un lot, un seul exemplaire suffit, mais ce même exemplaire doit satisfaire ensemble la sélection de modèle et tous les critères de carte actifs. Un lot Mark Evans Foil et Axel Blaze Prismatique ne correspond pas à Mark Evans + Prismatique. Évaluer le lot complet, même si la carte recherchée est masquée dans l’éventail.
- Exclure les filtres de réserve atteinte, taille du lot, possession d’un souhait, état programmé ou actif, éligibilité et temps restant.

## 13. Tri, chargement et navigation de retour

Par défaut, présenter les annonces actives par échéance la plus proche puis les programmées. Proposer les deux sens pour le temps restant, le prix courant des enchères et le nombre de cartes proposées. Exclure les tris par date de début, participations et favoris. Le tri par taille de lot reste disponible malgré l’absence de filtre sur cette taille.

Mettre en œuvre un défilement infini avec chargement progressif des données et chargement différé des visuels. Appliquer droits, recherche, filtres et tri côté serveur avant découpage des résultats. Utiliser un ordre stable avec critère de départage unique, dédupliquer par annonce et ignorer les réponses obsolètes après changement de recherche. Éviter de charger les détails d’apprentissage de toutes les cartes pour construire les aperçus.

Au retour d’une fiche, restaurer l’onglet, la sélection, les filtres, le tri et la position de défilement, y compris après plusieurs chargements. Si l’annonce a disparu, retrouver un voisin encore visible. Après avoir quitté le marché, mémoriser filtres et tri dans sessionStorage par compte pour la session du navigateur uniquement. Garder cette durée de vie indépendante de la préférence d’anonymat.

### Recette de l’interface

- Vérifier un échange à un exemplaire, un lot de 16 et une enchère côte à côte. Même gabarit, nombre masqué exact et aucune métadonnée exclue.
- Vérifier le clic sur une carte, la favorisation, le survol des souhaits et la consultation d’une annonce grisée.
- Retrouver un lot grâce à un exemplaire masqué et rejeter le faux positif combinant deux cartes différentes.
- Vérifier les diodes pour des événements hors écran et la disparition des annonces privées après perte d’accès.
- Parcourir plusieurs chargements, ouvrir une fiche, revenir, quitter puis rouvrir le marché. Vérifier la restauration puis l’absence de persistance des filtres après fin de session.

## 14. Consultation d’une annonce

Ouvrir une grande modale centrée qui reprend le flou d’arrière-plan de PlayerCardDetail. Les éléments se placent directement sur ce fond flouté, sans panneau englobant ni aplat coloré. Réserver les fonds et lueurs de type aux aperçus. Examiner les composants cités dans le dépôt pour reprendre leur rendu réel. Préserver le contexte de la grille à la fermeture.

### Enchère — partie gauche

- Reprendre la taille agrandie de la carte dans PlayerCardDetail. Montrer directement le détail de la progression d’apprentissage des techniques, sans clic supplémentaire.
- Répartir autour de la carte le pseudonyme si public, la commande de favorisation avec le nombre de favoris accolé et une icône d’accès aux exemplaires personnels. Sur sa propre annonce, conserver le compteur sans permettre de se favoriser.
- Le survol de l’icône affiche UserCardList dans une infobulle interactive, limitée aux exemplaires du même modèle détenus par le visiteur. À la sortie de l’icône, différer la fermeture de 300 ms. Annuler la fermeture si le pointeur entre dans la liste ou revient sur l’icône. Maintenir la liste pendant son exploration. Gérer aussi le focus et nettoyer le temporisateur à la fermeture.

### Enchère — partie droite

Afficher un seul prix principal, le prix courant ou, en l’absence de participation, le prix de départ. Afficher le décompte de la phase courante sans dates ni heures de début ou de fin. Montrer l’atteinte de la réserve à tous. Réserver sa valeur et le paramétrage du refus automatique au vendeur.

Présenter l’historique sous forme de bulles de discussion, les plus récentes en premier. Afficher montant, heure exacte de participation et pseudonyme uniquement si public. Aligner les bulles personnelles à droite en jaune et celles des autres à gauche, même sous anonymat. Quand le visiteur mène, mettre aussi le prix actuel en jaune. Retirer cet accent du prix dès qu’il est dépassé, en conservant le style de ses bulles passées. Aucune phrase supplémentaire pour annoncer la première place. Aucun champ de discussion.

### Saisie d’une enchère

- Préremplir le montant minimal autorisé de la section 5. Fournir les commandes − et + par pas minimal, sans descendre sous le plancher. Conserver la saisie manuelle libre en entiers. Réutiliser la case d’anonymat de la section 8.
- Lors d’une surenchère distante, recalculer le minimum. Actualiser automatiquement le champ uniquement si le visiteur ne l’a pas modifié. Une modification manuelle ou par bouton reste intacte, même devenue insuffisante.
- Désactiver l’action si le solde disponible est insuffisant, le montant invalide ou la participation interdite. Ne pas afficher la somme manquante. Enchérir directement, sans confirmation. Empêcher les doubles envois. En cas de conflit, actualiser la vue sans jamais soumettre automatiquement un montant supérieur.

## 15. Consultation d’un échange

### Lot et souhaits

Afficher tout le lot dans une grille avec le zoom au survol de Collection. Appliquer le même ordre de rareté et de cosmétiques que dans l’éventail, sans limiter le détail à trois cartes.

Accéder aux souhaits par une icône ouvrant une infobulle. Reprendre le rendu simplifié des cartes des cases de composition de LineupEditor, sans animation ni zoom. Respecter les exigences par modèle. Afficher sous chaque carte sa quantité seulement si elle dépasse un, avec l’indicateur de quantité des manuscrits de l’encart d’apprentissage de PlayerCardDetail. Conserver des lignes distinctes pour les exigences différentes d’un même modèle. Aucune liste textuelle de remplacement.

### Offres reçues

Présenter trois grilles d’aperçus distinctes, empilées sans titres visibles. Tester sur les offres le même éventail de trois cartes maximum avec +x que sur les annonces. Contrôler sa lisibilité aux largeurs prises en charge. Le survol de l’aperçu affiche le détail dans une infobulle. Aucun clic sur l’aperçu d’offre, aucune nouvelle modale de détail. Permettre aussi un accès par focus. Dans cette infobulle interactive, présenter les exemplaires statiques, sans zoom ni animation, et placer les boutons d’action autorisés. Reprendre le maintien au survol et le délai de fermeture de 300 ms de la section 14. Garder les boutons accessibles tant que le pointeur ou le focus reste dans l’infobulle. Aucun comparateur dédié.

| Ordre | État | Couleur | Ouverture initiale |
|---|---|---|---|
| 1 | Validée | Vert atténué | Dépliée |
| 2 | Refusée | Rouge atténué | Repliée |
| 3 | Non traitée | Gris | Repliée |

Prévoir des commandes de dépliage identifiables même une fois les sections repliées. Utiliser des noms accessibles et aria-expanded, sans ajouter de titre visible. Dans chaque grille contenant une offre personnelle, placer celle-ci en tête, la distinguer en jaune et ouvrir cette grille automatiquement à l’affichage initial. Cette exception prime sur le repli par défaut. Ne pas dupliquer les offres. Préserver la distinction d’état.

### Décisions et confirmations

Utiliser des icônes SVG Bootstrap sous les boutons. Associer un billet ou un sac d’argent à l’acceptation, une coche à la validation et une croix au refus. Fournir un nom accessible à chaque action. Éviter les paragraphes explicatifs et tout avertissement supplémentaire sur l’acceptation automatique lors de la validation.

| Action | Confirmation |
|---|---|
| Valider une proposition | Aucune |
| Refuser une proposition | Aucune |
| Accepter manuellement une proposition | Oui, montrer côte à côte ce que le vendeur cède et ce qu’il reçoit. |
| Retirer sa proposition | Oui |
| Annuler une annonce | Oui |

Les acceptations automatiques de la section 6 restent exécutées par le serveur sans intervention. Si une offre est retirée ou change entre l’ouverture et la confirmation, ne jamais accepter une version différente de celle examinée.

## 16. Recette des détails

- Lot de 16 cartes, trois visibles dans l’aperçu avec +13, seize dans le détail. Vérifier le zoom du lot et l’absence de zoom des souhaits. Vérifier les quantités 1 et 2.
- Entrer dans UserCardList 250 ms après la sortie de l’icône puis y rester plus de 300 ms. La liste reste ouverte. Quitter l’icône sans rejoindre la liste et vérifier sa fermeture différée.
- Tester la surenchère distante avant puis après modification du champ. Vérifier la désactivation si le montant est trop faible. Aucun dialogue avant une enchère monétaire.
- Contrôler le prix jaune tant que l’utilisateur mène, les bulles anonymes sans pseudonyme et les alignements après dépassement.
- Vérifier les trois grilles, l’ordre, les états repliés et les confirmations. Vérifier qu’une offre à traiter conserve sa diode après consultation côté vendeur, contrairement à une enchère dépassée côté acheteur.
- Quitter le marché public avec un filtre actif. Vérifier que les vues personnelles conservent leurs tris et leurs résultats indépendamment de ce filtre.

## 17. Publication d’une annonce

### Ouverture et sélection

Dans l’onglet de publication, commencer par deux grands boutons, bleu pour l’enchère et violet pour l’échange. Dévoiler progressivement les paramètres adaptés au choix. Un changement de type vide toute la sélection d’exemplaires. Ne pas soumettre les champs propres au type abandonné. Ne pas afficher d’aperçu de l’annonce finale.

1. PlayerCardSelector présente tous les modèles possédés, y compris ceux dont aucun exemplaire n’est éligible.
2. S’il existe un seul exemplaire possédé, le sélectionner automatiquement s’il est disponible. S’il en existe plusieurs, afficher UserCardList même si un seul est éligible. Un exemplaire unique indisponible doit aussi rester identifiable avec son motif.
3. Griser les exemplaires indisponibles. Afficher un cadenas pour le verrouillage, une horloge ou un chronomètre pour le délai de remise en vente. Au survol de l’horloge, indiquer le temps restant via l’infobulle native du navigateur. Ne pas signaler l’appartenance à une composition.
4. Sélectionner à nouveau un exemplaire choisi le retire. Afficher les exemplaires d’un lot dans une grille reprenant Collection. Montrer le compteur de sélection sur la limite configurée, par exemple 7/16. Au plafond, empêcher tout ajout et conserver le retrait possible. Pour une enchère, exiger un seul exemplaire.
5. Le brouillon ne réserve rien. Contrôler à nouveau la propriété, la disponibilité et les limites lors de la publication effective.

### Paramètres d’enchère

Deux champs numériques obligatoires initialement vides. Ne jamais recopier le prix de départ dans la réserve. Retirer les commandes − et + de ces deux champs uniquement. Les conserver dans la saisie de participation de la section 14.

Afficher « Refuser automatiquement la vente si le prix de réserve n'est pas atteint ». La case reste visible et modifiable même à prix égaux. Appliquer le défaut de la section 5.

### Souhaits d’échange

- Utiliser PlayerCardSelector avec le catalogue complet, sans restriction de possession. Après choix du modèle, ouvrir une petite modale pour les critères et la quantité.
- Reprendre les boutons de Fusion pour les cosmétiques. Masquer Full Art lorsque player_card.can_be_full_art est faux.
- Utiliser BadgeUpgrade.vue et BadgeMax.vue comme visuels des boutons UP et MAX. Permettre de sélectionner les deux conjointement. Reprendre leur superposition dans le coin supérieur droit des cartes concernées, y compris quand les deux badges sont présents. Cliquer sur un badge inactif l’ajoute sans effacer l’autre. Cliquer sur un badge actif désélectionne les deux statuts, sans toucher aux cosmétiques ni à la quantité.
- Initialiser la quantité à 1 avec − et +. Respecter la limite cumulée de la section 6. Un clic sur un souhait existant rouvre son édition. En cas de fusion avec un souhait identique, ne pas compter deux fois la quantité avant modification.
- Pour une annonce publiée encore modifiable, réutiliser cette interface en donnant accès uniquement aux souhaits. Ne pas rendre les autres paramètres éditables.

### Durée, confirmation et brouillon

Choisir la durée au format HH:MM, initialisée au minimum configuré. Gérer explicitement 24:00 comme durée valide en cas de début immédiat si la configuration le permet. La case « Programmer le début » révèle un sélecteur de date et d’heure précises à la minute. Limiter le choix selon la configuration et réduire automatiquement toute durée devenue excessive au maximum admissible. Appliquer les règles de la section 4 côté serveur.

Reprendre « Publier anonymement ». Exiger une confirmation avant publication. Afficher le récapitulatif des dates et heures d’ouverture et de fin uniquement à cette étape. En cas de succès, effacer le brouillon et ouvrir « Mes annonces ». Conserver les données saisies si la confirmation est refermée ou si la publication échoue.

Ajouter un bouton de réinitialisation intégrale du formulaire et de son brouillon. Conserver le brouillon de publication en sessionStorage par compte après une sortie accidentelle. À la restauration, réévaluer les disponibilités et les dates. Ne jamais publier automatiquement.

## 18. Faire et modifier une offre d’échange

### Dans le détail de l’annonce

- Garder à gauche le lot du vendeur, ses souhaits accessibles par infobulle et le bouton « Faire une offre ». Son activation remplace uniquement la partie droite de la modale par l’éditeur. Le bouton de gauche devient « Annuler l'offre ». Aucun changement de page.
- Pendant la saisie, ce bouton abandonne les changements locaux et rétablit la consultation. Le retrait d’une offre déjà enregistrée reste une action distincte avec confirmation. Aucun brouillon de proposition, même temporaire en session. Une annulation de saisie n’envoie rien au serveur.
- Dans la partie droite, reprendre le parcours de sélection d’exemplaires de la section 17, avec les adaptations ci-dessous. Ne pas afficher les paramètres de publication d’une annonce.

### Sélection et contrôles

1. Utiliser PlayerCardSelector puis UserCardList selon le nombre d’exemplaires possédés. Garder la grille, le compteur, le retrait par nouvelle sélection et les limites de 1 à 16. Refuser les cartes verrouillées. Une interdiction temporaire de remise en vente ne bloque pas une proposition.
2. Montrer les exemplaires déjà possédés par le vendeur comme indisponibles avec une icône d’interdiction et l’infobulle « Cet exemplaire ne peut pas être proposé dans cet échange. » Ne pas exposer l’identité du vendeur ni son historique. Vérifier également l’autre sens du transfert.
3. Ne signaler ni les engagements dans d’autres offres non traitées ni les correspondances aux souhaits. Ne pas ordonner la sélection en fonction de ces souhaits.
4. Si l’ensemble des identifiants correspond à une offre antérieurement refusée du même auteur sur cette annonce, désactiver la soumission et indiquer le motif au survol ou au focus du conteneur. Effectuer aussi le contrôle serveur à la création et à la modification. Ne pas exposer les identifiants internes des autres participants.

### Envoi et modification

Confirmer l’envoi en présentant côte à côte les lots cédé et reçu. Après succès, revenir au détail de la même annonce. Sa fermeture retrouve la liste avec le tri, les filtres et le défilement précédents.

Pour modifier une offre PENDING, rouvrir le même éditeur avec ses exemplaires présélectionnés et la case « Publier anonymement » visible et modifiable. L’enregistrement reste désactivé tant que l’ensemble des user_card_id reste inchangé. Un changement de visibilité peut accompagner le changement de composition. Conserver l’identité de l’offre et actualiser updated_at.

Si l’offre est validée, refusée, acceptée ou autrement rendue non modifiable pendant la saisie, fermer immédiatement l’éditeur, invalider une éventuelle confirmation et expliquer le changement dans une modale. Revenir au détail si les droits subsistent, sinon à la liste. Une réponse réseau tardive ne doit pas rétablir l’ancien état. Donner priorité à cette modale sur la simple notification de fermeture.

## 19. Actualisation et liste stable

Viser une actualisation quasi instantanée avec le mécanisme adapté à l’architecture du dépôt. Diffuser les changements validés uniquement aux destinataires autorisés. À la reconnexion, resynchroniser les données depuis le serveur et ignorer les doublons ou versions périmées.

- **Détail.** Actualiser prix, historique, statut de réserve, meilleure enchère, nouvelles dates, soldes disponible et immobilisé, propositions et changements d’état, retraits, souhaits et passages en décision. Préserver une saisie personnalisée selon la section 14. Le nombre de favoris n’a pas à être diffusé en direct. Actualiser le bouton après l’action personnelle.
- **Décomptes.** Calculer localement le temps restant à partir des dates serveur et d’une référence de temps synchronisée. Recalculer au retour au premier plan et à toute prolongation. Ne pas envoyer un événement par seconde. Seul le serveur décide de la validité d’une action et de la clôture.
- **Grille.** Actualiser les données visibles des annonces présentes sans déplacer leurs encarts. À l’ajout ou à la disparition d’annonces, proposer une indication discrète pour rafraîchir la liste. Différer les insertions, retraits et réordonnancements jusqu’à cette actualisation. Neutraliser les actions devenues invalides. Si les droits disparaissent, purger immédiatement les données interdites en conservant si nécessaire un emplacement neutre. Ne jamais rouvrir une fiche supprimée.
- **Détail devenu indisponible.** Fermer la modale, restaurer le contexte de navigation et notifier discrètement l’utilisateur. Éviter les notifications en double pour une même fermeture. Si seul l’accès public cesse et que le participant reste habilité, actualiser la fiche en place.

## 20. Diodes, notifications et reconnexion

Mémoriser localement par compte, dans localStorage, la consultation des alertes côté participant. Séparer chaque événement par annonce, participation et changement d’état ou de meilleure enchère. Un simple booléen permanent par annonce masquerait les dépassements ultérieurs. Les actions attendues du vendeur sont déterminées par l’état serveur.

Au retour en ligne ou à la reconnexion, récupérer les états pertinents encore accessibles indépendamment de la pagination, puis comparer aux consultations mémorisées. Un dépassement survenu hors connexion doit rallumer la diode si l’utilisateur est encore dépassé et l’annonce consultable. Ne pas considérer la synchronisation comme une lecture. Une consultation sur un appareil ne vaut pas lecture sur un autre.

### Diffusion dans l’application

Créer un composant léger inspiré de ConfirmationDialog.vue. Les notifications éphémères doivent pouvoir apparaître sur toute page du module, y compris Collection et l’éditeur de compositions. Les réserver aux utilisateurs concernés. Une notification informative ne demande aucune confirmation. Ne pas ajouter de notifications système du navigateur.

| Événement | Diode sur l’annonce et l’onglet accessibles | Avis éphémère en ligne | Récapitulatif en cas d’absence |
|---|---|---|---|
| Offre reçue | Oui | Oui | Non |
| Enchère dépassée | Oui | Oui | Non |
| Offre validée ou refusée | Oui | Oui | Non |
| Délai de décision déclenché | Oui | Oui | Non |
| Enchère remportée ou vente réalisée | Non | Oui | Oui, pour chacun selon son rôle |
| Échange réalisé | Non | Oui | Oui, pour les deux parties |
| Vente non réalisée | Non | Oui | Oui |
| Annulation de l’annonce par le vendeur | Non | Oui | Voir section 22 |
| Retrait par l’offrant ou suppression automatique d’une offre | Non | Non | Non |

Une diode ne rétablit jamais un droit perdu. Si une offre refusée ou une annonce n’est plus consultable, ne pas créer de lien mort. La diode du bouton du marché à l’accueil reste allumée tant qu’une alerte du marché est active ou qu’un récapitulatif non consulté attend l’utilisateur.

### Récapitulatif temporaire

Enregistrer les résultats concernés dans market_notification avec l’opération métier et avant le nettoyage de l’annonce. Attribuer une identité stable à chaque notification par événement et destinataire pour éviter les doublons. Conserver un contenu minimal permettant d’identifier la nature du résultat, le ou les modèles et les montants pertinents sans dépendre des lignes supprimées. Respecter l’anonymat. Ne pas fournir d’historique personnel permanent.

Pour éviter les pertes lors d’une déconnexion, conserver l’avis jusqu’à confirmation de sa présentation en ligne ou dans le récapitulatif. Une simple connexion ou réception réseau ne vaut pas présentation. Supprimer les avis acquittés. À la première ouverture du marché, regrouper les avis restants dans un récapitulatif unique, puis acquitter uniquement les identifiants présentés. Ne pas ouvrir ce récapitulatif à l’accueil. Les avis non consultés expirent sept jours après created_at. Les exclure dès expiration puis les purger, indépendamment des connexions. Une synchronisation sur un autre appareil ne doit pas rejouer un avis déjà acquitté.

### Événements successifs

Lorsqu’un événement terminal entraîne une série de refus automatiques, ne pas multiplier les avis redondants pour un même destinataire. Une offre supprimée par retrait ou indisponibilité reste silencieuse. Les notifications ne doivent jamais retarder la libération des cartes ou des golds. Ne diffuser aucun événement de transaction annulée en base.

## 21. Recette complémentaire

- Vérifier le cas de cinq exemplaires dont un disponible, le retrait à la limite du lot et la distinction entre verrouillage et délai. Le délai seul ne bloque jamais une proposition en réponse à un échange.
- Vérifier le changement de type, les deux prix vides, la réserve indépendante et le refus automatique modifiable à prix égaux.
- Tester la sélection conjointe UP et MAX, le masquage de Full Art, la modification et la fusion de souhaits identiques.
- Tester la programmation réduisant le maximum, la confirmation abandonnée, le brouillon périmé et le retour à « Mes annonces » après succès.
- Vérifier la lisibilité des éventails et de l’infobulle pour des offres de 1, 3 et 16 cartes, puis l’ouverture automatique de la section personnelle. Distinguer clic sur une annonce et survol d’une proposition.
- Simuler un dépassement hors connexion, une consultation, puis un second dépassement après nouvelle participation. Tester également une offre reçue par le vendeur pendant son absence.
- Fin prévue à 18 h 00. Une enchère acceptée à 17 h 59 min 40 s reporte la fin à 18 h 00 min 40 s. Une autre à 18 h 00 min 25 s la reporte à 18 h 01 min 25 s. Refuser une tentative exactement à la nouvelle échéance. Vérifier qu’aucun ancien traitement ne clôture avant celle-ci et qu’un montant invalide ne la déplace pas.
- Tester les deux badges successivement, puis cliquer l’un des deux actifs. Les deux disparaissent sans changer les autres paramètres. Une offre ne correspondant à aucun souhait reste recevable.
- Tester l’éditeur à droite, l’abandon sans retrait, une modification avec changement d’anonymat, le blocage de la sélection inchangée et une validation concurrente. Vérifier la modale explicative.
- Survoler une offre, rejoindre ses boutons en moins de 300 ms et agir. Vérifier le rendu statique et les droits des différents participants.
- Simuler un ajout et une suppression pendant le défilement. La liste reste stable jusqu’au rafraîchissement. Une fiche ouverte devenue interdite se ferme immédiatement.
- Vérifier les avis sur une autre page, l’absence de doublon après reconnexion, un résultat hors ligne dont l’annonce a disparu, l’acquittement après affichage et l’expiration à sept jours. Vérifier la confidentialité entre deux comptes.

## 22. Conventions de mise en œuvre

Les choix suivants explicitent les cas limites retenus pour cette version. Les distinguer des valeurs configurées et les couvrir par les tests.

- La remise à 60 secondes peut se répéter sans plafond supplémentaire. Les bornes de 24 h et 26 h s’entendent hors prolongations. Le délai de décision se calcule sur la durée effective prolongée.
- Le sélecteur d’offre reprend celui de publication, avec les différences d’éligibilité de la section 18. Un changement d’anonymat seul ne suffit pas à enregistrer une modification sans changement d’exemplaires.
- Pour une annulation volontaire de l’annonce, retenir l’avis éphémère pour les participants concernés en ligne, sans enregistrement pour les absents. Aucune notification spécifique pour les offres supprimées automatiquement.
