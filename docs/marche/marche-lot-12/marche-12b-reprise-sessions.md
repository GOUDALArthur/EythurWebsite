# Reprise 12B • identité et rejeu

## Reproduction avant modification

Le premier passage est archivé dans `preuves/avant/before.tap`. Le passage comparable à la version finale se trouve dans `preuves/temoin18/baseline18.tap`. Il reprend la copie reçue, y compris api.ts, sans reprendre les sources 11A. Node 24 charge les deux services, stockIntent, apiCall et le magasin Pinia. Les crochets de module résolvent les chemins TypeScript et remplacent la variable d’environnement Vite et le client Supabase. Seuls la session, sessionStorage et fetch sont simulés. Le transport vérifie la correspondance de l’en-tête avec la session synthétique puis ne journalise que son étiquette et l’UUID.

Sur le premier POST de la série comparable, fetch vérifie A, bascule vers B puis lève TypeError. Le deuxième POST porte l’identité B et la même clé `160c8c4a-3549-4211-81ab-817f02549a66`. La réponse simulée efface la clé de A. La déconnexion provoque également un second envoi anonyme. Le PUT présente le même changement d’identité au transport, mais son chemin contient déjà A et le serveur contrôle ce chemin. Le transport fictif accepte arbitrairement la deuxième tentative. Ces échecs démontrent le risque côté client, sans débit constaté avant correction.

## Comportement final

La clé d’onglet `stock:<compte>:<chemin>` ne contient que l’UUID. La confirmation capture le propriétaire et la version du compte. Le magasin incrémente cette version immédiatement quand l’identifiant change, y compris à la déconnexion. Un renouvellement conservant le même compte ne l’incrémente pas. Chaque tentative relit la session une seule fois pour comparer son utilisateur et construire l’en-tête. Le contrôle porte aussi sur le magasin et la version d’origine. Un 401 tardif ne peut lancer la déconnexion que si la version et le jeton émis sont encore courants, avec vérification supplémentaire auprès de la source. Une déconnexion qui se termine après une bascule ne remet pas le nouveau magasin à zéro.

Une seule reprise automatique suit TypeError ou SyntaxError. Un succès observé ou un rejet métier 400/409 termine la clé si elle est encore identique. Un 401, un 403, une interruption ou une identité divergente ne la terminent pas. Une nouvelle confirmation sous A récupère l’UUID dans le même onglet et capture la nouvelle version. Des boutons de reprise restent accessibles pour le produit ou le manuscrit renvoyé par le catalogue même lorsque le solde ou le stock ne permettrait plus un achat neuf. Effacer le stockage ou changer d’onglet sort de cette garantie. Après résolution, une nouvelle action obtient une autre clé.

Les tests `preuves/node-final/final-stockSession.test.tap` distinguent pour chaque service la bascule avant envoi, la perte après prise en compte simulée, la déconnexion, le renouvellement, le 401 tardif, le refus certain, le 403, le retour A → B → A avec succès tardif et avec interruption. Les 10 tests stockViews exécutent les scripts setup et les observateurs Vue avec des promesses contrôlées. Ils vérifient succès et erreur tardifs alors qu’une nouvelle opération est en cours, y compris sur une autre fiche. Ce passage ne monte pas de DOM. Les parcours Edge ci-dessous vérifient le rendu.

## Edge, HTTP et PostgreSQL

Le dossier `preuves/session-finale/` contient les traces de référence. L’authentification locale 11B émet des sessions synthétiques. Le navigateur, Pinia, les services, Ktor et PostgreSQL sont réels. Les origines observées sont limitées à 127.0.0.1 sur 5183, 54321 et 18082. Le cluster 7724842269665006284 écoute sur 55434. Les lectures ledger utilisent la vérification d’identité de PgE2eHelper. Les UUID des comptes de test se terminent par 001 pour Alpha et 002 pour Beta.

Dans opening.json, le navigateur appelle le service depuis la page authentifiée. L’ouverture initiale est pilotée par script, sans clic sur la boutique. Deux POST avec cible absente puis erronée obtiennent 403. Les deux instantanés sont égaux. Le scénario intercepte ensuite fetch après lecture complète du corps HTTP. Une promesse bloque le retour à apiCall. Une autre connexion SQL voit déjà le reçu. La connexion à Beta se termine avant la libération de la barrière et la TypeError. Aucun nouvel envoi ne part à ce moment.

| Étape | Alpha, pièces / jetons / cartes joueur / reçus booster | Beta, mêmes mesures |
|---|---|---|
| Avant et après les refus | 2000 / 0 / 0 / 0 | 777 / 0 / 3 / 0 |
| Commit et réponse bloquée | 2019 / 1 / 1 / 1 | 777 / 0 / 3 / 0 |
| Retour de la TypeError sous Beta | 2019 / 1 / 1 / 1 | 777 / 0 / 3 / 0 |
| Résolution par Alpha | 2019 / 1 / 1 / 1 | 777 / 0 / 3 / 0 |
| Action volontaire de Beta | 2019 / 1 / 1 / 1 | 817 / 1 / 4 / 1 |

La séquence HTTP réussie est A, A, B. Les deux premiers POST utilisent `960e7b63-d782-4c48-af5b-57da2c53b207`, le troisième `db96c92e-1319-475e-ab39-06de1e34fb1a`. Les gains et l’évolution du booster dépendent du tirage. Le premier banc, dans `preuves/session/`, donnait 2040 à A. L’invariant contrôlé est l’unicité de l’effet et l’égalité des instantanés après restitution.

## Reçus historiques et affichage

1. learning.json, learning.png et fresh.log montrent le PUT sur l’exemplaire 302 de Beta. La première réponse 200 est perdue par injection côté navigateur. Deux envois identiques puis la relecture explicite du reçu donnent une seule dépense `d21e2acf-ce47-4a4a-873f-9c8f7990bf16`. Le stock passe de 2 à 1, le lié de 1 à 0, la consommation à 1, les jetons de 2 à 0 et la maîtrise au niveau 1, progression 0. Le DOM affiche x1.
2. historic.json et historic.png montrent une ouverture supplémentaire et un deuxième apprentissage volontaire. La progression atteint 1 avec zéro manuscrit et zéro jeton. Le test réintroduit volontairement la première clé dans sessionStorage, puis clique sur Reprendre. Le reçu garde sa progression 0. Le DOM conserve un segment rempli et indique l’absence de manuscrit. La comparaison SQL reste identique.
3. oldpack.json et oldpack.png réintroduisent la clé historique de Beta. Après les clics de l’animation et le GET de données, l’écran affiche 857 et 0 malgré le reçu à 817 et 1. La base reste identique.

La fiche remplace ses exemplaires par la lecture serveur, dont UserCardDTO recalcule UP et MAX, puis recharge quantités et jetons. Aucun changement de seuil UP/MAX n’a été observé visuellement dans ce parcours. L’animation montre le tirage historique. La boutique relit les soldes à sa fermeture. La disponibilité du serveur reste nécessaire pour rafraîchir les données.
