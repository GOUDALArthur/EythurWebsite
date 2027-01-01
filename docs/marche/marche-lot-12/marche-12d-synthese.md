# Inazuma TCG · 12D · Marché des joueurs et des techniques

## Périmètre et état reçu

Référence Git `68dcb72787f17674e8d216d574a88f80eaeaf31a`. Le relevé initial contient 86 modifications hors index, 59 suppressions hors index, 16 suppressions dans l’index et 37 entrées non suivies en affichage court. Les chemins détaillés et l’index reçu sont conservés dans `etat/`. La base du patch est la copie reçue, qui comprend déjà les travaux 12B et 12C. Un patch contre HEAD engloberait des travaux tiers.

Les originaux concernés ont été sauvegardés hors dépôt sous `D:\marche12d_68dc\base`. Travail sur copies, avec retranscription des fichiers vérifiés. Aucun changement de route, de migration, de service Kotlin de production, de configuration privée, de JAR ou de dist du développeur. Aucun commit, ajout à l’index, déploiement ou appel Supabase distant. Après arbitrage de l’utilisateur, inspection du schéma sur le banc jetable local. Le catalogue réel contient notamment `quantity_held`, `quantity_bound` et `quantity_consumed`.

## Décisions appliquées

- **324 à 330.** Un seul marché. Identifiants décimaux conservés pour les opérations. Sélection des joueurs par exemplaire et des techniques par édition quantifiée. Le plafond de l’enchère est une unité. La place restante des échanges et propositions tient compte du lot complet. Les disponibilités sont celles du serveur. Pour remplacer une quantité, le calcul exclut la ligne en cours.
- **331 et 332.** Exclusion des éditions techniques de l’autre lot réel. La clé de vérification d’une offre inclut les identifiants joueur et les couples édition-quantité triés. Le serveur arbitre les refus antérieurs. Les souhaits ne participent pas à cette exclusion. Les entiers des souhaits restent des chaînes, avec contrôle par BigInt jusqu’à 9223372036854775807.
- **333 et 334.** Filtres publics, recherche dans le catalogue disponible et clés de famille séparées. Les contrôles joueur disparaissent quand une technique est choisie. Les lots, les comparaisons et les souhaits utilisent TechniqueCard. Le compteur de l’éventail soustrait toutes les unités visibles. Le classement conserve l’ordre d’entrée après rareté et finitions. Les couleurs, diodes, favoris, tris, contrôles d’enchère et le bandeau fixe du marché sont conservés.
- **335 à 339.** Les compteurs de la collection, l’apprentissage et les délais s’appuient sur les projections existantes. La découverte utilise la quantité obtenue. La réservation n’est pas déduite une seconde fois. Une seule échéance est armée par vue de stock, avec nettoyage à la sortie et relecture à la réactivation. Les protections de session et les reçus 12B demeurent en place. Aucun mécanisme de récompense ajouté.

Les sélecteurs des deux familles sont accessibles côte à côte dans le même formulaire. L’offre remplace la partie droite. Les lots techniques et les propositions restent en mémoire. La publication joueur seule conserve le comportement de session exigé par les contrôles historiques P08 et R3. Cette interprétation de la demande sur les brouillons est à valider en revue. Les clés des commandes dont le résultat est inconnu restent distinctes des brouillons.

## Revue

La [recette](marche-12d-recette.md) décrit les parcours, les incidents et les limites de preuve. Le [registre](marche-12d-tests.csv) conserve les passages intermédiaires. Les [captures](marche-12d-visuels.zip) et les [sources](marche-12d-sources.zip) se vérifient ensemble. Les tests de migration reproduisent une ambiguïté réelle des anciennes données. **Migration 12C peuplée non certifiée.** Arrêt pour revue externe, sans déploiement.

## Verdict de recette

Les contrôles finaux passent pour 169 tests JVM, 9 historiques séparés, 123 tests Node, deux builds frontend et quatre simulations Edge. Les six objectifs de session ont été contrôlés avec deux pilotes d’origine et quatre reconstitutions. Les détails et les échecs intermédiaires figurent dans la recette.

| Objectif | Résultat et réserve |
|---|---|
| D01 | Recherche, collision 201, pagination 24 puis 30, retour, favori et détail technique observés. |
| D02 | Publication, propositions, modification, retrait, rejet, quantités et plafonds contrôlés. Le cas ×14 et +2 est vérifié par calcul. La capture du vrai lot à trois lignes montre les trois lignes visibles. |
| D03 | Réservation totale puis libération, consommation liée, progression, découverte et rejeu contrôlés. La réservation totale est observée dans la collection. |
| D04 | Reprise après validation et purge, fin de délai sans nouvelle mutation, avis v1/v2, conflit concurrent et refus privés contrôlés. L’arrêt du relais et les mutations mixtes sont répartis sur des scénarios distincts. |
| D05 | Vente joueur sous réserve avec décision, vente technique, échange pur et mixte, perdant validé et retour interdit contrôlés. |

**Réserves de revue.** Les captures initiales utilisent des éditions synthétiques intitulées test. Les deux petites icônes de type et d’élément peuvent apparaître manquantes sur ce banc. Le bandeau général est distinct du bandeau de mise à jour du marché. Les captures ne certifient pas toutes les combinaisons de survol, de focus, de zoom, de programmation et de largeur. Le premier banc a été exécuté par étapes pendant les corrections. La recette distingue les preuves réelles, les tests de calcul, les suites historiques et les simulations. Le traitement des marqueurs 12C historiques reste une condition préalable à toute migration d’une base peuplée.
