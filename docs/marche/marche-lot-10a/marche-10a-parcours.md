# Marché des transferts · Reprise 10A
## 1. Objet de la reprise

Le lot 10 reste ouvert. La priorité est de démontrer Z02 et les deux parcours continus de Z12. Les preuves existantes de publication et de règlement portent sur des scénarios séparés. Enchaîner ces tests, juxtaposer leurs captures ou réutiliser une annonce préparée ne prouve pas qu’un joueur peut mener l’opération à terme.

Conserver le lot 09 validé sur son banc local, les limites A07, les régressions A09 et A09b et la correction de rétention du 10. Les décisions utilisateur et docs/marche/marche-ide.md font référence. Lire aussi marche-suivi.md, marche-architecture.md, la mission 10, son rapport et ses scripts. La revue jointe porte sur les 18 lignes du tableau du §9. Elle indique les correspondances entre assertions et rapports fournis. Elle ne modifie aucun statut officiel.

Réserver à la suite de la recette la réconciliation des 220 références, les exclusions C01-03, les compléments du §9 indépendants des parcours, les contrôles transversaux restants de Z07 à Z09, dont le redémarrage effectif, et le solde de la revue visuelle. Ne pas écraser la matrice actuelle ni exécuter son générateur sur les livrables existants.

## 2. Conditions d’exécution

- Relever HEAD, état suivi et non suivi, sauvegarde hors du dépôt et empreintes avant modification. Préserver les travaux non validés, les livraisons précédentes et dist. Aucun reset, nettoyage global, commit, changement de migration historique, accès à Supabase ou Auth distant, ni déploiement.
- Reprendre le banc local du 10. Vérifier le cluster PostgreSQL 17 jetable, sa destination et ses ports avant toute écriture. Utiliser uniquement des données synthétiques. Ne jamais arrêter une instance étrangère. Vérifier JDK 21, Chrome, playwright-core, le Node 24.22.1 JetBrains consigné dans la fiche 10, registerHooks, PATH et MARKET_NODE_BIN jusque dans les processus enfants.
- Repères de départ dans MarketNavigationTest.kt et les scripts de frontend/tests. Réutiliser localBrowser pour la publication, lot07AuctionBrowser et lot08TradeBrowser pour les actions, lot09RealtimeDualInstanceBrowser pour les sessions et la consultation des collections. Contrôler dans chaque utilitaire repris ce qui est préparé avant le premier clic.
- Prévoir trois comptes synthétiques A vendeur, B participant et C témoin sans engagement. Utiliser des sessions isolées. Les deux parcours peuvent partir de jeux de données indépendants. Préparer soldes, profils, catalogue, exemplaires, apprentissages et compositions avant chaque parcours. Aucune annonce cible ni offre cible précréée.
- Utiliser les écrans, la navigation, le client HTTP, les routes Ktor, les services et PostgreSQL réels disponibles. Inventorier les doublures et leurs conséquences, notamment Auth, profil, catalogue, routeur et layout. Une session locale authentifiée peut être préparée. À partir de l’accueil, chaque action utilisateur passe par l’interface. Aucun appel de mutation direct du pilote, montage forcé d’une vue intermédiaire, changement manuel de propriétaire, injection dans le store ou substitution d’annonce.
- L’horloge serveur du banc peut être avancée. Déclencher le traitement d’échéances existant si nécessaire, en documentant le déclencheur et l’heure. Ne pas appeler directement le règlement. Séparer observation de propagation spontanée et navigation volontaire. Pendant la première, aucune relecture provoquée, émission artificielle, navigation de secours ou actualisation. Attendre des états observables avec des bornes explicites.

## 3. Deux tests intégrés durables

Dans les deux cas, relever les identifiants des exemplaires initiaux puis celui de l’annonce à la publication. Établir la correspondance avec les actions de B et les états finaux. Pour chaque étape importante, conserver un repère de session et d’heure, l’action, l’état visible attendu et obtenu, la requête utile et le contrôle SQL associé. Ne jamais rendre publics des identifiants internes pour faciliter le test. Si l’écran agrège des cartes, démontrer les quantités avant et après et rattacher les exemplaires à la collection par la réponse autorisée et SQL.

### V · Vente aux enchères

1. Depuis l’accueil, cliquer sur le marché. Sur l’ensemble des deux parcours, ouvrir réellement Marché, Mes annonces, Mes offres, Favoris et Publier une annonce. Relever les vues et droits utiles. Dans l’onglet de publication, A sélectionne un exemplaire, configure prix, réserve et durée valides puis confirme. Vérifier une seule publication, le verrou et la présence dans Mes annonces.
2. B retrouve l’annonce depuis le marché, consulte le détail, saisit un montant atteignant la réserve et enchérit directement, sans dialogue de confirmation. Vérifier dans Mes offres, côté vendeur et en base le prix, le meilleur montant, le solde disponible et immobilisé. Distinguer une valeur publique de la réserve confidentielle.
3. Atteindre la dernière échéance effective en tenant compte d’un éventuel report. Observer la clôture puis un second passage du traitement. Prouver un seul transfert, une seule vente historique sans identifiant personnel, les variations exactes des deux soldes, la libération de la réservation, la disparition de l’annonce et l’absence de double effet.
4. A et B ouvrent chacun leur collection par l’interface. Constater la perte et l’acquisition attendues. Relier le même exemplaire aux contrôles transversaux ci-dessous.

### E · Échange

1. Depuis l’accueil, A publie un lot via l’interface avec au moins deux exemplaires distincts pour exercer le cas du lot. B retrouve cette même annonce, formule une proposition avec ses propres exemplaires et la confirme. Vérifier le contenu, le propriétaire et les verrous au dépôt puis les vues Mes offres et Mes annonces.
2. A examine la proposition, valide sans confirmation puis accepte explicitement avec confirmation. Contrôler la différence entre les deux étapes, le verrouillage, la comparaison des lots et la confirmation. Si la configuration exige un autre chemin autorisé pour accepter, l’expliquer en citant la règle applicable.
3. Vérifier les deux sens du transfert, la disparition de l’annonce et des liens devenus inutiles, les avis attendus, les soldes inchangés et l’absence de nouvelle auction_sale. Ouvrir les deux collections et rapprocher chaque exemplaire, y compris les exemplaires sortants.

## 4. Contrôles communs et verdict

- Comparer les relevés avant engagement, après engagement et après règlement. Contrôler pour les exemplaires concernés identité, propriétaires, apprentissages, matchs, favoris, compositions, date d’obtention, délai de remise en vente et absence de verrou résiduel. Distinguer les états visibles des observations SQL. Vérifier les avis même si l’interface les acquitte rapidement.
- Montrer que C conserve son stock et ses soldes et ne reçoit ni avis privé ni données confidentielles. Les actualisations publiques légitimes sont permises. Vérifier les champs imbriqués des réponses observées et le retrait des droits après clôture. Inclure une participation anonyme et une participation identifiée sur l’ensemble des parcours.
- Pour chaque action échouée observée, comparer les effets avant et après en distinguant les conséquences légitimes d’autres actions. Archiver les erreurs navigateur, les appels imprévus et les doublons éventuels. Expurger les secrets, cookies et jetons. Ne pas déduire une absence de requêtes d’une seule capture.
- Exécuter les deux parcours sur bureau. À 375 px, contrôler au minimum l’entrée Marché, la confirmation, la consultation des lots et les collections. Distinguer largeur réduite et interaction tactile effective. Mesurer l’accessibilité de la cible Marché, étroite dans R05 du 10, vérifier le focus et le défilement dans les interactions concernées. Décrire toute limite des contrôles au clavier et au tactile.
- Établir l’état initial avec les tests utiles sur le produit reçu. Reproduire les écarts, séparer défaut produit et défaut du banc, corriger la cause prouvée, conserver la régression et les pièces avant et après. Ne pas ajouter de fonctionnalité ni affaiblir une assertion. Rejouer les deux nouveaux tests et les suites affectées sur un état final unique. Pour une modification produit, reprendre les suites complètes du 10 sur cet état. Documenter les tests ignorés et indisponibles.
- Rendre deux verdicts indépendants. « Démontré » exige la continuité de la publication aux deux collections avec les mêmes identifiants. « Partiel » indique la dernière étape prouvée et le premier maillon absent. « Échec » décrit un résultat contraire au contrat. « Non exécuté » précise le blocage. Distinguer la portée des contrôles visuels. Poursuivre les contrôles indépendants même en cas d’échec. Aucune validation globale du 10 à ce stade.

## 5. Sept sorties attendues

| Fichier | Contenu vérifiable |
|---|---|
| marche-10a-synthese.md | Verdicts V et E, état de Z02 et Z12, anomalies, corrections, limites et reste à traiter. |
| marche-10a-recette.md | Deux chronologies avec repères croisés DOM, HTTP, SQL et pièces, états de A, B et C, doublures, versions, commandes, essais, inspection visuelle et nettoyage. |
| marche-10a-tests.csv | Même format que le 10, un enregistrement par exécution, dernier passage verified. Distinguer les tentatives, sans recompter Chrome intégré à la JVM. |
| marche-suivi.md | Historique préservé, résultats de 10A et lot 10 global encore en revue. |
| marche-architecture.md | Vérifier les descriptions concernées. Conserver le fichier inchangé si aucune évolution ne le justifie. |
| marche-10a-sources.zip | Sources et tests reproductibles, scripts et données synthétiques, diff depuis l’état reçu, inventaires et empreintes, XML, journaux, relevés SQL et HTTP expurgés, documentation dont suivi et architecture. |
| marche-10a-visuels.zip | Captures lisibles indexées par scénario, étape, session, largeur, nature de preuve et passage. Séparer les essais initiaux des preuves finales. |

Vérifier archives, chemins, cohérence des résultats avec les XML et des repères avec les pièces. Arrêter les processus du banc, retirer uniquement les données jetables vérifiées. Donner les sept chemins et s’arrêter pour revue externe. Les deux documents de suivi et d’architecture peuvent être transmis dans les sources.
