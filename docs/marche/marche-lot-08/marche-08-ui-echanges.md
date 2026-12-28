# Marché des transferts · Lot 08 · Offres et décisions d’échange

**But** — Depuis la fiche d’un échange, permettre à un joueur de composer, modifier et retirer son offre. Le vendeur peut valider, refuser ou accepter une proposition. Démontrer le transfert atomique des deux lots et les décisions après échéance avec plusieurs comptes. Conserver la navigation du marché et les actions vendeur déjà livrées.

## 1. Référence et limites

Lire les AGENTS.md applicables, docs/marche/marche-suivi.md, marche-architecture.md, le cahier des charges marche-ide.md (§§4, 6–8, 10–13, 15–19, 21–22 et les diodes du §20), les contrats du 04, A04, la reprise 05, les livraisons 06 et la recette 07. Vérifier les signatures locales. Les comportements validés du cahier des charges font référence.

La revue externe confirme les parcours du 07 et lève A06 pour les trois scénarios initialement demandés. Noter dans le suivi « 07 validé avec réserve A07 ». Lever cette réserve séparément après les preuves du §2. Conserver les pièces originales et le journal.

- Relever HEAD, état de travail, modifications et non-suivis. Sauvegarder localement hors dépôt les fichiers concernés avant édition. Préserver les travaux antérieurs et le dist. Aucun reset, nettoyage global, commit ou déploiement.
- Réutiliser les services locaux et le banc Chrome → Ktor → PostgreSQL jetable du 07. Vérifier la destination, le port, le répertoire et l’identité du cluster avant écriture. Comptes et données synthétiques exclusivement. Aucun accès Supabase ou Auth distant, changement de schéma ou modification des migrations historiques.
- Reprendre le chemin Node 24.22.1 et les commandes PowerShell indiqués dans la révision 07 de marche-architecture.md. Vérifier process.execPath, process.version et registerHooks. Régler PATH et MARKET_NODE_BIN pour la session courante, processus enfants compris.
- Rejouer la référence. Le dernier passage du 07 comprend 95 JVM dont deux parcours Chrome intégrés, 53 Node et trois parcours Chrome simulés. A06 compte trois cas séparés. Les rapports du 07 comportent une lacune d’export CSV décrite au §8.
- Le 08 raccorde l’interface au moteur du 04. Réutiliser le store, les lectures et la gestion des commandes. Vérifier avant toute extension une éventuelle insuffisance du contrat. Réserver au 09 le transport des événements, les avis et les récapitulatifs. Préparer les points de relecture, sans nouveau flux, boucle de requêtes fréquentes ou faux événements de production. Ne pas commencer le 09.

## 2. A07 · Éviter la réapparition d’une commande déjà confirmée

Avant toute modification, exécuter depuis la racine avec Node 24, puis conserver les résultats avant et après.

```sh
node --test docs/marche/marche-lot-07/diagnostic-a06.mjs
node --test docs/marche/marche-lot-08/diagnostic-a07.mjs
```

**Observation de revue.** A06 passe en stockage normal, plein ou interdit dès le départ. A07 donne deux succès et un échec. La session enregistre la commande, puis la lecture du stockage échoue pendant l’accusé positif du serveur. À la réouverture de la fiche dans le même document, la lecture est de nouveau possible et le client propose de reprendre la commande déjà confirmée. Le diagnostic simule le stockage et le réseau autour du véritable marketMutation.ts. Il démontre une incohérence d’interface, sans prouver une seconde écriture ou un second débit.

Dans marketMutation.ts, readStoredIntent transforme notamment une exception de lecture en undefined. removeMatchingIntent peut en déduire à tort que la suppression a réussi. consumeIntent ne garde alors aucune trace empêchant la réapparition et pruneRuntime peut supprimer la protection au démontage.

1. Distinguer une lecture impossible d’une absence vérifiée. Après succès ou refus certain, empêcher la réapparition de l’opération traitée malgré un échec de lecture, de suppression ou de vérification. Vérifier compte, périmètre et operationId avant tout retrait. Ne pas supprimer une intention plus récente. Retenter le nettoyage lorsque le stockage redevient lisible. Garder la mémoire bornée et justifier sa durée de vie.
2. Préserver la reprise explicite d’une issue réellement inconnue avec même clé, chemin et corps. Aucun rejeu automatique. Ne pas présenter une panne de relecture consécutive à un succès comme une invitation à recommencer. Documenter les limites en cas de rechargement complet pendant une indisponibilité persistante.
3. Porter les tests dans la suite durable. Contrôler une réponse positive, un refus certain, une perte réseau, un identifiant remplacé, la fermeture puis réouverture et A → B → A. Vérifier une commande d’échange après raccordement. Conserver les assertions A06 et R3. Ne pas modifier le diagnostic initial pour obtenir un succès.

## 3. Fiche d’échange et présentation des offres

Partir du bloc échange de MarketAdDetailModal.vue, de son slot trade-offers, de MarketSeller.vue, MarketWishesTooltip.vue, MarketCardThumb.vue et des composants de cartes de l’application. Conserver le fond flouté, le décompte, l’anonymat du vendeur, la favorisation, le retour et la position des grilles du 05. Préserver les enchères du 07.

**À gauche.** Montrer tout le lot du vendeur de 1 à 16 cartes, en grille avec le zoom de Collection. Utiliser le tri de l’éventail, rareté décroissante puis Full Art, Foil, Prismatique et les départages existants. Garder l’infobulle des souhaits accessible par icône. Cartes de souhaits statiques, sans zoom ni animation, quantité sous la carte uniquement au-delà de 1. Conserver les actions vendeur du 06 et le bouton de proposition des autres joueurs selon leurs droits.

**À droite.** Remplacer la liste provisoire par trois grilles distinctes empilées, sans titre visible. N’afficher que des sections pertinentes. Laisser une commande de dépliage accessible même quand la section est repliée. Respecter les rôles clavier, aria-expanded, les libellés accessibles et les contrastes.

| Ordre | Offre | Couleur | Ouverture initiale |
|---|---|---|---|
| 1 | VALIDATED | Vert atténué | Dépliée |
| 2 | REJECTED | Rouge atténué | Repliée |
| 3 | PENDING | Gris | Repliée |

Dans chaque section, placer toutes les offres personnelles en tête, même en cas de plusieurs refus du même auteur. Les distinguer en jaune en gardant leur état identifiable. Ouvrir automatiquement une section qui contient une offre personnelle à l’affichage initial. Préserver les choix manuels de repli lors d’une simple relecture. Garder un ordre stable, ne dupliquer aucune offre lors d’une transition. Aucune section ACCEPTED persistante après règlement.

- Un aperçu d’offre reprend l’éventail de trois cartes au plus, avec +x uniquement pour les exemplaires masqués. Un lot de 16 donne +13. Ne pas multiplier les textes, compteurs ou encarts. Aucun clic sur l’aperçu ne doit ouvrir une fiche ou une modale d’offre.
- Au survol ou au focus, ouvrir une infobulle interactive avec le lot complet en cartes statiques, quantité et pseudonyme selon les règles de confidentialité. Ne pas confondre deux exemplaires distincts. Aucune animation, aucun zoom, aucun comparateur. Garder l’infobulle ouverte pendant son exploration. Fermer 300 ms après la sortie, annuler la fermeture au retour du pointeur ou du focus. Prévoir un accès tactile explicite aux commandes sans transformer l’aperçu en lien.
- Placer les actions autorisées dans l’infobulle. Reprendre les SVG Bootstrap, billet ou sac d’argent pour accepter, coche pour valider, croix pour refuser. Titres courts et noms accessibles. Aucun long avertissement sur l’acceptation automatique. Séparer clairement modification et retrait. Un clic sur une action ne déclenche pas l’élément sous-jacent.
- Positionner l’infobulle à l’intérieur de la zone visible et permettre son défilement pour 16 cartes. Préserver le focus entre icône, contenu, actions et éventuelle confirmation. Échap ferme d’abord la couche au premier plan. Nettoyer temporisateurs, données privées et réponses tardives au changement de compte, de fiche ou à la fermeture.

## 4. Composer et modifier une proposition

**Parcours.** Le bouton « Faire une offre » à gauche remplace seulement le côté droit par l’éditeur et devient « Annuler l'offre ». L’abandon de la saisie remet la consultation en place sans écriture serveur. Le retrait d’une offre enregistrée est une autre commande. Ne persister aucun brouillon de proposition, même temporairement dans sessionStorage. Le brouillon de publication du 06 reste indépendant. Si la fiche est fermée, revenir à la grille antérieure avec filtres, tri et défilement.

**Sélection.** Réutiliser le parcours PlayerCardSelector → UserCardList, les états privés, la grille et le compteur de sélection du 06. Factoriser prudemment les éléments communs, sans importer les paramètres d’une annonce.

1. Présenter tous les modèles possédés. Pour un unique exemplaire, le choisir directement seulement s’il est disponible. Pour plusieurs exemplaires, ouvrir la liste même si un seul est disponible. Montrer les indisponibilités. Éviter tout ajout automatique avant la vérification d’éligibilité.
2. De 1 à la limite du serveur actuellement fixée à 16. Identifiants user_card_id distincts, plusieurs exemplaires d’un même modèle permis. Retrait au second clic, compteur, blocage des ajouts au plafond et retrait toujours possible. Garder les identifiants en chaînes décimales exactes.
3. Exclure les cartes verrouillées. Une carte en délai de remise en vente reste utilisable en réponse à un échange. Ne pas appliquer à la proposition les restrictions réservées à la publication. Ne pas révéler l’appartenance à des compositions ou à d’autres offres non traitées.
4. Si le vendeur a déjà possédé l’exemplaire, l’afficher indisponible avec une icône d’interdiction et l’infobulle « Cet exemplaire ne peut pas être proposé dans cet échange. » Contrôler l’autre sens du transfert. Une seule incompatibilité bloque le lot entier sans dévoiler d’identité ni d’historique.
5. Les souhaits sont indicatifs. Ne pas tester leur correspondance, restreindre ou ordonner la sélection en fonction d’eux. Vérifier l’égalité avec chaque ensemble antérieurement refusé pour cet auteur et cette annonce. Un ordre, un anonymat ou une caractéristique différents ne modifient pas l’ensemble. Si identique, désactiver l’envoi et rendre le motif disponible au survol ou au focus du conteneur.

**Création et édition.** Une seule offre PENDING ou VALIDATED par auteur et annonce. La création est possible après retrait ou refus si les autres règles l’autorisent. Un retrait ne vaut pas refus. Pour modifier PENDING, présélectionner les exemplaires exacts par userCardId de l’offre personnelle et reprendre myAnonymous, même false. La case « Publier anonymement » reste modifiable. Utiliser la préférence commune par compte pour une nouvelle offre. Seul un choix explicite la modifie. Si l’ensemble des exemplaires reste identique, interdire l’enregistrement même après modification de la visibilité. Conserver l’identité de l’offre et sa date de création.

**Confirmation.** Reprendre ConfirmationDialog.vue, largeur adaptée si nécessaire. Pour l’envoi initial, la modification et l’acceptation manuelle, montrer les deux lots complets, cédé et reçu, du point de vue du joueur connecté. Les afficher côte à côte sur bureau et de manière lisible à 375 px. Aucun changement de lot entre aperçu et envoi sans nouvelle confirmation. Après une création ou une édition réussie, retrouver la même fiche actualisée, avec l’offre personnelle identifiable.

**Concurrence.** Dès qu’une relecture signale que l’offre éditée n’est plus modifiable, fermer l’éditeur et toute confirmation périmée. Afficher une modale explicative inspirée de ConfirmationDialog.vue, puis retrouver la fiche si elle reste accessible ou la grille sinon. Cette information prime sur l’avis générique de fermeture. Distinguer la perte du droit d’édition d’un simple changement de version sans perte de ce droit. Dans ce dernier cas, revérifier la sélection et demander une nouvelle confirmation si nécessaire. Ne jamais accepter une offre différente de celle examinée. Les suppressions automatiques hors édition restent silencieuses.

## 5. Contrats et commandes

Contrôler TradeRoutes.kt, TradeService.kt, TradeDetail.kt, MarketCards.kt, MarketCommands.kt, MarketHttp.kt, le client HTTP et les types du dépôt avant implémentation. Base serveur /api/inazuma/market. Le client existant ajoute déjà /api. Dans le tableau, T désigne trades/{id} et O désigne trades/{id}/offers/{offer}. Le sujet vient de la session.

| Route | Corps ou retour attendu |
|---|---|
| GET T | version, phase, dates, lots, souhaits, droits, offres avec id, version, état, dates et autorisations. |
| GET inventory | Exemplaires privés et plafond lot. |
| POST T/selection | Corps limité à cards. Vérification sans mutation ni operationId. Retour version, compatible, previouslyRejected et unavailable par identifiant de l’utilisateur. |
| POST operations | {} pour obtenir une clé de commande et sa durée de validité. |
| POST T/offers | operationId, version, cards, anonymous. |
| POST O/edit | operationId, version, offerVersion, cards, anonymous. Préserver A04 côté serveur si anonymous est omis. |
| POST O/withdraw, O/validate, O/reject ou O/accept | operationId, version, offerVersion. Aucun lot fourni par le client pour une décision. |
| POST T/wishes et T/cancel | Conserver les commandes vendeur, les contrôles de version et l’annulation confirmée du 06. |

- Garder les identifiants et versions en chaînes, les booléens en JSON natif. Aucun userId envoyé pour désigner l’acteur. Ne jamais utiliser un identifiant de modèle ou un rang visuel comme identifiant d’exemplaire. Les userCardId de l’offre sont réservés au seul auteur pour la préselection lorsque canEdit est vrai. Ne pas élargir les projections publiques pour faciliter l’interface.
- La route selection est bornée à un lot non vide. Pour plusieurs exemplaires, contrôler les indisponibilités par groupes dans la limite admise et limiter les lectures aux candidats utiles. Les booléens previouslyRejected des groupes de candidats ne qualifient jamais la sélection finale. Vérifier séparément l’ensemble exact choisi. Ni un appel par carte ni l’envoi de tout l’inventaire en une fois. Mesurer les appels et leur volume à l’ouverture, au choix d’un modèle très possédé puis à la modification.
- Séparer l’état « contrôle en cours » du refus. Dédupliquer les requêtes équivalentes. Invalider les réponses anciennes selon compte, annonce, version et sélection. Un lot vide ne déclenche pas selection. Ne pas envoyer tant que le contrôle exact du lot n’est pas à jour. Le serveur vérifie de nouveau tous les droits dans la transaction.
- **Point critique du passage 07 → 08.** Dans marketMutation.ts, validPathForScope autorise actuellement seulement cancel et wishes pour un échange. mutationKindFor identifie les actions par suffixe. MarketSeller.vue et invalidateAfterMutation considèrent actuellement /reject comme terminal pour l’annonce. Le refus d’une offre d’échange ne clôture généralement pas l’annonce. Distinguer explicitement type, action et cible, y compris pour un accusé tardif. Un refus individuel ou un retrait impose une relecture des droits. Ne jamais purger la fiche entière sur le seul suffixe /reject. Tester aussi le cas où le dernier retrait ou refus entraîne réellement la clôture.
- Partager un contrôle de concurrence cohérent pour toutes les actions d’une même annonce. Empêcher validation et acceptation concurrentes par double clic. Une seule commande en vol ou à résoudre sur le périmètre concerné. N’autoriser que les routes prévues et des identifiants valides. Une intention en attente ne doit pas faire apparaître des boutons de rejeu sur chaque offre. Expliquer précisément l’action et l’offre concernées.
- Figer compte, annonce, action, version, offre, offerVersion, lots et anonymat au moment pertinent. Contrôler à nouveau après l’obtention de la clé. Sur 409 ou perte de droit, relire et ne jamais renvoyer en remplaçant silencieusement les versions. Un rejeu explicite d’une issue incertaine réutilise la même clé et le même corps. Une commande déjà confirmée et émise reste distincte d’un brouillon. Ne garder que le strict nécessaire à la reprise et supprimer les données devenues inutiles.
- Succès des mutations par {"ok":true}. Relire les projections autorisées, les disponibilités utiles, les alertes et les listes personnelles, notamment Mes offres déjà chargé. Conserver les placements et l’indicateur de renouvellement propres à chaque onglet. Un échec de relecture n’annule pas une commande réussie. Ne pas afficher deux avis pour le même résultat. Préserver les diodes vendeur après simple lecture d’une offre à traiter et la consultation des transitions côté participant.
- Traiter le changement de compte, la reconnexion, les échéances et les invalidations du 05. Les essais multi-sessions doivent déclencher et tracer les relectures explicites nécessaires avant le lot 09. Vérifier le retour depuis une grille publique filtrée, une grille personnelle et un favori. Ne pas perdre de droits par simple sortie de la grille publique.

## 6. Décisions et échéances

| Action | Acteur et conditions | Confirmation et résultat |
|---|---|---|
| Valider | Vendeur, canValidate, PENDING | Directe. Verrouiller tout le lot proposé. Plusieurs validations possibles. |
| Refuser | Vendeur, canReject, PENDING ou VALIDATED | Directe. Refus définitif, libération des verrous de cette offre, maintien de l’offre refusée tant que la fiche est accessible. |
| Accepter | Vendeur, canAccept, PENDING ou VALIDATED | Confirmation des deux lots. Transfert immédiat et atomique. Traiter les autres offres actives et rafraîchir les projections. |
| Retirer | Auteur, canWithdraw, PENDING ou VALIDATED | Confirmation obligatoire. Suppression physique définitive, libération des ressources de l’offre uniquement. |
| Annuler l’annonce | Vendeur, canCancel | Conserver la confirmation du 06 et le délai vendeur, y compris sur une annonce programmée ou en décision. |

En programmation, consultation publique et favorisation possibles. Aucune proposition. À l’ouverture, se fier aux droits fournis et interdire l’auto-participation. En décision, interdire les nouvelles offres, l’édition des lots et des souhaits. Ne pas appliquer la prolongation de dernière minute des enchères. Dès le décompte à zéro, suspendre les actions devenues incertaines et relire le serveur.

| Nombre d’offres validées | À end_at après refus de toutes les PENDING | Pendant la décision | À decision_at |
|---|---|---|---|
| 0 | Clôture sans transaction | Clôture immédiate sans transaction | Aucune transaction |
| 1 | Acceptation automatique | Attendre le choix du vendeur ou l’échéance | Acceptation automatique de la seule offre restante |
| 2 ou plus | Ouvrir la décision | Laisser le vendeur arbitrer | Refuser toutes les offres restantes |

Le passage de deux à une pendant la décision n’entraîne **aucune acceptation immédiate**. Conserver uniquement l’accès du vendeur et des auteurs encore validés. Une offre retirée ou refusée peut rendre la fiche inaccessible à son auteur. Ne pas confondre cette perte d’accès avec la fermeture de l’annonce pour les autres acteurs.

Réutiliser les moteurs des lots 02 et 04. Vérifier les verrous, suppressions des offres non traitées intersectées, refus conservés, délais et transferts par assertions en base. Les souhaits ne conditionnent jamais l’échange. Un changement de propriétaire d’un exemplaire refusé ne révèle pas son nouveau propriétaire. La destruction physique de cet exemplaire supprime l’offre concernée. Préserver les apprentissages et les matches joués, détacher les placements, invalider les compositions affectées, réinitialiser favoris et dates selon le §7. Contrôler les délais des deux côtés et l’absence de vente historisée ou de mouvement de golds lors d’un échange.

## 7. Recette obligatoire

Chaque scénario doit renvoyer à des assertions vérifiables. Utiliser une horloge contrôlée pour les bornes, des contextes isolés et des données reconnaissables. Conserver les échecs intermédiaires et les limites sans confondre essais intégrés et simulations.

| Cas | Contrôle discriminant |
|---|---|
| A07 | Reproduire 2/3 avant, viser 3/3 après. Tester erreur transitoire de lecture, échec de suppression, clé plus récente, refus certain, réponse inconnue et changement de compte. Préserver A06. |
| X01 | Lots vendeur de 1, 3 et 16, ordre, zoom, souhaits statiques quantités 1 et 2, annonce personnelle, programmée et active. Contrôler les dialogues et boutons selon les droits. |
| X02 | Trois sections dans le bon ordre et état initial, plusieurs refus personnels, offre personnelle en tête et jaune, repli manuel conservé. Aucune duplication après transition. |
| X03 | Éventails 1, 3 et 16 avec +13. Survol puis entrée à 250 ms, maintien plus de 300 ms, sortie, clavier, tactile et défilement. Aucun clic ouvrant une fiche d’offre. Tester les boutons près des bords de l’écran. |
| X04 | Ouverture à droite, abandon sans POST métier, fermeture et retour à la bonne ancre après trois pages filtrées. Aucun brouillon après réouverture ou rechargement. Conserver celui de publication. |
| X05 | Exemplaire unique libre, verrouillé, sous délai seul, cinq dont un seul éligible. Plafond, retrait, id exact supérieur à 2^53 si pris en charge, modèles en double et refus des ids dupliqués. Vérifier un modèle possédé en plus de 16 exemplaires. |
| X06 | Ancien propriétaire dans chacun des deux sens, une seule carte incompatible dans 16, motif générique, anonymat des données brutes. Vérifier qu’une offre sans correspondance aux souhaits reste recevable. |
| X07 | Création avec confirmation puis édition PENDING. Permutation, anonymat seul et changement cosmétique seuls refusés. Remplacement d’une carte et changement d’anonymat acceptés. Même id, createdAt conservé, updatedAt actualisé. A04 préservé. |
| X08 | Plusieurs ensembles refusés du même auteur. Rejeter leur reproduction réordonnée à la création et à l’édition. Vérifier un retrait suivi d’une nouvelle offre et l’indépendance d’un autre auteur. |
| X09 | Plusieurs offres PENDING partageant un exemplaire. Validation sans confirmation puis contrôle des verrous et suppressions concurrentes intégrales. Refus direct d’une offre validée sans fermer l’annonce active. Aucun rétablissement des offres supprimées. |
| X10 | Retrait abandonné puis confirmé d’une PENDING et d’une VALIDATED. Tester le refus individuel après démontage du composant. Vérifier le maintien de la fiche du vendeur, la purge si nécessaire chez l’auteur et les délais. |
| X11 | Acceptation directe PENDING puis VALIDATED sur deux annonces. Comparer les lots montrés et transférés. Propriété, verrous, délais des deux côtés, compositions, favoris, apprentissages, autres offres et refus d’un retour du même exemplaire. |
| X12 | Faire valider, refuser ou accepter pendant l’édition et pendant la confirmation. Tester le retrait concurrent avant acceptation, une réponse retardée et la priorité de la modale. Ne jamais accepter une offre modifiée. |
| X13 | À end_at, tester zéro, une et plusieurs validées avec PENDING restantes. Relecture tardive, aucune prolongation, visibilité en décision. Comparer absence d’offre conservée et présence d’offres refusées pour le délai vendeur. |
| X14 | En décision, passer de trois à deux puis une. Aucune vente ou cession immédiate. Acceptation à decision_at si une reste, refus de toutes si plusieurs. Tester aussi zéro avant l’échéance, annulation et perte d’accès immédiate. |
| X15 | Double clic, clé en attente, version obsolète, concurrence entre actions opposées, perte d’accusé après écriture réelle, rejeu identique, panne de lecture après succès, compte A → B → A. Vérifier l’unicité des effets et l’absence de fuite. |
| X16 | Diodes des deux rôles, Mes offres déjà chargé, favoris et listes stables. Rejouer les suites 04–07, notamment A04, D1–D5, R1–R4, A06, U01–U16, les sélecteurs partagés, les compilations Kotlin et TypeScript et le build Vue. |

**Parcours intégrés minimaux.** Avec Chrome, Ktor et PostgreSQL jetable, utiliser des sessions distinctes vendeur et offrant pour une création, édition, validation puis acceptation depuis l’interface. Vérifier le transfert réel des deux lots. Sur une deuxième annonce, utiliser au moins deux offrants, dont un troisième compte pilotable en HTTP réel. Faire entrer l’annonce en décision, retirer ou refuser une offre, vérifier l’attente avec une validée et l’acceptation à la dernière échéance. Contrôler les droits de chacun et les effets SQL. Couvrir les autres branches en tests HTTP et simulations ciblées. Distinguer l’authentification synthétique, les référentiels simulés, les actions UI et les relectures déclenchées. Ne pas modifier artificiellement les soldes, propriétaires ou états pour simuler l’issue d’une commande testée.

Inspecter le rendu réel à 1440 × 900 et 375 × 812, y compris après défilement. Tester aussi la largeur intermédiaire si la disposition change. Vérifier les débordements horizontaux et les commandes aux bords, le focus et la lisibilité des deux lots complets. Contrôler la fiche d’enchère du 07 à 375 px, dont les captures K01 à K04 montrent un bord droit très serré. Corriger tout débordement reproduit, sans refonte.

## 8. Attendus en sortie

Placer les documents du lot sous docs/marche/marche-lot-08/ et conserver les deux documents transverses à leur emplacement habituel. Garder les livraisons précédentes.

| Fichier | Contenu à fournir |
|---|---|
| marche-08-synthese.md | Verdict proposé, levée ou maintien d’A07, périmètre, décisions et limites. |
| marche-08-recette.md | Référence, A07 avant et après, matrice X01–X16 reliée aux tests, commandes et versions, intégration, simulations, appels et volumes mesurés, contrôles SQL, incidents et nettoyage. |
| marche-08-tests.csv | Une ligne par test avec passage, catégorie, suite, nom, durée, unité et statut. Inclure Node et diagnostics, les échecs intermédiaires et les ignorés. Nommer verified le dernier passage complet. |
| marche-suivi.md | Historique préservé, état distinct du 07, d’A07 et du 08, prochaine action. |
| marche-architecture.md | Routes, projections publiques et privées, états de l’éditeur, versions, gestion des intentions, droits, changements de phase, relectures et préparation du 09. |
| marche-08-sources.zip | Sources complètes touchées, références nécessaires, tests, données synthétiques, inventaire et diff depuis le départ incluant ajouts non suivis et suppressions. Joindre les deux documents transverses, les XML et les journaux expurgés. |
| marche-08-visuels.zip | PNG bureau et mobile avec index, dimensions, rôle, phase, cas et services. Inclure les trois grilles, offres personnelles, infobulle de 16 cartes et actions, création, édition, incompatibilité, confirmation des deux lots, conflit, décision et retour après échange. |

**Contrôle d’export.** Dans le CSV du 07, les suites Node et les diagnostics sont absents malgré les journaux fournis. Produire des résultats structurés exploitables et des traces UTF-8 sans conversion destructive. Avant livraison, relire le CSV, comparer chaque catégorie et passage aux rapports sources, contrôler les accents, les unités et les doublons. Ne pas compter deux fois Chrome intégré à une suite JVM. Garder les diagnostics externes séparés des tests durables. Un résultat ignoré doit rester identifié et expliqué.

Contrôler l’intégrité des deux archives et leurs chemins relatifs portables. Exclure secrets, jetons, données réelles, dépendances, caches, bases et builds. Arrêter les services de test et indiquer les limites de nettoyage. Inscrire « À relire » si les preuves sont complètes ou « Partiel » avec le motif exact. Lister les sept chemins et s’arrêter à la restitution du lot 08.
