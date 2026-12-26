## Lot 03 terminé — À relire

Le lot 02 est **validé localement** après vérification de son code, reproduction de la référence et correction d’un défaut d’horodatage.

Le moteur serveur des enchères est implémenté, de la publication au règlement atomique, avec confidentialité, prolongations, historique, notifications et protection contre les rejeux.

### Résultats des contrôles

| Contrôle | Résultat |
|---|---:|
| Référence initiale du lot 02 | 36/36 |
| Socle après correction | 16/16 |
| Scénarios E01 à E15 | 15/15 |
| Suite serveur finale | **52/52** |
| Tests Node | 9/9 |
| Compilation Kotlin et Vue/Vite | Réussie |
| Parcours Chrome | Réussi |
| Tests ignorés | **0** |

Les rapports XML ont été contrôlés individuellement sur PostgreSQL 17.12 local jetable.

**Correction isolée du lot 02.** `changeLeader` pouvait enregistrer une mise avec un horodatage différent de celui retenu pour sa prolongation. Le test de régression a reproduit le défaut avant correction. Les deux opérations utilisent désormais le même instant d’admission.

### Contention mesurée

Trois connexions, 108 demandes mesurées par scénario, aucune reprise transactionnelle observée.

| Scénario | Médiane | P95 | Demandes/s |
|---|---:|---:|---:|
| Annonces indépendantes | 10,19 ms | 23,20 ms | 176 |
| Même compte | 8,96 ms | 14,32 ms | 220 |
| Même annonce | 6,09 ms | 8,38 ms | 379 |

Le dernier scénario comprend 72 conflits de version attendus. Le verrou exclusif commun reste en place.

### Fichiers touchés

**Créations**
- `AuctionService.kt`
- `AuctionDetail.kt`
- `AuctionRoutes.kt`
- `AuctionTest.kt`
- `marche-03-recette.md`

**Modifications**
- `GoldService.kt`
- `MarketDeadlines.kt`
- `MarketCoreTest.kt`
- `InazumaModule.kt`
- `inazuma-tcg/build.gradle.kts`
- `auth/service/UserService.kt`
- `site-backend/Application.kt`
- `marche-suivi.md`

### Contrats pour la suite

Les opérations authentifiées sont disponibles sous `/api/inazuma/market`.

- `POST /operations` délivre la clé d’opération.
- `POST /auctions` publie une enchère.
- `GET /auctions/{id}` retourne le détail autorisé.
- `POST /auctions/{id}/bids` enregistre une mise.
- `POST /auctions/{id}/cancel`, `/accept` et `/reject` traitent les décisions du vendeur.

Les commandes réussies retournent `{"ok":true}`. Une réponse perdue permet de rejouer la demande avec sa clé initiale sans répéter ses effets. Les bigint circulent sous forme de chaînes décimales exactes.

### Documentation

- [Recette complète, preuves E01–E15, contrats et inventaire](docs/marche/marche-lot-03/marche-03-recette.md)
- [Suivi actualisé avec conservation des journaux](docs/marche/marche-suivi.md)

Les limites documentées concernent notamment la contention globale, le dépassement éventuel du solde maximal du vendeur et l’authentification distante, volontairement non testée.

Le cluster jetable est arrêté. Les modifications préexistantes sont conservées. Aucune migration historique modifiée, aucun accès distant, commit ou déploiement.

**Arrêt avant le lot 04.**

Configured authentication: Managed by agent