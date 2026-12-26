## Lot 00 terminé — À relire

Les deux livrables demandés sont disponibles.

- [marche-architecture.md](file:///C:/Users/arthu/Documents/INZ/marche-lot-00/marche/marche-architecture.md) — Audit complet et architecture proposée.
- [marche-suivi.md](file:///C:/Users/arthu/Documents/INZ/marche-lot-00/marche/marche-suivi.md) — État du lot et journal de transmission actualisés.

Le projet Supabase **Inazuma TCG** a été identifié et sa correspondance avec le dépôt confirmée. Ses métadonnées ont été examinées en lecture seule.

### Principaux écarts constatés

| Constat | Conséquence |
|---|---|
| `locked_gold` et `sale_available_at` absents | Adaptations nécessaires au lot 01. |
| Modification directe de `is_locked` autorisée aux propriétaires | Droit à retirer pour garantir les engagements du marché. |
| Débit des boosters sans contrôle serveur du disponible | Correction indispensable au lot 02. |
| Plusieurs `bigint` SQL représentés par des `Int` Kotlin | Alignement des types nécessaire. |
| Historique des migrations Supabase incomplet | Réconcilier le schéma actif avant toute application. |
| `detach_lineup_card` conforme au comportement attendu | Déclencheur réutilisable en l’état. |

### Décisions techniques proposées

- Centraliser les dépenses et les réservations dans des transactions serveur.
- Initialiser l’historique des propriétaires à partir de `user_id` et `obtained_at`.
- Sérialiser les engagements concurrents et réévaluer les échéances sous verrou.
- Conserver les notifications utiles avant suppression des annonces et diffuser après validation.
- Réutiliser les composants Vue existants avec des projections de données adaptées à la confidentialité.

### Contrôle de fin

Les six critères documentaires du lot 00 sont satisfaits. Les **22 sections**, les **14 entités cibles** et les **7 scénarios transversaux** sont couverts.

**Aucun obstacle identifié à la préparation du lot 01 sur une base isolée après relecture.** Le provisionnement initial des comptes et certains contrôles de données restent à vérifier avant la mise en service.

Aucun test applicatif exécuté, aucune donnée métier consultée, aucune migration ni implémentation réalisée. Le statut Git initial et les empreintes des deux documents sources sont inchangés.

**Arrêt au lot 00, conformément à la demande.**