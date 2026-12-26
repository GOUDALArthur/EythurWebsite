## Lot 02 terminé — À relire

Les trois étapes ont été réalisées et testées. Le lot 01 est marqué **Validé** et le lot 02 **À relire** dans le suivi.

### Résultats de la recette

| Vérification | Résultat |
|---|---:|
| Tests PostgreSQL du lot 01 | 12/12 |
| Nouveaux tests du lot 02 | 15/15 |
| Tests backend historiques | 9/9 |
| **Total backend** | **36/36** |
| Tests frontend | 9/9 |
| Compilation Kotlin et Vue/Vite | Réussie |
| Parcours Chrome de fusion | Réussi |

Les rapports XML confirment **zéro échec, zéro erreur et zéro test ignoré**. Les treize groupes de scénarios A1 à C4 sont couverts.

### Réalisations principales

- Gestion transactionnelle des golds disponibles et immobilisés, intégrée à la boutique et au debug.
- Verrouillage des exemplaires, cessions, interdiction des retours et délais de remise en vente.
- Adaptation des parcours existants et gestion des versions.
- Échéances, reprise automatique, idempotence, avis persistants et événements après commit.
- Protection de la précision des grandes valeurs JSON.

### Mesures de contention

Sur trois connexions et des comptes indépendants, le verrou global réduit le débit de 1 422 à 1 238 opérations/s. La stratégie retenue limite son utilisation exclusive aux mutations nécessitant la stabilisation des relations du marché.

### Documentation de revue

- [Recette complète du lot 02](docs/marche/marche-lot-02/marche-02-recette.md)
- [Architecture actualisée](docs/marche/marche-architecture.md)
- [Suivi des lots](docs/marche/marche-suivi.md)

L’inventaire recense 13 créations et 39 modifications. Les travaux préexistants et les journaux antérieurs sont conservés.

**Limites restantes :** le rôle JDBC distant et le premier crédit utilisateur restent à confirmer avant bascule. L’instance PostgreSQL jetable a été arrêtée après vérification.

Aucun accès distant, aucune migration historique modifiée, aucun déploiement et aucun commit Git.

**Arrêt avant le lot 03.**

Configured authentication: Managed by agent