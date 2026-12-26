# Recette locale du lot 06 · 26 décembre 2026

## Référence et isolation

Départ sur 6423c04a7cc0d17e96aa92a1c2e6270954484f00. Inventaire Git avec tous les non-suivis dans preuves/inventaire-initial.txt. Copie avant modification de frontend/src, frontend/tests, backend-root/inazuma-tcg/src et docs/marche hors archives dans %TEMP%/lot06x/before. Le diff compare les fichiers texte de départ, ajouts hors Git compris, sans les archives générées. Pas de suppression. Les migrations, le diagnostic 05, les anciennes archives et le dist du projet restent en place.

PostgreSQL 17.12 local, initdb neuf UTF8 locale C avec confiance locale et utilisateur postgres, écoute 127.0.0.1:55906 uniquement. Avant la création des rôles synthétiques, Verify.java a contrôlé par JDBC le chemin %TEMP%/lot06x/db, le nom inazuma_market_disposable et l’adresse. Seules postgres, template0 et template1 existaient. MarketPostgresTest et LineupPostgresTest contrôlent la cible de test. Utilisation des schémas et fixtures locaux. Aucune connexion Supabase ou Auth distante.

JDK 21.0.6, Gradle 8.14.9 offline, Node 24.22.1, Vite 6.4.1 et Chrome local via playwright-core en cache. Variables INAZUMA_TEST_PG_PORT=55906, MARKET_BROWSER_FRONTEND vers frontend, MARKET_VISUALS_DIR vers le répertoire temporaire shots, NODE_PATH vers les modules locaux de fusiontools, PLAYWRIGHT_CORE_PATH vers playwright-core. Le préchargement local.cjs limite la résolution du navigateur Fusion.

```powershell
# racine
node --test frontend/tests/*.test.mjs
# backend-root
.\gradlew.bat --offline :inazuma-tcg:test --rerun :site-backend:compileKotlin
.\gradlew.bat --offline :inazuma-tcg:test --tests "*MarketNavigationTest.localBrowser" --rerun
# frontend
node tests/market.browser.mjs
node --require "$env:TEMP/reprise05/local.cjs" tests/fusion.browser.mjs
npm.cmd run build -- --outDir "$env:TEMP/lot06x/buildtry6"
```

La commande ciblée et le build dans des répertoires distincts accompagnent try1 à try6. Le build lance vue-tsc -b puis vite build. La référence ref avant modification comprend 92 succès JVM dont localBrowser, 28 succès Node puis les deux parcours simulés. Le passage complet1 inclut le nouveau p11ConcurrentPublication, soit 93 JVM et 31 Node puis deux parcours simulés. Les lignes JVM proviennent des XML, celles de Node du rapport de test, les durées des deux parcours autonomes de l’intervalle entre création et dernière écriture de leurs journaux. Les temps de build sont à part dans preuves. Le navigateur intégré ne compte jamais une deuxième fois.

## Écarts et corrections

- try1 a échoué sur un libellé de réserve ambigu dans le test. Le sélecteur exact distingue maintenant le prix de la case.
- try2 a tenté de choisir la carte déjà proposée en enchère, verrouillée après publication. try3 a visé une ligne déplacée par le tri des donneurs. Ciblage par état et ordre stable pour la publication, tri des autres écrans conservé.
- try4 a réussi fonctionnellement. L’inspection à 375 px a montré les textes des badges hors de leurs cercles et une carte « Erreur données ». Mise à l’échelle des badges et correction du rattachement du modèle synthétique à un joueur et une rareté du référentiel simulé. Pied de sélection dégagé du défilement. try5 a vérifié le rendu et la restauration après sortie de l’onglet. try6 a ajouté les vérifications de composition, de version, de tiers et d’annulation dans Chrome.
- La course N03 a réussi à la référence et dans complet1. Aucun nouvel élément sur la cause de l’ancien échec isolé. Ne pas effacer le constat de la reprise précédente.

## Preuves et limites

Le banc intégré utilise l’application Vue, la projection privée, les routes Ktor Netty authentifiées et le cluster jetable. Le jeton synthétique passe par l’entrée standard. Playwright relaie les appels marché, y compris méthode et corps, en HTTP sur loopback. La session, les référentiels hors marché et les images de démonstration sont contrôlés localement. Le transport de session habituel n’est pas couvert. Les traces P06 proviennent du relais après réponse HTTP, clé retirée, avec vérification du corps par les décodeurs Ktor et contrôle SQL des effets. Aucune capture de trafic brut. Les captures P-*.png indexées proviennent du parcours intégré.

| Cas | Niveau, contrôle et résultat |
|---|---|
| P01 | Chrome intégré et simulé. P-choix, paramètres progressifs, changement de type, contenu des deux POST sans champ étranger. |
| P02 | Simulé pour le modèle unique libre, unique verrouillé et cinq dont un seul libre. Intégré pour le verrou, le délai et la composition. P-motifs. Expiration en direct dans la liste non chronométrée. |
| P03 | Intégré, 1 puis 16, dix-septième ajout bloqué, retrait et retour à 16, P-lot. TradeTest.t01 refuse le doublon et le lot excessif. |
| P04 | publication.test.mjs et AuctionTest.e01/e03, saisie vide, prix invalides et bornes. P-prix et POST réel à 9007199254740993 et 9223372036854775807. Égalité avec les deux positions de la case non rejouée intégralement dans Chrome. |
| P05 | Chrome intégré, échange sans souhait et contrôle de l’éditeur sur modèle non possédé, UP, double, effacement et MAX seul. P-badges. TradeTest.t02 pour les quatre combinaisons. Pas de vérification visuelle exhaustive des trois cosmétiques cumulés. |
| P06 | Node P05 P06, édition 3 + 13, refus de 17 et distinction des cinq critères. Suppression du dernier souhait en HTTP intégré. |
| P07 | Node P07, e01, t01, bornes et secondes autour de minuit, durée 24:00 et paramètres alternatifs. P-programme, P-confirmation-3. Changement d’heure saisonnier et réduction automatique non rejoués dans le navigateur. |
| P08 | Fermeture, retour par changement d’onglet, remise à zéro et carte devenue indisponible. P-confirmation-2. Pas de rechargement complet du document ni de contrôle SQL avant chaque étape intermédiaire. |
| P09 | Préférence commune dans Chrome intégré. JSON d’un tiers sans nom, réserve ni refus automatique renseignés. A → B → A simulé et protections D5. Pas de réponse de mutation volontairement retardée sur cet aller-retour. |
| P10 | localBrowser, enchère immédiate, échange programmé et échange immédiat supplémentaire. Vérifications SQL de deux annonces restantes, 17 cartes verrouillées et composition intacte. Lecture SCHEDULED par un tiers. t01 refuse l’offre prématurée. |
| P11 | p11ConcurrentPublication, deux transactions sur le même lot, une réussite, contrôle du lot rejeté sans verrou partiel. Refus simulé pendant la confirmation, saisie conservée. |
| P12 | Double clic et perte simulée après POST réellement validé. Retour au formulaire, reprise explicite, identité du corps vérifiée et unicité SQL. e13 pour commande modifiée et expiration. Erreur de lecture après succès simulée séparément. |
| P13 | MY_ADS déjà en mémoire, P-annonces-2/3/4. Premier tri conservé sans insertion artificielle. N07 et continuationAcrossWindows pour les listes. Pas de parcours unique réunissant publication, grille personnelle paginée triée et ancre publique filtrée. |
| P14 | P-edition, suppression réelle par wishes vide version 1, relecture, HTTP 403 et 409. t02 couvre les deux phases et t10 la décision. Infobulle après modification non vérifiée visuellement. |
| P15 | P-annulation, abandon puis confirmation sur une autre annonce, purge Chrome. Deux annulations HTTP supplémentaires et contrôle SQL de libération. e08/e09, t07/t10 pour les courses, délais et décisions. Pas de changement de réserve provoqué pendant le dialogue Chrome. |
| P16 | A04, N01–N15, D1–D5 avec marketSync.test.mjs, pagination multi-fenêtres, suites JVM, Node, Chrome marché et Fusion/Collection. Compositions et transfert couverts par tests existants, sans nouveau parcours visuel de ces deux écrans. |

## Mesures

Deux appels au montage du formulaire sur catalogue chargé, inventory en une requête groupée et operations pour les paramètres. Aucun appel de sélection ou de frappe. Une autre émission de clé par confirmation, un POST de commande et une relecture de première page après succès avec actualisation du catalogue, du solde et des alertes. Aucun identifiant d’annonce dans l’accusé. L’inventaire est relu à la prochaine ouverture. Les opérations du vendeur transmettent la version examinée. Les tests de performance N14 et les six courses N03 sont consignés dans les extraits de navigation. Les 18 prises du simulateur historique sont distinctes des 14 PNG intégrés retenus.

## Dernier passage et arrêt

Le passage verified a donné 93 JVM, 31 Node et deux parcours autonomes réussis. Aucun test ignoré. localBrowser est inclus dans les 93. Six courses N03 réussies avec fav_ok et cancel_ok. Compilation Kotlin réussie. Le build try6 du même état produit a réussi avec contrôle TypeScript et Vite en 7,34 secondes pour la phase Vite. Les traces try1 à try3 correspondent aux échecs du navigateur intégré, sans échec de compilation.

Le cluster a été contrôlé de nouveau après les tests. Il restait postgres, template1 et template0. Arrêt confirmé par pg_ctl et le journal à 15 h 50. Pas d’écoute sur les ports 55906, 5488 et 5491 après les parcours. Le cluster arrêté et les copies de travail restent sous %TEMP%/lot06x hors dépôt. Aucun commit ni déploiement.
