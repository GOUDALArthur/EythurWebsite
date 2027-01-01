# Marché des transferts · 11B · Développement local

## 1. Objectif et décision

Le 11A est clos pour le périmètre local. L’utilisateur développe uniquement en local pour le moment. Fournir un démarrage reproductible du module depuis IntelliJ et la ligne de commande, avec une configuration explicite du relais PostgreSQL, des origines frontales et une recette isolée. Conserver l’utilisation habituelle de Kotlin, Ktor, Vue et des configurations du projet. Ne pas demander de choix d’hébergement pour avancer.

Le poste de développement et les bases de données sont deux questions distinctes. La configuration IntelliJ observée en 11A cible les deux projets Supabase distants. Le serveur lance automatiquement le relais et le traitement des échéances. Ne jamais démarrer le banc avec ces paramètres. Pour cette mission, utiliser uniquement les ressources locales jetables et des données et identités synthétiques. Ne pas changer les bases Supabase, ni démarrer de service relié à ces projets.

### État acquis

- Le premier accès authentifié initialise une ligne de jeu avec 2 000 golds, montant chargé depuis profile.conf. Les GET de profil et de solde conservent leurs contrats. Un profil existant reste intact. Le test d’initialisation observe le verrou entre transactions. Après interruption de la réponse, le rejeu retourne created=false. Après débit SQL synthétique de 600, le solde reste à 1 400.
- La revue des preuves du 11A confirme 46 résultats JVM dont 12 navigateurs intégrés, 84 Node, 4 simulations et 3 compilations, soit 137 succès. Les huit suites JVM indépendantes et la simulation Fusion étaient hors rejeu ciblé. Préserver les tests corrigés et les preuves 11A. Le test tactile D01 a connu un délai dépassé puis a réussi en relance. Noter toute récurrence sans attribuer une cause par hypothèse.
- HEAD de référence 68dcb72787f17674e8d216d574a88f80eaeaf31a. Au dernier relevé, 23 fichiers applicatifs ou de test modifiés et 6 non suivis, dont profile.conf, InazumaProfileRules.kt et inazumaProfileStore.ts. L’application complète ne se reconstruit donc pas à partir de ce seul HEAD. Les suppressions documentaires préexistantes appartiennent à l’utilisateur.
- Sur le projet TCG distant audité, le schéma du marché existe et le témoin market_activity est actif. Ne pas réappliquer la migration initiale ou son rollback sur ce projet, corriger le registre ou réinitialiser le témoin.

## 2. Conditions d’intervention

Lire les AGENTS.md applicables, l’audit 11A et ses compléments ainsi que les sources concernées. Retrouver les pièces dans les archives si elles ne sont plus suivies. Préserver les travaux utilisateur, les anciens livrables et frontend/dist. Aucun commit, ajout à l’index, rétablissement des suppressions, nettoyage global ou modification des fichiers personnels de configuration IntelliJ. Les changements locaux de code, tests, configuration modèle et documentation sont autorisés pour les objectifs ci-dessous. Aucun changement de schéma ni de règle métier. Aucun accès aux projets distants requis.

Avant modification, relever le HEAD, l’index, les chemins suivis et non suivis concernés. Sauvegarder hors dépôt les versions reçues, y compris les nouveaux fichiers. Depuis la racine du projet, exécuter si Python est disponible.

```text
python docs/marche/marche-lot-11b/verifier-11a.py .
```

Le script compare les 28 fichiers archivés exploitables après normalisation LF. Pour application.conf, expurgé dans la livraison, il vérifie uniquement la directive d’inclusion de profile.conf. Un code 1 signale une différence à examiner. Aucune restauration automatique. Une différence déjà expliquée n’interdit pas la suite. Les états Git du CSV sont historiques. Vérifier séparément l’état courant. Ne pas diffuser le contenu des fichiers privés.

## 3. Travail demandé

### B1 · Démarrage local et isolation

1. Repérer le chemin de chargement réel de application.conf, le module Inazuma, les dépendances du serveur principal, les fichiers de configuration et les scripts de recette. Distinguer le lancement courant du développeur du lancement de test isolé.
2. Prévoir un moyen simple de sélectionner explicitement le banc local avec variables de session ou fichier de surcharge ignoré par Git. Fournir un exemple non sensible et les étapes IntelliJ et PowerShell. Éviter les valeurs codées en dur propres au poste. Vérifier que les fichiers market.conf et profile.conf sont inclus dans le classpath et les nouveaux artefacts.
3. Isoler les connexions Auth et TCG, la résolution des pseudonymes, le flux d’événements, les services annexes et les appels du navigateur. Écarter toute valeur distante héritée et vérifier les destinations effectives avant le démarrage. Pour le banc, limiter les destinations PostgreSQL et HTTP au poste local. Contrôler identité du cluster, répertoire, ports, bases et rôles. N’arrêter que les processus du banc. Démontrer que l’absence d’une variable locale ne provoque aucune connexion distante de secours.
4. Réutiliser les mécanismes de test existants. Un JWT synthétique et une doublure locale d’Auth sont admis dans le banc de tests uniquement. Aucun contournement d’authentification dans le produit. Aucun nouveau fournisseur ou Docker obligatoire. Si le site complet dépend d’un service externe absent, prouver le démarrage du module isolé et documenter précisément la limite du lancement complet. Ne pas présenter un simple serveur de test comme le lancement réel du site.

### B2 · Séparer la connexion du relais

- InazumaModule.kt passe actuellement la même URL au pool applicatif et à PostgresMarketRelay. Celui-ci conserve sa connexion DriverManager pour LISTEN inazuma_market_events. Ajouter une URL dédiée configurable côté serveur, par exemple database.inazuma.relayUrl avec surcharge DB_INAZUMA_RELAY_URL. Externaliser les autres paramètres utiles au mode local selon les conventions existantes. Conserver les identifiants hors du code. Un alias identique pour les deux connexions est acceptable en PostgreSQL local direct si chaque usage possède sa propre connexion physique.
- Ne pas rabattre silencieusement le relais sur un pooler transactionnel. Prévoir un comportement clair si la configuration est incomplète. Préserver le lancement habituel et indiquer précisément les éventuelles variables à renseigner dans IntelliJ. Éviter la substitution aveugle d’un numéro de port dans une URL et toute hypothèse sur un port local arbitraire. Les connexions métier et relais doivent viser la même base TCG. Ne jamais journaliser de mot de passe, jeton ou URL complète.
- Conserver reconnexion bornée, resynchronisation, arrêt propre et traitement des échéances. Vérifier par une observation effective que le relais utilise le paramètre dédié, par exemple deux connexions locales distinguées par application_name. Vérifier la connexion persistante et la réception d’un événement réel. Couper uniquement la connexion du relais de test, montrer le retour à l’état connecté, la récupération du changement manqué puis l’arrivée d’un nouvel événement sans doublon visible. Ne pas simuler un succès en injectant directement un événement dans le store.
- Rejouer le test existant à deux instances sur la même base jetable pour distinguer l’émission locale de la diffusion PostgreSQL. Il s’agit d’un test de non-régression. Une seule instance suffit au développement quotidien. Indiquer si les instances partagent un processus.

### B3 · Accès depuis le navigateur

- Remplacer la dépendance à l’adresse LAN personnelle dans HTTP.kt par une liste explicite d’origines configurables. Conserver localhost:5173 pour le développement si pertinent. Documenter l’ajout facultatif d’une origine LAN ou de 127.0.0.1. Éviter les jokers et l’acceptation aveugle de l’origine. Respecter les méthodes et en-têtes nécessaires à l’application, dont Authorization, Content-Type et Last-Event-ID. Préserver le reste du site qui partage cette configuration.
- Vérifier une origine autorisée et une non autorisée avec des ports locaux distincts. Contrôler la prérequête, les en-têtes de réponse et l’accès effectif depuis le navigateur. Tester la lecture, le POST du profil, l’ouverture du flux /api/inazuma/market/events et sa reprise. Ne pas confondre une restriction de navigateur et l’autorisation serveur. Vérifier la séparation des comptes avec le banc synthétique.
- Conserver les protections du profil. Vérifier une première entrée avec 2 000 golds, un profil déjà présent et une transition de compte. Ne modifier ni le montant ni les règles de crédit.

### B4 · Reconstruction et recette

Construire depuis une copie temporaire des sources courantes qui inclut les modifications et nouveaux fichiers du profil et du 11B. Exclure les secrets, configurations privées, caches et distributions obsolètes. Les dépendances déjà disponibles peuvent être réutilisées. Produire dans un espace temporaire un front et un serveur neufs, vérifier le chargement des ressources, l’absence d’identifiants privés dans les artefacts et le démarrage dans le contexte isolé. Si la configuration habituelle contient des variables à renseigner, décrire les noms et la provenance, jamais les valeurs privées. Ne pas écraser le dist ou les JAR du poste. Ne pas faire de publication.

Tester les changements de configuration, le relais, les origines et la construction. Rejouer les suites impactées dont profil, changement de compte, temps réel, vente, échange et échéances. Maintenir les assertions du 10D et du 11A, dont la concurrence et le rejeu après perte de réponse. Pour les contrôles d’actualisation, constater les changements sans clic de rafraîchissement. Conserver les incidents, tentatives distinctes et limites. Un scénario de test en échec ne dispense pas de terminer les contrôles indépendants.

Vérifier le nettoyage ciblé en fin d’exécution. Consigner ce qui est réellement opérationnel pour un développement local et ce qui exige encore une action. Réserver pour plus tard l’hébergement, le proxy de production, le rôle distant définitif, l’authentification réelle, la sauvegarde et la répétition de bascule sur une copie de préproduction. Aucun lot 11C à lancer.

## 4. Cinq sorties attendues

| Fichier | Objet |
|---|---|
| marche-11b-synthese.md | Verdicts B1 à B4, utilisation locale possible, blocages et limites. |
| marche-11b-demarrage-local.md | Guide court IntelliJ et PowerShell, variables sans secrets, sélection du banc, vérifications et arrêt. Distinguer les étapes exécutées des indications non testées. |
| marche-11b-recette.md | Preuves de ciblage, chargement, diffusion, coupure, récupération, CORS, profil, artefacts et nettoyage. Indiquer les sources et les doublures. |
| marche-11b-tests.csv | Une ligne par résultat, passage, catégorie, suite, nom, durée mesurée, unité, statut et chemin exact de preuve. Distinguer les suites non rejouées. |
| marche-11b-sources.zip | Diff limité au 11B, sources et tests finaux concernés, exemples non sensibles, scripts reproductibles, inventaires et empreintes des artefacts, journaux expurgés, XML valides, chronologies HTTP et SQL synthétiques. Inclure les nouvelles sources 11A nécessaires pour reproduire le résultat. |

Vérifier la validité des XML après anonymisation, les chemins internes, les totaux et l’absence de secrets. Exclure bases, binaires, dépendances et contenu des fichiers .env privés. Donner les cinq chemins et s’arrêter à la revue locale du 11B.
