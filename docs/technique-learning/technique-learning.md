# Apprentissage d’une technique

## Parcours utilisateur

Dans la collection, ouvrir le détail d’une carte joueur, sélectionner un exemplaire possédé, puis choisir une technique du joueur ou de la carte. Le panneau affiche les manuscrits de cette technique dont le stock est positif.

Cliquer sur un manuscrit ouvre une modale aux couleurs de la collection qui présente le manuscrit et le numéro d’exemplaire. La touche Échap ferme aussi la modale. Annuler laisse l’inventaire et la maîtrise intacts. Confirmer consomme un exemplaire du manuscrit sélectionné. Pendant la requête, les boutons de consommation sont désactivés. Après succès, le panneau et la liste des exemplaires reflètent la maîtrise enregistrée, et le manuscrit disparaît du panneau lorsque son stock atteint zéro. Un refus du serveur s’affiche dans le panneau.

| État initial | Effet d’un manuscrit |
| --- | --- |
| Technique inconnue | Débloque le niveau 1 avec une progression de 0. |
| Niveau 1 | Ajoute un point. Le manuscrit qui atteint `stepOne` débloque immédiatement le niveau 2 et remet la progression à 0. |
| Niveau 2 | Ajoute un point. Le manuscrit qui atteint `stepTwo` débloque immédiatement le niveau 3 et remet la progression à 0. |
| Niveau 3 | Affiche la maîtrise maximale et bloque toute consommation. |

Chaque utilisation coûte un manuscrit et des jetons d’entraînement, y compris le premier apprentissage et les points intermédiaires. Le panneau et la confirmation affichent le tarif et le solde disponible. La confirmation est désactivée si le solde affiché est insuffisant et le serveur vérifie à nouveau le solde lors du débit.

## Tarifs en jetons

Le fichier `backend-root/inazuma-tcg/src/main/resources/technique-learning.conf` définit le coût de base et les quatre coefficients. Le serveur calcule le tarif à partir du `mastery_id` de la technique et arrondit le produit à l’entier supérieur. Tous les manuscrits d’une même technique ont donc le même tarif.

| `mastery_id` | Coefficient | Coût actuel |
| --- | --- | --- |
| 1 | 1 (coût de base) | 2 jetons |
| 2 | 2 | 4 jetons |
| 3 | 3 | 6 jetons |
| 4 | 4 | 8 jetons |
| 5 | 5 | 10 jetons |

La liste des exemplaires et le panneau des manuscrits affichent le niveau de maîtrise et les rectangles de progression. Les rectangles correspondant aux points acquis sont dorés. Au changement de niveau, les rectangles affichent le nouveau seuil et repartent vides. Le niveau 3 s’affiche sans rectangles. Dans la liste des techniques, les noms des techniques apprises sont dorés et ceux des techniques encore inconnues sont gris.

## Contrat et persistance

- `PlayerCardDetail.vue` gère la confirmation et applique à l’exemplaire la maîtrise retournée par `userCardService.ts`. Les lectures du panneau sont rattachées à la sélection qui les a déclenchées.
- Le catalogue des techniques expose le tarif calculé dans `learningTokenCost`. Le panneau charge le solde depuis les données utilisateur.
- `PUT /api/inazuma/users/{userId}/cards/players/{userCardId}/technique-learnings/{techniqueCardId}` reçoit l’identifiant de l’exemplaire joueur et celui du manuscrit. La route vérifie l’identité de l’utilisateur. Elle répond avec le statut 200, la maîtrise dans `techniqueLearnt` et le solde actualisé dans `newTokenBalance`. Les identifiants de carte invalides donnent un statut 400 et les refus métier, dont le solde insuffisant, un statut 409.
- `UserCardService` verrouille la ligne du compte avant de lire le solde, puis vérifie l’exemplaire, la technique, la maîtrise et le stock. Le débit de `user_data.token`, la décrémentation de `inventory_technique.quantity_held` et l’écriture de `technique_learnt` participent à la même transaction. Le total historique `quantity_obtained` reste intact.
- Une requête acceptée représente une consommation. Après une coupure réseau au moment de la confirmation, rouvrir le détail avant de reconfirmer afin de vérifier le résultat de la première requête.

## Vérification

La compilation Kotlin du module et le build Vue avec vérification TypeScript ont réussi. Les scénarios suivants restent à rejouer avec une session authentifiée et une base PostgreSQL.

1. Annuler la confirmation, puis confirmer. Vérifier que seule la confirmation débite le stock et débloque le niveau 1.
2. Avec `stepOne = 3`, utiliser trois manuscrits supplémentaires et vérifier les états 1/1, 1/2, puis 2/0 (niveau/progression). Refaire le parcours avec `stepTwo` jusqu’au niveau 3 et vérifier le blocage au maximum.
3. Consommer le dernier manuscrit et vérifier que sa carte disparaît du panneau. Recharger le détail et vérifier la persistance ainsi que l’indépendance de la maîtrise d’un deuxième exemplaire.
4. Appeler la route avec un exemplaire appartenant à un autre utilisateur, un manuscrit incompatible, un stock épuisé ou une technique au maximum. Vérifier l’absence de débit et de progression.
5. Confirmer simultanément depuis deux sessions du même compte avec un unique manuscrit en stock. Vérifier qu’une seule consommation est acceptée et que le stock final vaut zéro.
6. Tester un solde égal au tarif, puis un solde inférieur au tarif. Vérifier respectivement le passage à zéro et le refus sans modification du stock ni de la maîtrise.
7. Avec deux manuscrits disponibles et un solde suffisant pour une seule utilisation, confirmer depuis deux sessions du même compte. Vérifier qu’une seule consommation est acceptée.
8. Comparer les tarifs de deux manuscrits de raretés différentes pour la même technique. Tester un coefficient fractionnaire en configuration et vérifier l’arrondi au jeton supérieur.
