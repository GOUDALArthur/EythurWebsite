# Marché des transferts · Reprise 05

**Avis proposé — À relire.** Les cinq régressions constatées avant intervention sont corrigées dans les essais locaux. Le passage final comprend 92 tests JVM (dont un parcours Chrome avec Ktor), 28 tests Node et deux parcours Chrome simulés. A04 passe sans intervention sur le code des échanges. [Recette](marche-05-reprise-recette.md) · [Détail des tests](marche-05-reprise-tests.csv) · [Sources](marche-05-reprise-sources.zip) · [Visuels](marche-05-reprise-visuels.zip).

La synchronisation déduisait une perte de droits de l’absence dans les 60 premiers résultats. Le client relit maintenant les identifiants de tous les onglets par groupes de 60. Une nouvelle position signale un rafraîchissement disponible. Une sortie de filtre ou de phase laisse une place neutre. Seule la perte d’accès établie purge toutes les copies et ferme la fiche. Une panne de relecture déclenche une nouvelle tentative.

Le test de dédoublonnage utilisait la valeur de retour de Set.add, toujours vraie. Une table de positions conserve le premier rang et reçoit les données plus récentes. Des générations, les changements locaux de favori et les versions décimales exactes protègent les réponses croisées. Le serveur prolonge chaque fenêtre par la clé complète du dernier résultat. Le classement reste stable dans la fenêtre. Un déplacement à travers sa frontière peut demander une actualisation.

Les composants de cartes et l’éventail sont conservés. Le bouton de retour rejoint le titre sur cette vue pour dégager les commandes. Les détails indiquent seulement « Lecture seule ».

**Limites** — La session Ktor est synthétique et les référentiels hors marché sont simulés. Les transitions interactives de décision utilisent le simulateur et sont aussi testées séparément en HTTP réel. La cause du précédent échec N03 demeure inconnue. Les deux clusters locaux sont arrêtés. Le contrôle automatique a interdit la suppression récursive de leurs répertoires temporaires. Aucun accès distant, commit, déploiement ou changement de migration. Arrêt au 05.
