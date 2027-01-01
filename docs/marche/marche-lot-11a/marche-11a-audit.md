# Marché des transferts · 11A · Audit de préproduction en lecture seule

**Avis au 28 décembre 2026 — Installation du schéma observée sur Inazuma TCG. Provenance à établir. Déploiement et retour arrière suspendus.**

Cette fiche consigne la partie de l’audit déjà réalisée et donne à l’agent IDE le périmètre restant. Ne pas traiter la cible comme une base vierge. L’accès aux projets Supabase nommés dans cette fiche ne garantit pas que l’application déployée utilise ces mêmes projets.

## 1. Résultats déjà obtenus

Les 13 lectures SQL et leurs résultats agrégés figurent dans marche-11a-releves.json. T désigne Inazuma TCG et A désigne Authentification. Aucun identifiant de joueur, secret ou contenu de notification n’a été extrait. Les deux projets ont répondu sous PostgreSQL 17.6, via un rôle d’audit postgres. Les requêtes sont des relevés successifs, sans instantané transactionnel commun. Les valeurs estimated du catalogue sont des estimations. Utiliser le contrôle 05 pour les comptes exacts.

| Point | Constat | Preuve |
|---|---|---|
| Installation | Présence des 17 tables de la migration, de locked_gold et de sale_available_at. Les 22 préconditions de colonnes vérifiées dans le script 10D correspondent. Les 14 index explicitement nommés sont présents, valides et prêts. Les référentiels ont les libellés attendus. | 02, 09, 10 |
| Fonctions | Les empreintes des cinq corps market_* après suppression des blancs correspondent au fichier SQL du 10D. Les deux empreintes attendues de fuse_card et detach_lineup_card concordent également. Les liaisons de déclencheurs attendues sont visibles. | 06 et migration livrée |
| Historique des migrations | Deux entrées au registre. La recherche par version 20261225154404, noms ciblés et extraits caractéristiques dans statements n’a trouvé aucune correspondance. Aucun mode d’installation ne peut en être déduit. | 03, 10 |
| Activité | Une ligne started vraie dans market_activity. Aucune annonce, participation, offre, vente historisée, commande ou notification au relevé. Aucun or immobilisé, aucun verrou de carte, aucun délai de remise en vente renseigné. | 05, 10 |
| Données | Un profil TCG. 64 cartes et 64 lignes de propriété. Aucun triplet courant carte, propriétaire, date manquant, aucune carte sans profil. Aucun solde incohérent ni badge MAX sans UP détecté. | 05 |
| Droits clients | RLS active sur les 17 tables et les deux tables existantes. Aucun des droits contrôlés sur les tables du marché, leurs six séquences et les fonctions ciblées pour anon et authenticated. Sur user_card, authenticated peut mettre à jour is_favorite uniquement. Le rôle JDBC réel reste à identifier. | 02, 08, 09 |
| Première ouverture | La politique d’insertion client impose les soldes initiaux nuls. Le déclencheur handle_new_user observé côté Auth fait référence à profile, sans référence explicite au TCG ou à gold. Aucune routine d’initialisation identifiée par la recherche ciblée côté jeu. Aucune Edge Function listée sur les deux projets. Un service extérieur ou un autre chemin d’initialisation reste possible. | 04T, 04A, 07, 11 et inventaire Edge Functions |
| Version applicative | Dans l’archive 10D, 34 sources modifiées et 17 non suivies dans frontend/src et les répertoires backend-root/*/src/main. HEAD de référence cd406939319b1caf1dea9b3960ffd2f46c666ae0. L’état présent du dépôt IDE reste à vérifier. | meta/status-final.txt du 10D et reference-10d.csv |

**Conséquence immédiate.** Le fichier migrations/20261225154404_market.sql suppose un état antérieur. Le témoin existant suffit à faire refuser rollback/20261225154404_market.sql. Une acquisition ordinaire peut activer ce témoin. Il ne prouve ni une vente ni l’existence de joueurs en production. Ne rejouer aucun des scripts, ne vider aucun témoin et ne retoucher aucun registre. Un écart confirmé devra donner lieu à une proposition distincte, compatible avec les données existantes.

Ces vérifications ne certifient pas toutes les définitions de contraintes ou de déclencheurs, les privilèges du serveur, les données antérieures à l’installation, la sauvegarde, la disponibilité des parcours ni le déploiement effectif du front ou du serveur.

## 2. Conditions de travail dans l’IDE

Lire les AGENTS.md applicables, le cahier des charges, le suivi, l’architecture, le guide de déploiement, les résultats 10D, la migration et son rollback comme textes. Localiser les documents selon le dépôt. Conserver intact l’ensemble des sorties existantes. La revue externe accepte la clôture du 10D avec réserves. Aucun feu vert de production.

L’autorisation 11A couvre exclusivement l’inspection statique du dépôt et de la configuration accessible ainsi que la lecture minimale des deux projets identifiés. Écrire uniquement les nouveaux rapports dans un dossier de sortie distinct. Aucun changement de code, Git, configuration, droit, donnée, migration, historique ou service. Aucun démarrage du serveur, worker, navigateur connecté, procédure de connexion utilisateur ou suite d’intégration contre une cible distante. Les échéances et acquittements peuvent provoquer des écritures. Ne jamais exécuter de migration, même dans une transaction censée être annulée.

Pour toute vérification SQL complémentaire, confirmer d’abord la cible de chaque MCP et se limiter aux métadonnées et agrégats utiles. Aucun export de données métier ou de secrets, aucune lecture de ligne personnelle, aucun appel de routine applicative ni test d’écriture. Ne pas ouvrir de connexion avec des secrets trouvés dans des fichiers. Les preuves doivent masquer URL privées, identifiants de projet, utilisateurs, clés et chaînes JDBC. Si un accès manque, documenter sa portée et poursuivre les contrôles indépendants. Distinguer les preuves réutilisées des lectures nouvelles et expliquer toute divergence.

## 3. Travail restant

### A1 · Cible et provenance

Identifier séparément la cible réellement configurée pour le module TCG, la résolution des pseudonymes et la validation de session. Comparer les références disponibles localement à celles des projets attendus sans les reproduire. Séparer développement, préproduction et production. Si le lien ne peut pas être établi, indiquer « cible non confirmée ». Ne supposer aucun environnement de préproduction disponible.

Rechercher dans les historiques Git, scripts SQL, CI et journaux de déploiement déjà accessibles la provenance de l’installation et la chaîne qui appliquerait les migrations au prochain déploiement. Vérifier si une tentative de réapplication automatique est possible. Si la provenance reste inconnue, maintenir le blocage sur tout mécanisme susceptible de rejouer le SQL. Relever les contraintes, index partiels et déclencheurs sensibles qui nécessitent encore un rapprochement, notamment offre ouverte unique, spécialisation différée des annonces, propriété et irréversibilité du témoin. Comparer définitions, prédicats et rôles, au-delà des noms. Ne jamais déduire une absence d’installation du seul registre.

### A2 · Premier accès

Suivre la première entrée de l’utilisateur depuis le routeur, les stores, l’authentification, les services serveur et les éventuels traitements séparés. Chercher quel composant crée user_data, à quel moment, sous quelle identité et qui verse le crédit d’ouverture. Relever le montant uniquement s’il est attesté. Distinguer le GET du profil qui peut renvoyer 404 de GET /api/inazuma/market/balance qui produit 409 missing_profile pour un compte authentifié dépourvu de profil.

Documenter les garanties éventuelles d’unicité et d’idempotence. L’existence d’un profil ne prouve pas l’initialisation des futurs comptes. Si le mécanisme est absent ou indéterminé, préparer les options pour 11B sans les appliquer. Décrire le futur test isolé compte neuf, double ouverture, reconnexion et profil absent sans créer de compte ici.

### A3 · Rôle serveur et infrastructure

Identifier le rôle JDBC effectif seulement si une source autorisée le permet. Ne jamais assimiler le rôle d’audit au rôle applicatif. Rapprocher les accès nécessaires à la lecture, aux opérations, aux séquences, à la propriété, à la fusion et aux tâches autonomes des droits effectifs et de la RLS. Relever les dépendances manquantes et l’état des sauvegardes attestables. Ne pas tirer de conclusion d’une politique ou d’un GRANT isolé. Aucune restauration.

InazumaModule.kt utilise database.inazuma.url pour la base et PostgresMarketRelay. Celui-ci ouvre une connexion JDBC qui lance LISTEN et attend des notifications. Vérifier le mode de connexion effectif, la préservation de la session, la capacité disponible et le chemin SSE à travers la configuration du proxy. Distinguer configuration déclarée et comportement mesuré. Examiner reconnexion, temporisations, mise en tampon et démarrage du traitement des échéances. Réserver les essais réels de coupure, restauration, charge et passage entre processus à un environnement isolé autorisé ultérieurement.

### A4 · Intégrité du dépôt

Depuis la racine du dépôt, relever HEAD, état suivi, index, fichiers non suivis, fichiers ignorés indispensables et inclusion dans la construction et le déploiement. Ne pas inclure les secrets. Comparer les 53 fichiers de référence avec le script fourni, qui utilise uniquement des lectures du système de fichiers et de Git. Exemple sous PowerShell avec Python 3 disponible et un dossier neuf nommé sorties-11a.

```powershell
$env:PYTHONIOENCODING = "utf-8"
python docs/marche/marche-lot-11a/comparer-10d.py . | Set-Content -Encoding utf8 sorties-11a/marche-11a-git.csv
$LASTEXITCODE
```

Le script compare les octets du répertoire de travail et distingue les différences de fins de ligne. Code 1 pour fichier absent, différent ou hors contrôle, à expliquer. Le code 0 confirme la comparaison des fichiers seulement. Les colonnes dans_head et dans_index vérifient la présence du chemin, sans certifier le contenu du commit. Examiner les différences de contenu de HEAD et de l’index séparément. Inventorier également les fichiers nécessaires hors liste. Ne pas créer de commit, d’archive du dépôt ou d’artefact de déploiement.

### A5 · Décision à rendre

Classer chaque point en « Conforme sur preuve », « Écart », « Non vérifiable » ou « À tester en 11B ». Associer source précise, constat, conséquence, éventuelle action et critère de levée. Préciser si l’on peut préparer un 11B sur copie isolée, ce qui doit rester suspendu et les seules décisions réellement nécessaires. Ne jamais déclarer une connexion, un déploiement, une restauration ou une ouverture de compte réussis à partir d’une lecture de code.

## 4. Cinq sorties attendues

| Fichier | Contenu |
|---|---|
| marche-11a-synthese.md | Verdicts A1 à A5, priorités et décisions nécessaires. |
| marche-11a-audit-ide.md | Correspondance des cibles, provenance, premier accès, droits, infrastructure, chaîne de livraison et réserves avec pièces précises. |
| marche-11a-git.csv | 53 références comparées, écarts explicités dans le rapport. En cas d’indisponibilité de Git, conserver les 53 lignes avec état inconnu et justification. |
| marche-11a-controles.csv | Une ligne par contrôle avec identifiant, périmètre, source, preuve, statut, impact et prochaine vérification. |
| marche-11a-preuves.zip | Relevés minimaux expurgés, commandes de lecture, éventuelles requêtes et résultats agrégés, éléments d’inventaire et index des pièces. Aucun secret, fichier de configuration brut, dump, jeton, donnée nominative ou contenu de compte. |

Contrôler la lisibilité et la concordance des cinq sorties. Donner leurs chemins et s’arrêter à la revue externe du 11A. Aucune exécution du 11B ou du 11C.
