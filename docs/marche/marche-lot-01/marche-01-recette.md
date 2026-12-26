# Marché des transferts · Recette du lot 01

**25 décembre 2026 · À relire.** Les deux chemins passent sur PostgreSQL local jetable. 21 tests exécutés et réussis, aucun échec, aucune erreur, aucun cas ignoré. Aucune écriture distante, lecture de données métier distantes, modification applicative, livraison ou création de commit. Arrêt avant le lot 02.

## Périmètre et fichiers

Révision `9749bd116c5171cab4ffdfdcb544c08090b5d436`. Seul `AGENTS.md` racine trouvé dans le périmètre. Même HEAD que le lot 00. État court initial de 69 modifications, deux suppressions, un renommage également modifié et 119 entrées non suivies. Empreinte initiale `git status --porcelain=v1 -uall | git hash-object --stdin` sous PowerShell UTF-8, `fea78a9b3e1cdd0ee8e7e9728485c9e4ff390e69`. Elle diffère du relevé 00. Les documents se trouvent maintenant sous `docs/marche` dans cet arbre non suivi. L’audit ne fournit pas de diff exhaustif des contenus non suivis. Les deux scripts historiques, le retour de fusion, les tests et la fixture de composition ont été réexaminés et conservés.

Sous `backend-root/inazuma-tcg/`, neuf créations.

- `migrations/20261225154404_market.sql` et `rollback/20261225154404_market.sql`
- `src/test/kotlin/inazuma/service/MarketPostgresTest.kt`
- `src/test/resources/market-fixture.sql`, `src/test/resources/market-active.sql` et `src/test/resources/market-data.sql`
- `src/test/resources/market-schema.sql`, `src/test/resources/market-volume.sql` et `src/test/resources/market-plans.sql`

Documentation créée dans `docs/marche-deploiement.md` et `docs/marche/marche-lot-01/marche-01-recette.md`. Mise à jour de `docs/marche/marche-suivi.md`. [Procédure PowerShell reproductible, prérequis, retour et reprise](../../marche-deploiement.md).

## Recontrôle distant

Correspondance de « Inazuma TCG » par `list_projects`, `supabase-inazuma.get_project_url` et référence du serveur dans `.ai/mcp/mcp.json`. PostgreSQL 17.6. SELECT via `execute_sql` sur catalogues, privilèges effectifs, politiques, contraintes, index, déclencheurs, fonctions, ACL par défaut et versions du registre uniquement. Aucun besoin d’interroger Auth.

Les observations du §3 de l’architecture sont confirmées. La liste publique ne contient pas les relations du marché. Le registre ne mentionne que `20261222135206 add_teambuilder_rls_policies` et `20261222135513 index_teambuilder_foreign_keys`. Les fonctions invoker à chemin vide sont présentes. Les empreintes MD5 des corps sans blancs correspondent aux fichiers locaux, `9d39749a6f7ec81808248ff58eb8ffa8` pour le détachement et `e155e94d4cc327340d5a568180ce519e` pour la fusion stricte. Ces empreintes servent à détecter une dérive de définition. Le déclencheur de détachement actif intervient avant DELETE ou UPDATE OF user_id.

Les deux clients disposent de larges ACL de table sur `user_data`, tempérées par RLS. Seul `authenticated` a UPDATE de colonne sur `user_card.is_locked` et `is_favorite`. Les deux clients sont sans BYPASSRLS et sans EXECUTE de fusion. `service_role` dispose de BYPASSRLS, de l’exécution et des droits de table. Les droits par défaut incluent les clients sur tables, séquences et fonctions. Aucun rôle JDBC effectif déduit de ces observations.

## Exécution locale

- Inspection avec `git rev-parse HEAD`, `git status --short`, `rg --files --hidden -g AGENTS.md`, `Get-Content` et comparaison des signatures. `npx.cmd --yes supabase --version` (3.8.0) puis `npx.cmd --yes supabase migration new market` dans un répertoire temporaire pour le nom versionné.
- Installation hors dépôt de `@embedded-postgres/windows-x64@17.12.0-beta.19` et `pg@8.23.1` par npm. `initdb -D data -U postgres -A trust -E UTF8 --locale=C` puis `pg_ctl` sur `127.0.0.1:55741`. Vérification du nom `inazuma_market_disposable`, de l’adresse et du répertoire avant création des rôles et lancement des tests. Aucune configuration JDBC applicative utilisée.
- Depuis `backend-root` avec `$env:INAZUMA_TEST_PG_PORT='55741'`, `.\gradlew.bat :inazuma-tcg:test --tests "*MarketPostgresTest" --rerun-tasks` puis `.\gradlew.bat test :site-backend:compileKotlin --rerun-tasks`. Compilation réussie. Avertissements existants de dépréciation Gradle et appel sûr superflu dans `PositionDTO.kt:16`. Auth et site-backend sans sources de tests.
- Première itération ciblée de quatre tests, deux échecs de recette corrigés. Le changement de type de token était bloqué par sa politique avant la migration, donc le test altère maintenant matches_played. La comparaison emploie le rang des colonnes visibles, car PostgreSQL conserve les numéros physiques des colonnes supprimées. Deuxième ciblage de onze tests réussi, puis ajout des contrôles complémentaires et suite complète.
- Lecture des `backend-root/inazuma-tcg/build/test-results/test/TEST-*.xml` avec `Get-Content -Raw -Encoding utf8` et conversion `[xml]`. Rapports HTML sous `backend-root/inazuma-tcg/build/reports/tests/test/`. Bases de test supprimées, seules postgres et les deux templates restaient au contrôle du premier cluster. Arrêt par `pg_ctl -m fast -w stop`.

- Relecture du bloc PowerShell du guide par exécution dans une session dédiée. Avec redirection du journal, le premier essai restait en attente après le démarrage de PostgreSQL. Arrêt de cette instance locale vérifiée, puis correction par lancement de pg_ctl via Start-Process et attente du seul processus de contrôle. Nouvelle exécution du guide sur un cluster neuf réussie en 31 s pour Gradle, mêmes décomptes XML et arrêt confirmé.
- Contrôle final avec `git diff --check` ciblé, examen des fichiers non suivis et comparaison de l’empreinte de statut hors onze créations du lot. Empreinte initiale retrouvée. Le suivi, déjà non suivi, a été modifié par sections en conservant le journal 00.

| Suite | Exécutés | Réussis | Échecs et erreurs | Ignorés |
|---|---:|---:|---:|---:|
| MarketPostgresTest | 12 | 12 | 0 | 0 |
| LineupPostgresTest.lifecycle, dont verifyLifecycle et verifyFusion | 1 | 1 | 0 | 0 |
| LineupRulesTest | 4 | 4 | 0 | 0 |
| TechniqueTransferTest | 4 | 4 | 0 | 0 |
| **Total** | **21** | **21** | **0** | **0** |

## Preuves de recette

| Contrôle | Résultat observé |
|---|---|
| 01, 11 · Installation et retour | Quatre installations initiales, chaque chemin vide puis prérempli. Reconstruction avec `20261221_teambuilder.sql` puis `20261223112526_fusion.sql`, ou schéma actif synthétique puis marché seul. Le second chemin réutilise les corps de fonctions contrôlés et la contrainte Unicode du titre, sans exécuter les migrations historiques. Catalogues annexes réduits aux clés utiles. Même signature logique de colonnes, défauts, identités, contraintes, index, politiques, ACL, fonctions et triggers. Référentiels contrôlés séparément. Retour avant activité puis réapplication identiques. Ancien verrou conservé. Retour refusé après activité, même après nettoyage. |
| 02 · Échec atomique | Déclencheur absent, type incompatible, politique supplémentaire, gold négatif, droit de verrou hérité ou SELECT hérité par défaut. Diagnostic, annulation et comparaison du schéma puis succès après retrait de l’anomalie. |
| 03, 04 · Ressources et rôles | Gold 5 000 000 000, token 71, badge 9 préservés. Réservation zéro et totale, refus négatif, dépassement et débit incompatible. SET ROLE avec deux sujets, anon et service_role distinct de postgres. Favori personnel sur carte verrouillée, tiers sans effet, écritures mixtes et accès privés refusés, profil initial personnel à zéro, relecture serveur. Contrôle RLS et ACL des 17 tables ajoutées, essais de séquence et fonction. |
| 05, 06 · Propriété et fusion | Reprise exacte et insertion, réécriture sans effet, A → B → C daté, retour à A rejeté avec annulation de tout le lot et des détachements. Modèle bigint, finition, huit matchs, apprentissage et refus conservés. Lecture de technique transférée. Deux équipes invalidées et témoin intact. Destruction verrouillée, publiée ou validée refusée. Fusion refusée, réussie puis annulée, enfin validée avec suppression complète des offres PENDING et REJECTED du donneur, placements, apprentissage et historique ciblés. |
| 07, 08 · Annonces et ensembles | COMMIT réel ou SET CONSTRAINTS ALL IMMEDIATE. Zéro et deux enfants, déplacement, suppression isolée, mauvais parent, dates et prix invalides refusés. Racine supprimable. Unicité ouverte commune, refus multiples, recouvrement, publication unique, quatre variantes UP/MAX, doublons et quantité invalide contrôlés. |
| 09 · Nettoyage | Résultats écrits avant suppression des racines. Dépendances temporaires disparues, vente, historique, avis et commande autonomes conservés. Deux destinataires permis, doublon par destinataire et réemploi de commande rejetés. Dénouement simulé par écritures de fixture, sans moteur de règlement. |
| 10 · Concurrence | Deux connexions indépendantes, attente constatée via pg_blocking_pids avant libération, borne de détection 5 s, verrou 8 s hors migration. Publication double et PENDING contre VALIDATED sur même auteur et annonce. Insertion avant verrouillage de reprise puis insertion bloquée pendant la migration. États finaux vérifiés après commit et rollback de la première transaction, reprise après migration annulée. |
| 12 · Non-régression | Cycle PostgreSQL historique exécuté, compilation Kotlin et tests du tableau ci-dessus réussis. |

### Index et plans

`EXPLAIN (ANALYZE, BUFFERS)` après ANALYZE sur 12 000 annonces dont 6 000 enchères, 6 000 offres, 12 000 favoris, avis et commandes de chaque sorte. Plans visibles dans la sortie XML de `plans`. Sur la première suite complète, les réveils par phase et limite 30 utilisent `ad_start`, `ad_end` et `ad_decision` (0,112, 0,021 et 0,025 ms). Employer les prédicats littéraux correspondant aux index partiels et contrôler les plans préparés du futur serveur.

- `ad_seller`, `bid_participant`, `trade_offer_author` et `trade_offer_decision` pour vendeur, participations et arbitrage. `trade_offer_open` impose l’unicité ouverte. La clé unique des montants sert au maximum en parcours inverse.
- `user_card_owned_model` pour la sélection possédée, `to_form_card` et la clé unique de `to_sell` pour la recherche inverse, `favorite_ad_count` pour le compteur et la cascade. Les clés composées couvrent les parcours directs.
- `market_notification_recipient` pour le récapitulatif, `market_notification_expiry` et `market_command_expiry` pour les purges. Les 15 accès ciblés passent par index. Le tri de prix COALESCE fait un parcours séquentiel avec tri top-N de 26 ko, 1,205 ms sur 6 000 lignes. Index d’expression différé en attendant la requête filtrée réelle. Mesures locales sans garantie de débit distant.

## Contrat transmis au lot 02

La [migration](../../../backend-root/inazuma-tcg/migrations/20261225154404_market.sql) fixe les colonnes exactes et les FK. Schéma public, identités bigint, dates timestamptz, UUID utilisateurs externes sans FK de profil.

- `ad_state` 1 SCHEDULED, 2 ACTIVE, 3 AWAITING_DECISION. `trade_offer_state` 1 PENDING, 2 VALIDATED, 3 REJECTED, 4 ACCEPTED. Le prédicat ouvert porte sur 1 et 2. Les fonctions de spécialisation verrouillent la racine à validation et refusent les déplacements. Créer parent et enfant ensemble. Les deux versions bigint commencent à 1. Le service doit comparer la version attendue, incrémenter à chaque évolution visible et actualiser `trade_offer.updated_at`.
- **Référentiel technique des avis.** `market_notification_type` fixe 1 AUCTION_WON, 2 AUCTION_SOLD, 3 TRADE_COMPLETED, 4 AUCTION_UNSOLD. `market_notification(event_id,user_id)` unique, événement UUID stable, payload JSONB objet minimal et anonyme. Filtrage et purge à sept jours, acquittement ciblé après présentation. Annulation volontaire en ligne seulement.
- **Registre technique des commandes.** `market_command(user_id,operation_id)` PK UUID, `request_hash` texte non vide, `result` objet JSONB minimal et `expires_at`. Comparer l’empreinte, refuser une demande divergente, rejouer uniquement la réponse autorisée. Définir une validité technique distincte des avis et vérifier l’âge de la demande même après purge de la clé.
- **Garde opérationnelle.** `market_activity` est un témoin privé d’une ligne au plus, sans identifiant métier. Le premier marquage validé interdit le retour même si les tables ont été vidées ensuite. L’initialisation des propriétaires précède son installation. Un rollback transactionnel annule le marquage.
- `market_acquire` ajoute le triplet courant après insertion ou cession réelle, sans ignorer les conflits. Le service modifie ensemble user_id, obtained_at, favori, délai et verrou justifié. `detach_lineup_card` reste seul responsable des placements. `market_destroy_card` refuse les engagements et retire les offres entières P/R avant destruction. En cession ou verrouillage, nettoyer les autres P dans le service, préserver les R. La fusion conserve le recalcul Kotlin des compositions.
- Traiter `23505` selon la contrainte (ancien propriétaire, publication, offre ou rejeu), `23503` pour les références et `23514` pour les invariants. Annuler intégralement sur conflit. Reprises bornées de transactions complètes pour `40001` et `40P01`. Mesurer l’hypothèse du verrou consultatif commun sur le pool de trois connexions. Ordre et relecture sous verrou selon architecture §4. Tailles, sommes, exclusions croisées, première mise et prix courant, délais et phases restent applicatifs.
- Convertir bigint en Long et sécuriser les frontières JSON. Contrôler le disponible avant débit des boosters et avant gains, y compris les mutations debug absolues et relatives. Bloquer les apprentissages et transferts sous verrou avant consommation. Favori, compositions et matchs restent autorisés. Localiser le chemin d’incrément des matchs et l’origine du crédit initial, tous deux encore inconnus. Maintenir le profil absent sans création ni dotation inventée.

**Limites de la validation.** Test local 17.12 sur données synthétiques, sans mesure distante. Le rôle JDBC, les agrégats réels, la sauvegarde restaurable, la suspension des écritures et le serveur compatible restent des conditions de bascule. Aucun test de parcours applicatif du marché ni de client Vue dans ce lot. Prochaine action, relire ce lot avant d’ouvrir le 02.
