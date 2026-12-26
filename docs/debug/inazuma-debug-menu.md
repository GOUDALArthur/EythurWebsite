# Menu debug Inazuma TCG

## Parcours administrateur

Le bouton **Debug** apparaît en bas à droite de l’accueil, de la collection, des boosters et du teambuilder pour les comptes ayant le rôle `ADMIN`. Le bouton est positionné en absolu dans un conteneur ancré au viewport. L’accès suit la même règle en test et en production.

| Action | Effet |
| --- | --- |
| Ajouter ou retirer de l’or ou des jetons d’entraînement | Modifie le solde affiché pour la monnaie sélectionnée. Un retrait supérieur au solde est refusé. |
| Ajouter une carte joueur | La recherche accepte le nom ou l’identifiant du catalogue. Chaque ajout crée de 1 à 100 exemplaires indépendants. Le plafond par action borne la taille de la transaction. |
| Ajouter ou retirer des manuscrits | Modifie le stock de la carte technique choisie. Les ajouts incrémentent aussi le total historique des acquisitions. |
| Retirer un exemplaire joueur | La confirmation affiche son identifiant. Le retrait efface ses apprentissages associés. |
| Régler la maîtrise d’une technique | Sélectionner un exemplaire puis une technique accessible à ce joueur ou à cette carte. Le formulaire affiche l’état enregistré et les bornes de progression. Le niveau 0 désapprend la technique. |

Une action réussie actualise les données du panneau. Fermer le panneau après une modification recharge la vue de jeu courante, ce qui réinitialise ses sélections locales. Le réglage direct de la maîtrise laisse les stocks de manuscrits intacts.

Pour l’or, les jetons et les manuscrits, **Fixer** applique la quantité saisie comme solde ou stock final. **Remettre à 0** vide uniquement la ressource sélectionnée, quelle que soit la saisie. Seule une hausse du stock de manuscrits augmente le total historique, à hauteur de la différence.

Le catalogue et la liste des exemplaires sont limités aux cartes dont `is_available` vaut `TRUE`. Le serveur applique aussi ce contrôle lors des actions sur les cartes et les exemplaires.

## Autorisation et persistance

Le backend valide la session avec `auth-jwt`, puis consulte les rôles du profil dans la base Authentification à chaque appel. Le point de composition `site-backend` fournit ce contrôle au module Inazuma TCG. Les routes déduisent l’UUID cible du sujet du JWT. Les lectures d’exemplaires et les écritures sont limitées à cet UUID, même lorsqu’un identifiant d’exemplaire est transmis dans l’URL.

Les mutations réutilisent les tables `user_data`, `user_card`, `inventory_technique` et `technique_learnt`. Aucune migration n’est requise. Les modifications d’un même compte utilisent un verrou sur sa ligne `user_data`. Les opérations sur une maîtrise ou un exemplaire verrouillent aussi l’exemplaire, comme le parcours normal d’apprentissage. Les modifications de stock verrouillent la ligne du manuscrit lorsqu’elle existe. L’ouverture d’un booster vérifie les deux soldes lus avant de les réécrire, pour détecter une modification concurrente des jetons autant que de l’or.

Les soldes et stocks sont bornés entre 0 et la capacité d’un entier 32 bits. Aux niveaux 1 et 2, la progression maximale vaut respectivement `stepOne - 1` et `stepTwo - 1`, avec un minimum de 0. Aux niveaux 0 et 3, seule la progression 0 est acceptée.

## Contrat API

Toutes les routes partent de `/api/inazuma/debug`.

| Méthode et chemin | Entrée et résultat |
| --- | --- |
| `GET /access` | Renvoie `allowed` pour la session authentifiée. |
| `GET /` | Renvoie les soldes, les catalogues, le stock de chaque manuscrit et les exemplaires du compte. |
| `GET /players/{cardId}/techniques` | Renvoie les techniques accessibles, leurs seuils et l’état sur l’exemplaire indiqué. |
| `POST /currencies/{currency}` | Monnaie `gold` ou `token`. Corps `{ quantity }` signé. |
| `PUT /currencies/{currency}` ou `PUT /technique-cards/{cardId}` | Corps `{ quantity }` avec la valeur finale entière de 0 à 2 147 483 647. |
| `POST /player-cards/{cardId}` | Identifiant du catalogue joueur. Corps `{ quantity }` positif. |
| `DELETE /players/{cardId}` | Identifiant d’un exemplaire possédé. |
| `POST /technique-cards/{cardId}` | Identifiant du manuscrit. Corps `{ quantity }` signé. |
| `PUT /players/{cardId}/techniques/{techniqueId}` | Identifiants de l’exemplaire et de la technique. Corps `{ masteryLevel, masteryProgress }`. |

Une mutation réussie renvoie HTTP 200 et `{ "success": true }`. Une session invalide reçoit HTTP 401. Une session authentifiée sans le rôle reçoit HTTP 403 sur les routes protégées. Un identifiant mal formé ou un corps invalide reçoit HTTP 400. Un refus métier, dont un exemplaire introuvable pour le compte connecté, reçoit HTTP 409.

## Vérification

La compilation de `:site-backend:compileKotlin`, la vérification TypeScript avec `vue-tsc -b` et le build Vite ont réussi. La recette suivante reste à exécuter sur un environnement avec les deux bases et des sessions de test.

1. Avec un compte `ADMIN`, vérifier la présence du bouton sur les quatre pages et son ancrage pendant le défilement. Avec un compte `USER`, vérifier son absence et appeler une route de lecture et une route de mutation pour vérifier le statut 403. Sans session, vérifier le statut 401.
2. Ajouter puis retirer de l’or et des jetons. Retirer le solde exact, puis vérifier qu’un retrait au-delà du solde est refusé. Depuis deux sessions du même administrateur, effectuer deux retraits concurrents dont le total excède le solde et vérifier le solde final.
3. Ajouter deux exemplaires d’une même carte et des manuscrits. Régler la maîtrise de l’un des exemplaires aux niveaux 1, 2 et 3. Vérifier les bornes, la persistance dans le détail de la collection, l’absence de variation du stock de manuscrits et l’indépendance du deuxième exemplaire.
4. Fixer le niveau 0 et vérifier que l’état redevient inconnu. Rétablir une maîtrise puis retirer l’exemplaire. Vérifier la disparition de cet exemplaire et la présence du second. Réduire le stock du manuscrit à zéro et vérifier l’affichage dans le parcours normal.
5. Avec la session administrateur, appeler les routes de lecture, de maîtrise et de suppression en indiquant l’identifiant d’un exemplaire d’un autre compte de test. Vérifier le refus et l’intégrité de cet exemplaire.
