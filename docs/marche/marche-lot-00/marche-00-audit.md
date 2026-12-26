# Lot 00 · Audit de l’existant et architecture du marché

**Mission** — Établir comment intégrer le marché des transferts au projet Inazuma TCG et préparer le lot 01 à partir du dépôt réel et des métadonnées Supabase. L’agent travaille dans l’IDE. Ce lot se termine avec deux livrables documentaires.

| Entrée ou sortie | Rôle |
|---|---|
| [marche-ide.md](marche-ide.md) | Lire intégralement les 22 sections. Conserver les arbitrages du cahier des charges. |
| [marche-suivi.md](marche-suivi.md) | Lire l’avancement puis renseigner le lot 00 et sa transmission. |
| `marche-architecture.md` | Créer à côté de cette fiche. S’il existe, le compléter en préservant les décisions et les modifications locales. |

## 1. Limites de l’intervention

- Appliquer les instructions `AGENTS.md` du dépôt. Repérer le répertoire de ces documents, les modules concernés et la révision de départ. Relever les modifications locales existantes pour les préserver.
- Limiter les écritures au document d’architecture et au suivi. Conserver le cahier des charges et cette fiche intacts. Ne produire ni code applicatif, ni migration, ni modification de configuration. Ne lancer ni déploiement, ni commit, ni réinitialisation de la base.
- Utiliser le MCP Supabase en lecture seule. Identifier le projet « Inazuma TCG » et vérifier sa correspondance avec le dépôt avant d’inspecter le schéma. Consulter uniquement les métadonnées nécessaires. Ne consigner aucun secret, jeton, identifiant de compte réel ou enregistrement utilisateur.
- Si l’accès MCP est indisponible ou la cible incertaine, poursuivre l’analyse des migrations, modèles et tests du dépôt. Indiquer séparément les constats locaux, les faits confirmés sur Supabase et les vérifications manquantes. Ne jamais présenter les indications antérieures de la section 2 comme une observation du jour.
- Lire la section 1 comme la mission globale du projet. Dans cette conversation, exécuter uniquement l’audit. Ne pas commencer le lot 01.

## 2. Examiner les parcours et leurs points d’intégration

Pour chaque constat important, donner une preuve reproductible. Dans le dépôt, citer le chemin relatif et le symbole. En base, indiquer le nom qualifié de l’objet et la propriété vérifiée. Distinguer les éléments observés, les propositions et les inconnues. Regrouper les parcours réellement identiques.

### A. Architecture et accès aux données

Identifier les points d’entrée de l’application, les conventions du serveur Kotlin et du client Vue, les frontières transactionnelles, la gestion des erreurs, les migrations, les tests et la configuration. Suivre au moins une opération existante de l’écran jusqu’à la persistance. Identifier la source de l’identité authentifiée et du pseudonyme, les contrôles d’accès et les données renvoyées au client.

### B. Écarts entre le schéma et la cible

Comparer les sections 2 et 3 au dépôt et au schéma déployé. Couvrir les relations, colonnes, types, nullabilité, contraintes, index, suppressions en cascade, politiques d’accès et fonctions ou déclencheurs pertinents. Examiner en particulier `user_data`, `user_card`, `player_card`, `technique_learnt`, `lineup`, `lineup_player` et la définition effective de `detach_lineup_card`.

Inventorier chaque objet cible, y compris les associations, référentiels, historiques et notifications. Identifier les éventuels objets déjà présents sous un autre nom. Pour chaque écart, proposer de conserver, adapter ou créer l’objet. Signaler les conflits entre les migrations du dépôt et le schéma actif. Indiquer les garanties à assurer en base et celles qui exigent une transaction serveur.

### C. Soldes, exemplaires et compositions

- Repérer tous les chemins de dépense en `gold`, y compris les opérations hors marché, les écritures directes, les fonctions SQL et les traitements différés lorsqu’ils existent. Localiser le contrôle du disponible et le débit effectif. Repérer les écritures susceptibles d’écraser une réservation concurrente.
- Recenser les créations d’exemplaires, changements de propriétaire, consommations, fusions, transferts d’apprentissage, modifications des caractéristiques et incréments de matchs. Identifier où enregistrer le propriétaire initial et comment initialiser les exemplaires existants.
- Pour chaque chemin, préciser la règle de verrouillage, l’effet sur les offres non traitées ou refusées, les contrôles de propriété et le test de non-régression. Distinguer les effets du déclencheur des opérations applicatives. Vérifier la différence entre le délai de remise en vente et le verrouillage.

### D. Échéances, transactions et événements

Rechercher les mécanismes déjà disponibles pour la planification, l’horloge serveur, la reprise après interruption, les transactions concurrentes et la diffusion des événements. Proposer une seule architecture cohérente avec l’existant. Décrire l’ordre des accès aux annonces, exemplaires et soldes, les nouvelles vérifications dans la transaction et les effets autorisés après validation.

Analyser au minimum ces situations. Pour chacune, préciser le résultat attendu, le mécanisme garantissant ce résultat, le lot responsable et le test à écrire.

| Situation à examiner | Propriété à démontrer |
|---|---|
| Dépense hors marché et enchère simultanées | Le disponible reste suffisant pour toute opération acceptée. Une libération ne crédite jamais le total. |
| Enchère à 17 h 59 min 40 s pour une fin à 18 h, puis réveil de l’ancien traitement | Le serveur relit la fin repoussée à 18 h 00 min 40 s. Une ancienne échéance ne clôture pas l’annonce. |
| Deux vendeurs valident des offres partageant un exemplaire | Un seul engagement aboutit. Les offres incompatibles sont traitées dans leur intégralité. |
| Plusieurs offres validées à l’échéance puis une seule pendant la décision | La dernière offre reste en attente et devient automatiquement acceptée si elle subsiste seule à la fin. |
| Redémarrage après une clôture ou répétition d’un traitement | Aucun transfert, historique, paiement ou avis en double. |
| Suppression de l’annonce pendant l’absence du destinataire | L’avis utile est enregistré dans la transaction avant nettoyage. La diffusion intervient après validation. |
| Consultation anonyme, puis passage de l’annonce en décision privée | Les listes, détails et événements appliquent les mêmes droits et masquent les données confidentielles. |

### E. Client Vue et intégration des interfaces

Localiser les composants et pages cités dans les sections 10 à 20, dont `PlayerCardDetail`, `PlayerCardSelector`, `UserCardList`, `Collection`, `Fusion`, `LineupEditor`, `BadgeMax.vue`, `BadgeUpgrade.vue` et `ConfirmationDialog.vue`. Examiner leurs propriétés, événements, styles et usages réels. Identifier ce qui est réutilisable tel quel, à étendre ou à créer. Signaler les équivalents si les noms ont changé.

Préciser où gérer la sélection des exemplaires, le masquage des données privées, les filtres cumulés sur un même exemplaire, la pagination stable, le décompte local, l’actualisation ciblée, la conservation de la saisie et la restauration du défilement. Séparer les données de session, les préférences locales par compte et les notifications temporaires en base.

## 3. Structure attendue de marche-architecture.md

Rédiger en français. Organiser la note pour qu’une nouvelle conversation puisse démarrer le lot 01 sans refaire l’audit. Éviter la recopie des 22 sections.

1. **Synthèse et fiabilité des constats.** Révision, sources inspectées, limites d’accès et verdict sur le démarrage du lot 01. Distinguer ce qui bloque la conception, l’écriture des migrations ou seulement leur application.
2. **Cartographie de l’existant.** Tableau par parcours avec points d’entrée, symboles, objets SQL, effet actuel, adaptation et lot responsable. Inclure les services et composants réutilisables.
3. **Écarts et ordre des migrations.** Tableau par objet avec preuve locale, constat Supabase, cible, action et contrôle attendu. Préciser initialisation, ordre des dépendances, index justifiés par les accès, vérification sur base isolée et stratégie de reprise. Rester au niveau de la conception.
4. **Décisions d’architecture.** Pour chaque choix important, indiquer la contrainte observée, la solution retenue, sa justification et ses conséquences. Décrire les responsabilités communes, les transactions, la concurrence et les échéances. Ne proposer une nouvelle dépendance que si son besoin est établi.
5. **Contrats entre lots.** Décrire les opérations et événements nécessaires, leur producteur, leurs destinataires, leurs données minimales, leurs conditions d’accès et les erreurs métier utiles à l’interface. Distinguer dès les lots 02 à 04 la production des événements, la conservation des résultats et la diffusion traitée au lot 09.
6. **Couverture et tests.** Associer chacune des sections 1 à 22 à un lot responsable, aux éventuels lots consommateurs et à une vérification concrète. Inclure les cas de concurrence ci-dessus. Identifier les commandes de test existantes et distinguer celles exécutées de celles proposées.
7. **Transmission au lot 01.** Dresser la liste ordonnée des objets et fichiers concernés, les vérifications préalables manquantes et les seules décisions utilisateur encore indispensables. Fournir une recommandation pour chaque arbitrage réel.

## 4. Contrôle de fin du lot 00

- [ ] Les 22 sections ont un responsable et un contrôle prévu.
- [ ] Les constats renvoient à des symboles ou objets vérifiables. Chaque point manquant est identifié avec son impact.
- [ ] Les chemins de dépense et de mutation des exemplaires sont recensés. Les effets de la base et de l’application sont distingués.
- [ ] Le plan du lot 01 couvre toutes les entités cibles, les modifications de l’existant et l’initialisation des propriétaires.
- [ ] Les scénarios concurrents, le redémarrage, la confidentialité et les notifications après suppression ont une stratégie de vérification.
- [ ] Le suivi indique le résultat réel, les limites et la prochaine action. Les seuls changements imputables à l’audit sont documentaires.

Contrôler l’état final du dépôt par rapport à l’état initial, y compris les nouveaux fichiers. Dans la réponse, résumer les décisions majeures, les éventuels obstacles et la portée exacte des vérifications. Signaler « Partiel » si une source indispensable reste inaccessible, en précisant ce qui peut avancer. Sinon, proposer le lot à la relecture. S’arrêter à cette étape.
