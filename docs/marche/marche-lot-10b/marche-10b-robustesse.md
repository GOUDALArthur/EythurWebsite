# Marché des transferts · 10B · Robustesse et confidentialité

## 1. Point de départ

Décision externe à inscrire au suivi. Le 10A est validé sur banc local pour la continuité de la vente V et de l’échange E, du bouton d’accueil aux deux collections. Préserver les tests intégrés et les corrections apportées à Home.vue et MarketAdDetailModal.vue. Le lot 10 reste ouvert.

Lire docs/marche/marche-ide.md, les missions 10 et 10A, les rapports et la revue-10-section-09.csv du 10A. Le cahier des charges et les décisions utilisateur les plus récentes font référence. Le 10B porte sur les risques métier du §9, Z08, Z09 et les points de fiabilité ci-dessous. Reporter au 10C les contrôles de consultation Z07 et d’ergonomie Z12. Conserver pour 10D la matrice complète, les exclusions et la validation finale.

## 2. Conditions communes

- Relever HEAD, état suivi et non suivi, empreintes et sauvegarde des fichiers concernés hors dépôt. Préserver le travail local, les archives, le dist, les migrations historiques et toutes les livraisons antérieures. Aucun commit, reset, nettoyage global, accès distant, déploiement ou ajout fonctionnel.
- Reprendre le banc 10A avec JDK 21, Node 24.22.1 JetBrains, Chrome et PostgreSQL 17 jetable. Vérifier les processus enfants, les chemins, l’identité et les ports avant toute écriture ou tout arrêt. Interdire tout accès à Supabase ou Auth réel. Ne jamais arrêter une instance étrangère. Isoler les données de chaque cas.
- Sur chaque scénario, distinguer la préparation, l’action réelle, les attentes et les effets observés. Conserver des relevés ciblés avant et après. Comparer les propriétaires, montants, réservations, cartes et verrous, compositions, historiques, avis et droits concernés. Inclure un témoin sans engagement pour les transferts et les rejets. Distinguer une action concurrente légitime des effets du rejet.
- Pour chaque anomalie, reproduire sur l’existant, préserver les pièces, corriger la cause prouvée dans le périmètre et ajouter une régression durable. Conserver chaque tentative, y compris les échecs intermittents. Reprendre les suites utiles sur l’état final et les suites complètes du 10A après modification du produit. Les limites du banc doivent rester explicites.

## 3. Quatre blocs à instruire

### B1 · Fiabilité des notifications

Le premier passage global verified-jvm-1 du 10A échoue dans MarketRealtimeTest.y13AndY14NoticesAckSecurityAndExactSevenDayExpiry, ligne 643, puis le passage verified réussit sans correction. Une notification tardive issue de la préparation est une hypothèse. Vérifier également les effets de l’acquittement et du relais local.

- Relever l’ordre de validation des transactions, des signaux du relais et des événements reçus avec les identifiants déjà disponibles. Séparer de façon déterministe préparation, ACK mixte, répétition et ACK expiré seul. Établir que les signaux de préparation ont été traités avant la mesure. Ne pas se contenter d’allonger une pause, de vider la file ou de relancer jusqu’au succès. Conserver les assertions positives et négatives, vérifier l’état SQL à sept jours et la purge.
- Répéter le test sur plusieurs initialisations indépendantes puis en suite. Consigner le nombre réel de passages et le résultat de chacun. Si la cause reste incertaine, qualifier précisément la limite. Aucun changement de comportement serveur sur simple supposition.
- Les deux scripts continuousAuction.browser.mjs et continuousTrade.browser.mjs attendent les ACK de A et B dans une boucle bornée qui peut expirer sans assertion finale sur ces deux réponses. Les quatre ACK du passage fourni étaient présents. Vérifier explicitement pour chaque acteur le type et l’identifiant lus, la réponse d’acquittement réussie pour le bon avis et sa disparition. Vérifier l’absence d’avis privé pour C. Éviter la course entre la première lecture SQL des avis et leur acquittement rapide par le navigateur. Préserver la propagation spontanée sans forcer une actualisation.
- Démontrer par un contrôle du banc qu’un ACK manquant ou de mauvais identifiant fait bien échouer le contrôle correspondant. Garder les simulations d’erreur séparées du passage intégré réussi.

### B2 · Reprise après interruption du serveur

Démontrer le redémarrage réel du processus applicatif sur la même base locale, après dépassement de end_at et, si applicable, de decision_at. Les balayages répétés déjà testés servent de régression. Ils ne suffisent pas à établir ce redémarrage.

- Préparer par les services métier locaux une vente avec réserve atteinte, une enchère sous réserve avec refus automatique désactivé et sans décision, et un échange avec plusieurs offres validées. Couvrir un cas ayant déjà atteint la phase de décision avant arrêt et un cas traversant les deux échéances hors ligne. Utiliser des exemplaires distincts. Aucune réécriture directe des états terminaux.
- Relever les échéances théoriques, l’état SQL, le PID, l’identité de la base et l’heure serveur. Arrêter le processus dédié, constater l’arrêt, avancer l’horloge de test au-delà des échéances, relancer un nouveau processus sur les données conservées. Aucune requête client ne doit amorcer la clôture. Identifier le véritable traitement de démarrage et le mécanisme de réveil employés.
- Vérifier le rattrapage sans nouvelle fenêtre de décision calculée depuis le redémarrage. Vérifier la libération des cartes et réservations, les délais calculés selon le contrat, le sort des offres, les propriétaires, les avis et les soldes. Une seule ligne auction_sale pour la vente effective, aucune pour les autres cas. Un passage ultérieur doit laisser les effets uniques. Documenter les limites d’une éventuelle application de test par rapport au démarrage réel.

### B3 · Cas métier du §9 et atomicité

Réutiliser les 11 cas proposés dans la revue si les assertions correspondent toujours aux sources. Citer le test et la vérification utile. Pour les autres, compléter les contrôles suivants.

| Référence | Preuve recherchée |
|---|---|
| C09-05 | Dès le dernier retrait en décision, vérifier la perte d’accès du dernier sortant, la clôture, la libération et le délai vendeur. |
| C09-06 | Après refus puis rejet du même ensemble réordonné, réussir un remplacement réel avec nouveau choix d’anonymat. Vérifier l’ensemble et le choix enregistrés. Conserver C09-18. |
| C09-07 | Prix de départ égal à la réserve sans mise. Vérifier séparément annulation possible et arrivée à échéance sans vente. |
| C09-09 | Rapprocher les meilleures mises par annonce du total immobilisé et de la dépense réellement exécutée. Vérifier la conservation des autres réservations et l’absence de double débit. |
| C09-10 | Deux validations concurrentes sur une carte commune avec au moins une carte non partagée dans chaque lot. Un seul succès. Identifier la perdante, vérifier la suppression de toute son offre et des liens to_form, puis le sort de chaque carte et des autres offres. |
| C09-13 | Rattacher les preuves de B2 et du rejeu après erreur. |
| C09-16 | Rattacher B4, préférences par compte et confidentialité. |

Pour Z09, réutiliser les contrôles de perte de réponse après écriture, rejeu, version obsolète, actions opposées et échec transactionnel. Compléter les comparaisons manquantes sur les données réellement exposées. Inclure un échec au cours du traitement transactionnel sur le banc jetable et vérifier le retour à l’état attendu puis le succès unique de la reprise. En cas de concurrence, établir le résultat à partir du gagnant réellement observé.

### B4 · Confidentialité et droits effectifs

- Sur des comptes synthétiques A, B et C, observer une publication et une participation anonymes puis identifiées. Comparer liste, détail, objets imbriqués, flux SSE et avis réellement reçus par chacun. Contrôler notamment les pseudonymes, le montant de réserve, auto_reject, les identités internes, les appartenances passées et les favoris d’autrui. Tenir compte des identifiants publics et des champs personnels légitimes du destinataire.
- Vérifier la transition publique vers décision privée puis clôture, avec un ancien participant devenu inéligible à la consultation. Contrôler listes, détail, accès direct et actions selon les rôles, puis avis autorisés après suppression. Une invalidation publique légitime n’est pas une fuite. Montrer les assertions de présence autorisée et d’absence attendue.
- Dans un même contexte navigateur, enchaîner A, B puis A sans vider les préférences locales. Observer une réponse tardive de l’ancienne session et vérifier l’absence de contamination de la nouvelle session. Utiliser les doublures Auth locales de manière explicite. Pour chaque preuve, indiquer ce qui relève du client, du serveur ou d’une simulation.

## 4. Points à transmettre aux étapes suivantes

- 10C devra contrôler le défilement et l’infobulle de TechniqueLearntDisplay dans les nouveaux conteneurs overflow-x-auto, sur enchère et échange. Une barre contenue ne garantit pas la visibilité de l’infobulle positionnée au-dessus. Vérifier le nombre de barres avant toute assertion every.
- Vérifier également l’entrée au clavier par Tab et l’activation tactile effective, la disposition verticale des deux lots à 375 px et le débordement global de 331 px relevé à l’accueil. Isoler ce qui relève de l’en-tête commun. Ne pas entreprendre sa refonte dans le 10B.
- 10D devra rapprocher les conditions des assertions vérifiées et des pièces exactes, sans classification imposée par une liste d’identifiants. Préserver la matrice actuelle jusque-là.

## 5. Six sorties attendues

| Fichier | Contenu |
|---|---|
| marche-10b-synthese.md | Verdicts B1 à B4, impact, anomalies résolues, incertitudes et points transmis à 10C ou 10D. |
| marche-10b-recette.md | Cas et références, commandes, versions, chronologies, assertions précises, liens vers preuves, comparaisons avant et après, limites et nettoyage. Distinguer réutilisation et exécution nouvelle. |
| marche-10b-tests.csv | Format 10A, toutes tentatives séparées, dernier passage verified. Ne pas compter deux fois Chrome intégré et JVM. |
| marche-suivi.md | Historique préservé, validation locale du 10A, état du 10B et suite. |
| marche-architecture.md | Vérifier les sections touchées. Conserver à l’identique si aucune évolution. |
| marche-10b-sources.zip | Tests et sources concernés, scripts exécutables du banc, diff, empreintes initiales et finales sur un périmètre comparable, XML, journaux, relevés SQL, HTTP et SSE expurgés, preuves de redémarrage et captures ciblées utiles. Inclure les cinq autres sorties. |

Pour chaque bloc proposer « Démontré », « Partiel », « Échec » ou « Non exécuté » avec une justification vérifiable. Contrôler archives, chemins, fichiers et correspondance du CSV avec les rapports. Supprimer uniquement les données jetables vérifiées et arrêter les processus du banc après collecte. Donner les six chemins. Le lot 10 global reste en revue.
