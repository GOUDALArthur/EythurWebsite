# C02-02 · Revue du complément profil

**Avis favorable sur le crédit initial local. Deux corrections ciblées du client et un complément de preuve restent à valider.**

Dans profile.conf, initial-gold vaut 2000. Le service utilise le sujet authentifié, une insertion conditionnelle par identifiant et la lecture du profil persistant dans la même transaction. Aucun solde existant n’est mis à jour. La trace navigateur donne 2 000 disponibles et 0 immobilisé. Les sept scénarios sont présents. L’initialisation du marché finit à la séquence 2, la première lecture dépendante commence à la séquence 18. Le scénario de changement de compte observe 777 pour B puis 2 000 pour A. Aucun incident navigateur n’est enregistré dans la trace finale.

## Pièces contrôlées

Les 92 empreintes du manifeste des sources et les cinq empreintes des livraisons précédentes correspondent. Le CSV comporte 363 lignes de résultats toutes tentatives confondues. Le passage final annonce 216 succès et une simulation Fusion ignorée. Les 127 tests JVM incluent 12 parcours intégrés. Les 82 noms de tests Node et leurs succès correspondent aux journaux. Le relevé de compilation Kotlin pointe sur un JSON sans sortie Gradle. Conserver cette compilation comme déclarée jusqu’à production du journal.

Le sous-dossier xml contient les 33 copies dont seuls les marqueurs d’anonymisation invalides ont été échappés. Vérification par analyse XML et rapprochement des 272 cas JVM, toutes tentatives confondues, sur chemin, nom et résultat. Les originaux sont intacts. Ces copies ne prouvent pas les valeurs des données de test.

| Point | Document ou agrégat | Source Kotlin fournie |
|---|---|---|
| P02 après débit | 1 350 | 2 000 moins 600, puis 1 400 après rejeu. Débit simulé par SQL. |
| P03 soldes | 0, 450, 1 200 dont 400 immobilisés | 0, 500, 3 500 dont 1 200 immobilisés. Tiers à 9 999 dont 400 immobilisés. |
| P02 perte de réponse | Présentée comme une perte de réponse | Les deux réponses sont lues, puis une nouvelle requête est envoyée. L’idempotence est vérifiée. La perte réseau reste à reproduire. |
| P02 chevauchement | Présenté comme déterministe | La première transaction est retenue. La seconde est lancée, puis la première est libérée après 250 ms sans observation explicite de l’attente en base. |

## Correctif fourni

Le diff profil-session.patch ajoute deux tests et une protection dans inazumaProfileStore.ts. Le premier test simule la réception d’un profil B pendant une demande pour A. Le second simule une interruption inattendue et une annulation volontaire. Ces conditions ont été injectées dans le test local. Aucune fuite de compte n’a été observée sur un serveur réel.

Le diff s’applique aux sources transmises, sans modification du dépôt IDE. Sur copie locale reconstituée sous Node 24, avec substituts minimaux de Vue et Pinia, les 82 tests existants réussissent. Les deux nouveaux tests échouent avant correction et réussissent après, pour un total de 84 succès. Le banc de revue n’a pas réexécuté Ktor, PostgreSQL ou le navigateur. Le prompt demande la vérification avec les dépendances du projet.
