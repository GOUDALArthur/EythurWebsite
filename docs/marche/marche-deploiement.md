# Marché des transferts · Installation et reprise du lot 01

État de référence et résultats dans la [recette](marche/marche-lot-01/marche-01-recette.md). Les scripts SQL du module `backend-root/inazuma-tcg` contiennent leur propre transaction. Aucune bascule distante n’est autorisée par cette recette.

## Reproduire sur Windows

Depuis la racine du dépôt, avec JDK 21, Node 24 et npm. Exécuter dans une session dédiée sur poste isolé. Le cluster éphémère accepte les connexions locales sans mot de passe pendant le test. Le port doit être libre. Ne jamais utiliser un serveur existant. Le test historique `LineupPostgresTest` se fie au seul port. Le contrôle préalable du répertoire est donc nécessaire même en lançant toute la suite. Les rôles SQL n’ont aucun lien avec les secrets de l’application.

```powershell
$ErrorActionPreference = 'Stop'
$root = (Get-Location).Path
$d = (New-Item -ItemType Directory -Path "$env:TEMP/market01-$([guid]::NewGuid())").FullName
Push-Location $d
try {
    npm.cmd install --ignore-scripts --no-audit --no-fund @embedded-postgres/windows-x64@17.12.0-beta.19 pg@8.23.1
    if ($LASTEXITCODE) { throw 'npm' }
    $bin = "$d/node_modules/@embedded-postgres/windows-x64/native/bin"
    & "$bin/initdb.exe" -D data -U postgres -A trust -E UTF8 --locale=C
    if ($LASTEXITCODE) { throw 'initdb' }
    $ctl = Start-Process -FilePath "$bin/pg_ctl.exe" -WorkingDirectory $d -WindowStyle Hidden -PassThru `
        -ArgumentList '-D data -l pg.log -o "-h 127.0.0.1 -p 55741 -c cluster_name=inazuma_market_disposable" -w start'
    $ctl.WaitForExit()
    if ($ctl.ExitCode) { throw 'pg_ctl' }
    try {
        @"
const pg = require("pg")
const db = new pg.Client({host:"127.0.0.1",port:55741,user:"postgres",database:"postgres",ssl:false})
;(async()=>{
  await db.connect()
  const {rows:[r]}=await db.query("select current_setting('cluster_name') as tag,current_setting('data_directory') as dir,host(inet_server_addr()) as ip")
  const path = require("path")
  if (r.ip!=="127.0.0.1" || r.tag!=="inazuma_market_disposable" ||
      path.resolve(r.dir)!==path.resolve("data")) throw Error("wrong cluster")
  await db.query("create role anon; create role authenticated; create role service_role bypassrls; create role market_inherited; grant market_inherited to authenticated")
  await db.end()
})()
"@ | node
        if ($LASTEXITCODE) { throw 'cluster ou rôles' }
        $env:INAZUMA_TEST_PG_PORT = '55741'
        Set-Location "$root/backend-root"
        .\gradlew.bat test :site-backend:compileKotlin --rerun-tasks
        if ($LASTEXITCODE) { throw 'Gradle' }
        $suites = Get-ChildItem inazuma-tcg/build/test-results/test/TEST-*.xml | ForEach-Object {
            ([xml](Get-Content -Raw -Encoding utf8 $_.FullName)).testsuite
        }
        $suites | Format-Table name,tests,failures,errors,skipped
        foreach ($name in 'MarketPostgresTest','LineupPostgresTest') {
            $suite = $suites | Where-Object name -Like "*.$name"
            if (!$suite -or [int]$suite.tests -lt 1 -or [int]$suite.skipped -ne 0) { throw $name }
        }
    } finally {
        Remove-Item Env:INAZUMA_TEST_PG_PORT -ErrorAction SilentlyContinue
        & "$bin/pg_ctl.exe" -D "$d/data" -m fast -w stop
    }
} finally { Pop-Location }
```

Pour une itération ciblée, remplacer la commande Gradle par `.\gradlew.bat :inazuma-tcg:test --tests "*MarketPostgresTest" --rerun-tasks` et ne contrôler que ce rapport. Les bases aléatoires sont supprimées en fin de cas. Les fichiers temporaires et le journal PostgreSQL restent sous `$d`. Les erreurs attendues des tests négatifs apparaissent dans ce journal. Le rapport JUnit fait foi. Les plans sont dans `system-out` du XML du marché.

## Prérequis d’une future bascule

1. Obtenir l’autorisation distincte, identifier l’instance et le rôle de migration. Tester la restauration sur copie isolée. Suspendre toutes les écritures, y compris les tâches et anciens serveurs. Prévoir le serveur compatible avant réouverture.
2. Comparer les signatures, corps, politiques et ACL aux constats de la recette sur PostgreSQL 17. Vérifier les rôles parents, les privilèges par défaut et la capacité effective du compte JDBC. Les fonctions sont invoker. Tester l’accès aux compositions, techniques, modèles, ressources, cartes et à `fuse_card`. Pour les nouveaux objets, prévoir SELECT des référentiels, SELECT et INSERT sur propriétaires et témoin, DML métier ciblé et usage des séquences. RLS sans politique client impose un chemin serveur privilégié maîtrisé. Tester ce chemin sous l’identité réelle. Ne pas attribuer automatiquement BYPASSRLS ni les droits du propriétaire.
3. Avec autorisation de lecture des données, contrôler au minimum les agrégats suivants avant installation. Examiner aussi les badges face aux apprentissages et les placements incohérents. Suspendre en cas d’écart. Conserver les verrous inexpliqués et demander arbitrage. Aucun crédit ni profil automatique.

```sql
SELECT count(*) FILTER (WHERE gold < 0) AS negative_gold FROM public.user_data;
SELECT count(*) FILTER (WHERE c.is_locked) AS locks_to_explain,
       count(*) FILTER (WHERE d.user_id IS NULL) AS cards_without_profile,
       count(*) FILTER (WHERE NOT isfinite(c.obtained_at)) AS invalid_dates,
       count(*) FILTER (WHERE c.is_maxed AND NOT c.is_upgraded) AS inconsistent_badges
FROM public.user_card c LEFT JOIN public.user_data d USING (user_id);
```

4. Si les objets actifs correspondent à l’audit, appliquer uniquement `migrations/20261225154404_market.sql`, avec arrêt à la première erreur (`psql -X -v ON_ERROR_STOP=1 -f` suivi du fichier, sur connexion préalablement identifiée). Ne jamais rejouer les renommages historiques sur le schéma actif. Les scripts de test sont réservés au cluster jetable.
5. Contrôler après installation les deux différences d’ensembles entre `(id,user_id,obtained_at)` et `(user_card_id,user_id,acquired_at)`, les soldes et verrous par rapport à la sauvegarde, zéro réservation, délais nuls, référentiels, ACL effectives, fonctions et déclencheurs. Maintenir les écritures suspendues jusqu’au feu vert de la revue serveur.

## Échec et retour

Avant validation, annuler la transaction ou fermer la connexion, corriger la cause et reprendre du début après contrôle des objets. Un délai de verrou de 10 s interrompt les scripts. Vérifier le résultat en catalogue en cas de perte de connexion au commit.

Après validation, le seul retour prévu est `rollback/20261225154404_market.sql` sous le même rôle, pendant la fenêtre sans activité et sans dérive de schéma, rôles ou droits. Il restaure les privilèges vérifiés, y compris l’ancien UPDATE de colonne sur `is_locked`. Cela réintroduit le risque client du lot 00. Garder la maintenance jusqu’à décision. Ne pas enchaîner avec le retour de fusion.

Le témoin `market_activity` est transactionnel et persiste après nettoyage. Toute écriture de propriétaire après reprise, y compris une acquisition ordinaire ou une destruction, toute mutation d’annonce, de résultat ou de commande et tout changement de verrou, de réservation ou de délai condamnent prudemment le retour. Le script recoupe aussi l’état courant et l’historique sous verrous exclusifs. Il ne couvre pas les manipulations administratives hors contrat (désactivation de triggers, TRUNCATE, altération des ACL). Si une preuve manque, si le retour refuse ou si une activité a commencé, conserver l’état, privilégier une correction en avant ou une restauration coordonnée avec réconciliation des écritures. Ne jamais vider le témoin ni forcer les suppressions.
