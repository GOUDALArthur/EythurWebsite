# Marché 11B · banc local Windows

## Avant le premier lancement

Utiliser la copie de travail reçue avec les fichiers de reprise. Le ZIP de preuves n’est pas un dépôt complet. Depuis la racine contenant `backend-root`, `frontend` et `tools`, lancer les commandes ci-dessous dans PowerShell. Aucune modification du profil PowerShell, de .env ou de .idea. Conserver le même compte Windows et le même TEMP entre terminaux.

Prérequis hors ligne utilisés sur le poste

- Python 3.13 (`python.exe`), JDK 21 (`java`, `javac` dans PATH), Node 24 et npm, Microsoft Edge et le répertoire du module playwright-core.
- PostgreSQL 17 avec initdb, postgres, pg_ctl, bibliothèques et répertoire share. Version de référence 17.12. Le banc crée un cluster neuf avec authentification trust limitée à 127.0.0.1. Utiliser uniquement sur un poste de confiance, sans autre utilisateur non fiable. Le rôle postgres du banc est administrateur. Ne jamais donner un répertoire de données au lanceur.
- Dépendances locales déjà installées dans frontend/node_modules. Cache Gradle utilisateur déjà alimenté avec la distribution 8.14.9, generated-gradle-jars, modules-2, plugins du projet et JDBC PostgreSQL 42.7.2. Prévoir plusieurs Go libres dans TEMP. Aucun téléchargement de dépendances par le lanceur.
- Les chemins sont découverts dans PATH, le cache Gradle, node_modules et les installations npm locales sous TEMP. Si plusieurs versions existent, préférer des chemins connus. Exemple d’options à ajouter après start ou test, en adaptant les chemins aux installations locales.

```powershell
-PgBin 'C:\Program Files\PostgreSQL\17\bin' -NodeDir 'C:\Program Files\nodejs' -Playwright 'D:\Outils locaux\node_modules\playwright-core' -GradleHome "$HOME\.gradle"
```

## Démarrer et jouer

Dans un premier terminal à la racine du dépôt, garder le lanceur ouvert.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\market11b\bench.ps1 start
```

Attendre l’URL affichée après la compilation Gradle, qui peut prendre plusieurs minutes. Les journaux sont dans le répertoire temporaire suffixé -logs indiqué dès le départ. Les ports doivent être libres. PostgreSQL écoute sur 55434, Auth HTTP sur 54321, Ktor sur 8080, Vite sur 5183. Le contrôle négatif utilise 5184. Tous ciblent 127.0.0.1.

Ouvrir [la connexion au marché](http://127.0.0.1:5183/login?redirect=/inazuma/market) dans deux profils de navigateur vierges, par exemple une fenêtre normale et une InPrivate. Deux onglets d’un même profil partagent la session. Choisir la connexion par adresse électronique.

| Compte synthétique | Mot de passe de démonstration | Golds (bloqués) |
|---|---|---|
| alpha@local.invalid | local-bench-pass | 2 000 (0) |
| beta@local.invalid | local-bench-pass | 777 (0) |

Avec Beta, publier une enchère sur une carte libre, par exemple Gardien Local 11B, départ 25, réserve 100, durée 60 minutes. Observer la carte depuis Alpha sans recharger. Les trois cartes de Beta sont synthétiques. Le serveur Auth reste actif après les contrôles. Il couvre connexion, utilisateur et déconnexion. Après expiration du jeton d’une heure, se reconnecter. Ne pas utiliser de compte réel.

## Contrôler et arrêter

Depuis un second terminal à la même racine, sur une session neuve, avant toute publication manuelle, exécuter une seule fois check. Ce contrôle réserve la carte 301, change son prix et coupe le relais du banc. Pour un simple contrôle des connexions, utiliser uniquement smoke. Les navigateurs de contrôle se ferment automatiquement. Les services restent disponibles jusqu’à stop.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\market11b\bench.ps1 check
powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\market11b\bench.ps1 smoke
powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\market11b\bench.ps1 stop
```

Attendre dans le premier terminal `remaining: []` et `removed: True` (clés entre apostrophes). Seuls les journaux sont conservés. Une nouvelle commande start crée des bases neuves. En cas d’erreur consulter le dernier journal nommé, notamment ktor.log, setup.log ou vite.log. Ne pas fermer brutalement le terminal superviseur. stop lui adresse une demande dans TEMP, sans tuer les processus par nom ou numéro de port. Si le superviseur est tué de force, stop ne saura pas récupérer la session. Ne pas supprimer un verrou ni arrêter un processus sans vérifier son origine.

## Variante IntelliJ · interface non testée

Lancer `powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\market11b\bench.ps1 ide`. Les services annexes démarrent seuls. Relever les chemins absolus imprimés pour cette session.

1. Ouvrir la copie temporaire backend-root affichée par cwd dans une fenêtre séparée. Utiliser Gradle hors ligne, JDK 21 et le Gradle user home isolé affiché. Ne pas réutiliser une configuration Supabase. Ne pas enregistrer les valeurs dans la configuration privée du projet original.
2. Dans une exécution Gradle temporaire de cette copie, choisir le répertoire cwd et la tâche `:site-backend:run`. Charger le fichier temporaire ide.env via le champ des fichiers d’environnement, sans héritage des variables du poste. Ce fichier contient le secret éphémère commun. Ne pas le copier dans le dépôt ni l’envoyer. Pour obtenir les arguments exacts même avec des espaces, dans le second PowerShell exécuter

```powershell
$session = (Get-Content -Raw "$env:TEMP\market11b-session.lock\root").Trim()
$cwd = (Resolve-Path "$session\backend-root").Path
$conf = (Resolve-Path "$cwd\site-backend\bench.conf").Path
$cwd
"-config=$conf"
":site-backend:run --offline --no-daemon --args='`"-config=$conf`"'"
```

3. Attendre la réponse de Ktor sur 8080 avant d’ouvrir le lien. Arrêter la tâche dans IntelliJ, fermer la copie temporaire puis exécuter stop. En mode start, le lanceur transmet le même argument absolu à JavaExec avec un script Gradle temporaire `-I`. La saisie dans IntelliJ reste non testée.

## Front et tests

Le lanceur sert la copie temporaire frontend avec `node_modules\.bin\vite.cmd --host 127.0.0.1 --port 5183 --strictPort`. Il définit VITE_BACKEND_URL à http://127.0.0.1:8080, VITE_API_BASE_URL à http://127.0.0.1:8080/api, VITE_SUPABASE_AUTH_URL à http://127.0.0.1:54321 et VITE_SUPABASE_AUTH_ANON_KEY à synthetic. Aucun .env repris, envDir désactivé et politique CSP sur la réponse Vite. Les imports distants de Login sont retirés de la copie. Ne pas servir directement le frontend utilisateur pour cette recette.

Après arrêt du banc, rejouer les contrôles sur une copie neuve. Le cluster des suites utilise 55432. Le code global de test reste non nul si npm run build échoue même lorsque vite build réussit. Consulter results.json, jvm.exit, les XML et les journaux. La commande failure provoque volontairement une erreur après initialisation et doit libérer les ressources.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\market11b\bench.ps1 test
powershell -NoProfile -ExecutionPolicy Bypass -File .\tools\market11b\bench.ps1 failure
```
