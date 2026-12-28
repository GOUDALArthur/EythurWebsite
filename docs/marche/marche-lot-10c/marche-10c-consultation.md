# Marché des transferts · 10C · Consultation et ergonomie

## 1. Décision externe et périmètre

Consigner dans marche-suivi.md la validation locale du 10B pour les quatre blocs couverts. Le lot 10 reste ouvert. Préserver les pièces 10B d’origine. Ajouter au suivi ces deux précisions pour que le 10D rattache correctement les preuves.

- Dans MarketLot10bTest.b4ConfidentialityRightsAndPrivateTransition, C et D obtiennent une réponse 404 en lecture pendant la décision. Les quatre actions POST interdites sont vérifiées pour C. Le test vérifie leur statut HTTP. Ne pas attribuer à D ces quatre actions ou généraliser le contrôle du corps missing_ad sans assertion. Si ce scénario est rejoué et complété, distinguer les observations nouvelles.
- Dans le passage final de b4-browser-aba-proof.json, les deux requêtes ont été interceptées. Seule celle de B possède une fin explicitement marquée clientAborted=true. L’absence de contamination de B est vérifiée dans le navigateur. Le traitement d’une réponse tardive de A effectivement résolue après changement de compte est couvert dans le test Node. Si le banc est réutilisé, distinguer interruption avant réception amont, annulation et livraison. Ne pas réouvrir toute la campagne 10B.

Référence fonctionnelle dans docs/marche/marche-ide.md, en particulier §§10–21, et décisions utilisateur. Reprendre Z07 et le solde de Z12 de la fiche du 10. Les transactions continues V et E sont déjà validées en local. Réutiliser les contrôles pertinents du 05 au 10B. Réserver la réconciliation complète des 220 références, les exclusions et la validation finale au 10D.

## 2. Conditions de travail

- Relever HEAD, état suivi et non suivi, sauvegarde hors dépôt et empreintes initiales. Conserver les travaux existants, les archives et dist. Aucun reset, nettoyage global, commit, accès distant, déploiement ni modification de migration historique. Aucune refonte de l’application.
- Reprendre le banc local avec PostgreSQL 17 jetable, Ktor, JDK 21, Chrome, playwright-core et Node 24 JetBrains. Vérifier les chemins, processus enfants, ports et identité du cluster avant écriture ou arrêt. Utiliser uniquement des données synthétiques. Ne jamais arrêter une instance étrangère. Documenter les doublures Auth, profils et horloge.
- Combiner observations Chrome sur le client réel, traces réseau expurgées et assertions ciblées. Pour le filtrage, la pagination et les droits, contrôler les réponses du serveur local. Identifier les tests simulés et les limites. Conserver une chronologie vérifiable. Pendant une preuve de propagation spontanée, aucune relecture provoquée par le pilote, aucun événement injecté, clic Actualiser ou navigation de secours. Délimiter ensuite la phase de rafraîchissement volontaire.
- Pour chaque anomalie, conserver la preuve initiale et une assertion qui échoue, isoler la cause, corriger dans le périmètre, vérifier après et conserver le test durable. Ne pas changer une attente métier pour obtenir un succès. Si le défaut relève d’un composant partagé hors marché, documenter son incidence et le circonscrire avant toute modification. Continuer les autres scénarios.

## 3. Quatre blocs à vérifier

### C1 · Recherche, tris et chargement

1. Préparer un marché mixte couvrant au moins trois chargements successifs, avec égalités de tri, annonces personnelles, programmées, inéligibles, enchères avec et sans mise, échanges de 1 et 16 exemplaires. Relever les identifiants attendus puis affichés par page. Vérifier ordre stable, dédoublonnage, fin de liste et chargement différé des visuels.
2. Sélectionner un modèle dans le catalogue complet, y compris un modèle sans résultat. Retrouver un lot par sa carte masquée. Rejeter le faux positif Mark Evans Foil et Axel Blaze Prismatique pour la recherche Mark Evans + Prismatique. Écarter un modèle uniquement souhaité. Vérifier les filtres cumulés du §12, la possession actuelle, les bornes du prix affiché et les tris du §13. Réutiliser les assertions existantes en citant leur portée.
3. Vérifier le traitement côté serveur avant découpage et ignorer une réponse tardive après changement de recherche. Les filtres ne s’appliquent qu’au marché public. Contrôler les tris indépendants de Mes annonces, Mes offres et Favoris, en présence d’un filtre public qui exclurait leurs résultats. Ne pas ajouter de filtre ni de métadonnée.

### C2 · Grille stable et navigation de retour

1. Après trois chargements, relever l’onglet, le modèle, les filtres, le tri, la première annonce visible, sa position dans la fenêtre et les deux voisines de la carte ouverte. Ouvrir puis refermer sa fiche. Comparer les relevés. Recommencer après passage dans l’éditeur d’offre puis abandon. Vérifier la restauration après sortie et retour au marché, l’isolation par compte et la fin de session dans un contexte neuf sans copie de sessionStorage.
2. Depuis une autre session, modifier le prix, insérer et clôturer une annonce pendant la consultation. Contrôler les mises à jour autorisées, la stabilité de l’ordre avant actualisation, les actions neutralisées et le signal discret. Au rafraîchissement volontaire, vérifier le nouvel ordre et l’absence de doublon.
3. Faire disparaître l’annonce ouverte ou perdre son droit de lecture. Prouver la fermeture, une seule notification, la purge des données interdites et le retour près d’une voisine encore visible. Distinguer une décision privée où le participant conserve l’accès. Contrôler l’état des replis et des diodes, notamment hors écran.
4. Utiliser les identifiants et positions réellement observés dans la grille. Ne pas simuler le succès en plaçant manuellement le défilement au point attendu après la fermeture.

### C3 · Lisibilité des aperçus et des détails

- Examiner ensemble l’enchère bleue, l’échange violet, l’annonce personnelle jaune et l’annonce inéligible grisée mais consultable. Vérifier la lueur discrète, le contraste de la diode, les éventails de 1, 3 et 16 cartes, le +13, le tri rareté et cosmétiques et les informations exclues de l’aperçu. Distinguer le clic sur l’encart, le favori et les souhaits.
- Examiner sur bureau et à 375 px le détail agrandi sur fond flouté, l’historique en bulles, l’enchère en tête, le dépassement avec montant personnalisé et la décision vendeur. Vérifier les deux situations de progression suivantes sur enchère et carte inspectée dans un échange.
- Priorité issue du 10A. Avec une progression courte puis très longue, vérifier le nombre attendu de composants TechniqueLearntDisplay et de segments avant toute assertion every. Contrôler les deux extrémités, le défilement utile et la visibilité effective de l’infobulle personnalisée au survol dans les conteneurs overflow-x-auto. Examiner la capture à taille réelle et le découpage par les ancêtres. La seule présence dans le DOM ou la valeur de overflow ne suffit pas. Si l’infobulle est coupée, préserver aussi le confinement des barres, le détail des niveaux et le rendu des autres pages.
- Vérifier le lot de 16 consultable en entier, le zoom de la grille, les souhaits statiques et leurs quantités, les trois sections d’offres, leur ordre, leurs couleurs, le repli et l’ouverture de la section personnelle. Contrôler les actions disponibles et confirmations selon les droits. Les offres restent consultables en infobulle, sans nouvelle modale de détail.
- Examiner la comparaison des lots lors du dépôt et de l’acceptation. Vérifier les libellés, le sens de cession, l’accès aux dernières cartes et aux actions. Sur bureau vérifier le côte à côte. À 375 px relever la disposition effective et signaler explicitement l’empilement observé en 10A. Préserver la lisibilité et éviter toute refonte arbitraire. Identifier les écarts nécessitant une décision de design.
- Réutiliser les preuves des §§17, 18 et 21 sur la publication et les offres. Compléter les interactions visuelles non établies, notamment cadenas et délai, badges UP et MAX, modification de souhaits, confirmation abandonnée, édition à droite et interruption concurrente. Préserver le style existant et éviter les textes explicatifs supplémentaires.

### C4 · Souris, clavier et tactile

- Effectuer le parcours d’entrée depuis l’accueil au clavier avec Tab et activation réelle. Vérifier le focus visible, le déplacement dans les contrôles, la fermeture puis le retour du focus. Une affectation directe par focus() ne démontre pas l’ordre de tabulation.
- À la souris, rejoindre UserCardList 250 ms après avoir quitté son icône, rester au-delà de 300 ms, consulter et quitter. Vérifier aussi la fermeture sans rejoindre la liste. Refaire le transfert vers l’infobulle d’offre puis activer une action autorisée. Contrôler le maintien pendant le focus et la sortie au clavier.
- En contexte tactile émulé à 375 × 812, utiliser de vrais événements tactiles du pilote pour Marché, souhaits, lot, commandes d’offre et confirmations. Montrer les actions et résultats observables, notamment le défilement du contenu long et l’accès à la dernière carte. Distinguer redimensionnement, émulation tactile et terminal physique. Vérifier qu’aucun geste de consultation ne déclenche une transaction.
- Sur l’accueil, mesurer de nouveau le bouton Marché, le focus et la diode. Isoler la cause des 331 px de dépassement observés en 10A en relevant les dimensions des éléments concernés et l’incidence sur la navigation. Conserver séparément le constat relatif à MainHeader.vue. Ne pas masquer un débordement par une coupure globale du document.
- Inspecter aussi les avis empilés, le récapitulatif, la confirmation neutralisée après reconnexion et le retour à la grille. Réutiliser les preuves exploitables des lots précédents en indiquant le passage et les sources toujours applicables.

## 4. Qualité de la restitution

Pour chaque bloc, lier scénario, nature de preuve, état initial, action, résultat attendu, observation et pièce exacte. Capturer sur bureau 1440 × 900 et à 375 × 812 les écrans où la largeur modifie le rendu. Conserver les images pleine taille aux moments utiles, dont les infobulles ouvertes et les dernières cartes après défilement. Inspecter personnellement ces images. Une planche est un index de repérage. Les transitions exigent des assertions ou une chronologie.

En fin de travaux, rejouer sur un même état les nouveaux tests, les suites affectées, les parcours 10A avec le contrôle strict à 375 px et les contrôles de régression du 10B pertinents. Après modification produit reprendre les suites complètes du 10B et les nouveaux contrôles. Identifier les incidents, essais interrompus, tests ignorés et limites. Vérifier les totaux et les chemins avec les XML et les journaux. Nettoyer exclusivement le banc vérifié.

## 5. Sept sorties

| Fichier | Contenu |
|---|---|
| marche-10c-synthese.md | Verdicts séparés C1 à C4, anomalies et impact, corrections, réserves et points à transmettre au 10D. |
| marche-10c-recette.md | Cas, assertions, versions, commandes, données synthétiques, chronologies, mesures, inspection visuelle et références précises aux pièces. |
| marche-10c-tests.csv | Format 10B, toutes les tentatives terminées, dernier passage verified. Distinguer les interruptions sans résultat dans la recette. Compter une seule fois les intégrations Chrome dans la JVM. |
| marche-suivi.md | Historique, validation locale du 10B avec précisions du §1, résultats 10C et points ouverts. |
| marche-architecture.md | Vérifier les descriptions concernées et mettre à jour uniquement si nécessaire. |
| marche-10c-sources.zip | Tests, sources et scripts reproductibles, relevés DOM et réseau expurgés, diff, empreintes comparables, rapports XML et journaux. Inclure les deux documents de suivi et d’architecture. |
| marche-10c-visuels.zip | PNG et index CSV par scénario, étape, passage, dimensions, rôle, mode d’interaction, nature de preuve et constat. Séparer l’état reçu des captures finales. |

Donner les sept chemins et proposer un verdict par bloc avec les limites exactes. Aucune auto-validation globale du marché. S’arrêter à la restitution du 10C.
