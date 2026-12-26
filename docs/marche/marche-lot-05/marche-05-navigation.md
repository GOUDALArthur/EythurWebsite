# Lot 05 · Navigation et consultation du marché

Un utilisateur authentifié doit pouvoir trouver une carte, parcourir plusieurs pages d’annonces, consulter une fiche, la suivre et retrouver sa place. L’interface utilise les données des deux moteurs. La priorité visuelle va aux cartes. Les règles de visibilité s’appliquent à chaque requête.

## 1. Reprise et limites

Lire les AGENTS.md applicables, le [suivi](../marche-suivi.md), le [cahier des charges](../marche-ide.md) §§4, 7 à 13, 19 et 20, l’[architecture](../marche-architecture.md) §§4 à 6 et les recettes [03](../marche-lot-03/marche-03-recette.md) et [04](../marche-lot-04/marche-04-recette.md). Consulter les §§14 et 15 pour les points communs du détail. Vérifier les signatures locales et les usages graphiques de Home, InazumaLayout, Collection, PlayerCardDetail, Fusion et PlayerCardSelector avant de concevoir les écrans. Les choix métier du cahier des charges font référence.

Relever l’état de travail initial, modifications et fichiers non suivis inclus. Conserver les changements antérieurs. Utiliser uniquement des comptes synthétiques, des services locaux et PostgreSQL jetable selon la procédure existante. Contrôler les destinations de connexion avant tout démarrage. Aucun accès distant, aucune modification des migrations historiques, aucun commit ni déploiement. Garder la sortie du build hors du dist existant.

Le lot 05 livre les listes, favoris, tris, recherche, diodes de consultation, décomptes, navigation et retour. Le formulaire de publication appartient au 06, les interactions détaillées et décisions aux 07 et 08, le flux SSE, les avis et les récapitulatifs au 09. Préparer les points de raccordement sans créer de fausse participation, de notification factice ni d’opération métier provisoire.

## 2. Contrôle préalable du lot 04

Les sources et le relevé transmis confirment les corrections R1 à R3 du lot 03. Le passage final nommé `verified` contient 79 succès serveur sur sept suites. Le passage nommé `final` est antérieur et contient un échec de fixture corrigé. Les neuf tests Node sont distincts. Rejouer une référence locale avec les tests PostgreSQL actifs, rapport XML et décomptes avant les changements.

### A04 · Préserver le choix d’anonymat lors d’une édition

Dans la révision reçue, TradeRoutes.kt lignes 51 à 61 utilise `body.flag("anonymous")` pour la création et l’édition. MarketHttp.kt donne la valeur false en cas d’absence. TradeService.kt lignes 188 à 193 écrit cette valeur lors d’un changement de lot. Un client qui omet ce champ lors d’une édition peut donc rendre une offre anonyme identifiable. T04 teste le changement explicite et T14 ne teste pas cette omission.

1. Reproduire sur la route HTTP réelle avec une offre PENDING anonyme, un pseudonyme synthétique disponible et un remplacement par un autre exemplaire. Omettre anonymous. Lire le résultat comme auteur et comme tiers. Relever le comportement avant correction.
2. À la création, conserver le défaut identifié. À l’édition, distinguer absence, true et false. Si le champ manque, conserver la valeur persistée lue sous verrou. Un changement explicite reste possible avec un changement d’exemplaires. Rejeter null et les types invalides. Garder le refus de l’édition limitée à l’anonymat ou à l’ordre des cartes.
3. Distinguer dans l’empreinte de l’édition le choix implicite de conserver et le choix explicite de publier identifié. Vérifier le rejeu avant toute relecture de l’offre, y compris si celle-ci a disparu. Conserver les empreintes des opérations non concernées. Documenter la compatibilité des clés encore valides.
4. Tester omission sur offre anonyme puis identifiée, bascules explicites dans les deux sens, refus d’un changement de visibilité seul, clé identique, clé divergente, id et created_at conservés, versions et updated_at. Inspecter le JSON public et la résolution de noms. Consigner ce correctif séparément et actualiser le contrat de l’édition.

Après vérification, distinguer la validation du lot 04 et le statut du lot 05. Poursuivre les travaux indépendants si une preuve manque, en signalant précisément la limite.

## 3. Navigation générale

Ajouter dans la navigation principale « Marché des transferts » et une route fille authentifiée. Réutiliser la structure et les composants visuels de l’application. Gérer l’état par compte avec Pinia selon les conventions existantes. Afficher les golds disponibles suivis du montant immobilisé entre parenthèses, avec formatage exact. Ne jamais arrondir un bigint par conversion en Number.

| Onglet | Contenu et commandes |
|---|---|
| Marché | Annonces publiques programmées et actives, y compris les siennes. Recherche, filtres et tris. |
| Mes annonces | Annonces du vendeur, décisions comprises. Tris seuls. |
| Mes offres | Annonces accessibles auxquelles l’utilisateur participe ou a participé, y compris mises dépassées et propositions refusées encore visibles. Tris seuls. |
| Favoris | Annonces suivies et encore accessibles. Tris seuls. |
| Publier une annonce | Réserver la place et le raccordement au lot 06. Dans cette étape intermédiaire, garder l’entrée visible et désactivée si le formulaire n’existe pas. |

Aucun compteur sur les onglets, aucun sous-onglet par type. Une annonce n’apparaît qu’une fois dans une liste, même après plusieurs mises ou refus du même auteur. Un retrait physique seul ne constitue plus une participation. Éviter les écrans vides inexpliqués. Distinguer chargement, erreur récupérable, absence de résultat et fin du défilement. Rendre les commandes au clavier et au tactile. Tester les largeurs réellement prises en charge.

## 4. Contrat serveur

### 4.1. Droits, lectures et favoris

Raccorder les opérations sous le préfixe authentifié `/api/inazuma/market`. Déduire l’acteur du JWT. Réutiliser MarketHttp, les horloges, MarketDeadlines, les règles de phase des deux moteurs et les détails existants. Lister les routes et leurs requêtes, réponses, conflits et droits dans la recette.

- Fournir les listes par onglet, le catalogue de modèles et référentiels nécessaires, les états d’alerte des onglets et de l’accueil hors pagination, les soldes et l’ajout/retrait privé de favori. Réutiliser les données déjà disponibles lorsqu’elles couvrent le besoin.
- À la fin de la phase publique, exclure l’annonce du Marché, même pour les participants. Dans les vues personnelles, une décision reste visible pour le vendeur et le meilleur enchérisseur, ou pour le vendeur et les seuls auteurs encore validés. Un favori, une ancienne mise ou une offre refusée ne confère aucun accès. Recontrôler après attente, lors d’un retour, sur chaque page et sur toute relecture ciblée. Un traitement d’échéance en retard ne doit exposer aucune phase périmée. Préserver la continuité d’accès des participants autorisés selon R3. Ne pas déclencher une transaction de réveil par annonce de la grille.
- Retourner des résumés dédiés avec heure serveur, id et version, type, dates pertinentes, indicateurs personnels et droits, favori, trois représentations de cartes au plus, taille totale et prix affiché ou souhaits utiles. Charger les caractéristiques nécessaires aux visuels. Aucune progression détaillée dans les pages. Ne pas appeler les services de détail en boucle. Regrouper les accès SQL et les contrôles d’antériorité. Préserver les chaînes décimales pour les bigint.
- Exclure les identifiants de comptes et d’exemplaires de tiers, historiques, montants de réserve et réglages privés des résumés, curseurs, erreurs et journaux client. Aucune identité ni pseudo dans l’aperçu. Conserver les réponses personnelles sous cache privé sans stockage partagé. Une annonce inaccessible et une annonce inconnue donnent la même réponse au tiers lors d’un accès direct.
- Utiliser favorite_ad. Permettre de suivre une annonce d’autrui programmée, active ou en décision accessible. Interdire ses propres annonces. Exprimer l’état cible, ajouter ou retirer de manière idempotente et compatible avec la clé d’opération. Rejouer une demande après perte de réponse sans inverser le résultat. Éviter les conflits avec une clôture et respecter l’ordre des verrous. Le favori n’invalide pas une confirmation de vente ou d’offre par changement de version métier. Seul l’utilisateur voit son état personnel. Le compteur agrégé reste au détail, sans obligation de mise à jour en temps réel.
- Conserver en base un favori devenu inaccessible jusqu’à la suppression de l’annonce. Le masquer dans tous les résultats du compte dès perte d’accès. Une clôture supprime les favoris par cascade. Une réponse tardive ne doit pas ressusciter une annonce.

### 4.2. Recherche et filtres publics

La saisie choisit un modèle précis dans le catalogue complet, même absent des annonces ou de la collection. Vérifier le comportement du dépôt pour les modèles sans rareté. Distinguer les variantes homonymes. Chercher par identifiant de modèle dans les cartes annoncées. Les souhaits et les lots offerts en réponse n’entrent jamais dans la recherche.

Filtres cumulables de la page Marché uniquement, avec réinitialisation accessible. Ne présumer aucun moteur de filtrage préexistant.

| Niveau | Critères |
|---|---|
| Annonce | Type, prix minimum et maximum inclusifs du prix affiché de l’enchère, soit current_price ou à défaut starting_price. |
| Même exemplaire annoncé | Modèle sélectionné, joueur, équipe, poste principal ou secondaire, élément, rareté, extension, Foil, Prismatique, Full Art, UP, MAX, modèle possédé ou absent de la collection actuelle. |

Pour un lot, un exemplaire unique doit satisfaire simultanément tous les critères actifs de carte. Utiliser un EXISTS corrélé à to_sell ou une requête équivalente. Considérer tout le lot, y compris ses cartes masquées. Ne pas mélanger deux cartes pour satisfaire deux critères. Éviter les doublons dus aux équipes et postes. La possession porte sur le modèle aujourd’hui, indépendamment de la règle de non-réacquisition d’un exemplaire.

Conventions proposées pour ce lot si le dépôt ne les précise pas davantage. Une borne de prix active limite les résultats aux enchères dotées d’un prix. En mode Échange seul, désactiver les bornes et ne pas les transmettre. Signaler un minimum supérieur au maximum. Pour une sélection multiple d’une même catégorie descriptive, accepter l’une des valeurs choisies. Cumuler entre catégories et exiger chaque caractéristique cochée. MAX implique UP pour un exemplaire réel. Les souhaits conservent leurs badges indépendants.

Exclure les filtres de réserve atteinte, taille du lot, possession d’un souhait, état programmé ou actif, éligibilité et temps restant. Dans les autres onglets, ne jamais transmettre ni appliquer les filtres publics, même mémorisés.

### 4.3. Tri, pagination et retour

1. Trier par défaut les annonces actives par fin la plus proche puis les programmées par début. Utiliser decision_at pour les décisions dans les vues privées. Pour ces vues, regrouper par défaut les décisions et les actives selon leur prochaine échéance avant les programmées. Proposer les deux sens pour le temps restant, le prix affiché et le nombre d’exemplaires. Pour le tri par prix, conserver les échanges sans prix en dernier dans les deux sens. Aucun tri par popularité, date de début ou participation. Utiliser un identifiant unique pour départager les égalités.
2. Appliquer droits, critères et tri côté serveur avant découpage. Suivre la stratégie de l’architecture, avec un instantané temporaire des clés ordonnées lié au compte, à l’onglet et à la requête normalisée. Conserver l’ordre du parcours. Les droits, les données affichées et les actions restent vivants. Le curseur doit être opaque et inexploitable par un autre compte. Borner durée, mémoire et nettoyage. Ne pas conserver une transaction ou une connexion SQL entre deux pages. Prévoir la reconstruction à partir de l’ancre en cas d’expiration ou de redémarrage.
3. Défilement infini avec chargement progressif des données et différé des visuels. Dédupliquer par annonce et empêcher deux chargements concurrents du même segment. Une page entièrement invalidée ne doit pas bloquer l’accès aux suivantes. Ignorer les réponses obsolètes après changement de tri, filtre, onglet ou compte.
4. Préserver en mémoire les pages, l’onglet, la sélection, les filtres, le tri, la carte d’ancrage, son décalage et ses voisins. Au retour du détail, restaurer le défilement et le focus, y compris après plusieurs pages. Si l’ancre a disparu, retrouver un voisin existant. Réserver la place des images pour éviter les sauts.
5. Conserver les filtres publics et le tri de chaque onglet dans sessionStorage par compte pour la session du navigateur. Les lectures de diodes suivent le §6. Purger les données privées en mémoire et annuler les requêtes en cours à la déconnexion ou au changement de compte.

## 5. Rendu de la grille

La grille est la première surface à valider visuellement. Examiner les cartes de Collection et les survols existants. Partir de leurs proportions et de la mise en page de l’application. Garder des espaces libres et un gabarit commun, avec une place stable pour le prix ou l’icône, le temps et les commandes discrètes. Éviter les conteneurs superposés qui rétrécissent les cartes.

| Situation | Rendu attendu |
|---|---|
| Enchère d’autrui | Fond bleu et légère lueur périphérique bleue. Prix courant ou à défaut prix de départ. |
| Échange d’autrui | Fond violet et légère lueur violette. Icône discrète uniquement en présence de souhaits. |
| Annonce personnelle | Fond et légère lueur jaunes, quel que soit le type. Diode distincte sur ce fond, par exemple par un fin contour sombre. |
| Exemplaire seul | Carte existante, cosmétiques et badges, survol comme dans Collection. Même place pour une enchère et un échange unitaire. |
| Lot | Éventail jusqu’à trois cartes. Afficher +x seulement si des cartes restent masquées. Pour 16 cartes, afficher +13. |
| Participation impossible par antériorité | Griser l’aperçu en conservant la consultation et les commandes autorisées. Évaluer tout le lot. Une annonce personnelle garde sa couleur. |
| Actions | Favori discret pour autrui, infobulle des souhaits au survol, au focus et au tactile. Isoler ces commandes de l’ouverture du détail. |

Ordonner l’éventail par rareté décroissante, puis comparer successivement la présence de Full Art, Foil et Prismatique. Stabiliser les égalités, gérer les raretés manquantes et vérifier le rendu réel des combinaisons. Ne pas tronquer les badges, la lueur ou le survol aux bords de la grille.

**À exclure de l’aperçu** — libellé visible du type, pseudonyme, total des favoris, état de la réserve, nombre de mises ou d’offres, nombre de validations, possession d’un souhait, marqueur permanent de participation et raccourci de mise ou de proposition. Fournir aux lecteurs d’écran le type et le caractère personnel. Ne pas griser mécaniquement toutes les annonces dont canBid ou canOffer est faux. Une phase programmée, une mise en tête et une incompatibilité de détention ont des sens différents.

Calculer localement le décompte depuis serverTime et une horloge monotone. Afficher le temps avant ouverture, puis avant fin ou avant décision. Resynchroniser lors d’une borne, d’un retour au premier plan ou d’une reconnexion. Aucun appel serveur par seconde. Aucune emphase de dernière minute. Le serveur arbitre les phases.

**Consultation pendant le lot 05.** Le clic sur l’encart ou la carte, ainsi que l’activation clavier, ouvre un véritable détail en lecture seule depuis le GET typé existant. Réutiliser une grande modale centrée sur arrière-plan flouté comme PlayerCardDetail, sans panneau englobant coloré. Montrer les cartes réellement proposées, leurs caractéristiques et techniques, le prix ou les souhaits, la phase, les informations publiques autorisées et le favori avec compteur. Permettre d’inspecter les cartes masquées de l’éventail. Préserver la confidentialité de l’anonymat. Utiliser une structure réutilisable par 07 et 08. Les bulles d’enchères, les grilles d’arbitrage, les éditeurs et les décisions interactives restent aux lots spécialisés.

## 6. Diodes et actualisation

- Dans « Mes annonces », le serveur détermine les actions encore attendues du vendeur, notamment une PENDING ou une décision. La consultation seule n’éteint rien. Après traitement, conserver le signal si une autre action reste nécessaire.
- Dans « Mes offres », signaler l’enchère dépassée, la validation ou le refus d’une offre et l’entrée en décision accessible. Marquer comme lus les seuls événements effectivement consultés au rendu réussi de la fiche. Une apparition dans la grille, un préchargement, une synchronisation, un échec ou une fiche déjà interdite ne valent pas lecture. Un événement arrivé entre le chargement et le rendu reste signalé s’il ne figurait pas dans la réponse affichée.
- Utiliser localStorage par compte et appareil pour les marqueurs participant. Prévoir des clés stables par annonce, participation et changement pertinent. Une nouvelle mise personnelle ensuite dépassée doit rallumer la diode. Une simple révision de carte, de souhaits ou de favori ne doit pas recréer une alerte déjà lue. Ne pas exposer d’identifiant de compte tiers. Ne pas confondre version technique de l’annonce et identité d’événement.
- Agréger les diodes de chaque onglet sur tout le périmètre autorisé, même hors page. Sur le bouton de l’accueil, inclure également la présence d’avis privés non présentés et non expirés. Une consultation de l’accueil n’acquitte aucun avis. Garder la présentation et l’acquittement du récapitulatif pour le lot 09.
- Actualiser à l’ouverture, après action, aux bornes, à la reconnexion, au retour au premier plan et sur rafraîchissement. Préparer une fonction réutilisable par le lot 09. Après détection d’un changement, mettre à jour les éléments visibles en place, différer les insertions et réordonnancements jusqu’à un rafraîchissement demandé. Pour une perte d’accès, purger immédiatement les données concernées, y compris les caches, neutraliser l’emplacement si nécessaire et fermer la fiche une seule fois. Si l’utilisateur conserve ses droits, maintenir le détail ouvert et l’actualiser. Une ancienne réponse ne doit jamais réouvrir une fiche ou rétablir des droits perdus.

## 7. Recette et preuves

Utiliser des données synthétiques variées et des comptes distincts. Couvrir les droits et agrégations avec les vrais services, PostgreSQL local et des tests HTTP authentifiés. Automatiser les interactions navigateur avec les outils disponibles dans le projet. Si des réponses sont simulées, les rapprocher des JSON réels des tests HTTP et distinguer ces preuves d’un parcours intégré. Contrôler visuellement les captures et corriger les défauts constatés.

| ID | Résultat à démontrer |
|---|---|
| N01 | Accueil, route, cinq onglets, solde exact au-delà de la précision JS et états vide, chargement, erreur et reprise. Session absente et changement de compte sur le même navigateur. |
| N02 | Matrice des quatre listes avant ouverture, à l’ouverture, en décision et à la suppression, pour vendeur, tiers, dépassé, meilleur enchérisseur, auteur refusé, retiré et encore validé. Plusieurs participations donnent une seule entrée. |
| N03 | Favori sur annonce programmée, active et en décision accessible. Auto-favori rejeté. Rejeu, retrait répété, concurrence avec clôture, favori masqué après perte de droits et supprimé par cascade. Aucune perturbation d’une commande versionnée. |
| N04 | Catalogue complet, modèle absent de la collection, sans annonce ou sans rareté, variantes homonymes. Un souhait seul ne produit aucun résultat. Recherche et filtres publics sans incidence sur les autres onglets. |
| N05 | Trouver la seizième carte d’un lot. Rejeter le faux positif où le modèle choisi est Foil et une autre carte est Prismatique. Vérifier les combinaisons de caractéristiques, les deux postes, les équipes, la possession actuelle et les doublons. |
| N06 | Prix de départ puis prix courant, bornes inclusives, bornes invalides, incompatibilité avec le type, grands prix exacts. Tris dans les deux sens, égalités stables et échanges sans prix en dernier. |
| N07 | Plusieurs pages, modifications de prix et d’ordre en cours de parcours, ajout, suppression, page entièrement invalidée, expiration de l’instantané, curseur d’un autre compte et requêtes tardives. Aucun doublon, accès périmé ou saut injustifié. |
| N08 | Retour après au moins trois chargements et après disparition de l’ancre. Retrouver la position, le focus et le voisin. Quitter et revenir, rouvrir dans une nouvelle session et changer de compte. Vérifier la portée des deux stockages. |
| N09 | Enchère, échange unitaire et lots de 2, 3, 4 et 16. Vérifier l’ordre des visuels, +1 et +13, badges, dimensions, couleurs, lueurs, diode sur jaune, lisibilité et absence de métadonnées exclues. |
| N10 | Clic sur carte, annonce grisée, favori et souhaits indépendants. Détail en lecture seule alimenté par l’API, fond flouté, cartes masquées consultables. Clavier, tactile, focus restauré et absence de survol coupé. |
| N11 | Horloge contrôlée aux deux bornes, prolongation d’enchère, décision privée des deux types, retour au premier plan. Garder le détail d’un ayant droit et fermer celui d’un tiers. Inspecter le JSON, les caches et le DOM après perte d’accès. |
| N12 | Alerte vendeur hors page avec deux actions successives. Consultation sans extinction. Participant dépassé hors connexion, lecture puis nouveau dépassement. Validation puis refus. Une évolution de carte sans nouvel événement ne rallume rien. |
| N13 | Diode de l’accueil avec avis seul puis à expiration, absence d’acquittement prématuré, lecture locale sur deux appareils et séparation entre deux comptes. Aucune alerte provenant d’une annonce interdite. |
| N14 | Jeu de volume représentatif. Mesurer premier chargement, page suivante, recherche cumulée, tri et alertes hors page. Fournir volumes, plans SQL utiles, nombre de requêtes, taille des réponses, temps, limites de stockage des instantanés et images chargées. Écarter les lectures par annonce et les fuites après navigation. |
| N15 | Rejouer les suites serveur, PostgreSQL et Node, la compilation Kotlin, vue-tsc, Vite et les parcours navigateur existants. Contrôler les statuts des tests, les avertissements pertinents, les erreurs console et les régressions hors marché. |

## 8. Attendus en sortie

Préparer les sept pièces suivantes en conservant les chemins du projet. Les cinq premières peuvent également être reprises dans l’archive des sources. Ne pas inclure de secrets, de comptes réels, de dépendances, de builds ou de caches.

| Fichier | Contenu à remettre |
|---|---|
| marche-05-synthese.md | Verdict proposé, périmètre réalisé, correction A04, décisions, performances, écarts et limites encore ouvertes. |
| marche-05-recette.md | Référence, A04 avant et après correction, N01 à N15 reliés aux tests et captures, commandes, versions, résultats réels, simulations et limites. Contrats HTTP, état client, paramètres et intégrations à reprendre. |
| marche-05-tests.csv | Une ligne par test avec passage, suite, nom, durée et statut. Identifier le dernier passage complet par verified. Distinguer les tests serveur, Node et navigateur, les ignorés et les échecs intermédiaires. |
| marche-suivi.md | Ligne et journal actualisés sans écraser les travaux antérieurs. Statuts distincts des lots 04 et 05, prochaine action. |
| marche-architecture.md | Dernière version, actualisée selon les décisions prises. Séparer les anciennes propositions des contrats effectivement livrés, notamment l’accusé minimal des mutations. |
| marche-05-sources.zip | Chemins relatifs, sources Kotlin, Vue, TypeScript, styles, tests, données synthétiques, configuration expurgée et correctif A04. Inclure inventaire, diff depuis l’état initial, suppressions et références indispensables à la revue. |
| marche-05-visuels.zip | Captures PNG du rendu réel avec données synthétiques et index indiquant écran, dimensions, état et scénario. Signaler toute simulation. |

Pour les visuels, fournir au minimum la grille mixte avec éventail +13 et une annonce personnelle, la recherche et les filtres ouverts, les trois onglets personnels dont une diode, les souhaits affichés, une annonce grisée, une fiche de chaque type et la grille à la plus petite largeur prise en charge. Plusieurs cas peuvent partager une capture. Utiliser les composants et ressources du dépôt. Aucune maquette de substitution.

Contrôler le diff, les fichiers non suivis, l’intégrité des archives et le nettoyage du cluster jetable. Indiquer « À relire » si les preuves sont complètes ou « Partiel » avec le motif exact et la reprise. Ne pas commencer le lot 06.
