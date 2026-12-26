# Marché des transferts · Lot 07 · Enchères dans la fiche d’annonce

**Résultat attendu** — Un vendeur et un acheteur peuvent mener une enchère depuis l’interface jusqu’au règlement ou à la libération des ressources. Un deuxième acheteur permet de contrôler le dépassement, les réponses concurrentes et la confidentialité. L’utilisateur garde la maîtrise de chaque montant envoyé.

## 1. Point de départ

La revue externe confirme les corrections R1 à R4 de la reprise 06. Conserver ses sources et ses preuves. Rattacher au début du 07 une réserve ciblée A06 décrite au §2. Dans le suivi, distinguer la validation de R1–R4 de la levée de cette réserve. Garder l’historique de tous les lots.

Lire les AGENTS.md applicables, docs/marche/marche-suivi.md, marche-architecture.md, marche-ide.md (§§4–5, 7–8, 10–14, 16, 19, 21–22), le moteur et la recette du 03, la navigation du 05 et la reprise du 06. Vérifier les contrats réellement livrés dans le dépôt. Le cahier des charges fait référence pour le comportement.

- Inventorier l’état initial, les changements et fichiers non suivis. Faire une copie de départ hors arbre des fichiers concernés. Préserver les sources, les livraisons précédentes et le dist existant. Ne pas restaurer une révision, nettoyer le dépôt ou écraser des travaux antérieurs.
- Utiliser exclusivement des services locaux, un cluster PostgreSQL jetable vérifié avant écriture et des comptes et données synthétiques. Réutiliser le banc Chrome → Ktor → PostgreSQL de la reprise. Aucun accès Supabase ou Auth distant, changement de schéma, modification de migration historique, commit ou déploiement.
- Rejouer la référence. Le dernier passage vérifié du 06 compte 94 tests JVM dont localBrowser, 44 Node, deux parcours Chrome simulés et les quatre diagnostics adaptés. Garder distincts les tests applicatifs et les diagnostics. R2 du diagnostic historique est ignoré après changement du branchement. Le diagnostic adapté et le clic réel en navigateur assurent son contrôle.
- Ce lot complète les enchères dans la fiche existante et conserve l’annulation du vendeur déjà livrée. Les actions d’échange restent au 08. Le transport des événements, les notifications et le récapitulatif restent au 09. Ne pas créer de flux temporaire, de sondage intensif ou de mutation fictive.

## 2. A06 · Préserver la commande en mémoire si le stockage est indisponible

Avant de réutiliser marketMutation.ts pour les enchères, exécuter depuis la racine du dépôt sous Node 24 et garder les résultats avant et après correction.

```sh
node --test docs/marche/marche-lot-07/diagnostic-a06.mjs
```

**Observation reproduite.** Une publication est envoyée et la réponse se perd. Avec un stockage normal, la reprise explicite renvoie la même clé et le même corps. Quand setItem échoue ou que le stockage entier est inaccessible, la commande disparaît avant même de quitter l’écran. Le message « Connexion impossible. Réessayez. » laisse croire que rien n’a été envoyé. Le diagnostic donne un succès et deux échecs. Il charge le vrai module TypeScript, avec Vue, le réseau et le store simulés. Il ne prouve aucun doublon en base.

Dans la révision reçue, writeStoredIntent absorbe l’exception. Le traitement d’une issue inconnue puis syncPendingToListeners relisent le stockage et remplacent la valeur en mémoire par undefined. Corriger la cause dans le composable partagé.

1. Conserver en mémoire l’intention exacte par compte et périmètre dès l’envoi, indépendamment du succès du stockage. Ne jamais substituer une ancienne intention persistée à une intention en vol plus récente. Contrôler que la clé du corps correspond à celle de l’enveloppe. Éviter la résurrection d’une commande consommée en cas d’échec de suppression.
2. En cas d’issue inconnue, bloquer toute nouvelle commande concurrente de même objet, proposer uniquement une reprise explicite identique ou un abandon éclairé avec relecture. Ne pas réémettre au montage. Conserver le rejeu après remontage pour le même compte tant que le contexte mémoire subsiste. En cas d’indisponibilité du stockage, indiquer sobrement que la reprise ne survivra pas à un rechargement complet.
3. Distinguer une panne d’obtention de clé avant émission, un refus métier certain, un délai réseau ou une réponse perdue après émission, un accusé positif et une panne de relecture après succès. Une issue incertaine ne doit pas être présentée comme un refus certain. Un accusé tardif ne doit ni effacer une commande plus récente ni changer l’écran d’un autre compte.
4. Conserver les protections R3 et les tests existants. Porter les trois variantes dans les tests durables, vérifier les mêmes cas en navigateur, y compris sortie puis retour, A → B → A et expiration. Tester également une enchère du 07 après raccordement. Produire un résultat distinct pour A06 avant de déclarer les nouvelles commandes validées.

## 3. Fiche d’enchère

Partir de MarketAdDetailModal.vue, MarketSeller.vue, Market.vue, marketStore.ts et du service du marché. Le composant actuel affiche MarketSeller pour le vendeur et réserve le slot auction-actions aux autres. Prévoir explicitement la branche vendeur en décision. Préserver les fiches d’échange, les favoris, le retour, le focus et la position des grilles.

### Partie gauche

- Reprendre la taille et la présentation de PlayerCardDetail sur fond flouté. Afficher directement la progression détaillée des techniques, sans clic. Garder la carte au centre de la composition visuelle.
- Placer le pseudonyme du vendeur si public, la commande de favorisation et le compteur accolé autour de la carte. Pour sa propre annonce, garder le compteur sans auto-favorisation. Éviter tout doublon avec l’en-tête partagé.
- Ajouter l’icône des exemplaires personnels avec UserCardList consultative pour le seul modèle de la fiche. Réutiliser la lecture privée existante permettant de distinguer les exemplaires et leurs apprentissages. La projection inventory du 06 omet les techniques. Ne jamais publier les données privées de cette liste. Prévoir les états vide, chargement et erreur, sans nouvel appel à chaque mouvement.
- Fermer l’infobulle 300 ms après la sortie de l’icône. Annuler la fermeture si le pointeur rejoint la liste ou revient sur l’icône. Maintenir l’accès pendant son exploration au pointeur ou au clavier, et prévoir un accès tactile. Nettoyer temporisateurs et réponses tardives lors de la fermeture ou d’un changement de compte, de modèle ou de fiche.

### Partie droite

- Afficher un seul prix principal, currentPrice ou startingPrice en l’absence de mise. Conserver le décompte de la phase courante sans dates absolues de début et fin. Présenter reserveReached à tous. Le montant de réserve et autoReject sont privés au vendeur, y compris dans les réponses et erreurs. Prix de départ égal à la réserve sans mise reste annulable.
- Garder les bulles de discussion les plus récentes en premier, avec montant, heure à la seconde et pseudonyme uniquement si public. Bulles personnelles jaunes à droite, autres à gauche. Le prix principal devient jaune lorsque isLeading est vrai et perd cet accent dès dépassement. Les bulles personnelles antérieures restent jaunes. Aucun texte de classement, tableau ou messagerie à composer.
- Conserver les aperçus aérés du 05. Ne pas ajouter de compteurs ou de données de réserve à la grille. Ne pas montrer de références aux lots. Retirer « Lecture seule » pour les parcours devenus interactifs.

## 4. Participation et prix

Le serveur décide des droits, des prix, des fonds, de la version et du temps. Utiliser les champs réels de AuctionDetailResponse. Les montants, identifiants numériques et versions restent des chaînes décimales dans les échanges HTTP. Pour le calcul local, utiliser un traitement entier exact et les utilitaires existants. Éviter tout passage des montants par Number, parseFloat ou un champ convertissant implicitement en flottant.

| Situation | Comportement |
|---|---|
| Première proposition | Préremplir minimum, égal au prix de départ. Le montant peut être plus élevé. |
| Proposition suivante | Prendre le minimum renvoyé par le serveur. Avec les valeurs actuelles, P + max(1, plafond(P × 5 %)). Vérifier 99 → 104 et 150 → 158. |
| Commandes − et + | Utiliser le pas step communiqué par le serveur. Respecter le plancher et le maximum signé. Le montant reste saisissable librement en entier positif. |
| Montant intact | Lors d’une actualisation, suivre le nouveau minimum automatiquement. |
| Montant personnalisé | Une frappe, un effacement ou un clic sur − ou + marque la valeur personnalisée. La conserver après une mise distante, même devenue trop faible. Désactiver alors l’envoi. Ne pas transformer une saisie invalide en mise valide silencieusement. |
| Indisponibilité | Aucun envoi si montant invalide, au-delà du disponible, minimum absent, solde inconnu ou canBid faux. Vérifier notamment vendeur, ancien propriétaire exclu, meneur, phase programmée, décision et échéance. Aucun affichage de la somme manquante. |

- Séparer l’état de saisie par compte et par annonce. Conserver une saisie personnalisée pendant la consultation de cette fiche, y compris après un conflit et une actualisation. Après un succès certain, repartir sur la nouvelle situation serveur sans reconduire automatiquement l’offre. Ne jamais faire passer une saisie d’un compte ou d’une annonce à l’autre.
- Conserver le format du solde disponible suivi de l’immobilisé entre parenthèses. Contrôler le montant saisi même lorsque canBid vaut vrai pour le minimum. Ne pas déduire une seconde fois les réservations. Aucun débit optimiste.
- Case « Publier anonymement » commune avec le 06. Lire et mémoriser le dernier choix explicite par compte, défaut décoché. Dès que myAnonymous est présent pour cette enchère, initialiser à sa valeur et désactiver la case, y compris si cette valeur est false. Ne pas modifier la préférence globale lors de cette initialisation. Aucun pseudonyme, UUID ou texte de substitution pour une action anonyme.
- Enchérir directement, sans dialogue de confirmation. Figer au clic l’annonce, la version examinée, le compte, le montant exact et l’anonymat. Bloquer les doubles clics et validations clavier dès l’obtention de clé. Si la situation a changé entre le clic et l’envoi, ne pas reprendre la nouvelle version avec l’ancien accord. Relire et attendre une nouvelle action. Aucune surenchère automatique.

## 5. Contrats, synchronisation et clôture

Vérifier AuctionRoutes.kt, AuctionDetail.kt, AuctionService.kt, MarketCommands.kt, MarketHttp.kt et les déclarations du client. Sous le préfixe serveur /api/inazuma/market, le client HTTP existant ajoute déjà /api.

| Appel | Données |
|---|---|
| GET auctions/{id} | Détail autorisé. Exploiter state, serverTime, beginAt, endAt, decisionAt, version, minimum, step, canBid, myAnonymous, isLeading, isMine, canCancel, canDecide, reserveReached et bids. |
| POST operations | Corps vide {} pour obtenir une clé de commande avec validité serveur. |
| POST auctions/{id}/bids | operationId, version, amount et anonymous. Montant et version en chaînes, anonymous booléen. |
| POST auctions/{id}/accept ou /reject | operationId et version examinée. Vendeur autorisé en décision uniquement. |
| POST auctions/{id}/cancel | Conserver le parcours et la confirmation du 06 quand canCancel le permet. |

L’accusé des mutations est {"ok":true}. Ne pas supposer qu’il contient le détail. Étendre proprement les chemins autorisés dans marketMutation.ts, qui ne reconnaît aujourd’hui que la publication, l’annulation et les souhaits. Lier la reprise au bon compte, à la bonne annonce, à l’action et au corps exact. Éviter les commandes opposées simultanées. Ne pas exposer les clés dans les captures ou journaux. Une réponse incertaine peut concerner un acte irrévocable. Identifier le montant ou l’action à reprendre. N’envoyer aucune nouvelle décision contradictoire tant que l’issue n’est pas clarifiée.

- Après une réponse positive, actualiser la fiche encore accessible, les soldes, les résumés, les alertes et la participation dans Mes offres, y compris si cet onglet était déjà chargé. Préserver les filtres publics, les autres pages et leurs ancres. Ne pas rejouer une mutation après une simple panne de lecture. En cas de conflit, actualiser les droits et laisser corriger le montant. Respecter les purges et versions des lots 05 et 06.
- Exploiter les points de synchronisation existants, notamment reprise de visibilité, reconnexion, action locale, actualisation manuelle et échéances. Préparer une relecture déclenchable par le 09. Pour les essais à plusieurs comptes avant le 09, piloter explicitement une relecture et indiquer son déclencheur dans la recette. Ne pas présenter cette relecture comme une diffusion temps réel.
- Recalculer le décompte côté client depuis les dates et la référence serveur. Une enchère acceptée avec moins de 60 secondes restantes fixe la fin à l’heure effective de la mise + 60 secondes. À 60 secondes pile, aucun changement. Reprendre endAt renvoyé après relecture. Une ancienne échéance, un refus ou un rejeu ne doivent ni clore ni prolonger indûment. À zéro, suspendre l’action locale et relire le serveur avant de conclure à une fermeture.
- Sous réserve avec refus automatique désactivé et meilleure enchère existante, seuls vendeur et meilleur enchérisseur conservent l’accès. Retirer la présence publique selon la logique des grilles du 05. Conserver la fiche des deux acteurs. Le vendeur dispose uniquement de « Accepter la vente » et « Refuser la vente » pour le meilleur prix. L’acheteur voit le statut et le temps de décision sans pouvoir retirer son offre ni connaître la réserve. Le serveur fixe decisionAt à endAt + min(plafond configuré de 2 h, durée d’ouverture effective). Aucune prolongation de cette décision.
- Réutiliser les mécanismes du 03 pour le règlement, la libération, les délais de remise en vente, la propriété, l’historisation et la suppression. Aucune vente anticipée. Sur clôture attendue après décision personnelle, fermer proprement et restaurer l’ancre sans faux avis de perte de droits. En cas de perte d’accès imprévue, purger les copies et notifier une seule fois. Préserver les avis et diodes existants sans créer le récapitulatif du 09.

## 6. Recette et preuves attendues

Relier chaque cas à des assertions et traces identifiables. Utiliser une horloge contrôlée pour les bornes. Examiner les JSON bruts du serveur pour la confidentialité. Vérifier les effets persistés via les tests isolés, sans recopier de jetons, secrets ou données réelles.

| Cas | Contrôle discriminant |
|---|---|
| A06 | Trois diagnostics avant/après, variante après remontage, panne de stockage combinée à une perte de réponse, mêmes octets et même clé, isolation des comptes. |
| U01 | Carte et techniques visibles sans clic, pseudo et favori à gauche, absence d’auto-favori, compteur conservé. Vérifier une annonce anonyme. |
| U02 | Entrer dans UserCardList après 250 ms, y rester plus de 300 ms, sortir et vérifier la fermeture. Tester zéro et plusieurs exemplaires, focus, tactile, changement rapide de fiche et absence de données du compte précédent. |
| U03 | Départ et minimum initial, prix sans mise, 99 → 104, 150 → 158, configuration de pas différente, valeurs au-delà de 2^53 et absence de minimum représentable. |
| U04 | Solde 100 000 dont 30 000 engagés, affichage 70 000 (30 000). Tester 70 000 et 70 001, zéro, négatif, vide, fraction, exposant, dépassement du bigint et boutons aux limites. |
| U05 | Première mise sans confirmation. Double clic, touche Entrée, réponse retardée. Une clé, une mise et une réservation. Pas de surenchère sur soi-même, par le vendeur, un ancien propriétaire ou avant le début. |
| U06 | Premier choix anonyme puis identifié sur deux annonces. Après dépassement, reprendre le choix propre à chaque enchère, y compris false. Contrôler la préférence commune au 06 et l’absence de données révélatrices chez un tiers. |
| U07 | Surenchère distante avant puis après modification par texte, effacement ou bouton. Préserver la valeur personnalisée devenue trop faible. Contrôler le jaune du prix et les bulles passées. |
| U08 | Deux offres concurrentes sur une version et dépense concurrente. Retarder une réponse et inverser l’ordre de réception. Aucun montant relevé automatiquement, surdébit, doublon ni régression de version. |
| U09 | Perte de réponse après écriture réelle, sortie puis retour, A → B → A, rejeu identique, panne de lecture après succès, expiration de clé et 409. Prouver l’unicité de l’effet en base. |
| U10 | Fin à 18 h 00, mise à 17 h 59 min 40 s puis à 18 h 00 min 25 s. Fins à 18 h 00 min 40 s puis 18 h 01 min 25 s. Tester aussi le seuil exact de 60 s, l’ancienne échéance, une offre invalide et le refus à la fin exacte. |
| U11 | Réserve atteinte, règlement automatique. Contrôler les deux soldes, les autres réservations, la propriété, le détachement des compositions, le délai de revente et une seule vente historique. |
| U12 | Sans mise puis sous la réserve avec refus automatique. Aucune vente, aucune ligne de vente, ressources libérées et délai vendeur conforme. Vérifier aussi l’annulation avant atteinte et son refus après atteinte. |
| U13 | Sous la réserve sans refus automatique. Ouvrir depuis le marché, déclencher la décision, conserver vendeur et meneur, exclure l’ancien meneur et un tiers. Vérifier aussi les accès directs, les favoris et le décompte court. |
| U14 | Trois dénouements sur annonces distinctes, acceptation, refus et expiration sans action. Tester une décision tardive ou concurrente et l’absence de retrait acheteur. Contrôler l’unicité du règlement et la fermeture de la fiche. |
| U15 | Mes offres déjà chargé avant participation, retour à une grille publique filtrée sur plusieurs pages, ancre et défilement, diodes de dépassement, détail et solde après synchronisation. |
| U16 | Rejouer les suites existantes, E01–E15, A04, N01–N15, D1–D5, P01–P16, R1–R4, A06, compilation Kotlin, contrôle TypeScript et build Vue. Vérifier les écrans impactés, clavier, tactile, bureau et mobile 375 px. |

Effectuer au minimum un parcours Chrome avec deux sessions distinctes sur Ktor et PostgreSQL locaux jusqu’à une vente effective, puis un deuxième jusqu’au refus vendeur. Vérifier les acteurs via les routes réelles, les mutations via l’interface et les effets par assertions en base. Utiliser un troisième acteur pour vérifier le dépassement et la confidentialité, en HTTP réel ou dans un autre contexte navigateur. Distinguer les référentiels et sessions synthétiques, les doubles de réseau, les lectures déclenchées pour les essais et l’intégration réelle. Si une étape est bloquée, préserver la trace et rendre un résultat partiel explicite.

## 7. Attendus en sortie

Placer les documents du lot sous docs/marche/marche-lot-07/ et conserver les deux documents transverses à leur emplacement habituel.

| Fichier | Contenu |
|---|---|
| marche-07-synthese.md | Verdict proposé, levée ou maintien de la réserve A06, périmètre, décisions et limites. |
| marche-07-recette.md | Référence, A06 avant/après, U01–U16, tests et captures associés, commandes et versions, intégration, simulations, contrôles en base, incidents, nettoyage. |
| marche-07-tests.csv | Une ligne par test, passage, catégorie, suite, nom, durée, unité et statut. Garder les échecs intermédiaires et ignorés. Identifier le dernier passage complet par verified. |
| marche-suivi.md | Historique préservé, statut du 06 et d’A06, état réel du 07 et prochaine action. |
| marche-architecture.md | Contrats livrés, état de la saisie, commandes en vol, précision des montants, changements de phase et raccordements aux lots 08–09. |
| marche-07-sources.zip | Fichiers complets nécessaires à la revue, modules appelés, tests, jeux synthétiques, inventaire et diff depuis l’état initial incluant les non-suivis et suppressions. Joindre les deux documents transverses actualisés, les rapports XML et les journaux expurgés. |
| marche-07-visuels.zip | PNG du rendu réel et index avec dimensions, acteur synthétique, phase, cas et nature des services. Inclure la fiche avant mise, l’infobulle, les bulles anonymes, le meneur et son dépassement, le montant personnalisé invalide, les deux perspectives en décision et le retour après règlement. Bureau et mobile. |

Contrôler le rendu après transition et l’intégrité des deux archives. Exclure les secrets, jetons, données réelles, dépendances, caches, bases et builds. Arrêter les services de test et signaler toute limite. Inscrire « À relire » si les preuves sont complètes ou « Partiel » avec le motif exact. Lister les sept chemins et s’arrêter à la restitution du lot 07.
