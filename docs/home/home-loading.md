# Chargement de l’accueil

Le contenu de `Home.vue` reste absent du DOM jusqu’à la fin des requêtes de boosters, des cartes récentes et des référentiels. `loadStores` retourne désormais une promesse et attend la résolution de tous ses chargements, même lorsqu’un chargement échoue.

Une fois les données reçues, la page précharge les images des boosters sélectionnés, les illustrations des cartes et leurs icônes d’élément. `Image.decode()` attend le téléchargement et le décodage avant de rendre les boutons visibles ensemble via `isHomeContentLoaded`.

Les URL sont dédupliquées pour éviter les préchargements répétés. Les erreurs sont journalisées et n’empêchent pas la sortie de l’état de chargement : une ressource indisponible ne bloque donc pas définitivement l’accueil. Les boutons suivent leurs comportements existants en l’absence de données.

Validation : compilation TypeScript et Vite avec `npm run build`. Le comportement visuel sur un réseau lent reste à vérifier dans le navigateur.
