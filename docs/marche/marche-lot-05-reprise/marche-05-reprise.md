# Reprise du lot 05 · Navigation et consultation

## 1. Décision et périmètre

Conserver le travail du lot 05 et le correctif A04. Le lot 04 est validé sur les preuves locales reçues. Le lot 05 reste partiel tant que les écarts de navigation et de synchronisation sont ouverts. Traiter cette reprise dans une seule conversation. Ne pas commencer le lot 06.

Lire les AGENTS.md applicables, le [suivi](../marche-suivi.md), le [cahier des charges](../marche-ide.md) §§8, 10 à 13, 19 et 20, l’[architecture](../marche-architecture.md), la [fiche 05](../marche-lot-05/marche-05-navigation.md) et la [recette 05](../marche-lot-05/marche-05-recette.md). Contrôler le dépôt courant avant toute modification. Le premier inventaire transmis contenait déjà des changements locaux et des fichiers non suivis. HEAD et diff-head.patch ne suffisent pas à les reconstituer.

- Enregistrer l’état initial avec inventaire, différences et copie locale des fichiers que l’intervention va toucher, y compris les non-suivis. Ne pas réinitialiser le dépôt, nettoyer l’arbre de travail, restaurer le lot 04 ou écraser les travaux antérieurs.
- Utiliser uniquement des données synthétiques, des services locaux et le PostgreSQL jetable vérifié prévu au lot 05. Préserver dist. Aucun accès aux bases distantes, aucune modification des migrations historiques, aucun commit ni déploiement.
- Conserver les couleurs, la place centrale des cartes, l’éventail, les contrôles d’anonymat et les services existants. Limiter les modifications à la reprise. La publication, les actions détaillées et le transport SSE restent dans leurs lots respectifs.

## 2. Preuves disponibles

Le relevé reçu indique 89 succès serveur, 15 Node et 2 parcours navigateur pour verified. Le parcours du marché utilise une API simulée. Lors de la revue externe, les six tests de frontend/tests/market.test.mjs ont été rejoués avec succès. Les cinq tests complémentaires D1 à D5 échouent sur les sources reçues. Le serveur et le navigateur complets n’ont pas été relancés pendant cette revue.

Depuis la racine du dépôt, sur Node 24, avant modification, exécuter les deux commandes suivantes.

```sh
node --test frontend/tests/market.test.mjs
node --test docs/marche/marche-lot-05-reprise/diagnostic-05.mjs
```

Le diagnostic charge le véritable marketStore.ts et ses utilitaires. Il remplace les appels réseau et les dépendances Pinia et Vue par des doubles minimaux. Il n’installe rien et n’écrit pas dans le dépôt. Il sert à isoler les décisions de gestion de l’état. Le conserver intact comme preuve initiale. Porter les assertions dans les tests durables du projet avec le vrai store Pinia, les composants Vue et des réponses conformes au contrat HTTP. Si la correction introduit un nouvel appel ou une structure différente, adapter les doubles dans une copie, en justifiant la différence. Ne pas faire dépendre la production du diagnostic.

| Cas | Observation sur la révision transmise | Résultat requis |
|---|---|---|
| D1 | Pages [1,2] puis [2,3] après reconstruction. Le store contient [1,2,2,3]. | [1,2,3] avec une seule occurrence de chaque annonce. |
| D2 | Une enchère ouverte depuis Marché passe en décision. Le GET renvoie AWAITING_DECISION au meilleur enchérisseur et la grille publique devient vide. La fiche est fermée avec un avis de perte de droits. | Le détail reste ouvert et actualisé, l’annonce quitte uniquement le périmètre public. |
| D3 | 72 annonces chargées sur 96. La 70e disparaît du serveur. Après synchronisation, toutes ses données restent dans le store. | Purger les données de l’annonce supprimée, préserver les lignes voisines et la position. |
| D4 | Une page en attente arrive après la purge de l’annonce 1. Elle réinsère ses données. | Aucune réponse antérieure à la purge ne peut rétablir les informations retirées. |
| D5 | Deux synchronisations se croisent. La version 3 arrive puis la réponse plus ancienne 2. La version finale affichée est 2. | Conserver la version 3, sans faire régresser les autres états personnels. |

## 3. Corrections à apporter

### C1 · Distinguer classement, appartenance et autorisation

Dans marketStore.ts, syncMarket recharge au plus les 60 premières annonces de l’onglet actif, puis utilise l’absence de certains résultats pour appeler purgeInaccessibleAd sur tous les onglets et la fiche. Voir lignes 569–592 et 830–863 de la version fournie. Cela explique D2 et D3.

- Une annonce absente d’une tranche triée peut avoir reculé après une nouvelle enchère. Un retrait de favori ne retire pas l’accès au marché. Une décision sort du marché public tout en restant visible pour les parties habilitées. Distinguer explicitement ces trois situations d’une suppression ou d’une perte effective de droits.
- Revalider les annonces déjà chargées par identifiants en groupes bornés. Si nécessaire, ajouter un service de relecture groupée authentifié qui applique les mêmes projections et règles de phase que les listes. Une réponse complète doit permettre de distinguer l’accessibilité de l’appartenance à chaque onglet. Une annonce inexistante et une annonce interdite restent indiscernables. Ne jamais renvoyer de données privées au tiers. Éviter une requête HTTP ou SQL par annonce.
- Conserver le détail si le lecteur reste habilité, quels que soient l’onglet source et l’ordre des réponses. Purger toutes les occurrences, caches et champs privés puis fermer une seule fois après perte d’accès établie. Une panne réseau ne prouve aucune perte de droits. Éviter de réafficher un détail ou un onglet périmé avant revalidation.
- Couvrir les pages au-delà de 60 et les onglets déjà consultés. Revalider aussi au retour sur une vue mémorisée, au premier plan et à la reconnexion. Vérifier les changements pendant l’absence. Le catalogue et la possession personnelle doivent être actualisés quand la collection évolue. Conserver l’ancre, le focus et la position. Garder l’ordre de la grille jusqu’au rafraîchissement demandé, avec un emplacement neutre quand nécessaire.
- Regrouper les bornes simultanées. Plusieurs cartes arrivant à échéance au même instant ne doivent pas déclencher chacune une synchronisation complète. Tester la reprise après incident sans nouvel événement.

### C2 · Empêcher les doublons et les retours en arrière

- Dans marketStore.ts lignes 438 et 499, Set.add renvoie le Set lui-même, toujours vrai en condition JavaScript. Tester has avant ajout, ou utiliser une structure indexée. Traiter la première page, les pages suivantes, les doublons intra-page et le chevauchement après reconstruction. Conserver la donnée la plus récente sans déplacer la carte. Purger toutes les copies éventuelles. Le curseur doit progresser même si une page ne fournit aucun nouvel élément.
- Une synchronisation lit listGen sans créer d’identité propre. Ajouter une protection contre les réponses périmées, par compte, requête et ressource selon le besoin. Couvrir chargement, ajout de page, synchronisations concurrentes, fiche ouverte, alertes et bascule de favori. Une ancienne réponse ne doit jamais modifier une nouvelle consultation, y compris lors d’un aller-retour entre comptes.
- Ne pas réinitialiser sans distinction les protections contre les réponses tardives au premier changement de filtre. Préserver une éventuelle réapparition légitime constatée par une nouvelle lecture autorisée. Comparer les versions bigint avec exactitude. Les favoris ne révisent pas la version métier, donc un simple test sur ad.version ne suffit pas. Vérifier aussi les transitions de phase calculées avant le passage du travailleur.
- Ajouter le scénario où une nouvelle annonce repousse la dernière carte hors de la première page, et celui où un prix sort des filtres. Ni la fiche accessible ni les autres onglets ne doivent être purgés par erreur.

### C3 · Maintenir une pagination complète

MarketQueryService.kt lignes 77–102, 555–557 et 823–852. La limite mémoire de 10 000 identifiants est appliquée dans le SELECT ordonné. Au dernier identifiant conservé, nextCursor devient nul même si des résultats subsistent. La borne mémoire se transforme en fin de liste artificielle.

Conserver une mémoire et une durée de vie bornées, sans plafond silencieux de résultats. Mettre en place une continuation selon la clé de tri complète ou une autre stratégie justifiée, compatible avec les contrôles de droits et la stabilité demandée. Ne pas se contenter de relever la constante. Tester avec une limite artificielle de cinq identifiants, douze annonces et des pages de trois. Sur jeu stable, obtenir douze identifiants distincts et une seule fin réelle. Tester les égalités, prix absents, expiration, changement d’ordre, ancre supprimée, changement d’utilisateur et disparition d’une page entière. Expliquer les garanties de stabilité pendant les mutations et au redémarrage.

### C4 · Finition visuelle et preuve de bout en bout

- Retirer les mentions de « lot 05 », « lot 07 » et « lot 08 » visibles dans MarketAdDetailModal.vue, autour des lignes 372 et 531. Si une indication est utile, limiter le texte à « Lecture seule ». Ne pas annoncer les futures fonctionnalités aux joueurs. Ne pas rajouter de métadonnées à la grille.
- La capture mobile montre une partie de la première carte. Vérifier aussi l’encart entier, son pied, le favori, le prix long, l’éventail et les commandes aux largeurs de référence. Contrôler que la flèche fixe de retour ne masque aucune commande, que l’infobulle reste consultable au tactile et que les cartes gardent leur lisibilité. Capturer l’échange de 16 cartes en haut puis après défilement. Corriger les collisions observées, sans refonte.
- Le test navigateur existant de maintien en décision démarre depuis Mes offres. Ajouter le même cas depuis Marché pour les deux types avec retrait réel de la liste publique. Le simulateur actuel filtre modèle et Foil sur les seuls aperçus par deux tests indépendants. Corriger ce double ou employer le serveur local. Vérifier la seizième carte cachée et le faux positif de deux exemplaires différents.
- Réaliser au moins un parcours navigateur avec les routes réelles du marché, Ktor et PostgreSQL jetable, session locale synthétique, sans Auth distante. Si le montage complet est techniquement indisponible, décrire la limite, conserver les tests HTTP intégrés et rejouer dans le navigateur des réponses issues de ces tests contrôlées champ par champ. Distinguer le niveau de preuve et signaler toute divergence.

## 4. Recette et restitution

Rejouer les tests A04 et N01 à N15 ainsi que les suites de référence, la compilation et les parcours navigateur. Pour D1 à D5 joindre un résultat avant et après, les assertions et les commandes. Exécuter également C3 avec une borne réduite et tester les deux ordres d’arrivée pour D2, D4 et D5. En cas de changement du protocole, vérifier les contrats réels et les doubles. Ne pas déclarer une simulation intégrée.

Deux points sont à clarifier dans la recette.

- Le précédent passage a04_green comporte un échec n03Favorites. Le passage verified réussit. Identifier la différence si les traces sont disponibles et répéter la course ajout de favori contre clôture. Si la cause reste inconnue, l’indiquer.
- N14 utilise un EXPLAIN simplifié et non la requête cumulative chronométrée. Les 48 premières annonces du jeu initial sont des enchères. Les lectures wishes et offers sont conditionnelles. Mesurer les requêtes réellement exécutées sur une page d’enchères, une page mixte et une revalidation de plusieurs pages. Distinguer mesures et estimations. Utiliser un jeu cohérent où les cartes du lot appartiennent au vendeur. Fournir le plan de la vraie requête filtrée, les volumes, le nombre de requêtes et la taille UTF-8. Évaluer le coût des corrections sans extrapolation de production.

### Sept pièces attendues

| Fichier | Contenu |
|---|---|
| marche-05-reprise-synthese.md | Verdict proposé, périmètre, causes, changements et limites. |
| marche-05-reprise-recette.md | D1 à D5, C1 à C4, non-régression, commandes, intégration et mesures vérifiables. |
| marche-05-reprise-tests.csv | Passage, catégorie, suite, test, durée et état. Distinguer référence, échecs initiaux, corrections et dernier passage complet verified. |
| marche-suivi.md | Journal préservé et statut de chaque lot actualisé. |
| marche-architecture.md | Dernière version avec le contrat de revalidation et de pagination. |
| marche-05-reprise-sources.zip | Fichiers complets nécessaires à la revue, sources modifiées, tests, fixtures, contrats, inventaire et diff depuis le début de la reprise, fichiers non suivis compris. |
| marche-05-reprise-visuels.zip | Index des captures avec dimensions et nature de l’API, bureau, mobile, détails nettoyés, décision encore autorisée et retrait d’accès. |

Conserver les pièces de la première livraison. Ne fournir aucun secret ni donnée réelle. Contrôler les archives, le diff et le nettoyage du cluster. Marquer le lot 05 « À relire » si les preuves sont complètes, sinon « Partiel » avec le motif. S’arrêter ici.
