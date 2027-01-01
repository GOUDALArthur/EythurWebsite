# Reprise 12B • recette locale

## Lecture des résultats

Chaque ligne du CSV renvoie à un fichier de l’archive. Les passages ci-dessous sont indépendants. Les tests de stock, les cinq cas et les relances figurent aussi dans des campagnes plus larges. On ne les additionne pas. Le vérificateur compte les feuilles TAP et compare les enregistrements aux XML. Les traces expurgent les noms de machine et les chemins personnels. Certaines sorties Windows comportent des accents dégradés.

| Passage | Réussis / exécutés | Preuve et portée |
|---|---:|---|
| avant | 6 / 14 | Premier test avant correction. Le faux transport traitait mal la tentative sans session. |
| temoin18 | 6 / 18 | Même test final sur la copie reçue. Le transport sait journaliser un appel anonyme. |
| intermediaire puis renforce | 14 / 14 puis 18 / 18 | Sessions simulées, deux versions successives. |
| essai-vues | 6 / 10 | Quatre erreurs du harnais, dépendance pendingStock manquante. |
| node-generale | 102 / 102 | Première campagne du banc. |
| node-final | 116 / 116 | Node 24.22.1, 18 fichiers, dont 18 tests de session et 10 de vues. |
| stock | 19 / 19 | TechniqueStockTest, passage ciblé. |
| generale | 140 / 145 | Première campagne JVM avec les cinq échecs. |
| isole-base | 0 / 5 | Client reçu, base et processus de test neufs par méthode. |
| isole-work | 1 / 5 | Version intermédiaire. P06 passe. Le temps réel rencontre la régression de doublure expliquée ci-dessous. |
| historique | 9 / 9 | Méthodes exclues exécutées à part sur leurs fixtures propres. |
| final-impact | 50 / 54 | Six classes incluant stock et profil, avant la synchronisation tactile. |
| sonde | 1 / 2 | D01 avec scrollend, temps réel instrumenté. |
| final5 | 2 / 5 | Les cinq méthodes sur les sources finales sans instrumentation du DOM. |
| all | 141 / 145 | Dernière campagne complète, deux modules Kotlin et filtre 12B. |
| stock-final | 19 / 19 | Relance ciblée après correction de la fixture B03. |
| session puis session-finale | 4 / 4 puis 4 / 4 | Deux clusters distincts. Voir le document sessions pour la portée de chaque parcours. |

Les cinq témoins sont filtrés séparément par Gradle dans le banc 11B. Chaque méthode ouvre une base market_test dédiée et la supprime en fin de scénario. Les variantes partagent le cluster contrôlé et le serveur compilé avec le contrôle d’ouverture. La comparaison porte sur les clients et les tests, sans requête d’ouverture dans ces cinq parcours. Le routeur est adapté de façon identique sur les copies pour neutraliser PCM. Les fichiers de diagnostic ajoutent des mesures, sans enlever les assertions. Les XML isole-base et isole-work contiennent les sorties intégrées aux messages de défaillance ou à system-out. Les fichiers du dossier final5 sont les contrôles directs.

## Cinq échecs initiaux

### MarketLot10cTest.c1AndC2SearchSortThreePagesAndStableReturn

Sur les deux clients, C1 DOM montre le focus sur market-model-search, la valeur « Modele Cache 16e » et le texte du listbox « Aucun modèle trouvé dans le catalogue ». La liste se rouvre. Le test utilise la visibilité du premier bouton comme indicateur de réouverture et signale C1_SEARCH_REOPEN_DEFECT. Le modèle 104 de MarketLot10cTest.kt est indisponible. MarketFilterBar.vue recherche dans availableModels, filtré par isAvailable dans marketStore.ts. L’exigence suivante est de retrouver uniquement l’annonce 4 via sa seizième carte. Un simple contrôle de présence de la liste masquerait l’absence du modèle. Échec antérieur conservé. Arbitrer la recherche des modèles indisponibles présents dans les lots existants et distinguer l’ouverture de la liste de la présence du résultat.

### MarketNavigationTest.localBrowser

Après validation du premier souhait, le DOM NAV du second dialogue contient Gardien Legendaire, Tornade de Feu et Modele Absent. Le modèle 104 « Modele Sans Rarete » est absent. La fixture de MarketNavigationTest le marque is_available=false et can_be_full_art=false avec une rareté nulle. MarketWishEditor.vue utilise le même filtre availableModels. L’attente du bouton est donc bloquée avant la vérification Full Art. Échec antérieur conservé. Établir la règle de disponibilité des souhaits avant de modifier la fixture ou le catalogue.

### MarketRealtimeTest.lot09RealtimeDualInstanceBrowser

Les traces LAYOUT et GRID de base1, sonde et final-impact montrent les mêmes 54 identifiants dans le même ordre, AUCTION et TIME_ASC. La carte 40 reste à 287 px du haut de la fenêtre. Sa coordonnée dans le document passe de 3791 à 3853, le haut absolu de la grille de 597 à 659 et scrollY de 3504 à 3566. La hauteur de la grille reste 4944. Le bandeau market-pending-refresh de 46 px avec la marge mb-4 de 16 px explique les 62 px. Le contrat Y04 demande de préserver ancre, tri et défilement. L’ancre visuelle, le filtre et les résultats sont préservés à cette étape, la coordonnée absolue échoue. La comparaison intervient pendant la mise à jour, avant la fin du scénario. Ne pas en déduire une validation du retour complet. Conserver l’assertion et traiter séparément la place réservée au bandeau.

### MarketLot10dTest.d01TouchScrollZoomComparisonAndSettlement

Dans base3 et work3, le centre visible de l’annonce 2 est atteint à 375 px de largeur. touchstart puis touchend ciblent 2 sans click. La sonde D01 BEFORE montre une inertie encore active à y=683, puis scrollend à y=725. Le premier toucher pouvait interrompre le déplacement. Après synchronisation, les trois événements ciblent 2 à y=725 et 10D_COMPLEMENT_OK est atteint. Le test attend désormais la fin du défilement avant de remesurer le point et après une éventuelle nouvelle glissade. Aucun clic DOM artificiel, délai majoré ou seuil réduit. Le passage final5 valide le parcours complet.

### UserProfileInitializationTest.p06BrowserDirectRoutesLateAuthReloadReconnectErrorAndSwitch

Dans base4, P06 DOM sur /inazuma/market donne zéro bouton d’accueil sous header et un bouton de retour en dehors. Le sélecteur était périmé. Le retour depuis la boutique utilisait aussi le premier bouton sans garantie de destination. Les deux recherches visent maintenant le bouton étiqueté accueil et la boutique expose ce libellé. Dans isole-work, final-impact et final5, la navigation, le rechargement, la reconnexion, le 503 et la bascule avec réponse tardive passent. Le fichier preuves/isoles/profile-init-browser-proof.json détaille les initialisations. La panne initiale précédait les assertions de changement de compte.

## Builds et simulations

La compilation isolée :inazuma-tcg:compileKotlin hors ligne passe. Le routeur reçu importe encore @/modules/pcm/routes.ts alors que le module est supprimé dans l’index. Sur deux copies propres, npm run build s’arrête avec TS2307 et vite build avec ENOENT. Les deux passent sur copies sans les deux lignes pcmRoutes. Aucun fichier PCM restauré ni modification du routeur livré. Les résultats build-generale sont également obtenus avec ce contournement local. Les anciennes erreurs axios du ZIP précédent ne décrivent pas cet arbre.

| Passage Edge simulé | Réussis / exécutés | Observation |
|---|---:|---|
| sim-brut | 0 / 4 | Échec de scan PCM et erreur Vue Router __vrv_devtools. Le message Vite seul ne suffit pas à attribuer la cause. |
| sim-sansPCM | 2 / 4 | Marché et enchères passent. Le chemin d’image des deux autres commence par undefined en l’absence de VITE_BACKEND_URL. |
| sim-generale | 4 / 4 | Variables locales du banc, avant renforcement A → B → A. |
| sim-regression | 0 / 4 | L’import temporaire accountScope est absent des doublures API, également dans work1. |
| sim-final | 4 / 4 | Capture déplacée dans stockIntent via le magasin, sans nouvel export obligatoire. Ports 5591, 5593, 5595 et 5597 sur boucle locale. |

## Écart B03 détecté dans all

B03_concurrentFirstCreditAndBoosterReceipt réussissait dans stock, generale et final-impact. Il échoue dans all à la ligne 150 avec O = H = 4 au lieu de 6. Les deux reçus ont été créés. Le test part de 2 et attend deux crédits de 2. core.sql donne initialement zéro technique aux boosters 1 et 2. La préparation ne donnait deux techniques qu’au rang 1. BoosterService peut sélectionner le rang 2 avant de lire techniqueNumber. Cela permet un crédit nul malgré le succès de l’ouverture. Le XML ne précise pas laquelle des deux ouvertures a évolué.

La correction limite le changement aux données temporaires de B03 et au générateur injecté dans la seconde ouverture. Les deux rangs accordent 2 techniques, la seconde ouverture force une évolution et le test vérifie les deux cartes techniques sur chacun des deux reçus. Les assertions sur la concurrence, le rejeu, la cible divergente, les deux reçus et le stock final de 6 restent en place. Le comportement aléatoire du produit est intact. Le passage stock-final reprend toute la classe sur un cluster neuf. La campagne all garde son résultat initial après cette correction de test.

## Exclusions historiques

Le filtre 12B du banc écarte les neuf méthodes suivantes. Elles couvrent l’installation initiale du marché, ses invariants et ses gardes de retour arrière. Elles ne constituent pas une recette de désinstallation avec les dépendances techniques 12B. Le filtre est celui du banc, sans présumer que chaque méthode échouerait. Chaque méthode a été exécutée dans sa propre tâche legacy sur une base 11B neuve, avec la préparation de MarketPostgresTest et le schéma demandé par le test. Les neuf XML de preuves/historique attestent chacun un test sans échec ni exclusion.

| XML | Classe et méthode |
|---|---|
| legacy0 | MarketCoreTest.acquisitionGuard |
| legacy1 | MarketPostgresTest.installationsAndCleanRollback |
| legacy2 | MarketPostgresTest.balancesAndRollbackGuard |
| legacy3 | MarketPostgresTest.ownersAndPlacements |
| legacy4 | MarketPostgresTest.specializationAndDates |
| legacy5 | MarketPostgresTest.setsAndCleanup |
| legacy6 | MarketPostgresTest.concurrentBackfill |
| legacy7 | MarketPostgresTest.privateObjectsAndIndependentRollbackGuards |
| legacy8 | MarketPostgresTest.atomicFailures |

## Relecture

Depuis une extraction neuve, exécuter python -B verifier.py avec Git disponible. Le script contrôle l’inventaire SHA-256, les chemins CSV, les feuilles TAP et les cas XML, les totaux, puis applique le patch sur les originaux hors dépôt et compare chaque fichier. Pour les sources, superposer contexte et final à une copie de travail. Les scripts de banc annexés documentent les passages locaux dans leur arborescence temporaire et nécessitent leurs dépendances locales. Aucun binaire, cache Gradle, fichier de session, base ou secret n’est livré.
