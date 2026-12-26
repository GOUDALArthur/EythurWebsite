# Navigation Boutique de l’accueil

## Fonctionnement

Le bouton de `Home.vue` mène à `/inazuma/boosters`. Le libellé Boutique apparaît à gauche, en jaune, gras et majuscules comme les interfaces existantes. À droite, trois images au maximum se superposent légèrement ; leur opacité est respectivement de 65 %, 45 % et 25 %, du premier plan vers l’arrière-plan. Le texte et les images forment un ensemble centré, séparé par un espacement adaptatif, sans zone vide réservée aux images absentes.

Les boosters proviennent du service existant `fetchBoosters`. Seuls ceux dont le groupe porte `isOnHome = true` sont retenus. Les URL d’images sont résolues avec `getImageUrl`, puis dédupliquées : plusieurs niveaux ou familles partageant la même URL ne produisent qu’un visuel.

Un mélange Fisher–Yates rend l’ordre des images aléatoire, quel que soit leur nombre. Les trois premières images au maximum sont ensuite retenues sans répétition. La sélection et l’ordre sont établis au montage de la page et restent stables jusqu’au prochain montage.

Sans image éligible, pendant le chargement ou en cas d’erreur réseau, le bouton Boutique est masqué. Une erreur de chargement est journalisée dans la console. Les images sont décoratives pour les technologies d’assistance ; le bouton garde Boutique comme nom accessible et dispose d’un indicateur de focus clavier.

## Organisation technique

La modification est localisée dans `frontend/src/modules/inazuma-tcg/views/Home.vue` : état réactif des URL, chargement au montage, sélection et styles scoped. Le composant partagé `NavigationButton` conserve son comportement de navigation et ses dimensions. Les dimensions des visuels et du texte s’adaptent à l’espace du bouton.

L’API actuelle `/api/inazuma/boosters` ne retourne que les groupes `isDisplayed = true`. La sélection d’accueil porte donc sur les groupes visibles de la boutique qui sont aussi marqués `isOnHome`. Aucune modification du contrat API ou de la base de données n’est nécessaire.

## Validation

- Compiler le frontend avec `npm run build` (vérification TypeScript et compilation Vite).
- Vérifier avec un, deux et trois visuels distincts : libellé à gauche, images à droite et opacité progressive.
- Vérifier que plusieurs boosters partageant une URL ne donnent qu’une image.
- Avec plus de trois images distinctes, vérifier le maximum de trois, sans doublon ; remonter la page pour renouveler le tirage.
- Sans groupe éligible, vérifier l’absence du bouton Boutique.
- Vérifier au clavier la navigation vers `/inazuma/boosters` et le focus visible.

La validation visuelle avec les données réelles nécessite une application et un backend démarrés.
