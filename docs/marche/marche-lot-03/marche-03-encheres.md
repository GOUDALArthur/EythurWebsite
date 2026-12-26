# Lot 03 · Moteur des enchères unitaires

**Résultat attendu** — Un utilisateur authentifié peut publier une enchère, un autre peut enchérir et le serveur peut conclure la vente ou libérer les ressources sans client connecté. Chaque résultat est justifié par des tests de service sur PostgreSQL et des tests de la frontière HTTP. Ce lot livre le moteur serveur et les opérations nécessaires aux futurs écrans.

## 1. Reprise et périmètre

Lire les `AGENTS.md` applicables, le [suivi](../marche-suivi.md), le [cahier des charges](../marche-ide.md) §§2 à 5, 7 à 9, 14, 16, 17 et 19 à 22, l’[architecture](../marche-architecture.md) §§4 à 6 et la [recette 02](../marche-lot-02/marche-02-recette.md). Dans l’architecture, les décisions retenues au lot 02 actualisent les propositions antérieures. Le code courant détermine les signatures et le cahier des charges fixe les comportements.

Préserver les modifications et fichiers non suivis. Relever l’état de travail initial avant d’intervenir. Le HEAD seul ne décrit pas les travaux précédents. Travailler dans le module `backend-root/inazuma-tcg` et dans les points d’intégration nécessaires du serveur. Aucun accès distant. Utiliser uniquement des données synthétiques et un PostgreSQL local jetable vérifié selon `docs/marche-deploiement.md`. Éviter de démarrer une application configurée sur les bases externes.

Les propositions d’échange, les listes générales et favoris, les écrans Vue, la diffusion SSE et l’affichage des avis restent aux lots 04 à 09. Réutiliser les mécanismes existants pour nettoyer les offres concurrentes et informer les consommateurs. Ne pas modifier les migrations historiques, déployer ou créer de commit.

## 2. Avant le moteur · Vérification ciblée du lot 02

La revue documentaire retrouve les 13 groupes A1 à C4. La recette rapporte 36 tests serveur et 9 tests Node réussis. Le code de production et les rapports XML n’accompagnaient pas cette revue. Ne pas transformer ces chiffres en preuve d’une exécution locale actuelle.

1. Identifier les fichiers et symboles effectivement appelés dans `MarketTransactions.kt`, `GoldService.kt`, `MarketCards.kt`, `MarketCommands.kt`, `MarketDeadlines.kt`, `MarketRules.kt`, `MarketNotifications.kt`, `InazumaModule.kt`, `MarketCoreTest.kt` et `core.sql`. Vérifier les réglages réellement chargés et les consommateurs des montants et identifiants. Contrôler aussi les chemins d’achat, de debug et de mouvement d’exemplaires qui partagent les mêmes ressources.
2. Rejouer la référence backend en activant effectivement PostgreSQL. Vérifier les statuts des tests dans les XML du module. Reprendre le test Node des grands entiers. Conserver séparément le bilan initial et celui du lot 03.
3. Vérifier dans le code la frontière transactionnelle unique, les reprises bornées, l’ordre des verrous, la relecture de l’heure après attente, la cohérence du meilleur montant et des réservations, le nettoyage des offres, l’identité et les droits en cas de rejeu et l’émission après commit. Confirmer le scénario `acquisitionGuard` sans rouvrir le retour arrière.
4. Clarifier deux contrats avant de raccorder les routes. La recette annonce un succès minimal `{"ok":true}` alors que le projet initial d’API envisageait un identifiant et une version. Garder l’accusé minimal si le retour à « Mes annonces » peut recharger la liste. Si une référence est nécessaire, en documenter le besoin, le rejeu et le contrôle d’accès. Vérifier aussi comment le client obtient une clé d’opération valide avant le premier envoi et la réutilise après perte de réponse.
5. La stratégie retenue prend un verrou exclusif pour les commandes rejouables et les transitions. Vérifier si deux mises sur des annonces indépendantes doivent attendre le même verrou. Le test A4 sur ajustements de comptes ne mesure pas ce parcours. Prévoir la mesure E15 avant toute décision d’optimisation.

Consigner les constats avec chemins, symboles et tests. Si les garanties sont confirmées, mettre à jour le journal du lot 02 puis ouvrir le lot 03 dans la même exécution. Si un défaut reproductible touche les soldes, la propriété, la confidentialité ou le rejeu, le corriger de façon ciblée avec un test de régression avant le parcours dépendant. Isoler ces corrections dans la restitution. Une condition de déploiement distant encore inconnue n’empêche pas les essais isolés. En cas de blocage réel, ne pas annoncer la validation du lot concerné.

## 3. Contrat du moteur

### 3.1. Opérations et confidentialité

Intégrer les routes spécialisées au périmètre authentifié du module sous la convention `/api/inazuma/market`. Déduire l’acteur du JWT vérifié. Réutiliser les mécanismes de l’application et de la recette 02. Fournir aux prochains lots le contrat exact des requêtes, réponses, versions et erreurs. Aucune route générique permettant de choisir un propriétaire, d’ajuster une réservation ou de forcer une clôture.

| Opération | Règles du serveur |
|---|---|
| Publier | Une carte joueur possédée et disponible, deux prix entiers positifs exprimés en golds, réserve au moins égale au départ, anonymat, choix du refus automatique et calendrier. |
| Lire le détail | Avant ouverture et pendant les mises, accès aux utilisateurs authentifiés du module. En décision, accès limité au vendeur et au meilleur enchérisseur. Vérifier aussi l’accès direct par identifiant. |
| Enchérir | Acteur éligible, annonce ouverte, montant libre respectant le minimum et le disponible. Aucun retrait, aucune enchère automatique, aucune mise contre soi-même. |
| Annuler | Vendeur uniquement, tant que la réserve reste non atteinte en phase programmée ou active. En phase de décision utiliser le refus de vente. |
| Accepter ou refuser la vente | Vendeur uniquement, pendant la décision sous réserve, sur le meilleur montant existant. Ne pas accepter de prix ou d’acheteur de remplacement. |
| Traiter une échéance | Gestionnaire interne enregistré pour les enchères avant le démarrage du planificateur. Aucun client requis. |

Dans le détail, projeter les informations nécessaires aux §§8 et 14. Inclure l’exemplaire et la progression des techniques, l’heure serveur et les bornes utiles, le prix courant ou de départ, le minimum suivant si représentable, l’atteinte de la réserve, les droits et la position personnelle. Préparer l’historique complet par ordre récent avec montant, date effective et indication personnelle. Récupérer seulement les pseudonymes autorisés hors des verrous. Aucun pseudonyme de substitution, UUID, propriétaire caché, favori d’exemplaire tiers ou objet interne inutile. Seul le vendeur reçoit la réserve exacte et `auto_reject`. Rendre les montants et identifiants bigint sans perte, y compris au-delà de 2⁵³. Les futures listes et la diffusion réutiliseront les mêmes règles d’accès.

### 3.2. Publication et ouverture

- Utiliser `MarketRules`, `MarketTx.now()` et la configuration active. Avec les valeurs initiales, début immédiat ou dans les 12 h, durée minimale 30 min, fin initiale au plus tard 24 h après création. Respecter l’heure de début demandée à la minute et le contrat de programmation. Contrôler sur le serveur toute conversion depuis une date absolue.
- Créer `ad` et `ad_auction` ensemble. État SCHEDULED ou ACTIVE, version initiale 1, `decision_at` et `current_price` nuls. Refus automatique activé par défaut. Ne pas compléter silencieusement une réserve absente.
- Réutiliser `MarketCards.publish` pour `to_sell`, le verrou immédiat et le nettoyage entier des autres propositions PENDING concernées. Préserver les refus et les verrous étrangers. Une publication concurrente, un délai non écoulé ou une carte inéligible font échouer toute la commande.
- L’annonce programmée est visible et la participation est fermée avant le début. Les paramètres publiés restent immuables pour le vendeur. Si le prix de départ égale la réserve et qu’aucune mise n’existe, l’annonce reste annulable.

### 3.3. Mise et changement de tête

Passer par la frontière de commande du lot 02. Vérifier les signatures réelles de `deadlines.guarded`, `commands.execute` et `deadlines.current`. Ne pas imbriquer deux `marketWrite`. Utiliser une demande normalisée incluant l’opération et les données déterminantes. Une répétition déjà validée rend le résultat autorisé sans rejouer les effets, même si l’annonce vient de disparaître.

1. Stabiliser les ressources dans l’ordre du lot 02. Inclure tous les propriétaires et comptes concernés, notamment l’ancien meilleur enchérisseur. Relire l’état après attente et retenir un instant effectif commun pour l’admission, l’horodatage de la mise et l’éventuelle prolongation. Vérifier que la date conservée dans `bid.created_at` représente cet instant même si la transaction a attendu.
2. Exiger `begin_at ≤ t < end_at`. Si une transition est due, utiliser la reprise du lot 02. Ne pas laisser une ancienne échéance clôturer une annonce prolongée. Ne jamais transformer un conflit de version en une nouvelle enchère automatique.
3. Interdire le vendeur, le meilleur actuel et tout ancien propriétaire de cet exemplaire. Vérifier le propriétaire et l’engagement de la carte. Fixer l’anonymat au premier bid de cet acteur sur cette annonce et le reprendre pour toutes ses mises suivantes.
4. Première mise au moins égale au départ. Ensuite employer `rules.nextPrice` sur le prix courant, avec arrondi supérieur et pas minimal configuré. Refuser les montants non entiers, insuffisants, hors domaine ou non finançables. Si le prochain minimum dépasse Long, interdire une mise supplémentaire sans bloquer la lecture ni la clôture.
5. Utiliser `GoldService.changeLeader` avec la tête attendue relue en base. Cette opération écrit déjà la mise et le prix. Ne rien réinsérer. Dans la même transaction, libérer exactement l’ancien engagement, réserver le nouveau et préserver toutes les autres réservations. Ne jamais modifier le total des comptes à cette étape.
6. Si le temps restant est strictement inférieur à la fenêtre configurée, appliquer `Window.extended`. Avec 60 s, la nouvelle fin vaut `t + 60 s`. À 60 s exactement la fin reste inchangée. Répétitions permises sans plafond global. Une demande refusée ou rejouée ne déplace jamais la fin.
7. Réviser l’annonce selon le contrat du lot 02. Préparer les invalidations du détail, des soldes et du dépassement de l’ancien meilleur participant. Aucun événement observable avant commit.

### 3.4. Décision et clôture

| Situation | Résultat dans la transaction |
|---|---|
| Annulation volontaire autorisée | Libérer la mise éventuelle, appliquer le délai vendeur, avis éphémère aux participants concernés. Aucun avis durable d’annulation. |
| Fin sans mise | Libérer la carte, appliquer le délai vendeur et enregistrer le résultat de vente non réalisée. |
| Fin avec réserve atteinte | Vendre automatiquement à la meilleure mise. Aucune vente avant la fin effective. |
| Fin sous réserve avec refus automatique | Libérer l’engagement et la carte, appliquer le délai vendeur et signaler la vente non réalisée. |
| Fin sous réserve sans refus automatique | Entrer en AWAITING_DECISION. Maintenir les golds et la carte engagés, informer les deux participants autorisés. |
| Acceptation avant la fin de décision | Régler au meilleur montant déjà proposé et transférer l’exemplaire. |
| Refus ou expiration de décision | Libérer sans vente, appliquer le délai vendeur et enregistrer le résultat correspondant. |

Calculer `decision_at` depuis la dernière fin effective avec `Window.decision`, soit la fin plus le minimum entre la durée effective prolongée et le plafond configuré de 2 h. Ne jamais repartir de l’heure du réveil. À la borne exacte, la décision manuelle est close. Ne plus accepter aucune mise pendant cette phase.

**Règlement réussi.** Avec `changeLeader`, prochaine tête nulle et vente activée selon la signature réelle, débiter une seule fois le prix du total et de la réservation de l’acheteur, puis créditer le vendeur. Aucun frais. Capturer les cinq indicateurs réels, le modèle, le prix et la date dans une unique `auction_sale`, y compris sous réserve. Aucune référence aux comptes, à l’annonce ou à l’exemplaire. Appeler `MarketCards.transfer` pour conserver l’identité, l’apprentissage et les matchs, réinitialiser le favori et la date d’obtention, appliquer le délai acquéreur et honorer les déclencheurs SQL existants.

**Sans vente.** En présence d’une mise, libérer la seule réservation de cette annonce avec `changeLeader` et vente désactivée. Ne jamais créditer le total lors d’une libération. Utiliser `MarketCards.unsold` avec le motif approprié. Aucune ligne de vente. Aucune pénalité de remise en vente pour un enchérisseur qui n’acquiert rien.

**Fin commune.** Produire les avis requis par les §§20 et 22 au moyen de `MarketNotifications.record` avant nettoyage. Conserver uniquement les données autonomes utiles, sans révéler la réserve ou les identités anonymes. Une vente produit AUCTION_WON pour l’acheteur et AUCTION_SOLD pour le vendeur. Documenter les destinataires de AUCTION_UNSOLD selon le résultat et les rôles. Supprimer la racine en dernier dans la même transaction. Une panne avant commit annule l’ensemble. Une panne après commit ne provoque aucun second règlement. Utiliser les événements du lot 02 sans ajouter de transport réseau.

## 4. Recette obligatoire

Exécuter les suites existantes et les nouveaux tests de production avec PostgreSQL local isolé. Utiliser des connexions indépendantes, une synchronisation déterministe, une horloge contrôlable et une relecture des effets validés. Un test de concurrence doit prouver l’attente ou l’ordre effectif. Utiliser des jeux cohérents avec les comptes, les offres, les cartes et leurs propriétaires. Distinguer une fixture de préparation d’une mutation soumise au véritable moteur.

| ID | Cas et preuve attendue |
|---|---|
| E01 | Publication immédiate et programmée, limites 29/30 minutes, +12 h et durée 12 h puis 12 h 01. Zéro carte, doublon de publication, lot de deux, verrou existant, délai non écoulé et réserve invalide refusés. |
| E02 | Verrou dès la programmation, nettoyage d’une offre PENDING complète et maintien d’un refus. Ouverture à la borne, réveil tardif et rejet avant le début. |
| E03 | Avant la première mise, prix courant nul, départ égal à la réserve et annulation possible. Première mise au départ, pas 99 → 104 et 150 → 158, offre supérieure au minimum, minimum hors domaine et grande valeur exacte. |
| E04 | Vendeur, ancien propriétaire et meilleure tête refusés. Le même participant dépassé peut revenir. Son choix initial d’anonymat demeure inchangé et ses mises précédentes sont conservées. |
| E05 | Réservations sur plusieurs annonces, montant insuffisant et dépassement. Vérifier le total et l’immobilisé de chaque compte, puis la somme de toutes les têtes encore engagées. |
| E06 | Deux mises simultanées et une dépense existante sur le même compte. Une seule tête par annonce, aucune double réservation, pas de découvert ni de gain anticipé. Conflit de version sans renchérissement automatique. |
| E07 | Fin à 18 h. À 17 h 59 min 00 s la fin reste identique. À 17 h 59 min 40 s elle passe à 18 h 00 min 40 s. À 18 h 00 min 25 s elle passe à 18 h 01 min 25 s. Ancien réveil inoffensif, rejet à la fin exacte, aucun report sur échec ou rejeu. |
| E08 | Annulation programmée ou active avant réserve, avec et sans mise. Vérifier le délai de 72 h, le traitement des favoris, les avis et les soldes. Course entre annulation et franchissement de la réserve. |
| E09 | Aucune mise, réserve atteinte exactement, réserve dépassée et refus automatique sous réserve. Vérifier l’absence de vente anticipée, les avis et le résultat de chaque branche. |
| E10 | Décision après une annonce courte prolongée, puis après dépassement des 24 h initiales. Réserve confidentielle, accès direct restreint, maintien des fonds, acceptation, refus et expiration à la borne. |
| E11 | Vente automatique et vente sous réserve. Vérifier une vente historique, deux avis privés, un paiement, un transfert, le délai de l’acquéreur, les apprentissages et placements après disparition de l’annonce. |
| E12 | Panne injectée après débit ou transfert avant commit, reprise après commit sans diffusion, deux réveils concurrents et redémarrage après les deux échéances. Aucun effet partiel ou double. |
| E13 | Même demande simultanée, réponse perdue après publication, mise ou clôture, clé divergente, clé expirée après purge. Aucun doublon, aucune nouvelle prolongation, aucun détail privé restitué par rejeu. |
| E14 | Tests HTTP locaux incluant session absente, tiers, vendeur, participant dépassé et meilleur enchérisseur. Inspecter le JSON, les erreurs, les pseudonymes absents, la confidentialité de la réserve et les grands entiers avec la représentation réellement consommée. |
| E15 | Avec trois connexions, mesurer des offres indépendantes et concurrentes sur le moteur complet. Distinguer les attentes du pool, des verrous et le temps de transaction dans la mesure du possible. Indiquer volumes, répétitions, médiane, P95, débit et reprises. Conserver une référence comparable et ne pas imposer de seuil arbitraire. |

## 5. Sortie attendue

- Créer `marche-03-recette.md` à côté de cette fiche. Distinguer la vérification initiale du lot 02 et les résultats du lot 03. Pour E01 à E15, associer tests et assertions, résultats observés, éventuelles limites et fichiers concernés. Inclure les commandes exécutées, les décomptes XML et les cas ignorés. Une suite verte avec PostgreSQL ignoré reste partielle.
- Documenter les routes et le contrat de rejeu, les paramètres, la gestion des conflits, les événements produits, les droits et le branchement du gestionnaire. Indiquer ce qui est réutilisable par le lot 04 et ce que les lots 05 à 09 devront consommer. Actualiser l’architecture seulement si une décision a changé.
- Mettre à jour le suivi local et ajouter une entrée au journal sans écraser les précédentes. Contrôler le diff et les fichiers non suivis. Fournir l’inventaire réel des créations et modifications du lot. Ne pas inclure de secrets ou de données de comptes dans les pièces de revue.
- Marquer le lot 03 « À relire » si les preuves sont complètes ou « Partiel » avec le motif et la reprise précise. Terminer après restitution. Ne pas commencer le lot 04.
