# Marché des transferts · Lot 09 · Temps réel, diodes et avis

Deux joueurs doivent voir les effets d’une action sans actualisation manuelle. Une personne absente doit retrouver les résultats qui lui sont destinés, même après suppression de l’annonce. Préserver la position de lecture, la confidentialité et les actions en cours.

## 1. Point de départ

Lire les AGENTS.md applicables, docs/marche/marche-suivi.md, marche-architecture.md, marche-ide.md (§§8–11, 13–16, 18–22, en particulier la matrice du §20), les contrats 02–05, les recettes et reprises 05–08. Vérifier les signatures locales. Faire prévaloir les décisions métier du cahier des charges. Consigner la revue externe du 08 validé, A07 levée sur les scénarios demandés. Conserver la limite documentée en cas de rechargement complet pendant une indisponibilité persistante du stockage.

- Relever HEAD, état suivi et non suivi, empreinte initiale. Sauvegarder hors dépôt les fichiers concernés avant modification. Le 07 et le 08 peuvent encore être dans l’arbre de travail sur le même HEAD. Comparer à cet état réel, préserver le travail antérieur, les livraisons et dist. Aucun reset, nettoyage global, commit ni déploiement.
- Utiliser exclusivement le banc local avec JWT et comptes synthétiques, Chrome, Ktor, PostgreSQL 17 jetable. Vérifier destination, port, identité et répertoire avant écriture. Aucun accès Supabase ou Auth distant. Conserver le schéma et les migrations. Si un prérequis distant est invérifiable, documenter sa portée sans annoncer sa validation.
- Node 24.22.1 du 08 sous Windows dans C:\Users\arthu\AppData\Local\JetBrains\IntelliJIdea2026.3\acp-agents\.runtimes\node\24.22.1\node.exe. Vérifier process.execPath, version et registerHooks. Régler PATH et MARKET_NODE_BIN pour la session et ses enfants uniquement. Reprendre les commandes du 08.
- Établir la référence. Le 08 rapporte 97 JVM dont trois parcours Chrome intégrés, 60 Node, 4 parcours Chrome simulés, 13 diagnostics réussis et un ancien R2 ignoré dont le remplaçant passe. Préserver ces contrôles. Le 08 appelle explicitement syncMarket entre comptes. Ses tests existants ne prouvent pas la diffusion.
- Ce lot livre la chaîne complète. Réserver la recette transversale finale au 10.

## 2. De la transaction à la session

Tracer d’abord chaque producteur réel, y compris les transitions planifiées, suppressions indirectes d’offres, consommation de carte, prolongation, annulation et règlement. Dans l’architecture, relier chaque fait métier aux destinataires, données relues, avis, clé de dédoublonnage et test. Examiner notamment les appels à revise, Invalidation, MarketNotifications, TradeService.rejectPending et finish. Les signaux received, validated, rejected, decision ou cancelled ne donnent pas à eux seuls un droit de consulter la fiche.

1. Réutiliser les invalidations et avis des services existants. Compléter les signaux manquants au point d’écriture. Capturer les destinataires nécessaires avant suppression. Regrouper les conséquences d’une même transition. Aucun événement observable avant commit, après rollback ou lors d’un rejeu idempotent sans nouvelle action. Aucun appel réseau bloquant vers un client dans la transaction.
2. Implémenter le transport SSE Ktor authentifié du plan d’architecture, consommé par fetch sous le layout Inazuma. Réutiliser la configuration HTTP et le renouvellement de session. Aucun jeton en URL ni dans les journaux. Déduire le compte du sujet authentifié. Couper à expiration, déconnexion ou changement d’identité. Vérifier version, visibilité et droit de chaque destinataire. Une perte de droit autorise au plus l’invalidation d’un contexte déjà connu. Les signaux publics ne révèlent aucune annonce privée. Pas de diffusion de lignes brutes, de réserve confidentielle, de propriétaire, d’historique privé ni d’identifiant de compte tiers. Respecter les choix d’anonymat.
3. Démontrer la diffusion entre deux instances locales sur le même cluster. Vérifier la faisabilité de LISTEN/NOTIFY transactionnel avec session JDBC dédiée hors du pool métier. Prévoir signal interne minimal, taille bornée, identifiant stable, traitement local unique malgré l’écho, reconnexion de l’écoute et rattrapage des états. Éviter la perte entre abonnement et première lecture. Tester un redémarrage du relais. Ne pas présumer qu’un pool distant en mode transaction supportera une écoute persistante. Documenter le prérequis de session et le comportement dégradé. Si la voie proposée est incompatible, justifier une solution équivalente locale ou signaler précisément la couverture manquante.
4. Assurer un flux actif par session d’interface montée, sans multiplication à chaque route ou annonce. Encoder correctement les trames SSE, gérer les fragments UTF-8 et plusieurs trames par lecture. Désactiver cache et mise en tampon lorsque possible. Prévoir maintien de connexion léger, files bornées, nettoyage sur abandon et arrêt Ktor. Un client lent ne doit ni retenir une connexion SQL métier ni bloquer les autres. Si saturation, resynchroniser depuis le serveur. Conserver le fonctionnement des commandes et du planificateur en cas de coupure du transport.
5. Reconnexion progressive bornée avec dispersion, reprise réseau, retour au premier plan et reprise du relais. Éviter les boucles sur 401/403. Annuler flux, temporisateurs et requêtes obsolètes au changement de compte, invalider aussi les réponses tardives A → B → A. Réconcilier après abonnement, reconnexion ou lacune. Un signal éphémère perdu n’est pas un avis à reconstruire artificiellement.

## 3. Application des changements

- Réutiliser les stores, lectures ciblées et contrôles de version. Dédupliquer les événements par identité stable et ignorer les versions obsolètes par ressource. Plusieurs effets distincts peuvent partager une version d’annonce. Préserver les bigint en chaînes exactes. Fusionner les invalidations rapprochées et refaire une lecture si un changement arrive pendant la requête. Une lecture lente ne doit jamais rétablir un droit perdu. Ne pas invalider une ressource indépendante uniquement parce que la fiche a disparu.
- Actualiser les soldes disponible et immobilisé, l’inventaire, les compositions et les sélecteurs concernés, y compris hors marché. Préserver les saisies locales compatibles. Si un exemplaire devient indisponible, neutraliser la confirmation et revalider la sélection même si la version de l’annonce n’a pas changé. Ne pas abandonner silencieusement les modifications de composition.
- Maintenir les cinq onglets, filtres, tris, pages, ancre, défilement et brouillon de publication. Mettre à jour en place les encarts visibles déjà chargés. Pour les ajouts, disparitions, nouveaux ordres ou changements d’appartenance, garder les emplacements et proposer discrètement l’actualisation de l’onglet concerné. Supprimer immédiatement toute donnée interdite, y compris dans les caches masqués, dialogues et infobulles. Un emplacement neutre est possible. Respecter les exceptions existantes après action personnelle. Pas de mise à jour en direct du compteur de favoris.
- Fiche d’enchère ouverte, actualiser prix, tête, bulles, réserve selon droits, échéance et minimum. Ajuster seulement un montant encore intact. Préserver toute modification manuelle ou par +/− même devenue trop basse, désactiver alors la mise. Ne jamais soumettre automatiquement. Couvrir plusieurs prolongations successives à 60 secondes. Calcul client depuis l’heure serveur et les dates relues, synchronisation au retour au premier plan. Aucune émission par seconde. Le serveur arbitre les échéances.
- Fiche d’échange, actualiser souhaits, offres, états, droits, diodes et replis manuels. Invalider une confirmation périmée sans substituer un lot. Lors d’une perte du droit d’édition, fermer l’éditeur avec son explication du 08. Un refus individuel ou retrait ne ferme pas systématiquement l’annonce. En décision, conserver l’accès des seuls habilités. Si une validée reste, attendre decision_at sauf action explicite. À zéro, clôture immédiate selon le moteur.
- En cas de fermeture, restaurer le contexte et présenter une seule information pertinente. Coordonner confirmation locale, perte d’accès, résultat terminal et éventuelle explication de concurrence. Aucune réouverture automatique ni double message pour une même fermeture. Un signal ne suffit jamais à conclure au succès d’une commande dont la réponse a été perdue. Préserver A06 et A07, aucun renvoi automatique.
- Mesurer les appels et volumes. Aucun polling fréquent, balayage client du catalogue, rechargement général par événement ou requête individuelle par encart.

## 4. Diodes et présentation

Reprendre les conventions visuelles existantes. Diode jaune contrastée sur l’annonce concernée et l’onglet personnel, y compris sur fond jaune. Agrégat complet hors pagination depuis les alertes serveur. À l’accueil, allumer le bouton Marché si au moins une alerte est active ou un résultat non présenté attend. Aucune ouverture automatique du récapitulatif à l’accueil.

| Fait | Présentation en ligne | Au retour |
|---|---|---|
| Offre reçue, décision vendeur attendue | Avis léger et diode vendeur | Recalcul tant que l’action est attendue, consulter ne suffit pas |
| Enchère dépassée, offre validée ou refusée, entrée en décision d’un participant | Avis ciblé et diode si accessible | Recalcul si toujours pertinent et accessible, éteindre après consultation du détail |
| Enchère gagnée, vente réussie ou non réalisée, échange abouti | Avis selon rôle | Résultat durable restant selon le contrat métier |
| Annulation volontaire du vendeur | Avis éphémère aux participants concernés en ligne | Aucun résultat conservé |
| Retrait ou suppression automatique d’une offre | Mise à jour silencieuse | Aucun avis spécifique |

Stocker localement les consultations participantes par compte, appareil, annonce, participation et événement/version. Une apparition en grille, une lecture réseau ou une synchronisation ne vaut pas consultation. Une nouvelle occurrence rallume la diode. Prévoir stockage indisponible et changement de compte. Ne jamais rendre consultable une annonce disparue via un lien. Distinguer consultation locale et acquittement global des résultats.

Créer un affichage léger inspiré de ConfirmationDialog.vue, accessible sur toutes les pages du module dont Collection et LineupEditor. Avis informatif sans confirmation obligatoire, sans notification système. Ne pas voler le focus, masquer une action ni superposer des modales concurrentes. Groupement des refus terminaux redondants. Respecter le rendu mobile et l’anonymat sans pseudo de remplacement.

## 5. Résultats temporaires

1. Vérifier market_notification et les producteurs existants. Persister dans la transaction avant nettoyage, même si connecté. Conserver le minimum autonome par destinataire et événement, rôle, résultat, modèles, quantités et montant utile. Aucune dépendance aux lignes supprimées ni historique personnel permanent.
2. Réutiliser ou compléter les routes privées de lecture et d’acquittement. Lecture sans effet, réponses privées sans cache, ordre stable, limites raisonnables, filtre strict par sujet et expiration. Acquittement idempotent des seuls identifiants présentés. Ignorer sans fuite les identifiants étrangers, inconnus, expirés ou déjà traités. Ne jamais supprimer globalement par utilisateur ou par date.
3. Distinguer le stock antérieur des résultats survenant en direct. Présenter en ligne uniquement quand l’interface est visible et le contenu effectivement rendu. Sur première ouverture du marché, regrouper les restants dans un seul récapitulatif. Une connexion, une réception SSE, une page cachée ou une modale en attente ne vaut pas présentation. Figer les identifiants rendus, distinguer les arrivées concurrentes et ne jamais acquitter une partie non présentée.
4. Dédupliquer flux, lecture initiale, reconnexion et réponses lentes. En cas d’échec de l’acquittement, retenter seulement les id déjà présentés pour ce compte. Propager l’acquittement aux autres sessions et revalider avant présentation différée. Tester l’ouverture simultanée et décrire la limite réelle de simultanéité. Aucune réapparition après synchronisation d’un acquittement réussi.
5. Exclure dès created_at + 7 jours selon l’horloge serveur, y compris pour les alertes. Purger en arrière-plan sans client. Tester les deux côtés de la borne. Aucune dépendance du transfert ou de la libération des ressources à l’affichage ou à l’acquittement.

## 6. Recette Y01–Y16

Pour chaque ligne, indiquer test, état initial, déclencheur, résultat attendu et observé, mesures, preuve, limites. Distinguer automatisation réelle, simulation et vérification manuelle.

| Cas | Preuve attendue |
|---|---|
| Y01 | Ouverture du flux, changement de page, montage répété, expiration JWT, déconnexion et A → B → A. Observer connexions, réponses tardives et données privées absentes. |
| Y02 | Deux instances Ktor, commit, rollback forcé, rejeu identique et écho du relais. Un seul effet attendu par destinataire. |
| Y03 | Perte de l’écoute SQL puis reprise, coupure SSE pendant écriture, événement pendant abonnement, ordre inversé, doublons et fragments UTF-8. État final identique à la base. |
| Y04 | Trois pages filtrées, annonce programmée qui démarre, nouvelle annonce, changement de prix et disparition. Ancre, tri, défilement, favoris, caches masqués et actualisation explicite. |
| Y05 | Deux enchérisseurs et un vendeur. Dépassement, anonymat, soldes et libération, montant intact puis personnalisé par clavier et bouton, deux prolongations, réserve et échéance. |
| Y06 | Enchère sous réserve, accès privé, décision du vendeur, règlement et refus sur deux annonces. Contrôler résultat par rôle, absence de lien mort et absence de doublon après reconnexion. |
| Y07 | Offre reçue, éditée, validée et refusée, retrait et suppression indirecte silencieuse. Changement de disponibilité d’un exemplaire sélectionné sans modification de l’annonce cible. |
| Y08 | Édition interrompue, confirmation d’acceptation obsolète, concurrence et refus individuel. Préservation des autres offres, de l’ancre et des replis. |
| Y09 | Plusieurs validées et une non traitée à end_at. Décision privée, passage à une puis acceptation à decision_at, autre cas avec zéro avant échéance. Inventaires, compositions et verrous vérifiés. |
| Y10 | Diodes vendeur et participant hors pagination et hors connexion, consultation du détail, nouvelle occurrence, deux appareils, stockage indisponible et changement de compte. |
| Y11 | Avis sur Collection et LineupEditor sans changement de page. Annulation volontaire en ligne et hors ligne. Refus groupés, suppressions silencieuses, accueil sans récapitulatif. |
| Y12 | Plusieurs résultats hors ligne après suppression des annonces. Réception en arrière-plan, premier accès, rendu interrompu, arrivée pendant le récapitulatif et acquittement du sous-ensemble présenté. |
| Y13 | Deux appareils du même compte, réponse d’acquittement perdue, répétition, resynchronisation. Tester id étrangers mélangés, compte tiers et données réseau brutes. |
| Y14 | À sept jours moins un instant, à la borne et après. Vérifier lecture, diode, purge sans connexion et aucun verrou résiduel. |
| Y15 | Rafale, lecteur lent, interruption répétée, retour de veille et arrêt du serveur. Mesurer latences, appels, octets, files, sessions SQL et nettoyage. Vérifier convergence et absence de boucle au repos. |
| Y16 | Rejouer les suites 02–08 applicables, diagnostics dont A06/A07, tests Node et Chrome, compilations Kotlin et TypeScript et build Vue. Comparer à la référence et expliquer les écarts. |

**Preuves intégrées indispensables.** Ajouter des scénarios durables Chrome → Ktor → PostgreSQL jetable avec contextes isolés et flux réels. Couvrir au minimum une surenchère distante avec prolongation puis résultat, un échange avec édition interrompue puis décision, et un résultat hors ligne avec acquittement sur deux appareils. Répartir au moins un parcours entre deux instances. Inclure un tiers sans droit. Contrôler aussi les lignes SQL avant et après, les trames autorisées expurgées et l’état DOM. Utiliser une horloge contrôlée pour les échéances.

Sur la fenêtre de preuve, interdire au test de déclencher syncMarket, une injection d’événement, un rechargement, une navigation de secours ou un clic Actualiser pour provoquer le changement attendu. Les actions métier, ouverture prévue du récapitulatif et tests explicites de reconnexion sont permis. Attendre une condition observable avec délai borné. Distinguer le temps d’attente du test de la latence mesurée. Conserver les anciens parcours de régression. Ne pas présenter une simulation comme preuve du transport.

## 7. Restitution

| Fichier | Attendu |
|---|---|
| marche-09-synthese.md | Verdict proposé, périmètre, résultats mesurés, prérequis et limites. |
| marche-09-recette.md | Référence, commandes reproductibles, Y01–Y16, parcours intégrés, chronologies commit → réception → rendu → acquittement, SQL, incidents et nettoyage. |
| marche-09-tests.csv | Passage, catégorie, suite, nom, durée, unité, statut. Inclure échecs intermédiaires, ignorés motivés, Node, diagnostics, JVM, Chrome simulé et builds. Dernier passage complet nommé verified. |
| marche-suivi.md | Historique, validation externe 08, état du 09, écarts et suites à donner. |
| marche-architecture.md | Producteurs, destinataires, contrats, cycle du flux et du relais, reprise, confidentialité, acquittement, limites et configuration locale. |
| marche-09-sources.zip | Sources et tests concernés, références nécessaires, inventaire et diff depuis l’état initial incluant non-suivis et suppressions, documents transverses, XML, journaux et chronologies expurgés. |
| marche-09-visuels.zip | PNG bureau et mobile indexés par test, compte synthétique, phase et nature réelle ou simulée. Inclure avant/après, diodes, grille stable, conflit, avis hors marché, accueil et récapitulatif. |

Contrôler les archives, chemins relatifs portables, cohérence du CSV avec les rapports UTF-8 et absence de double comptage des parcours intégrés JVM. Exclure secrets, JWT, données réelles, dépendances, caches, bases et builds. Arrêter les processus de test et vérifier les ressources libérées. Donner les sept chemins et les limites. Inscrire « À relire » si démontré ou « Partiel » en détaillant les manques. S’arrêter au 09.
