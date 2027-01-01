# Marché des transferts · Avis de mise en production après le 10D

**Décision du 28 décembre 2026 — Préparation de la préproduction recommandée. Mise en production ajournée.**

La campagne locale permet de poursuivre. Je retiens une recette locale avec réserves. Les résultats disponibles ne portent ni sur une version redéployée depuis un état indépendant et reproductible ni sur l’environnement Supabase cible. Aucun accès distant ou déploiement effectué dans cette revue.

## 1. Contrôles effectués

- Les deux contrôleurs d’origine renvoient 1, ce qui signale des statuts encore ouverts. Les 220 références initiales conservent leurs six champs de référence. La matrice déclare 209 références démontrées et 11 partielles, avec 28 sous-lignes supplémentaires. Les colonnes de preuve et leurs chemins sont exploitables. Le contrôle automatique ne certifie pas le fond de chaque assertion.
- Les deux ZIP passent le contrôle d’intégrité. Les quatre documents livrés séparément sont identiques aux copies de l’archive des sources. Le suivi et l’architecture sont présents. Les 84 captures indexées ont les dimensions annoncées. Le hachage du diff correspond après normalisation des fins de ligne en LF.
- Les 237 résultats de toutes les tentatives comprennent 229 cas XML et huit autres contrôles. Le dernier passage compte 121 JVM, 78 Node, 13 diagnostics réussis, cinq simulations et trois compilations ou builds, soit 220 succès et un ancien diagnostic ignoré. Les intégrations navigateur incluses dans les JVM sont comptées une fois. Les suites applicatives n’ont pas été réexécutées lors de cette revue.
- Les pièces d01-complement-proof.json, MarketLot10dTest.kt et lot10dComplement.browser.mjs confirment deux glissements CDP jusqu’à la 16ᵉ carte, un tap aux coordonnées, l’absence de mutation pendant la consultation et l’abandon, puis l’acceptation HTTP 200 de l’offre 1 de l’annonce 2. Les deux lots de 16 changent de propriétaire, les 32 verrous sont levés, le tiers conserve son état. Les captures D04 avant et après confirment la suppression du zoom tactile gênant. D07 montre les commandes accessibles. L’émulation ne vaut pas essai sur appareil physique.
- La trace d02-nontrivial-return-proof.json documente le retour sur 56 annonces avec Échanges, Foil et TIME_DESC. L’ancre varie d’un pixel au retour depuis l’accueil. Le focus revient sur le document dans ce cas.

## 2. Conditions de mise en production

| Priorité | Vérification | Critère de levée et pièce attendue |
|---|---|---|
| Bloquante | Version déployable | Dans meta/status-final.txt, 17 fichiers sous les sources applicatives sont non suivis, dont MarketRealtime.kt, MarketRealtimeRoutes.kt et apiStream.ts. Des fichiers suivis sont également modifiés. Le HEAD cd406939319b1caf1dea9b3960ffd2f46c666ae0 seul ne représente pas le produit testé. Identifier une révision complète ou un artefact immuable équivalent, reconstruire depuis une copie propre, conserver les empreintes des livrables et les résultats des tests associés. Le dist préservé pendant la recette n’est pas une preuve de livraison du nouveau front. |
| Bloquante | Première ouverture et authentification | Sur un environnement de préproduction autorisé, tester un compte neuf, sa reconnexion et deux ouvertures concurrentes. Vérifier la création unique de user_data, un seul versement du crédit initial prévu, la lecture du solde et l’accès au marché. Contrôler aussi les comptes existants sans profil. Identifier la source réelle du crédit avant toute modification pour éviter un double versement. Vérifier Auth, pseudonymes, anonymat et séparation de deux comptes avec la véritable intégration. |
| Bloquante | Compatibilité et reprise des données | Vérifier les préconditions de la migration 20261225154404_market.sql sur copie isolée représentative, les rôles JDBC et de migration, RLS, droits, fonctions et séquences. Relever les soldes négatifs, verrous, profils absents et écarts de propriété. Tester sauvegarde et restauration. Rapprocher propriétaires, crédits, réservations et délais avant réouverture. Documenter les résultats agrégés. |
| Bloquante | Temps réel et échéances | Vérifier la connexion persistante LISTEN réellement fournie au relais, le chemin SSE à travers le proxy et la récupération après coupure. Tester les processus et l’architecture effectivement prévus, y compris la diffusion entre instances si plusieurs sont utilisées. Observer une mise, une offre, un avis et une échéance sans intervention du navigateur. Les deux Netty de la campagne locale partagent une JVM. Le test distinct de redémarrage avec deux PID couvre un autre scénario. |
| Bloquante | Répétition de bascule | Sur la version candidate et en préproduction isolée, dérouler une vente et un échange, contrôler les deux comptes et un tiers, vérifier les avis et les écritures. Prévoir suspension des écritures, traitement des tâches autonomes, critères d’arrêt, journalisation et surveillance des erreurs. Définir qui décide la réouverture et comment réconcilier les écritures après incident. |

**Retour arrière.** Le guide livré limite le rollback SQL à une fenêtre sans activité et sans dérive. Le témoin market_activity peut être marqué dès une acquisition ordinaire. Une fois les écritures reprises, prévoir une correction en avant ou une restauration coordonnée avec réconciliation. Aucun contournement du témoin. Le relais et le traitement des échéances démarrent dans InazumaModule.kt. Intégrer ce démarrage à la répétition de bascule.

## 3. Rectifications à joindre au rapport 10D

Les originaux sont conservés. Les références du cahier des charges et les assertions exécutées priment sur les libellés du rapport.

- C02-02 — La synthèse cite 404. MarketNavigationTest.n01BalanceAndAuth attend 409 avec missing_profile pour un compte authentifié sans profil. MarketQueryService.balance lève un conflit. La création effective d’un profil distant reste à établir.
- C09-07 — Le cas b3_c09_07 utilise 50 et 50, contrairement aux valeurs 5 et 5 de la matrice. Le test vérifie un délai de remise en vente après annulation volontaire et après expiration sans mise. La mention « 0 sur annulation » du rapport est erronée.
- C09-19 — Le passage de 7 à 8 puis la conservation du compteur figurent dans MarketCoreTest.b1. Le rapport mentionne b5.
- Dans l’index visuel, D01 et D02 attribuent l’offre à Beta. La trace d01 et le contrôle SQL de l’annonce 1 identifient le compte A. D05 à D07 concernent bien le vendeur B sur l’annonce 2.
- Les sections 3.1 et 3.2 du rapport ont réaffecté plusieurs numéros. Employer les deux tableaux ci-dessous pour la correspondance. Ils recensent des points de vérification et ne modifient aucun statut de la matrice.

### Correspondance des parcours du lot 10 initial

| Parcours | Objet initial | Principaux repères à consulter |
|---|---|---|
| Z01 | Schéma et reprise | MarketPostgresTest, guide de déploiement, réserve C02-02 |
| Z02 | Parcours applicatif | MarketContinuousJourneysTest, audit-V et audit-E |
| Z03 | Solde partagé | MarketCoreTest.a2, b3_c09_09 |
| Z04 | Calendrier et prix | MarketCoreTest.c1, AuctionTest, C09-07/08/14 |
| Z05 | Échange | TradeTest, C09-02 à C09-06, C09-10/18, complément d01 |
| Z06 | Cycle de l’exemplaire | MarketCoreTest.b1/b3/b4, C09-11/12/15/19 |
| Z07 | Consultation | c1-c2-proof.json, d02-nontrivial-return-proof.json |
| Z08 | Confidentialité | MarketLot10bTest.b4, pièces b4-privacy, cas Node B4 |
| Z09 | Transactions et redémarrage | b3_z09, MarketRestartRecoveryTest.b2, idempotence |
| Z10 | Reconnexion | MarketRealtimeTest, diagnostics A06/A07, tests Node A09 et A09b |
| Z11 | Alertes et avis | MarketRealtimeTest.y13AndY14, récapitulatif 101, contrôles d’acquittement |
| Z12 | Expérience utilisateur | Parcours V et E, C3 et C4, complément d01 et d02 |

### Correspondance des 18 cas du §9

| Référence | Cas attendu | Repère de test |
|---|---|---|
| C09-02 | Une offre validée restante en décision, cession uniquement à l’échéance sans action | TradeTest.t10, reprise B2 |
| C09-03 | Une validée et trois non traitées à la fin initiale | TradeTest.t09 |
| C09-04 | Deux validées à la fin du délai de décision, aucune transaction | TradeTest.t10, reprise B2 |
| C09-05 | Dernier retrait pendant la décision | MarketLot10bTest.b3_c09_05 |
| C09-06 | Lot refusé réordonné puis remplacement effectif | MarketLot10bTest.b3_c09_06 |
| C09-07 | Prix de départ égal à la réserve sans mise | MarketLot10bTest.b3_c09_07 |
| C09-08 | Minima 104 et 158 après 99 et 150 | MarketCoreTest.c1 |
| C09-09 | Deux enchères et une dépense simultanées | MarketLot10bTest.b3_c09_09 |
| C09-10 | Deux validations sur exemplaire commun | MarketLot10bTest.b3_c09_10 |
| C09-11 | Interdiction de retour à A après A → B → C, même dans un lot | MarketCoreTest.b3 |
| C09-12 | Offre refusée maintenue après cession puis supprimée après destruction | TradeTest.t06, MarketCoreTest.b4 |
| C09-13 | Rattrapage des échéances sans doublon | MarketRestartRecoveryTest.b2 |
| C09-14 | Programmation 12 h, durée 12 h ou 12 h 01, bornes 29 et 30 minutes | MarketCoreTest.c1, AuctionTest.e01 |
| C09-15 | Cession, apprentissages et détachement des compositions | MarketCoreTest.b1, AuctionTest.e11, TradeTest.t08 |
| C09-16 | Isolation des comptes et confidentialité | Cas B4 navigateur, serveur et Node |
| C09-17 | Solde initial 100, réservations 30 et 40, refus de 31, puis acheteur à 60 et vendeur crédité de 40 | MarketCoreTest.a2 |
| C09-18 | Interdiction de reproduire A après deux refus A puis B | TradeTest.t04, MarketLot10bTest.b3_c09_06 |
| C09-19 | Compteur 7 → 8 sous verrou conservé après cession | MarketCoreTest.b1, chemin played() uniquement |

## 4. Arbitrages et restitution

Je recommande de conserver les lots empilés à 375 px et le libellé court « Marché » sous réserve d’accord. Traiter séparément le débordement de l’en-tête global. Documenter l’absence de moteur de match et la limite du stockage navigateur. Prévoir un essai sur téléphone et une sortie de veille réelle pour compléter les preuves d’émulation.

Pour la prochaine revue, réunir la référence immuable et ses empreintes, le compte rendu du premier accès et des essais Auth, le contrôle agrégé de la base et des droits, la preuve de restauration et de migration sur copie, les résultats réseau et parcours de préproduction, puis le plan de bascule et de reprise. Corriger les renvois du rapport dans un addendum versionné. Aucune opération distante n’est autorisée par le présent avis.
