# Marché des transferts · Lot 06 · Publication et gestion de ses annonces

**Livrable** — Depuis « Publier une annonce », le joueur crée une enchère ou un échange, immédiatement ou sur programmation. Il retrouve son brouillon en cas d’interruption. Après confirmation réussie, il rejoint « Mes annonces ». Depuis la fiche de sa propre annonce, il peut modifier les souhaits ou annuler selon les droits renvoyés par le serveur.

## 1. Point de départ

La reprise 05 est validée en revue externe. Conserver son état de travail, y compris les ajouts locaux hors Git. Mettre à jour la ligne du 05 et le journal dans `docs/marche/marche-suivi.md` sans effacer la première livraison ni les réserves documentées.

Lire les AGENTS.md applicables, le suivi, `marche-ide.md` (§§ 4 à 8, 10 à 17 pour les raccordements, 19, 21 et 22), `marche-architecture.md`, les contrats livrés en 03–04 et la recette de reprise 05. Vérifier leurs écarts avec le dépôt. Le cahier des charges fait référence pour le métier. Distinguer les contrats effectivement livrés des propositions de l’audit initial.

- Inventorier l’état de départ, copier localement les fichiers susceptibles de changer, suivis ou non. Préserver les travaux précédents et le dist existant. Ne pas réinitialiser, nettoyer ou réorganiser le dépôt.
- Utiliser uniquement des comptes et des données synthétiques, des services locaux et un cluster PostgreSQL jetable dont l’identité et la destination ont été vérifiées avant toute écriture. Aucun accès Supabase ou Auth distant, aucune migration historique modifiée, aucun commit ni déploiement. Ce lot s’appuie sur la persistance existante. Si une nouvelle dépendance au schéma distant se révèle nécessaire, documenter le point et poursuivre les parties indépendantes.
- Rejouer la référence avant modification. La reprise annonce 92 tests JVM dont un parcours Chrome avec Ktor, 28 tests Node et deux parcours Chrome simulés. Garder la distinction entre suites, ne pas compter deux fois le navigateur lancé depuis la JVM. Le diagnostic historique est conservé intact. Utiliser `marketSync.test.mjs` pour le contrat de revalidation actuel.
- L’ancien échec isolé N03 reste sans cause identifiée. Rejouer la course favori contre clôture. En cas d’échec, conserver les traces du premier essai et isoler la cause. Un succès ultérieur ne l’efface pas.

Le lot 06 inclut les commandes vendeur d’édition des souhaits et d’annulation prévues au contrat 03/04 → 06. Les mises, la décision sous réserve, les propositions, leur traitement et les décisions d’échange restent aux 07 et 08. Le transport des événements, les avis et les récapitulatifs restent au 09. Ne pas commencer ces fonctionnalités. Garder disponibles les consultations du 05.

## 2. Parcours de publication

Activer le cinquième onglet. Garder les quatre listes existantes indépendantes du formulaire, avec leurs tris, filtres, ancres de lecture et défilements. Éviter de transmettre une valeur d’onglet de publication aux routes de liste. Afficher d’abord deux grands boutons, bleu pour l’enchère et violet pour l’échange. Dévoiler les contrôles selon le choix. Aucun aperçu de l’annonce finale. Privilégier les cartes et leurs états visuels, des libellés courts et des erreurs locales. Ne pas afficher d’informations techniques ni de numéro de lot.

### Exemplaires proposés

1. Reprendre PlayerCardSelector, UserCardList, UserCardRow et le rendu de Collection. Examiner leurs usages dans Fusion, le transfert d’apprentissage et les compositions. Apporter les extensions en option et conserver les comportements des autres écrans.
2. Présenter tous les modèles de cartes joueurs possédés. Pour un seul exemplaire possédé et disponible, le sélectionner directement après choix du modèle. Pour un seul indisponible, le rendre identifiable avec son motif. Dès deux exemplaires possédés, ouvrir la liste, même si un seul est disponible.
3. Griser les indisponibles. Cadenas en cas de verrou, horloge avec temps restant dans l’infobulle native en cas de délai de remise en vente. Prévoir un nom accessible et un accès tactile au motif. Ne pas signaler l’appartenance à une composition. Le délai s’applique aux nouvelles annonces des deux types. Garder cette règle distincte de l’éligibilité à une future proposition d’échange.
4. Suivre les `user_card_id` exacts et distincts. Autoriser plusieurs exemplaires d’un même modèle. Un nouveau clic retire l’exemplaire. Exiger une carte pour l’enchère, de 1 au plafond configuré pour l’échange. Grille et compteur, par exemple 7/16. Au plafond, bloquer les ajouts, permettre les retraits. Tout changement effectif de type vide les exemplaires et élimine les champs propres au type abandonné.
5. Le formulaire ne réserve rien. Aucune écriture métier, mutation de composition, suppression d’offre ou immobilisation lors de la sélection, de la restauration et de l’ouverture du dialogue. Le serveur contrôle sous transaction la propriété, les verrous, le délai et la taille du lot au moment de publier.

### Enchère

Deux montants entiers strictement positifs, obligatoires et initialement vides. Réserve au moins égale au prix de départ, jamais recopiée automatiquement. Aucun bouton − ou + sur ces deux champs. Respecter la précision du bigint signé de bout en bout, sans passage par Number pour les montants. Vérifier les valeurs hors bornes, fractions et exposants.

Afficher « Refuser automatiquement la vente si le prix de réserve n'est pas atteint ». Coché par défaut, visible et modifiable même à prix égaux. Le montant de la réserve et ce choix restent confidentiels. Une enchère sans mise n’a jamais atteint la réserve.

### Échange et souhaits

- Aucune composante monétaire. Souhaits facultatifs et indicatifs. Ouvrir le catalogue complet dans PlayerCardSelector, y compris les modèles absents de la collection, puis une petite modale de configuration.
- Reprendre les boutons de Fusion. Cumuler Foil, Prismatique et Full Art. Masquer Full Art lorsque `canBeFullArt` est faux. Un critère non coché ne demande pas l’absence du caractère.
- Réutiliser BadgeUpgrade.vue et BadgeMax.vue pour les boutons et les badges superposés en haut à droite. Un clic sur un statut inactif l’ajoute. Un clic sur un statut actif efface les deux sans toucher aux cosmétiques ni à la quantité. Autoriser les quatre combinaisons, dont MAX seul.
- Quantité initiale 1, commandes − et +. Éditer au clic et permettre la suppression. Fusionner par modèle et égalité exacte des cinq indicateurs. Retirer la contribution de la ligne éditée avant de recalculer la somme. Appliquer le plafond cumulé des souhaits indépendamment de celui du lot proposé. Refuser un dépassement sans écraser la saisie.
- Reprendre les souhaits statiques et l’indicateur de quantité déjà employés au détail. Réutiliser le même éditeur après publication, uniquement pour les souhaits autorisés.

## 3. Temps, anonymat et brouillon

| Contrainte | Comportement attendu |
|---|---|
| Horloge | Partir de l’heure serveur synchronisée. Afficher les dates dans le fuseau de l’utilisateur. Envoyer un instant UTC si programmé. Contrôler les conversions, notamment autour de minuit et des changements d’heure. |
| Durée | HH:MM à la minute, initialisée au minimum configuré de 30 minutes. Permettre 24:00 en immédiat avec les valeurs actuelles. Éviter les contrôles d’heure de la journée incapables de saisir cette durée. |
| Programmation | « Programmer le début » révèle un sélecteur à la minute. Pour une création à T, T ≤ début ≤ T + 12 h et fin initiale ≤ T + 24 h avec la configuration courante. Retrancher le décalage réel, arrondir la durée maximale vers le bas à la minute. Réduire une durée excessive au maximum admissible. Retirer beginAt si la programmation est désactivée. |
| Confirmation | Réutiliser ConfirmationDialog.vue. Montrer le récapitulatif des dates et heures d’ouverture et de fin uniquement ici. En immédiat, elles restent estimées jusqu’au traitement serveur. Revalider avant envoi. Un horaire dépassé ou une sélection modifiée impose une nouvelle confirmation. |
| Anonymat | « Publier anonymement » décoché par défaut. Mémoriser le dernier choix explicite commun par compte dans localStorage, sans préférence en base. Une restauration ou une valeur par défaut ne doit pas écraser ce choix. Une annonce publiée conserve son anonymat. Aucun pseudo, UUID ou substitut « Anonyme » en cas d’anonymat. |
| Brouillon | sessionStorage séparé par compte, versionné et validé à la lecture. Garder uniquement les champs et identifiants nécessaires. Restaurer après sortie, navigation et rechargement. Réévaluer modèles, disponibilité, limites et horaire. Ne jamais substituer silencieusement une carte ni publier automatiquement. |
| Réinitialisation | Effacer entièrement le formulaire et son brouillon à la demande. Préserver les filtres, tris et préférences distinctes. Fermer la confirmation ou subir un refus conserve la saisie. Aucune persistance d’une proposition d’échange. |

Au changement de compte, fermer les dialogues, invalider les réponses en vol et isoler le stockage. Tester A → B → A. Un brouillon invalide, un stockage inaccessible ou une restauration partielle ne doivent pas empêcher l’usage du marché. Signaler sobrement les éléments à corriger et empêcher la confirmation en l’état.

## 4. Contrats et synchronisation

Vérifier dans le dépôt les signatures de MarketHttp, AuctionRoutes, TradeRoutes, MarketCommands, AuctionService, TradeService, marketService.ts et marketStore.ts. Réutiliser les services, projections et mécanismes de revalidation existants. Préfixe serveur `/api/inazuma/market`. Respecter le préfixe déjà ajouté par le client HTTP.

| Requête POST | Corps et réponse à contrôler |
|---|---|
| `operations` | Objet vide. L’émission fournit operationId, serverTime, validMinutes, startLimitMinutes, minimumMinutes et endLimitMinutes. Le type TypeScript du 05 ne déclare qu’une partie de ces champs. |
| `auctions` | operationId, cards, startingPrice, reservePrice, durationMinutes, anonymous, autoReject, beginAt uniquement si programmé. |
| `trades` | operationId, cards, durationMinutes, anonymous, wishes, beginAt uniquement si programmé. |
| `trades/{id}/wishes` | operationId, version et wishes dont un tableau vide pour retirer tous les souhaits. |
| `auctions/{id}/cancel` et `trades/{id}/cancel` | operationId et version de l’annonce examinée. |

Envoyer les identifiants numériques, versions, prix et quantités de souhait sous forme de chaînes décimales positives. `durationMinutes` est un entier JSON. `cards` contient des identifiants d’exemplaires. Un souhait contient modelId, quantity et les booléens isFoil, isPrismatic, isFullArt, isUpgraded, isMaxed. Omettre les champs étrangers au type. Aucune identité d’acteur fournie par le client. Vérifier les corps réellement reçus sur Ktor.

**Données du formulaire.** Inspecter le contrat de collection privée, la configuration et le catalogue existants. Les modèles possédés ne suffisent pas à déterminer quel exemplaire publier. Utiliser les disponibilités réelles du propriétaire, le plafond `rules.lot` et la capacité Full Art de chaque modèle. Si une donnée indispensable manque, étendre au minimum une projection adaptée et ses tests. Séparer inventaire privé et catalogue public. Éviter les appels par carte, les requêtes à chaque frappe et les valeurs métier dupliquées. Décrire le nombre d’appels pour ouvrir puis restaurer le formulaire.

**Sécurité des envois.** Distinguer récupération des paramètres et publication. Une clé fraîche par intention confirmée. Bloquer les doubles clics dès le début de l’envoi, y compris pendant l’obtention de la clé. Figer l’identité du compte, la commande et son contenu. Après perte de réponse, autoriser une reprise explicite avec la même clé et le même corps tant qu’ils restent valides, y compris après rechargement si l’issue demeure inconnue. Après expiration ou doute, relire l’état et informer le joueur avant toute nouvelle intention. Aucun renvoi automatique d’un brouillon. Une modification réelle exige une nouvelle confirmation et une nouvelle clé.

**Succès.** La réponse des mutations est `{"ok":true}`. Ne pas exiger un identifiant ou une version en retour. Dès succès certain, supprimer le brouillon concerné et ouvrir « Mes annonces » sur une liste fraîche. Dans le 05, `setTab` sur une liste déjà chargée et la seule revalidation des identifiants connus ne garantissent pas l’insertion d’une annonce nouvelle. Forcer une lecture de la première page en respectant le tri, sans inventer de ligne ni supposer que la nouvelle annonce arrivera en tête. Si cette lecture échoue, permettre de relancer uniquement la lecture. Actualiser les disponibilités privées et signaler le renouvellement des autres listes en préservant leur position.

**Refus et concurrence.** Traiter séparément saisie erronée, indisponibilité, perte de droits, conflit de version, panne réseau et expiration. Recharger les données concernées, garder les entrées corrigeables, neutraliser une confirmation périmée. Ne jamais valider silencieusement une nouvelle version. Préserver les protections D1–D5 de la reprise, y compris lors d’un aller-retour entre comptes.

## 5. Après publication

Garder la présentation des fiches du 05. Remplacer « Lecture seule » là où une action est maintenant disponible. Afficher les commandes du vendeur selon les droits effectifs de la fiche. Conserver les contrôles du serveur à chaque action.

- **Modifier les souhaits.** Pour un échange programmé ou actif avec `canEditWishes`, ouvrir uniquement l’éditeur de souhaits. Ne jamais modifier les cartes, dates, durée, type ou anonymat. En cas de succès, relire la fiche, les souhaits et la version. Vérifier l’infobulle dans les listes. Ne pas écraser le brouillon de publication indépendant.
- **Annuler une annonce.** Exiger `canCancel` et une confirmation explicite. Indiquer brièvement la conséquence sur le délai de remise en vente. Une enchère est annulable avant atteinte de la réserve hors décision, y compris sans mise à prix égaux. Un échange est annulable même en décision. Tester un changement entre ouverture et confirmation. Distinguer cette action de la fermeture du dialogue de publication.
- **Après annulation.** Purger les copies de la fiche et de l’annonce, relire soldes, alertes et disponibilités utiles. Conserver l’ancre de la grille. Ne pas afficher un avis de perte d’accès imprévue pour une annulation volontaire confirmée. Vérifier les effets déjà portés par les moteurs, notamment la libération des ressources et le délai vendeur, sans dupliquer ces mutations dans le client.

## 6. Recette obligatoire

Associer chaque scénario à des tests identifiables, à son résultat et, quand utile, à la capture correspondante. Conserver les échecs intermédiaires. Ne pas confondre inspection statique, simulation, test HTTP intégré et navigateur relié au serveur.

| ID | Vérification discriminante |
|---|---|
| P01 | Entrée depuis le marché, deux choix puis affichage progressif. Changement de type dans les deux sens, aucune carte ni donnée incompatible dans la requête. |
| P02 | Un exemplaire libre, un seul indisponible, cinq dont un seul libre, modèle entièrement indisponible. Verrou, délai avec expiration et composition. |
| P03 | Enchère à une carte. Échange à 1 puis 16, doublons de modèle sur des ids distincts, tentative de 17e, retrait puis ajout. Rejet serveur d’un même id répété. |
| P04 | Prix vides, négatif, zéro, fraction, réserve inférieure, égalité avec les deux valeurs de refus automatique. Vérifier 9007199254740993, maximum signé et dépassement. |
| P05 | Échange sans souhait, modèle non possédé, Full Art autorisé ou masqué, combinaison des cosmétiques, quatre états UP/MAX puis clic actif qui efface les deux. |
| P06 | Éditer 3 exemplaires souhaités pour les fusionner avec 13 de critères identiques. Résultat 16. Refuser 17. Distinguer des critères différents, supprimer la dernière ligne. |
| P07 | À T pile, tester 29 et 30 minutes, 24:00 en immédiat, +12 h et durée maximale 12 h, +12 h 01 refusé. T avec secondes, cas de réduction automatique, minuit et paramètres serveur différents des défauts. |
| P08 | Fermeture de confirmation et retour au formulaire, horaires devenus passés, restauration après rechargement, carte devenue indisponible, remise à zéro. Aucune annonce ni immobilisation avant confirmation. |
| P09 | Préférence commune, brouillon et changement A → B → A avec réponse tardive. Contrôler dans le JSON d’un tiers et le DOM l’anonymat et la confidentialité de la réserve et du refus automatique. |
| P10 | Publier une enchère immédiate et un échange programmé. Vérifier le verrou, la visibilité chez un second compte avant le début, le refus de participation prématurée et l’absence de modification des compositions. |
| P11 | Simuler deux publications concurrentes du même exemplaire et un changement de disponibilité pendant la confirmation. Une seule réussite possible. Préserver la saisie refusée, les verrous légitimes et l’atomicité du lot. |
| P12 | Double clic, réponse perdue après validation, reprise à clé identique, corps modifié et clé expirée. Prouver l’unicité en base. Distinguer échec de publication et erreur de lecture après succès. |
| P13 | Ouvrir « Mes annonces » vide avant publication puis y revenir après succès. Contrôler aussi une liste paginée triée, l’effacement du seul brouillon concerné et la stabilité du marché public filtré. |
| P14 | Éditer puis vider les souhaits programmés et actifs. Refuser un tiers, une version dépassée et l’édition en décision. Relire le détail et l’infobulle. |
| P15 | Annulation abandonnée puis confirmée, enchère sans mise ou sous réserve, réserve atteinte pendant le dialogue, échange avec offres en cours et en décision. Contrôler les ressources, les délais de chaque partie et la purge. |
| P16 | Rejouer A04, N01–N15, D1–D5, pagination au-delà d’une fenêtre, tests existants du projet touchés, compilation Kotlin, contrôle TypeScript et build Vue. Vérifier Collection, Fusion, compositions et transfert après modification des sélecteurs partagés. |

Reprendre le banc Chrome → Ktor → PostgreSQL jetable de la reprise. Y exécuter au minimum les deux publications de P10 avec vérification par relecture et contrôle des effets en base. Couvrir les commandes vendeur en HTTP réel. Distinguer précisément la session synthétique et tout référentiel simulé. Une simulation complémentaire peut piloter les courses difficiles. Si un parcours intégré est bloqué, fournir la trace et les preuves partielles sans le déclarer réussi.

Inspecter le rendu réel sur bureau et à 375 px de large, y compris après défilement, au clavier et au tactile. Corriger les collisions, contrôles masqués, pertes de focus et débordements de prix ou de date. Garder les aperçus du 05 aérés.

## 7. Attendus en sortie

Placer les documents du lot sous `docs/marche/marche-lot-06/` et conserver les deux documents transverses à leur emplacement habituel. Les fournir aussi dans l’archive des sources pour permettre la revue en cinq pièces jointes.

| Fichier | Contenu |
|---|---|
| `marche-06-synthese.md` | Verdict proposé, périmètre, décisions, écarts, points non vérifiés et suite. |
| `marche-06-recette.md` | Référence, commandes, versions, correspondance P01–P16 avec tests et captures, contrats observés, intégration et simulations, mesures, incidents et nettoyage. |
| `marche-06-tests.csv` | Une ligne par test et passage, catégorie, suite, nom, durée avec unité et statut. Identifier le dernier passage complet par `verified`, conserver les échecs antérieurs et les ignorés. |
| `marche-suivi.md` | 05 validé, journal conservé, état réel du 06 et prochaine action. |
| `marche-architecture.md` | Contrats effectivement livrés, configuration, projections privées, relecture après commande, état client, gestion du rejeu et raccordements aux prochains lots. |
| `marche-06-sources.zip` | Chemins relatifs du projet, inventaire, sources complètes touchées, références nécessaires à la revue, tests, données synthétiques, configuration expurgée, traces et diff depuis l’état initial incluant les non-suivis et suppressions. Inclure les deux documents transverses actualisés. |
| `marche-06-visuels.zip` | PNG réels et index avec scénario, dimensions, état, nature des services. Montrer les deux choix, sélection avec motifs, enchère et prix, échange de 16 cartes, éditeur avec double badge, programmation et confirmation, retour dans Mes annonces, modification et annulation. Inclure bureau et mobile. |

Contrôler le contenu et l’intégrité des deux archives. Exclure secrets, jetons, données réelles, caches, dépendances, bases locales et builds. Arrêter les services lancés pour la recette et consigner toute limite de nettoyage. Indiquer « À relire » si les preuves sont complètes ou « Partiel » avec le motif et la reprise précise. S’arrêter à la restitution du lot 06.
