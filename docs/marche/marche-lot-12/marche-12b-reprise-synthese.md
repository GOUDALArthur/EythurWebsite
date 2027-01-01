# Inazuma TCG • revue de la reprise 12B

**Avis proposé — soumettre la reprise à revue externe. Validation globale en attente.** Le transfert d’une intention entre comptes a été reproduit dans le client reçu et bloqué. Le parcours Edge avec deux comptes confirme un seul effet pour Alpha et aucun pour Beta avant sa propre action. La campagne JVM finale donne 141 réussites sur 145. Un des quatre échecs provient de la fixture B03, corrigée ensuite. Trois échecs antérieurs du marché joueur et deux builds frontend bloqués par PCM restent à traiter. Le lot 12C reste fermé.

## État de départ et périmètre

HEAD 68dcb72787f17674e8d216d574a88f80eaeaf31a. Arbre de l’index 8103d784ae72bb300b21b9491accf1f7dc4fafb9. Les 169 entrées de git status --short comprennent 67 modifications, 59 suppressions hors index, 16 suppressions indexées et 27 entrées non suivies. La sauvegarde hors dépôt précède les changements, y compris pour stockIntent.ts et les tests non suivis. Les empreintes et l’état initial par fichier figurent dans preuves/controle/etat.json. L’index est inchangé. Aucun reset, ajout à l’index, commit ou déploiement.

Le cadrage, les contrats et la recette 12A et les résultats 12B restent la référence. Aucun changement de schéma, de tirage ou de règle de progression. Décision 339 conservée. Les anciennes consommations sont initialisées à zéro au premier passage uniquement. La migration existante conserve les consommations enregistrées ensuite. Aucun échange, enchère de technique, attribution de récompense ou chantier 12C engagé.

Les contrôles ont utilisé les fixtures locales 11B. Aucune consultation de la base réelle n’était nécessaire. Le banc reconstruit un environnement limité, vérifie les ports, le chemin du répertoire de données, l’identifiant pg_control, l’hôte, les rôles et les bases avant les opérations SQL. Les six clusters PostgreSQL 17 jetables sont identifiés dans setup.log et verify.log des dossiers stock, generale, isoles, session, session-finale et stock-final. Les fichiers cleanup.json attestent la suppression et l’absence de port restant. La session finale partage son cluster avec la sonde, final5 et all. Les tests de marché y créent des bases individuelles. Les copies excluent les fichiers .env, les dépendances de livraison et les artefacts compilés.

## Contrats livrés

| Opération | Exigence et erreurs |
|---|---|
| POST /api/inazuma/boosters/{id}/open | operationId UUID canonique et un unique expectedUserId en query string. La cible absente, multiple ou différente du sujet authentifié renvoie 403 avant le service. Le sujet JWT reste l’unique source de l’identité créditée. Une clé invalide ou un refus métier renvoie 400. Déployer ultérieurement le client compatible et la route de façon coordonnée. |
| PUT /api/inazuma/users/{userId}/cards/players/{instance}/technique-learnings/{edition} | Le serveur vérifie le propriétaire du chemin, avec 403 en cas de divergence. Le client commun joint également expectedUserId, sans autorité pour ce PUT. Clé requise, 400 si invalide et 409 en cas de conflit ou de refus métier. |
| Les deux | 401 si la session est invalide. Côté client, session_changed est un refus local 403 sans envoi si l’identité ou la version a changé. Seul le compte propriétaire peut résoudre une opération ambiguë avec sa clé. Les données d’authentification restent hors stockage d’intention et hors preuves. |

## Verdict et réserves

- **Session et mutation** — 18 tests de frontière réussis contre 6 avant correction sur les mêmes scénarios. Le serveur refuse les ouvertures incohérentes et les instantanés SQL restent identiques. Les 19 tests stock réussissent sur la relance ciblée après correction de la fixture B03. La campagne complète conserve son échec B03 antérieur à cet ajustement de test. Les opérations du navigateur sont détaillées dans le document sessions.
- **Rendu** — 10 contrôles Vue des retours tardifs réussissent. Les deux reçus historiques sont rejoués dans Edge. Les soldes et la progression plus récents sont conservés. Le passage visuel d’un seuil UP ou MAX n’a pas été provoqué.
- **Marché et profil** — P06 et D01 corrigés sur le banc. Les deux modèles 104 indisponibles et la variation de scrollY restent reproduits. Le document recette distingue les causes et les suites à donner. Les neuf méthodes historiques passent dans leurs bases dédiées.
- **Compilation** — Kotlin passe. npm run build et vite build échouent sur le routeur reçu. Le fichier PCM supprimé est encore importé. Les deux commandes passent sur copie en retirant seulement l’import et son utilisation. Décider du sort de cette route dans le travail PCM avant une validation globale.
- **Livraison** — Le ZIP distingue les 13 fichiers du diff, les originaux disponibles dans initial, les versions dans final et les fichiers de contexte. Les deux nouveaux tests sont absents de l’arbre reçu. Le patch exclut les livrables et toute modification extérieure. Le script verifier.py vérifie aussi le rejeu du patch. Les résultats CSV ne doivent pas être cumulés entre passages.

Revue attendue sur le contrat de cible obligatoire, la reprise par onglet, la restitution des données courantes et les trois écarts du marché. Aucune conclusion de validation générale ni autorisation de suite implicite.
