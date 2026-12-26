# Marché des transferts · Recette du lot 02

25 décembre 2026 · **À relire** · Revue locale du lot 02 sur HEAD `9749bd116c5171cab4ffdfdcb544c08090b5d436` et travaux locaux préexistants. Voir la [fiche](marche-02-core.md) et les [décisions du §4](../marche-architecture.md).

## Cible et reproduction

- Seul AGENTS.md racine trouvé. La consigne spécifique interdit tout accès distant. Pas de MCP Supabase. Vérification du schéma par les scripts locaux, les métadonnées consignées au lot 01 et les deux chemins de reconstruction PostgreSQL. Aucun démarrage du serveur complet configuré pour les bases externes.
- Procédure [du lot 01](../../marche-deploiement.md) sous Windows, JDK 21, Node 24, PostgreSQL 17.12 jetable. Installation temporaire de `@embedded-postgres/windows-x64@17.12.0-beta.19` et `pg@8.23.1`, initdb UTF8, pg_ctl, 127.0.0.1:55741. Vérification de l’IP, du nom `inazuma_market_disposable` et du chemin absolu de data avant la référence et les relances. Cluster maintenu entre les itérations, bases distinctes créées et supprimées par cas. Contrôle final, seules postgres, template0 et template1 subsistent. Arrêt confirmé par pg_ctl -m fast -w stop. Port transmis uniquement aux tests par `INAZUMA_TEST_PG_PORT`.
- Propriétaire de test postgres. Hikari limité à trois connexions applicatives, `options=-c role=service_role -c lock_timeout=8000`, contrôle de current_user. Ce rôle local BYPASSRLS reçoit par défaut ALL sur les tables, séquences et fonctions du schéma public, USAGE du schéma et EXECUTE de fuse_card. Après migration, les retraits du lot 01 interdisent notamment UPDATE et DELETE de l’historique et du témoin, ainsi que l’écriture des référentiels. Les fonctions invoker exécutent acquisition, détachement et fusion avec ces droits. Les connexions de création et d’observation sont distinctes du pool.
- Depuis backend-root, référence puis recette finale par `.\gradlew.bat test :site-backend:compileKotlin --rerun-tasks`. Itérations par `.\gradlew.bat :inazuma-tcg:test --tests "*MarketCoreTest"`, `.\gradlew.bat :inazuma-tcg:test` et `.\gradlew.bat :site-backend:compileKotlin`. Lecture de chaque `inazuma-tcg/build/test-results/test/TEST-*.xml` via `[xml](Get-Content -Raw -Encoding utf8 $_.FullName)`. Contrôler aussi les ignorés, les tests PostgreSQL dépendent du port.
- Depuis frontend, `node --test tests/*.test.mjs`, `npm.cmd run build -- --outDir <dossier temporaire neuf>` et `node tests/fusion.browser.mjs`. Dépendance playwright-core installée hors dépôt par npm --prefix et résolue via NODE_PATH. Chrome avec Vite local et API simulée. Aucun écrasement de dist.

## Résultats

Référence de 21 succès, zéro erreur, échec ou test ignoré. A a passé 4 tests ciblés. Pendant B, 29/30 sur une itération, la fixture des extensions manquait de colonnes pour le parcours d’achat. Correction dans core.sql, 10/10 ciblés avec la garde du retour. C a passé 14/14 puis 15/15 avec la vérification des contraintes et du changement de tête. Les premières compilations ont aussi permis de corriger la propriété de reprise d’Exposed 0.48 et une expression when de test. Aucun test retiré.

Compilation du serveur réussie. Rapports finaux, 36 exécutés, 36 réussis. Auth et site-backend sans sources de test. Avertissements de dépréciation Gradle et appel sûr superflu préexistant dans PositionDTO.kt.

| Suite | Tests | Succès | Échecs | Erreurs | Ignorés |
|---|---:|---:|---:|---:|---:|
| MarketPostgresTest | 12 | 12 | 0 | 0 | 0 |
| MarketCoreTest | 15 | 15 | 0 | 0 | 0 |
| LineupPostgresTest | 1 | 1 | 0 | 0 | 0 |
| LineupRulesTest | 4 | 4 | 0 | 0 | 0 |
| TechniqueTransferTest | 4 | 4 | 0 | 0 | 0 |

Frontend, neuf tests Node réussis dont la précision JSON, zéro ignoré ou échec. Vue-tsc et Vite réussis en sortie temporaire. Deux passages Chrome réussis, notamment sélection, confirmation, conflit et reprise de fusion, retour Collection et dimensions de grille. Le navigateur utilise une API simulée. Aucun test d’authentification distante. Contrôle statique de la frontière debug, JWT et sujet UUID, callback ADMIN du serveur avant transaction et 403 en cas de refus. Les tests de services emploient des UUID locaux.

## Correspondance avec la recette

| Groupe | Vérifications dans MarketCoreTest |
|---|---|
| A1 | Profil absent, 5 milliards réservés, disponible nul, Long.MAX_VALUE et dépassement refusé. FusionRequest numérique puis décimal cité, id 9007199254740993, test Node de lecture, routage et réémission. |
| A2 | 100, réservations 30 et 40 dont décision, débit de 31, mauvaise libération et remplacement insolvable refusés. Libération puis vente, 60/0 et 40, jetons et badges intacts, second règlement impossible. outbidAndIntegrity vérifie aussi le changement de tête et la somme par compte. |
| A3 | Ouverture en concurrence avec 70 réservés. Évolution forcée du prix de 10 à 31, gain 50, contrôle du solde, du token, de la carte et de son historique. Refus à 30 disponibles sans mutation. Deux écritures debug simultanées refusées et retrait à la borne accepté. |
| A4 | Comparaison ci-dessous. C3 et C4 vérifient la remise des événements après validation. |
| B1 | Favori, lecture match sans effet, enregistrement et duplication sous verrou. Refus d’apprentissage, transfert source ou cible, fusion des deux côtés, maîtrise et suppression. 7 → 8, puis cession, placements retirés, technique et effet conservés. |
| B2 | Deux validations sur carte commune, une seule gagnante. Offre perdante et associations supprimées, refus conservé, autres cartes libres. Panne injectée après nettoyage et rollback. |
| B3 | Sauvegarde concurrente, A → B → C, retour à A sur un seul membre refusé. Propriétés, historique, placements et apprentissages relus. |
| B4 | Maîtrise et badges, révisions et horodatages, confirmation périmée, transfert et apprentissage réels, refus maintenu à la cession puis supprimé à destruction. Fusion sous rôle de service sans héritage du donneur. |
| B5 | Acquisition des deux côtés en B1, vente et échec en A2, annulation programmée, aucune offre, refus conservé, dernier retrait en décision et délai antérieur de l’offrant. Publication et proposition distinguées à la borne exacte. |
| C1 | 12 h, 12 h 01, 29/30 min, deux prolongations, borne exclusive, décision recalculée, pas exact et dépassement. Attente réelle observée par pg_blocking_pids avant avancée de l’horloge. |
| C2 | Gestionnaire synthétique, racine non prise en charge intacte, ancien réveil, rollback avant commit, deux réveils concurrents, reprise de trois phases, redémarrage puis arrêt de la coroutine. Transition due validée malgré le refus de la commande tardive. |
| C3 | Rejeu concurrent, divergence, expiration après purge, panne transactionnelle, panne de diffuseur après commit, 40001 et 40P01 injectés. Une mutation validée. |
| C4 | Deux destinataires d’un événement avant suppression, dédoublonnage, reconnexion, acquittement ciblé, J+7 exact, purge, annulation volontaire éphémère, absence de signal après rollback. |

acquisitionGuard utilise deux bases sans annonce. Une insertion ordinaire validée active market_activity via market_acquire et user_card_owner et condamne le rollback. Une insertion annulée laisse le témoin vide et le retour SQL réussit. La reprise initiale des propriétaires précède le déclencheur du témoin.

## Contention

Les courses à deux utilisent CyclicBarrier puis deux sessions réellement bloquées, contrôlées dans pg_locks avant libération par la connexion témoin. Attente de la barrière et de l’observation limitée à 5 s chacune, verrous à 8 s, futures à 20 s. État final relu depuis une transaction indépendante. C1 utilise directement la relation de blocage. A4 utilise trois travailleurs, 30 lectures de préchauffage et 40 ajustements par travailleur et par scénario. Le temps inclut la prise des verrous et la lecture du compte FOR UPDATE, hors acquisition de connexion. Débit de bout en bout, 120 opérations par ligne. Les jeux de services viennent de core.sql et des méthodes de préparation, jamais de market-volume.sql, réservé aux plans du lot 01.

| Comptes | Verrou global | Moyenne µs | P95 µs | Opérations/s | Reprises observées |
|---|---|---:|---:|---:|---:|
| Indépendants | Non | 264 | 328 | 1 422 | 0 |
| Indépendants | Oui | 1 579 | 1 755 | 1 238 | 0 |
| Partagé | Non | 1 234 | 1 379 | 1 479 | 0 |
| Partagé | Oui | 1 419 | 1 677 | 1 371 | 0 |

Les débits locaux de transactions courtes sont sensibles au démarrage des threads, au JIT et à la charge de la machine. Le verrou global impose une attente aux comptes indépendants. D’où la séparation des écritures de compte, des évolutions compatibles en parallèle et des mutations de relations exclusives. La contention entre deux mutations de relations indépendantes reste possible. Refaire la mesure sur les parcours complets quand les moteurs existeront.

## Contrats pour les lots 03 et 04

Dans le module Kotlin Inazuma, services internes sans route générique. Injecter les mêmes MarketRules et UserRepository que dans InazumaModule. Utiliser uniquement le sujet JWT. Évaluer les droits liés au rôle et résoudre les éventuels pseudonymes hors transaction. Revalider dans la transaction les droits métier, l’état, l’identité du propriétaire et les versions examinées.

### Transaction, ordre et révisions

- `marketWrite(graph = false, evolution = false, clock = null) { ... }` est la frontière externe, avec récepteur MarketTx. Pas d’imbrication de cette frontière. Les appels Exposed du même module réutilisent la transaction. Les requêtes SQL spécialisées utilisent la même connexion JDBC. Aucun appel réseau ni attente utilisateur dans le bloc. READ COMMITTED, lock_timeout 8 s, trois tentatives au total uniquement pour 40001 et 40P01. Relancer toute la découverte après annulation. Ne jamais absorber une exception après la première écriture.
- `graph=true` prend le verrou exclusif avant la découverte, `evolution=true` seul la variante partagée pour les évolutions qui ne changent aucune association. Sans ces options, pas de verrou global. `owners(Collection<UUID>)` verrouille par UUID trié et dédupliqué. Découvrir tous les comptes avant le premier appel. Un élargissement tardif provoque une annulation, reprendre depuis la découverte. `references(cards, root)` stabilise annonces, sous-types et offres par id croissant, puis verrouiller comptes, cartes et stocks dans cet ordre. Charger les DAO après attente. La sauvegarde des équipes partage la clé propriétaire. Le graphe exclusif rend stables les ensembles lus avant verrouillage des lignes.
- `MarketTx.revise(ad, expected?)` incrémente et vérifie la version si fournie. `CardReferences.changed(tx, created?)` incrémente les offres survivantes et actualise updated_at avec l’heure effective, puis révise les racines affectées. Une nouvelle racine et une nouvelle offre commencent à 1. Capturer les références avant une cascade. Pour une édition ou décision, comparer aussi la version du détail relu sous verrou. Ne pas supposer que les numéros sont consécutifs pour une commande composée.
- Les conflits connus 23505, 23503 et 23514 sont traduits selon la contrainte ou le diagnostic du déclencheur du lot 01. MarketConflict donne un code stable et un 409. Les erreurs inconnues remontent au serveur avec 500 générique au client. Les refus préexistants gardent leur réponse métier.

### Comptes et cartes

- `UserService.findDataById(UUID)` donne total, lockedGold et availableGold ou null. `UserRepository.findByIdForUpdate` précède `MarketTx.spend(account, amount)` ou `adjust(account, quantity, absolute, gold)`. Aucun profil ni crédit initial ajouté. Prix du booster évolué contrôlé avant gains. Les montants, soldes et compteurs de matchs sont Long. Les quantités de manuscrits, coûts d’apprentissage, rangs et tailles des listes restent aux types des parcours existants, avec garde de dépassement des stocks.
- Dans `with(GoldService(users))`, appeler sur MarketTx `changeLeader(ad, expected: Leader?, next: Leader?, anonymous = false, sell = false)`. Leader contient buyer UUID et amount Long. Le maximum de bid et current_price doivent correspondre à expected. Le remplacement écrit la mise et le prix, libère la tête précédente et réserve la suivante. Ne pas réinsérer la mise. Le moteur 03 doit vérifier participation, antériorité, montant minimum, réserve et dates. Pour libérer, next null. Pour payer, ajouter sell=true. Appeler ensuite unsold ou transfer avec le bon acheteur et supprimer la racine dans cette transaction. Une clôture incomplète échoue. En vente, le lot 03 doit aussi écrire auction_sale et les avis avant nettoyage.
- `MarketCards(rules).unavailable(tx, owner, cards, publication, recipient?)` retourne seulement les motifs par id. Fournir l’identité du destinataire résolue côté serveur. `publish(tx, ad, owner, cards)` suit la création parent/enfant et crée to_sell. `validate(tx, ad, offer, expected)` traite une offre PENDING de version attendue. `releaseOffer(tx, ad, offer, withdraw)` supprime ou refuse sans changer le délai de l’offrant. `transfer(tx, ad, buyer, offer?)` accepte les deux lots ou une vente payée. `unsold(tx, ad, cancelled)` détermine le délai vendeur depuis la phase et les offres encore présentes. Libérer d’abord les autres offres validées. Conserver les refus jusqu’au calcul puis supprimer ad en dernier. Les opérations ne remplacent ni les décisions ni les contrôles d’accès des moteurs.
- SQL garde l’historique, l’invalidation des équipes, le nettoyage des offres à destruction et la fusion. Kotlin recalcule les équipes après fusion, les badges après progression, et retire les offres PENDING concurrentes à engagement ou cession. Aucun chemin d’incrément de matchs trouvé. `MarketTx.played(owner, cards)` sous protection evolution ajoute exactement un match aux exemplaires distincts possédés. Aucune route, aucun incrément à la consultation.

### Horloge, répétitions et résultats

- Charger `inazuma.market` depuis market.conf inclus par application.conf. Durées de début, fin, décision et revente en heures, respectivement `start-hours=12`, `end-hours=24`, `decision-hours=2`, `resale-hours=72`. Autres valeurs fonctionnelles `minimum-minutes=30`, `extension-seconds=60`, `bid-step=1` gold, `bid-percent=5`, `lot-limit=16`, `notice-days=7`. Choix techniques `command-minutes=60`, `poll-ms=1000`, `batch=30` par phase et par purge.
- `MarketTx.now()` lit clock_timestamp() ou l’horloge injectée. `rules.schedule(at, delayMinutes, durationMinutes)` retourne Window. Utiliser open(at), extended(at,rules) seulement sur mise acceptée et decision(rules) sur la dernière fenêtre. `rules.nextPrice(price)` emploie le plafond exact.
- `MarketDeadlines.register(type, handler: MarketTx.(Deadline) -> Unit)` avant start dans InazumaModule. Chaque gestionnaire avance phase et version ou supprime la racine. `wake(id)` relit après verrouillage et rattrape jusqu’à trois phases dans une transaction. Au démarrage, puis après chaque pause, sweep purge et traite les échéances des types enregistrés. Aucun gestionnaire de dénouement livré. L’arrêt Ktor annule et attend le traitement avant fermeture du pool.
- Encadrer une commande de participation par `deadlines.guarded { commands.execute(actor, key, operation, normalized) { ... } }`. Dans le bloc non rejoué, appeler `deadlines.current(this, id, actor, selection)` avant mutation. Cette lecture verrouille aussi les participants et les cartes sélectionnées. Contrôler ensuite phase, horaire et versions. Si la transition est due, la commande est annulée, guarded invoque wake séparément puis signale phase_changed.
- `MarketCommands.issue(at)` utilise l’heure serveur et inscrit l’expiration en millisecondes dans l’UUID v8. Changer la date change la clé. Le serveur refuse une expiration passée ou trop éloignée. Utiliser un JsonObject typé avec valeurs par défaut explicites et ensembles triés par le moteur. Clés d’objets triées récursivement avant empreinte SHA-256 avec sujet et opération. Succès persistant minimal `{"ok":true}`, sans droit sur un détail devenu privé. Aucune mutation rejouée ni échec enregistré.
- `MarketNotifications.record(tx,event,recipient,type,models,amount?,given)` avant suppression, même UUID stable pour les deux destinataires, modèles répétés pour les quantités, montant en vente, lot cédé en échange. `pending(actor)` relit les avis privés, `acknowledge(actor,presented)` supprime les seuls id présentés, purge à sept jours. `tx.events` déduplique les invalidations locales, remise à MarketEvents.listeners après commit. Une exception du diffuseur ne déclenche aucune reprise. L’annulation volontaire reste uniquement éphémère. Le futur transport doit revalider chaque destinataire et synchroniser les avis après reconnexion.

## Limites et bascule

Serveur incompatible avec une base sans migration 01, y compris les lectures d’inventaire et les purges. Suivre la procédure de maintenance du lot 01 après autorisation séparée, vérifier restauration, rôle JDBC, agrégats et schéma effectif, suspendre les écritures, appliquer le seul marché sur le schéma actif compatible, contrôler puis installer serveur et frontend compatibles avant réouverture. Aucune opération distante réalisée. Ne pas forcer le retour après activité.

Les consommateurs historiques conservent leurs identifiants numériques sûrs. Les valeurs dépassant la précision de JavaScript circulent comme chaînes décimales dans le client, y compris lors du retour par URL et du renvoi en JSON. Certaines annotations historiques d’id restent number. Traiter ces clés comme opaques et utiliser le décodeur Inazuma, jamais une conversion arithmétique implicite. Les autres modules ne sont pas modifiés par ce décodeur. Les catalogues auxiliaires de test sont réduits aux colonnes des services, sans certification de leurs types distants. Le rôle JDBC réel, le premier crédit hors dépôt, les délais de production et le fonctionnement multi-instance restent à vérifier avant bascule. Aucun moteur complet, écran, transport SSE, commit ni déploiement.

## Revue des fichiers

Comparaison avec la copie de travail initiale, y compris les sources non suivies. La visibilité du seul utilitaire database de MarketPostgresTest est élargie pour la réutilisation. Les douze tests et les six fixtures du lot 01 restent intacts. Le test historique de composition reçoit trois tables vides de liaison dans sa base minimale. Les tests de services emploient la migration réelle. Aucune migration modifiée.

Contrôles par git status --short -uall, diff ciblé, comparaison des ajouts et relecture de la fiche. Le contrôle large signale deux espaces de fin dans BoosterOpeningAnimation.vue (162, 198) et une ligne finale dans Home.vue (188), préexistants et hors des modifications du lot. Aucun défaut d’espacement sur les ajouts du lot. Les créations suivantes incluent les fichiers non suivis propres au lot.

### Créations

- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/GoldService.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/MarketCards.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/MarketCommands.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/MarketDeadlines.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/MarketNotifications.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/MarketRules.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/MarketTransactions.kt`
- `backend-root/inazuma-tcg/src/main/resources/market.conf`
- `backend-root/inazuma-tcg/src/test/kotlin/inazuma/service/MarketCoreTest.kt`
- `backend-root/inazuma-tcg/src/test/resources/core.sql`
- `docs/marche/marche-lot-02/marche-02-recette.md`
- `frontend/src/modules/inazuma-tcg/utils/exactInteger.ts`
- `frontend/tests/exactInteger.test.mjs`

### Modifications, y compris les fichiers initialement non suivis

- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/controller/DebugRoutes.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/database/DatabaseFactory.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/dto/BoosterDTO.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/dto/DebugDTO.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/dto/TechniqueLearningDTO.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/dto/UserCardDTO.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/dto/UserDataDTO.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/entity/BoosterEntities.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/entity/InventoryEntities.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/InazumaModule.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/repository/LineupRepository.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/BoosterService.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/DebugService.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/InventoryTechniqueService.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/LineupService.kt`
- `backend-root/inazuma-tcg/src/main/kotlin/inazuma/service/UserCardService.kt`
- `backend-root/inazuma-tcg/src/test/kotlin/inazuma/service/LineupPostgresTest.kt`
- `backend-root/inazuma-tcg/src/test/kotlin/inazuma/service/MarketPostgresTest.kt`
- `backend-root/site-backend/src/main/kotlin/Routing.kt`
- `backend-root/site-backend/src/main/resources/application.conf`
- `docs/marche/marche-architecture.md`
- `docs/marche/marche-suivi.md`
- `frontend/src/lib/api/api.ts`
- `frontend/src/modules/inazuma-tcg/components/BoosterPack.vue`
- `frontend/src/modules/inazuma-tcg/components/BoostersGroup.vue`
- `frontend/src/modules/inazuma-tcg/components/DebugMenu.vue`
- `frontend/src/modules/inazuma-tcg/components/PlayerCardDetail.vue`
- `frontend/src/modules/inazuma-tcg/services/debugService.ts`
- `frontend/src/modules/inazuma-tcg/types/booster.ts`
- `frontend/src/modules/inazuma-tcg/types/boosterOpeningResult.ts`
- `frontend/src/modules/inazuma-tcg/types/debug.ts`
- `frontend/src/modules/inazuma-tcg/types/techniqueLearning.ts`
- `frontend/src/modules/inazuma-tcg/types/userCard.ts`
- `frontend/src/modules/inazuma-tcg/types/userData.ts`
- `frontend/src/modules/inazuma-tcg/utils/placement.ts`
- `frontend/src/modules/inazuma-tcg/views/BoostersHome.vue`
- `frontend/src/modules/inazuma-tcg/views/Collection.vue`
- `frontend/src/modules/inazuma-tcg/views/Fusion.vue`
- `frontend/src/modules/inazuma-tcg/views/LineupEditor.vue`
