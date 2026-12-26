# Teambuilder Inazuma TCG

Référence utilisée le 21 décembre 2026 — teambuilder.md joint à la demande.

## Mise en service

Exécuter une fois `backend-root/inazuma-tcg/migrations/20261221_teambuilder.sql` avant la mise en service de l’API. Les tables lineup et lineup_player étaient vides lors du contrôle MCP. La transaction échoue si les contraintes rencontrent des données incompatibles. Les accès passent par Ktor et son identité JWT. Les rôles Supabase anon et authenticated perdent leur accès direct aux trois tables de compositions.

Le compteur par propriétaire avance à chaque création ou duplication réussie, même après suppression. Une sauvegarde qui rencontre une carte cédée conserve les autres affectations et signale la perte. Le serveur fournit les destinations compatibles par exemplaire. L’éditeur contrôle la carte saisie et autorise le retour hors poste de la carte délogée. Comme une sauvegarde ne transmet que l’état final, le serveur traite les incompatibilités de poste comme motifs d’invalidité et vérifie séparément les contraintes structurelles.

Pour un futur match, appeler `LineupService.requireMatchTeam(owner, id)` avec le propriétaire authentifié. Cette méthode refuse une équipe invalide et renvoie ses affectations sans recalcul. Pour une vente ou un échange, modifier user_card.user_id dans la transaction de cession avec le rôle serveur. Le déclencheur détache uniquement cet exemplaire et invalide les équipes concernées. Une annonce seule ne doit pas changer user_id.

## Reproduire les tests

- Dans frontend, lancer `npm run build` et `node --test tests/placement.test.mjs` avec Node 24.
- Dans backend-root, lancer `gradlew.bat test :site-backend:compileKotlin`. Pour activer LineupPostgresTest, définir INAZUMA_TEST_PG_PORT sur le port d’un cluster PostgreSQL local de test, accessible sur 127.0.0.1 par postgres sans mot de passe, avec les rôles anon et authenticated. Le test crée et supprime une base au nom aléatoire. Utiliser `--rerun-tasks` si Gradle a déjà exécuté les tests sans cette variable.

## Recette par scénario

Kotlin désigne les tests unitaires. PostgreSQL désigne les appels directs au service Kotlin sur une base locale avec la migration réelle et des données fictives. Node désigne les tests de placement. Chrome désigne des parcours Playwright ponctuels avec authentification et API simulées.

| Cas | Vérification | Couverture |
|---|---|---|
| 1 | Brouillon, renommage, sauvegarde vide | Chrome et PostgreSQL |
| 2 | 7 puis 8 titulaires | Kotlin |
| 3 | 10 + 1 puis 11 + 5 | Kotlin |
| 4 | 12 titulaires ou 7 dans une zone | Kotlin, seuils et contrôle du découplage structurel par lecture |
| 5 | Six défenseurs et un gardien | Kotlin et PostgreSQL |
| 6 | Variantes du même joueur sur le banc et le terrain | PostgreSQL, avertissement par lecture du regroupement par joueur |
| 7 | Voisinage, diagonales, frontière et gardien | Kotlin et Node |
| 8 | Deux DEF/GAR dont un seul UP | PostgreSQL, sélection dans Chrome |
| 9 | Permutation hors poste | Node et PostgreSQL |
| 10 | Annulation et retour à l’état initial | Chrome et Node |
| 11 | Retrait sans promotion du banc | PostgreSQL, Chrome et lecture du retrait |
| 12 | Maintien du dernier avertissement | Chrome |
| 13 | Cession dans plusieurs équipes | PostgreSQL |
| 14 | Limite de 99 et suppression | Chrome et PostgreSQL avec deux duplications concurrentes |
| 15 | Deux comptes, titres identiques et accès croisés | PostgreSQL |
| 16 | Priorité des favoris et dates de création | PostgreSQL et lecture du comparateur |
| 17 | Échec, refus d’abandon et beforeunload | Chrome, événement simulé pour la fermeture |
| 18 | Réutilisation du même exemplaire | Node, résolution commune par lecture |
| 19 | Deux exemplaires du même modèle | Node et PostgreSQL |
| 20 | Permutation interdite pour la carte saisie | Node |
| 21 | Revalidation persistée | PostgreSQL |
| 22 | Ouverture valide sans recalcul | PostgreSQL avec changement temporaire de l’identité d’un joueur |
| 23 | Perte de propriété pendant l’édition | PostgreSQL |
| 24 | Duplication indépendante sans étoile | PostgreSQL et Chrome |
| 25 | Favori sans changement de date | PostgreSQL |
| 26 | Emojis et espaces | Kotlin, PostgreSQL et Chrome |
| 27 | 2, 25 et 26 points de code | Kotlin |

Chrome a confirmé 51 cases et une hauteur de document égale à la fenêtre à 1920 × 1080 et 1920 × 940. Restent à valider avec les services déployés le parcours JWT complet, les visuels de l’inventaire réel et la boîte native de fermeture du navigateur.
