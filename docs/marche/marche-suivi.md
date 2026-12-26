# Marché des transferts · Suivi des lots

**Prochaine action** — Relire la [synthèse de reprise 06](marche-lot-06-reprise/marche-06-reprise-synthese.md), la [recette](marche-lot-06-reprise/marche-06-reprise-recette.md), le [relevé](marche-lot-06-reprise/marche-06-reprise-tests.csv) et les archives avant d’ouvrir le lot 07. Arrêt après restitution de la reprise 06.

## Comment reprendre le travail

1. Lire les consignes du dépôt, ce suivi et la fiche du lot demandé. Le [cahier des charges](marche-ide.md) fait référence pour les comportements. La section 22 précise les conventions retenues.
2. À partir du lot 01, consulter aussi `marche-architecture.md` et la dernière transmission. Vérifier les écarts entre les constats antérieurs et le dépôt actuel.
3. Traiter un lot par conversation. Vérifier ses dépendances et signaler toute hypothèse devenue fausse. Le périmètre du lot détermine ce qui doit être livré dans la conversation.
4. Mettre à jour la ligne du lot, la prochaine action et le journal ci-dessous. Conserver les traces utiles pour la reprise. Terminer après la restitution du lot demandé.

Le travail suit l’ordre numérique. Les dépendances du tableau indiquent les prérequis techniques. Un même scénario peut être testé à plusieurs niveaux. Les tests de chaque lot accompagnent sa réalisation.

## Feuille de route

| Lot | Fiche | Dépendances | Sections principales | Résultat vérifiable | État |
|---|---|---|---|---|---|
| 00 | [Audit et architecture](marche-lot-00/marche-00-audit.md) | — | 1 à 22 | [Cartographie du dépôt, écarts Supabase, plan de migration et contrats techniques](marche-architecture.md) | Validé |
| 01 | [Schéma PostgreSQL](marche-lot-01/marche-01-database.md) | 00 | 2 à 9, 20 à 22 | [Migrations et retour testés sur deux chemins isolés](marche-lot-01/marche-01-recette.md) | Validé |
| 02 | [Fondations métier](marche-lot-02/marche-02-core.md) | 01 | 2, 4 à 9, 19, 20 | Dépenses, verrous, transferts, échéances et événements communs testés avec les parcours existants | Validé |
| 03 | [Enchères](marche-lot-03/marche-03-encheres.md) | 02 | 4, 5, 7 à 9, 19 à 22 | [Moteur, règlement atomique, rejeu, confidentialité et mesures E01–E15](marche-lot-03/marche-03-recette.md) et [réserves levées](marche-lot-04/marche-04-recette.md) | Validé |
| 04 | [Échanges](marche-lot-04/marche-04-echanges.md) | 02 | 4, 6 à 9, 18 à 22 | [Échéances, droits et transfert atomique vérifiés](marche-lot-04/marche-04-recette.md) et [correctif A04](marche-lot-05/marche-05-recette.md) | Validé |
| 05 | [Navigation et consultation](marche-lot-05/marche-05-navigation.md) | 03, 04 | 8, 10 à 13, 19 | [Listes, favoris, filtres, tris, diodes, détail lecture seule et captures N01–N15](marche-lot-05/marche-05-recette.md) et [reprise C1–C4](marche-lot-05-reprise/marche-05-reprise-recette.md) | Validé en revue externe |
| 06 | [Publication](marche-lot-06/marche-06-publication.md) | 05 | 4 à 8, 17, 21, 22 | Publication d’une enchère et d’un échange depuis l’interface, brouillon, gestion vendeur et [reprise R1–R4 / P01–P16](marche-lot-06-reprise/marche-06-reprise-recette.md) vérifiés | À relire |
| 07 | `marche-07-ui-encheres.md` | 06 | 5, 8, 14, 16, 19, 21, 22 | Deux comptes peuvent mener une enchère jusqu’au règlement ou au refus | À préparer |
| 08 | `marche-08-ui-echanges.md` | 06 | 6 à 8, 15, 16, 18, 19, 21, 22 | Offre, édition, décisions dans les infobulles et transfert des deux lots vérifiés | À préparer |
| 09 | `marche-09-realtime.md` | 07, 08 | 8 à 11, 13 à 16, 18 à 22 | Deux sessions restent synchronisées, la liste reste stable et les avis survivent à la suppression de l’annonce | À préparer |
| 10 | `marche-10-recette.md` | 09 | 1 à 22 | Couverture des exigences, tests croisés, régressions corrigées et limites consignées | À préparer |

Les noms des fiches 01 à 10 sont prévus pour la suite. Elles seront rédigées progressivement en tenant compte des résultats des lots antérieurs.

## Règles de suivi

- **À préparer** — La fiche reste à rédiger. **Prêt à lancer** — Les entrées nécessaires sont disponibles.
- **En cours** — Travail commencé. **Partiel** — Une vérification ou un livrable manque. Préciser son impact et les travaux qui peuvent continuer.
- **À relire** — L’agent a terminé les contrôles du lot et fourni ses preuves. **Validé** — La revue du résultat est terminée.
- À chaque transmission, indiquer ce qui a réellement été exécuté. Un test proposé ou inaccessible reste à vérifier. Référencer un commit uniquement s’il existe.
- Prévoir une revue visuelle au lot 05, puis à chaque parcours utilisateur. Garder les décisions techniques dans le document d’architecture et les règles fonctionnelles dans le cahier des charges.

## Journal de transmission

Ajouter une entrée par exécution. Garder ce format court pour faciliter la reprise depuis une nouvelle conversation.

### Lot 00 · Audit du marché

- **Lot, date et état** — 00, 25 décembre 2026, À relire.
- **Révision examinée et fichiers livrés** — HEAD `9749bd116c5171cab4ffdfdcb544c08090b5d436` avec modifications locales et fichiers non suivis. Création de [marche-architecture.md](marche-architecture.md) et mise à jour de ce suivi, hors dépôt.
- **Décisions et références dans l’architecture** — §§2–3 protéger le disponible et le verrou client, initialiser les propriétaires et conserver le détachement SQL. §§4–5 ordonner les verrous, reprendre les échéances en base, enregistrer les résultats avant suppression et diffuser après validation.
- **Contrôles exécutés et résultats observés** — Lecture des 22 sections, inspection statique et métadonnées MCP Inazuma TCG en lecture seule. Les objets de fusion sont présents malgré le registre incomplet. Matrice de 22 sections, 14 entités du CDC et sept scénarios couverts. Statut Git incluant les non-suivis et empreintes de la fiche et du cahier inchangés.
- **Points non vérifiés, impact et lots concernés** — Aucune donnée métier lue, aucun test exécuté. Vérifier la base isolée et les droits en 01, le provisionnement et les matchs en 02, le transport en 09. Contrôles de données et autorisation avant toute application distante (§7).
- **Prochaine action précise** — Revoir le plan §3 et les prérequis §7 avant de rédiger la fiche 01. Aucun travail du lot 01 engagé.

### Lot 01 · Schéma PostgreSQL et migrations

- **Lot, date et état** — 01, 25 décembre 2026, À relire. Revue du lot 00 acquise pour la recette isolée, réserves conservées.
- **Révision examinée et fichiers livrés** — HEAD `9749bd116c5171cab4ffdfdcb544c08090b5d436`. Sous `backend-root/inazuma-tcg/`, `migrations/20261225154404_market.sql`, `rollback/20261225154404_market.sql`, `src/test/kotlin/inazuma/service/MarketPostgresTest.kt` et six fichiers `src/test/resources/market-*.sql` listés dans [marche-lot-01/marche-01-recette.md](marche-lot-01/marche-01-recette.md). Création de [docs/marche-deploiement.md](../marche-deploiement.md) et mise à jour de `docs/marche/marche-suivi.md`.
- **Décisions et références dans l’architecture** — §§3–4, reprise sous verrou, droits clients restreints, spécialisation différée, historique et protection des destructions. Témoin transactionnel pour refuser le retour après activité.
- **Contrôles exécutés et résultats observés** — MCP Inazuma en lecture de métadonnées uniquement. PostgreSQL 17.12 jetable, deux chemins vides et préremplis, retour et réapplication, rôles, concurrence, plans, compositions et fusion. Depuis `backend-root`, `.\gradlew.bat test :site-backend:compileKotlin --rerun-tasks` avec port local défini. XML contrôlés, 21 exécutés et réussis dont 12 marché, zéro échec, erreur ou cas ignoré.
- **Points non vérifiés, impact et lots concernés** — Rôle JDBC réel, agrégats distants et restauration avant bascule. En 02, disponible avant gains, debug, bigint, apprentissages sous verrou, origine du crédit et matchs. Aucune écriture distante ni modification applicative.
- **Prochaine action précise** — Relire les contrats et la garde du retour du lot 01. Lot 02 non engagé.

### Lot 02 · Fondations métier et intégration à l’existant

- **Lot, date et état** — 02, 25 décembre 2026, À relire. Lot 01 validé pour le développement local après revue, réserves de bascule maintenues.
- **Révision examinée et fichiers livrés** — HEAD `9749bd116c5171cab4ffdfdcb544c08090b5d436`, travaux locaux conservés. [Recette, inventaire et contrats des lots 03 et 04](marche-lot-02/marche-02-recette.md).
- **Décisions et références dans l’architecture** — §4, verrous propriétaires, verrou commun partagé ou exclusif selon l’écriture, commandes à expiration intégrée, remise des événements après commit. L’acquisition ordinaire validée ferme la fenêtre de retour.
- **Contrôles exécutés et résultats observés** — A, B et C vérifiées, référence 21/21 puis 36/36 dans les XML dont 15 nouveaux, aucun échec, erreur ni cas ignoré. Compilation serveur, 9 tests Node, compilation Vue/Vite et parcours Chrome réussis. Sur trois connexions et comptes indépendants, 1 422 opérations/s sans verrou commun et 1 238 avec.
- **Points non vérifiés, impact et lots concernés** — PostgreSQL local jetable uniquement. Vérifications distantes du lot 01 à maintenir avant toute bascule. Aucun crédit initial ni moteur de match identifié. Gestionnaires de dénouement réservés aux lots 03 et 04, diffusion multi-instance au 09.
- **Prochaine action précise** — Revue du lot 02. Lot 03 non engagé.

### Lot 02 · Vérification préalable au lot 03

- **Lot, date et état** — 02, 25 décembre 2026, Validé localement sur 9749bd1 et travaux locaux.
- **Révision et décision** — Contrats §4 et [preuves de reprise](marche-lot-03/marche-03-recette.md). MarketDeadlines, GoldService et MarketCoreTest partagent désormais l’instant d’admission avec la mise.
- **Contrôles** — Référence PostgreSQL 36/36, Node 9/9. Décalage reproduit par bidAtAdmission puis 16/16 sur MarketCoreTest, zéro ignoré. Garde du retour confirmée.
- **Limites et suite** — Réserves distantes inchangées. Ouverture du lot 03 avec mesure des commandes complètes.

### Lot 03 · Enchères unitaires

- **Lot, date et état** — 03, 25 décembre 2026, À relire.
- **Révision examinée et fichiers livrés** — HEAD 9749bd116c5171cab4ffdfdcb544c08090b5d436 et état local. [Recette, inventaire et contrats](marche-lot-03/marche-03-recette.md).
- **Décisions et références dans l’architecture** — §§4–5, clé avant envoi et accusé minimal, instant d’admission unique, contrôle de visibilité après résolution des pseudonymes, traitement autonome enregistré avant démarrage.
- **Contrôles exécutés et résultats observés** — 52/52 dans les XML, dont E01–E15, zéro ignoré. Compilation serveur, 9 tests Node, décodage E14, Vue/Vite et Chrome réussis. E15 sur trois connexions, 176 demandes/s indépendantes, 220 sur compte commun et 379 sur annonce commune dont deux refus sur trois. Aucune reprise observée.
- **Points non vérifiés, impact et lots concernés** — Auth synthétique en HTTP, limites bigint et contention documentées. Prérequis distants inchangés. Aucun transport multi-instance.
- **Prochaine action précise** — Revoir la recette 03. Arrêt avant le lot 04.

### Lot 03 · Revue préalable au lot 04

- **État** — 26 décembre 2026, Validé localement sur HEAD 9749bd1 et modifications locales, voir [R1–R3](marche-lot-04/marche-04-recette.md). Historique 03 conservé.
- **Référence** — 52/52 serveur et 9/9 Node avant intervention. Cinq régressions en échec avant correction puis cinq succès.
- **R1** — Capacité vérifiée sous verrou pour la somme des têtes et tous les crédits connus. Limite exacte, deux ventes, crédit après mise, concurrence et gain de booster vérifiés.
- **R2** — Balayage cyclique et purge isolée. Avec batch 1, deuxième échéance au deuxième passage malgré la panne de la première, reprise unique et cas mixte confirmé.
- **R3** — Détail relu après réveil hors transaction, droits revérifiés après résolution des pseudos. GET sans balayage sur les deux moteurs. E01 à E15 et six régressions passent dans la suite finale. En E15 sur annonce commune, 497,90 demandes/s et 165,97 succès/s.
- **Limites** — Contrôler tout solde préexistant augmenté des ventes engagées avant bascule. Aucun contrôle distant.

### Lot 04 · Échanges de cartes

- **État** — 26 décembre 2026, À relire sur HEAD 9749bd116c5171cab4ffdfdcb544c08090b5d436 et état local. [Synthèse](marche-lot-04/marche-04-synthese.md), [recette](marche-lot-04/marche-04-recette.md), [sources](marche-lot-04/marche-04-sources.zip).
- **Décisions** — Architecture §4, inscription des deux moteurs avant démarrage, versions et commandes partagées, priorité des offres échues, règlement groupé. Pendant la décision une validation isolée attend la dernière échéance ou une action explicite.
- **Contrôles** — 79/79 serveur dont 21 TradeTest pour T01–T16, zéro ignoré. Node 9/9, Vue/Vite et Chrome simulé réussis. T16 même annonce, 616,45 demandes/s et 205,48 succès/s. Arbitrage de 40 offres, médiane 13,229 ms.
- **Limites et reprise** — PostgreSQL local jetable, JWT et noms synthétiques, aucune diffusion réseau ajoutée. Revoir la recette et les preuves avant tout travail ultérieur. Lot 05 non engagé.

### Lot 04 · Correctif préalable A04 et Lot 05 · Navigation et consultation

- **Lot, date et état** — 26 décembre 2026 : **Lot 04 Validé localement** (après correctif isolé A04) · **Lot 05 À relire** sur `HEAD 6423c04` et modifications locales conservées. [Synthèse](marche-lot-05/marche-05-synthese.md), [recette](marche-lot-05/marche-05-recette.md), [relevé](marche-lot-05/marche-05-tests.csv), [sources](marche-lot-05/marche-05-sources.zip), [visuels](marche-lot-05/marche-05-visuels.zip).
- **A04 isolé** — Reproduit en HTTP réel avant correction (`a04_red`, fuite `"username":"Beta"` et `myAnonymous: false` sur omission). Corrigé par `optionalFlag("anonymous")` sur `EDIT`, conservation de la valeur lue sous verrou si omise, empreinte distinguant `null` (conserver) de `false` (identifié explicite) sans altérer les autres opérations, rejet `400` des types invalides/`null`, rejeu avant relecture. Preuve `TradeTest.a04` OK.
- **Décisions et références dans l’architecture** — Révision 05 §4 : routes `/api/inazuma/market/balance`, `/catalog`, `/alerts`, `/ads`, `/ads/{id}/favorite` (accusé minimal `{"ok":true}` sans incrément de version), CTE de phase effective sans transaction de réveil par carte, `EXISTS` corrélé sur `to_sell`, instantanés temporaires opaques bornés avec reconstruction ancre/voisins, store Pinia par compte, `sessionStorage` filtres/tris, `localStorage` lectures participant, purge immédiate et modale lecture seule réutilisable par 07/08.
- **Contrôles exécutés et résultats observés** — Référence `HEAD 6423c04` : 79/79 serveur et 9/9 Node. Passage `verified` : **89/89** serveur (8 suites dont 9 `MarketNavigationTest` et 22 `TradeTest`), zéro ignoré, `:site-backend:compileKotlin` OK, cluster PostgreSQL 17.12 vérifié et nettoyé. Node **15/15**, `vue-tsc` + Vite hors `dist/` OK. Chrome `market.browser.mjs` (N01–N15 + 10 captures inspectées et 6 défauts visuels corrigés) et `fusion.browser.mjs` OK, zéro erreur console. N14 (150 annonces) : 1re page 37,31 ms (5 SQL), page suivante 8,90 ms (4 SQL), plan filtré `EXPLAIN ANALYZE` 0,868 ms.
- **Points non vérifiés, impact et lots concernés** — Parcours navigateur exécutés avec simulation API locale (calée sur JSON réels des tests HTTP) ; Auth Supabase réelle compilée uniquement ; aucun accès distant, migrations intactes, `dist/` intact, aucun commit/déploiement. Publication au lot 06, enchères interactives au 07, offres/décisions au 08, SSE et récapitulatifs au 09.
- **Prochaine action précise** — Relire la recette 05, le relevé CSV et les captures avant d’ouvrir le lot 06. Arrêt après restitution du 05.

### Modèle à copier

- **Lot, date et état** —
- **Révision examinée et fichiers livrés** —
- **Décisions et références dans l’architecture** —
- **Contrôles exécutés et résultats observés** —
- **Points non vérifiés, impact et lots concernés** —
- **Prochaine action précise** —

### 26 décembre 2026 · Reprise de la navigation

Les cinq écarts D1–D5 ont été reproduits puis contrôlés avec Pinia et Chrome. La relecture groupée distingue les droits et les quatre appartenances. Le parcours se poursuit par clé complète après une fenêtre bornée. Le contrôle N14 utilise le SQL exécuté. Le parcours Chrome sur Ktor et PostgreSQL est distingué des scénarios simulés. A04 conservé. La première livraison et les décisions antérieures restent disponibles. Arrêt après restitution, aucun travail sur le 06.

### 26 décembre 2026 · Validation externe de la reprise 05 et lot 06

La reprise 05 est validée en revue externe. La première livraison et ses réserves restent dans le journal. L'ancien échec isolé N03 reste sans cause identifiée. La référence locale a été rejouée avant les modifications du 06, avec les ajouts hors Git.

Le lot 06 est partiel. Les publications, le rejeu, la modification des souhaits et l’annulation ont été exercés sur le banc local. Voir la [synthèse](marche-lot-06/marche-06-synthese.md), la [recette](marche-lot-06/marche-06-recette.md) et le [relevé](marche-lot-06/marche-06-tests.csv) pour les limites de preuve. Aucune intervention sur les migrations ou les services distants.

### Lot 06 · Reprise ciblée (R1–R4 et compléments P01–P16)

- **Lot, date et état** — 06 (reprise ciblée), 26 décembre 2026, **À relire** sur `HEAD 22e9c87c1692d7924fc18162c6731f218c1fb5b1` (lot 05 validé et livraison initiale 06 conservés).
- **Fichiers livrés** — Sous `docs/marche/marche-lot-06-reprise/` : [synthèse](marche-lot-06-reprise/marche-06-reprise-synthese.md), [recette](marche-lot-06-reprise/marche-06-reprise-recette.md), [relevé CSV](marche-lot-06-reprise/marche-06-reprise-tests.csv), `diagnostic-06-reprise.mjs` (original `diagnostic-06.mjs` intact), `marche-06-reprise-sources.zip` et `marche-06-reprise-visuels.zip`, ainsi que ce suivi et [marche-architecture.md](marche-architecture.md).
- **Décisions et références dans l’architecture** — Révision 06-reprise §4 : `pendingRefresh` par onglet et bascule d’`activeTab` avant synchronisation (`R1`), rafraîchissement dédié du formulaire sans toucher la grille masquée (`R2`), traitement des issues certaines dissocié du cycle de vie avec isolation par `(compte, périmètre, operationId)` (`R3`), résolution multi-occurrence des dates locales aux changements d’heure (`R4`) et exposition vendeur de `resaleCooldownHours`.
- **Contrôles exécutés et résultats observés** — Avant modification : 9/9 Node et 0/4 `diagnostic-06.mjs` (R1–R4 reproduits). Passage `verified` : **94/94 JVM** sur PostgreSQL 17.12 jetable vérifié (dont `localBrowser` Chrome → Ktor → PostgreSQL et `p14AndP15SellerConflictsAndCooldown`), **44/44 Node** (dont `marketMutation.test.mjs`, R1/R2/R4), **4/4** sur `diagnostic-06-reprise.mjs` (3/4 + 1 ignoré R2 sur `diagnostic-06.mjs` intact), `:site-backend:compileKotlin` OK, `vue-tsc -b && vite build` hors `dist/` OK (5,34 s), Chrome simulé `market.browser.mjs` (18,44 s) et `fusion.browser.mjs` (42,27 s couvrant Collection, Fusion, transfert et compositions) OK, captures bureau/mobile inspectées et anomalies visuelles corrigées. Cluster PostgreSQL arrêté et ports libérés.
- **Points non vérifiés, impact et lots concernés** — Session JWT synthétique locale et référentiels hors marché simulés en navigateur ; aucun accès distant, aucune migration modifiée, aucun commit/déploiement. L’ancien échec isolé N03 reste consigné sans nouvelle occurrence. Enchères interactives au lot 07, offres/arbitrages d’échange au lot 08, SSE/avis au lot 09.
- **Prochaine action précise** — Relire la reprise 06 et ses deux archives avant d’ouvrir le lot 07. Arrêt après restitution.
