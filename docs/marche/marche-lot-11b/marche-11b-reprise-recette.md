# 11B · recette de reprise du 29 décembre 2026

## Périmètre et état reçu

HEAD `68dcb72787f17674e8d216d574a88f80eaeaf31a`, index sans différence. État complet avec non suivis consigné hors dépôt. Copie préalable sous `D:\DEV\b11-r729\before`, hors caches et fichiers privés. Comparaison binaire après intervention sur 269 fichiers backend, 238 frontend et les 8 pièces reçues du dossier 11B. Seuls InazumaDatabaseConfig.kt et InazumaLocalConfigAndRelayTest.kt ont changé dans cet ensemble. Les six outils sont nouveaux. Le vérificateur de référence 11A exécuté sur le dépôt donne 27 identités LF, une inclusion vérifiée et une divergence InazumaModule.kt déjà présente dans l’état reçu, conservée. Aucun appel aux projets Supabase, aucune modification persistante de base du projet. Les opérations SQL concernent exclusivement le cluster temporaire créé à partir des fixtures locales.

## Session de référence · preuves dans session/

Le lanceur PowerShell a exécuté Gradle 8.14.9 hors ligne sur une copie de backend-root avec `:site-backend:run`, un script init temporaire et un unique argument Java `-config=<chemin absolu de la copie>/site-backend/bench.conf`. Voir ktor.log, setup.log, verify.log et vite.log. Le fichier est copié de application-local.conf.example. PostgreSQL 17.12 écoute sur 127.0.0.1:55434. Le contrôle JDBC compare le system_identifier lu dans pg_control, le répertoire réel, le nom du cluster, l’adresse, le port, la base courante, le rôle et les listes de bases et rôles avant et après préparation. Deux bases bench_auth et bench_tcg. Les connexions pool et relais ont des ApplicationName distincts. Seul localOnly impose désormais la même adresse et le même port en plus de la même base. Le test localRelayRejectsAnotherClusterWithSameDatabaseName et le contrôle de ports distincts hors local couvrent les deux cas.

Dans check.json, deux contextes Edge remplissent le formulaire de Login et arrivent sur /inazuma/market. Soldes rendus 2 000 (0) et 777 (0). Beta publie la carte 301 par deux POST authentifiés depuis sa session navigateur, sans automatisation des clics de l’éditeur. L’accusé de publication ne renvoie que ok. Le test trouve l’unique carte Gardien Local 11B, lit son data-ad-id réel et cible son élément ad-price, dernier span. Aucun rafraîchissement ni modification du store.

| Heure Unix en ms | Observation côté Alpha |
|---:|---|
| 1798534538293 | Annonce 1, prix 25, une occurrence |
| 1798534539071 | Après NOTIFY, prix 35, une occurrence |
| 1798534539597 | COMMIT de 55 sans notification, relais 3796 déjà terminé |
| 1798534539598 | Nouvelles connexions de nouveau admises |
| 1798534539699 | Motif relay_reconnected reçu sur le flux existant |
| 1798534539719 et 1798534539727 | GET /api/inazuma/market/ads, HTTP 200 |
| 1798534539767 | Prix 55, une occurrence |
| 1798534540651 | ad.updated après le NOTIFY réel pour 75 |
| 1798534540771 | Prix 75, une occurrence, puis interruption du flux HTTP |
| 1798534541363 | Nouvelle réponse HTTP 200 sur /events |
| 1798534541428 | Prix 75, une occurrence après reprise HTTP |

La barrière est limitée au banc. Une connexion ouverte sur postgres interdit les nouvelles connexions à bench_tcg avant pg_terminate_backend avec attente. Une connexion TCG déjà ouverte modifie la version et le prix dans une transaction. Le bloc finally rouvre l’accès après le commit. Le nouveau PID du relais 13256 est observé après le rendu de 55, puis identique après la reprise HTTP. Les PID du pool sont 29004, 34020 et 36268. La trace indique les instants d’observation, sans prétendre dater la création exacte du nouveau PID. Les marqueurs SSE sont lus dans une copie du flux fetch. Plusieurs mentions de resync dans le texte ne constituent pas un décompte de trames. La coupure HTTP utilise AbortController sur la requête du navigateur. Les deux prérequêtes GET avec Authorization et Last-Event-ID donnent 200 pour 5183 et 403 pour 5184. Le navigateur de l’origine refusée ne peut pas lire le flux.

## Isolation, redémarrage et incidents

Les seules origines HTTP observées dans les deux pages applicatives sont 127.0.0.1 sur 5183, 54321 et 8080. Le contrôle négatif utilise une page séparée sur 5184. Le lanceur part d’une liste fermée de variables, écarte les .env, fixe les quatre VITE_* et modifie uniquement la copie de Login et de vite.config.ts. La preuve redemarrage/isolation.json provient d’une requête PowerShell à /login et d’une inspection de la copie. La CSP est envoyée au navigateur manuel. Aucun routage Playwright ne masque les destinations des pages. La tentative de lancer le banc avec des variables VITE_* volontairement polluées a été bloquée par le contrôle d’exécution avant démarrage. L’isolation est vérifiée par le code, la copie servie et les destinations réelles, sans prétendre avoir exécuté cette injection.

Après la sortie du premier processus check, smoke.json confirme deux nouvelles connexions. cleanup.json confirme le retrait de la copie et la libération des ports. Un second start sans option de chemin a rejoué check, smoke et stop. Les preuves correspondantes sont exclusivement dans redemarrage/. La commande failure a ensuite déclenché une exception volontaire après vérification SQL, code 1, avec nettoyage confirmé dans erreur/. L’interface IntelliJ est **non testée**.

Les essais restent séparés. Le premier passage de suites sur PostgreSQL 19 a révélé une différence de signatures de schéma, un test de variable absente faussé par l’environnement, et un mauvais échappement du chemin du préchargement Node. Le passage corrigé privilégie PostgreSQL 17, retire les variables locales du processus de test et utilise des séparateurs / dans NODE_OPTIONS. Le premier lancement interrompu avant PostgreSQL est dans essai-port/. L’essai navigateur initial s’est arrêté à 35 car PostgreSQL refuse de bloquer les connexions depuis la base concernée. La barrière passe depuis par postgres. Les anciens journaux de nettoyage peuvent signaler les ports d’autres essais simultanés. Aucun processus tiers n’a été arrêté.

## Compilation et décompte

La copie exclut les anciens build, .gradle, .kotlin, dist et tsbuildinfo. Les caches de modules et de distribution locaux permettent le mode hors ligne. Les résultats des suites et des simulations sont sous reprise/. Node 24.22.1 exécute realtime.test.mjs depuis la racine de la copie. Les quatre simulations utilisent Edge via le préchargement, même si leurs messages historiques indiquent Chrome. Les simulations n’établissent pas la preuve du relais.

`npm run build` a réellement renvoyé 2 après 12 254 ms. Les 13 diagnostics TS2304 concernent axios dans src/modules/pcm/api/pcmApi.ts. La commande indépendante `vite build` a renvoyé 0 après 12 080 ms. Aucune exclusion TypeScript ni modification PCM. Le contrôle reprise/scan.json couvre les deux ressources du JAR et les fichiers texte JS, CSS et HTML du dist reconstruit. Le navigateur interactif utilise Gradle et Vite en développement. Le contrôle négatif de démarrage utilise le JAR.

## Diff et archive

L’état exact précédant le 11B initial n’est pas établi. Le patch reçu est conservé dans l’original, sans tenter de le réparer à partir de HEAD. Dans le ZIP de reprise, diff/reprise.patch provient de git diff --no-index --binary --no-prefix entre deux arbres dédiés construits depuis les octets reçus et finaux. Les créations y figurent. Le répertoire recu contient les versions nécessaires à l’application isolée. Depuis une extraction neuve hors dépôt, exécuter `python .\verifier.py`. Le script recalcule les empreintes, contrôle les chemins du CSV, les rapports et chronologies, recherche des motifs sensibles puis applique git apply -p1 --check et git apply -p1 dans une copie temporaire. Les fichiers obtenus sont comparés octet par octet aux sources finales. inventaire.json couvre tous les fichiers sauf lui-même. Les empreintes vérifient l’intégrité interne. Le filtrage par motifs ne garantit pas la détection de toute valeur privée arbitraire. Les sources sont un complément au dépôt, sans application.conf utilisateur, dépendances, bases, binaires ni captures privées.
