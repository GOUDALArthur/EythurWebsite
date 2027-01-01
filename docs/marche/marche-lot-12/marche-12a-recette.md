# 12A · Recette préparatoire

Scénarios sur papier, aucun test exécuté. Les lots ci-dessous restent fermés. Pour la future recette locale, horloge contrôlée, deux connexions indépendantes synchronisées avant verrou, inversion du gagnant pour chaque course. Comparer avant/après les deux comptes, versions, lignes de lot, tranches, imputations, soldes, progression, preuves, avis et signaux. À chaque commit vérifier les invariants du MCD. Sur erreur métier, aucune mutation partielle. Les transitions d’échéance indépendantes restent acquises.

## 12B · Copie locale, inventaire et apprentissage

Appuis futurs dans B/src/test/kotlin/inazuma/service : MarketPostgresTest.kt, MarketCoreTest.kt, TechniqueTransferTest.kt. Reproduire les contraintes de référence séparément de core.sql. Les scénarios de récompense spécifient le calcul et la transaction cible, sans ouvrir de parcours de versement.

| N° | Manipulation | Résultat attendu |
|---|---|---|
| B01 | Comparer fixture simple et copie contrainte. Tester doublon de clé, modèle absent, valeurs négatives, H > O et 32 768 | Documenter ce que laisse passer la fixture. La copie de référence rejette doublon, orphelin, H > O et dépassement smallint. Après extension, rejeter aussi négatifs, B + R > H et H + C > O. |
| B02 | O=5, H=3 sur trois paires, respectivement deux apprentissages prouvés, baisse administrative exhaustive de deux, historique incomplet | C vaut 2, 0, indéterminé respectivement. Un reçu dupliqué compte une fois. Bloquer la reprise non résolue. Rejouer la reprise puis restaurer le témoin sans écart joueur, stock ou date. |
| B03 | Deux premiers crédits concurrents +2 et +3 sur même paire, puis renvoi du premier identifiant | Une ligne O=H=5, B=C=0, première date stable. Deux exemplaires du même tirage comptent deux fois, le rejeu zéro fois. |
| B04 | O=32 767, H=1 puis +1. Répéter après élargissement et à Int.MAX_VALUE | Avant, refus intégral. Après, O=32 768 et H=2. À capacité finale, aucun débit de contrepartie ni perte de carte. Vérifier cumul même si H faible. |
| B05 | Deux modèles 71 et 72 de technique 9. Apprendre avec 72 puis rejouer. Essayer joueur verrouillé, incompatible, niveau maximal et tokens insuffisants | Seul 72 perd une unité, C72 +1, une progression de 9 et une dépense. Échecs sans effet. Transfert de maîtrise et setMastery laissent les deux C intacts. |
| B06 | Debug relatif puis absolu avec B=2, R=1, H=4 | Cible 2 refusée, 3 admise sans changer O ni C, retour à 5 ajoute 2 à O. Retrait sous délai ajuste la tranche correspondante. |
| B07 | Consulter, réclamer A puis B avec apprentissage intermédiaire | Voir déroulé chiffré. La consultation ne lie rien. |
| B08 | Obtenir une unité, céder immédiatement en réponse à une annonce, puis réclamer une collection exigeant une unité | O=1, H=B=C=0, découverte conservée, complément 1 impossible. Le retour ultérieur augmente O sans valider automatiquement la récompense. |
| B09 | Exigences du même modèle 1+2, C=1, B=1, une libre sous délai et une réservée. Autre modèle reçu uniquement en gain | Complément 1 pris sur la libre, échéance retirée pour elle seule. Réservation intacte. Aucune liaison sur le gain. Si complément supérieur à la confirmation, aucune attribution avant nouvel accord. |
| B10 | Réclamer simultanément A=3 et B=5 sur H=5, puis répéter les demandes | Ordre A/B → 3 puis 2 liées, ordre B/A → 5 puis 0. Une attribution par collection, aucun second gain même avec clé renouvelée. |
| B11 | Une seule libre, lier et réserver en concurrence | Liaison gagnante → engagement impossible. Réservation gagnante → complément impossible, aucune récompense. H reste 1, B + R vaut 1. |
| B12 | Deux modèles requis, second insuffisant, puis erreur injectée après liaison et suppression d’une offre avant versement | Dans les deux cas, aucun lié supplémentaire, tranches et offre initiales, aucun gain ou reçu. Après correction, un succès puis rejeu sans effet. |

### B07 · Simulation détaillée

Même compte, même modèle, sans réservation ni délai. A exige trois, B cinq. La dernière colonne mesure la capacité de cession.

| Étape | O | H | Lié | Consommé | Progression | Libre |
|---|---:|---:|---:|---:|---:|---:|
| Acquisition puis consultation | 5 | 5 | 0 | 0 | 0 | 5 |
| A, complément 3 | 5 | 5 | 3 | 0 | 3 | 2 |
| Apprendre une liée en priorité | 5 | 4 | 2 | 1 | 3 | 2 |
| B, complément 5 − 1 − 2 = 2 | 5 | 4 | 4 | 1 | 5 | 0 |
| Nouveau doublon hors marché | 6 | 5 | 4 | 1 | 5 | 1 |
| Céder le doublon | 6 | 4 | 4 | 1 | 5 | 0 |

## 12C · Marché et flux

Étendre AuctionTest.kt, TradeTest.kt, MarketWishTest.kt, MarketRealtimeTest.kt et MarketRestartRecoveryTest.kt. Rejouer B08, B09, B11 et B12 avec de vrais engagements locaux quand le support correspondant existe.

| N° | Manipulation | Résultat attendu |
|---|---|---|
| C01 | Enchère technique ×1, ×2, joueur + technique, vide. Échange et proposition avec 2 joueurs + 7 + 7 du même modèle puis +1 | Seule la première enchère passe. Les deux lots à 16 passent avec une ligne ×14. À 17, refus intégral. Refaire en tout technique 16/17, zéro, fraction, négatif, dépassement et id joueur répété. |
| C02 | 15 souhaits joueur et un technique ×14 puis +20 identique, puis 17e modèle. Joueur et technique n°8. Varier foil et maxed | ×34 sur une place, total 16 clés admis, 17 refusé. Deux familles n°8 distinctes. Chaque variante joueur distincte occupe une place. Conserver MarketWishTest.distinctWishesIgnoreQuantity, vérifier Long.MAX_VALUE puis +1 refusé. |
| C03 | Annonce 71×2, offre 71×1 puis 72×1 de même technique. Souhait 71, offre sans le souhait | Premier lot refusé, second admis indépendamment du souhait. Acceptation tout technique sans lignes joueur, O/H et dates corrects des deux côtés, aucun gold ni auction_sale. |
| C04 | Refuser joueurs 4 et 7 avec 71×3. Recréer ou éditer avec ordre inverse, 71×1+2 et anonymat changé | previously_rejected dans les deux cas. ×2 ou remplacement réel d’un exemplaire admis si disponible. Répéter sans joueurs et vérifier indépendance entre auteurs et annonces. |
| C05 | Programmer un lot de deux, attendre activation puis annuler. Refaire avec annulation avant début | R=2 dès publication, H stable, aucun double engagement au démarrage. À clôture R=0, deux unités différées 72 h depuis la clôture effective. |
| C06 | H=5 dont 2 annoncées et 1 validée. Créer sur annonces distinctes deux PENDING ×2 et une ×1, apprendre une libre | Les trois coexistent avant apprentissage. Ensuite H=4, R=3, F=1. Les deux ×2 disparaissent en entier y compris leurs joueurs, ×1 reste. Un crédit ultérieur ne restaure rien. Répéter avec liaison diminuant F et avec consommation liée laissant F stable. |
| C07 | Dernière unité en PENDING, apprentissage contre validation puis contre acceptation directe | Si apprentissage gagne, offre impossible supprimée, aucun transfert. Sinon aucun token dépensé, unité réservée ou cédée une seule fois. Deux validations concurrentes sur une unité donnent au plus un engagement. |
| C08 | H=R=3 après validation, accepter, puis rejouer. Comparer avec acceptation directe sur H=3, R=0 | Même résultat H=0 chez l’offrant, bénéficiaire +3 une seule fois, validations perdantes libérées, aucun double débit. Même clé modifiée refusée, version périmée sans effet. |
| C09 | Cinq anciennes puis achat de deux à T, valider trois en réponse. Retirer à T+1 h ou T+73 h | P passe de 5 à 4 en validation, revient à 5 ou 7 respectivement. Refus identique pour les délais. Si acceptée à T+1 h, quatre anciennes restent et le nouveau bénéficiaire attend jusqu’à T+73 h pour publier les trois. |
| C10 | Deux unités à échéance T+10 h et trois à T+20 h. Valider une puis apprendre une libre | Les deux opérations utilisent la tranche tardive. À T+10 h pile, deux publiables. À T+20 h, trois publiables, une toujours réservée. Libération → quatre. |
| C11 | Fin active sans offre, avec PENDING seule, avec offre retirée sans autre ligne, puis une ou plusieurs validées | Aucun délai vendeur si aucune ligne restante, délai si refus conservé. Une validée gagne automatiquement. Plusieurs ouvrent une décision privée. Tester au terme zéro, une ou plusieurs restantes selon la matrice, dernier retrait clôturant immédiatement si zéro. |
| C12 | Enchère technique sans mise, sous réserve avec et sans autoReject, décision acceptée, refusée ou silencieuse, réserve atteinte et prolongation | Gold bloqué puis libéré ou réglé comme en joueur. Uniquement en vente, une ligne technique anonyme au prix final, quantité 1. Invendu → délai vendeur. Balayage tardif et redémarrage sans double règlement. |
| C13 | Deux lots mixtes en ordre inverse, crédit concurrent de booster, erreur sur dernier crédit puis réessai | Aucun verrou inversé persistant, crédit indépendant conservé. Échec sans transfert joueur, variation de gold, historique, notification ou perte d’imputation. Réessai transitoire borné, un seul commit métier. |
| C14 | Couper SSE pendant validation, purge et clôture. Reconnecter, provoquer resync, doublon puis événement ancien | Stocks, avis, favoris, listes et alertes convergent par relecture, accès privé perdu effectivement fermé. Aucun avis doublé ou compteur tiers dans les événements. |

## 12D · Interface et parcours complets

Appuis futurs : frontend/tests/market.test.mjs, marketMutation.test.mjs et marketSync.test.mjs, MarketNavigationTest.kt et MarketContinuousJourneysTest.kt. Captures bureau et mobile avec deux comptes locaux et contrôle du point de vue tiers.

| N° | Parcours | Résultat attendu |
|---|---|---|
| D01 | Chercher par famille, nom, édition. Paginer et changer de filtre avec annonce mixte et annonce exclusivement technique | Lot mixte dans chaque famille, une seule occurrence par résultat, pagination renouvelée. Détail et favori fonctionnent sans joueur. |
| D02 | Alterner sélecteurs, éditer quantités, comparer et confirmer | Sélection conservée, contrôles bornés selon action, compteur d’unités distinct des souhaits. Vignette ×14 visible et deux unités cachées → +2. Aucun badge joueur sur technique. |
| D03 | Tout réserver, consulter collection et apprentissage. Dans un second cas, consommer une unité liée | Découverte permanente, zéro consommable si tout réservé. Avec une liée non réservée, apprentissage possible, progression constante et quantités rafraîchies. |
| D04 | Refaire C14 sur deux sessions, franchir une échéance sans nouvelle mutation, vérifier les avis historiques | Disponibilité rafraîchie, aucune donnée privée adverse, anciens avis joueur et nouveaux lots lisibles, acquittement unique. |
| D05 | Rejouer parcours 11B joueur seul puis mixte, même joueur déjà possédé par le destinataire dans son historique | Conserver interdiction de retour de l’exemplaire, verrous, compositions, favoris, maîtrise, dates, anonymat, enchères, décisions et délais. Un échec joueur annule aussi le volet technique. |

## Revue avant suite

Seul arbitrage conditionnel identifié : règle de reprise des consommations dont le total resterait indémontrable après rapprochement. D’ici là, conserver les cas en attente. L’ordre de prélèvement proposé suit le cadrage. La protection des collections et le décompte des souhaits sont acquis. Aucun scénario de versement ne vaut autorisation de développer cette fonctionnalité.
