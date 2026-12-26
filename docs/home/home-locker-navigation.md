# Navigation Vestiaire de l’accueil

## Fonctionnement

Le bouton vers `/inazuma/collection/me` affiche « Vestiaire » en jaune à gauche et les trois dernières cartes joueurs distinctes obtenues à droite. Les cartes complètes utilisent les mêmes composants que la collection : `PlayerCardBasic` et `PlayerCardFullArt`. Leur survol individuel est désactivé ; le clic reste celui du bouton.

Les cartes sont classées par date d’obtention décroissante, puis par identifiant d’exemplaire décroissant pour départager les dates identiques. La déduplication porte sur l’identifiant de carte : une nouvelle acquisition d’une carte déjà possédée actualise sa place dans cet aperçu. La plus récente est au premier plan. Les opacités sont de 65 %, 45 % et 25 %, comme pour Boutique. Aucun tirage aléatoire n’est appliqué au vestiaire.

Avec moins de trois cartes distinctes, seuls les visuels disponibles apparaissent. Le bouton reste accessible avec son libellé seul si la collection est vide, la session indisponible ou le chargement en échec. Les visuels sont décoratifs pour les technologies d’assistance.

## Organisation technique

- `PlayerCardRepository.getRecentCardsForUser` filtre les exemplaires de l’utilisateur, trie les acquisitions et conserve les trois premiers identifiants de cartes distincts.
- `PlayerCardService.getRecentCardsForUser` construit les DTO existants avec leurs équipes.
- `GET /api/inazuma/players/cards/users/{userId}/recent` vérifie l’identité via `requireUserUuid` et retourne au maximum trois `PlayerCardDTO`.
- `playerCardService.ts` expose `fetchRecentUserCards`, consommé au montage par `Home.vue`. Les référentiels nécessaires aux composants de cartes continuent d’être chargés par `loadStores`.
- Les styles scoped de Home réutilisent la superposition de Boutique et la même largeur de visuel (`clamp(3rem, 10vw, 12rem)`). Une grille place le libellé et les cartes dans la même cellule pour permettre leur chevauchement sans réduire les cartes. Le texte reste à gauche, au-dessus des cartes, avec une ombre sombre pour sa lisibilité ; les cartes sont alignées à droite.

## Validation

Compilation frontend : `npm run build`. Compilation backend : `gradlew.bat :inazuma-tcg:compileKotlin`.

À vérifier dans l’application avec des données réelles : trois cartes distinctes, acquisitions répétées d’une même carte, dates identiques, collection vide, cartes classiques et full art, navigation au clic et au clavier. Le rendu visuel n’a pas été vérifié dans un navigateur.
