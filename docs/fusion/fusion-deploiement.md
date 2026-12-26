# Déployer la fusion cosmétique

## Avant la bascule

La migration est locale. Attendre la validation explicite du propriétaire avant toute écriture distante. Le changement de nom casse la compatibilité avec les anciennes versions du backend. Réserver une fenêtre de maintenance, suspendre les écritures et prévoir une sauvegarde restaurable de la base entière. Vérifier la restauration sur une base isolée et noter le point de reprise. Conserver les anciens artefacts applicatifs.

Dans la base Inazuma, contrôler les résultats suivants en lecture seule.

```sql
SELECT id, label, rank FROM public.card_rarity ORDER BY id;
SELECT id FROM public.player_card WHERE is_full_art ORDER BY id;
SELECT conrelid::regclass, pg_get_constraintdef(oid)
FROM pg_constraint WHERE confrelid='public.user_card'::regclass;
SELECT tgname, tgenabled, pg_get_triggerdef(oid) FROM pg_trigger
WHERE tgrelid='public.user_card'::regclass AND NOT tgisinternal;
SELECT pg_get_functiondef('public.detach_lineup_card()'::regprocedure);
SELECT grantee, privilege_type, column_name FROM information_schema.column_privileges
WHERE table_schema='public' AND table_name='user_card' AND privilege_type='UPDATE';
```

Conserver localement la liste des modèles compatibles pour comparaison. Le contrôle MCP a identifié les raretés 1 Commune, 2 Peu commune, 3 Rare, 4 Épique et 5 Légendaire. Les deux références sont `lineup_player.card_id` et `technique_learnt.user_card_id`. Le déclencheur actif `detach_lineup_card` supprime les placements et invalide provisoirement la composition. Revoir la migration si ces préconditions changent.

## Ordre

1. Vérifier la présence des objets de `backend-root/inazuma-tcg/migrations/20261221_teambuilder.sql`. Ils sont déjà présents sur la base examinée. Ne pas rejouer ce fichier. Sur une ancienne installation sans ces objets, appliquer d’abord cette migration après validation.
2. Après accord, exécuter une seule fois `backend-root/inazuma-tcg/migrations/20261223112526_fusion.sql` avec arrêt à la première erreur. Le script contient sa propre transaction. Il renomme la capacité du modèle, ajoute le coût et les trois booléens, limite les droits de modification et installe `public.fuse_card`.
3. Vérifier les droits avec le rôle réel de connexion JDBC. La fonction est `SECURITY INVOKER`. Son propriétaire peut l’appeler. Si le backend utilise un autre rôle privé, faire approuver et accorder explicitement EXECUTE à ce seul rôle serveur si nécessaire. Vérifier ses privilèges sur les tables et les politiques RLS. Aucun droit client de fusion directe. L’appel SQL seul ne remplace pas le recalcul Kotlin des compositions.
4. Redémarrer le backend puis publier le frontend compilé avec le même contrat. Invalider les anciens fichiers en cache et recharger les onglets ouverts. Rouvrir les écritures après les contrôles.

## Contrôles avant ouverture

```sql
SELECT id, fusion_cost FROM public.card_rarity ORDER BY id;
SELECT id FROM public.player_card WHERE can_be_full_art ORDER BY id;
SELECT count(*) FROM public.user_card WHERE is_foil OR is_prismatic OR is_full_art;
SELECT r, has_function_privilege(r, 'public.fuse_card(uuid,bigint,bigint,bigint[],bigint[],text)', 'EXECUTE') AS rpc,
       has_column_privilege(r,'public.user_card','is_foil','UPDATE') AS foil,
       has_column_privilege(r,'public.user_card','is_prismatic','UPDATE') AS prism,
       has_column_privilege(r,'public.user_card','is_full_art','UPDATE') AS full_art
FROM (VALUES ('anon'),('authenticated')) roles(r);
SELECT count(*) FROM public.lineup_player p LEFT JOIN public.user_card c ON c.id=p.card_id WHERE c.id IS NULL;
SELECT count(*) FROM public.technique_learnt t LEFT JOIN public.user_card c ON c.id=t.user_card_id WHERE c.id IS NULL;
```

Attendre les coûts 20, 10, 5, 2, 1, la même liste de modèles, zéro exemplaire amélioré avant la première fusion, tous les droits affichés à faux et zéro référence orpheline. Vérifier avec une session de test que la collection se charge et que la route d’un autre propriétaire est refusée. Réserver les essais destructifs à une copie de recette autorisée. Tester deux sessions simultanées, le refus sur conflit, le retour au bon exemplaire et le rechargement du teambuilder.

## Retour arrière

En cas d’erreur avant COMMIT, exécuter ROLLBACK dans la session si elle reste en erreur. Après COMMIT, suspendre le trafic. Si aucune fusion n’a été effectuée et que les colonnes sont encore vierges, la séquence ci-dessous peut être appliquée après validation. Elle restaure les droits observés sur cette base. Comparer les droits à la capture préalable sur toute autre installation.

Exécuter le script séparé `backend-root/inazuma-tcg/rollback/20261223112526_fusion.sql`. Sa garde refuse le retrait si des améliorations existent.


Si une fusion a pu être exécutée, le simple retrait des colonnes ne restitue ni les cartes consommées ni leurs apprentissages et placements. Restaurer la sauvegarde ou le point de reprise dans un environnement isolé, rapprocher les écritures intervenues depuis, valider l’intégrité puis basculer après accord. Aucun historique de fusion n’est créé. Restaurer les versions précédentes du backend et du frontend ensemble.

## Reproduire les tests

- Dans `backend-root`, utiliser un cluster PostgreSQL UTF‑8 local jetable écoutant sur 127.0.0.1. Créer les rôles de test sans connexion `anon` et `authenticated`. Le test utilise le compte postgres local sans mot de passe, crée une base temporaire et la supprime. Définir `INAZUMA_TEST_PG_PORT` puis lancer `./gradlew.bat test :site-backend:compileKotlin --rerun-tasks`. Sans cette variable, JUnit ignore le test d’intégration PostgreSQL.
- Dans `frontend`, avec Node 24, lancer `node --test tests/*.test.mjs` et `npm run build`. Pour préserver un répertoire dist local, ajouter `-- --outDir <dossier-temporaire-vide>`.
- Toujours depuis `frontend`, lancer `node tests/fusion.browser.mjs` avec Chrome installé et `playwright-core` accessible à Node. Pour utiliser un outillage externe, définir `NODE_PATH` sur son dossier node_modules. Le test démarre Vite sur 127.0.0.1 port 5488 et remplace les appels API et la session dans ce seul serveur de test. L’illustration provient des ressources du projet. Les tests de navigateur et de base sont séparés.
