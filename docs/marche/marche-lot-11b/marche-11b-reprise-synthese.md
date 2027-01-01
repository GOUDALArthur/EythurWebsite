# Marché 11B · synthèse de reprise

**Démarrage local validé sur ce poste sous Windows.** Deux sessions successives Gradle et Vite ont permis la connexion de deux comptes sur le marché, la réception d’une enchère, la reprise après coupure et une nouvelle connexion après la fin des vérifications. Le banc est arrêté. Lancer `tools/market11b/bench.ps1 start` depuis PowerShell selon le guide puis utiliser `stop` depuis un deuxième terminal.

| Réserve | Verdict et portée |
|---|---|
| Démarrage interactif | Validé avec PostgreSQL 17.12, JDK 21, Node 24, Edge et dépendances locales déjà installées. Installation sur poste vierge non éprouvée. IntelliJ, interface non testée. |
| Isolation et comptes | 2 000 golds pour Alpha et 777 pour Beta. Formulaire normal, publication par API depuis le contexte Beta, rendu côté Alpha. CSP vérifiée hors Playwright. Le contrôle automatique d’exécution a refusé les deux commandes tentant de précharger des VITE_* de test. L’environnement filtré, les origines effectives et l’absence de .env sont vérifiés séparément. |
| Relais | Validé sur serveur Gradle. Annonce unique aux prix 25, 35, 55 puis 75. Barrière PostgreSQL avant mutation silencieuse et nouvelle connexion physique. Coupure SSE HTTP distincte et refus CORS sur 5184. Aucun changement de rythme produit. |
| Arrêt | Deux arrêts et une interruption volontaire contrôlés. Aucun des six ports du banc à l’écoute au relevé final. Arrêt forcé du superviseur hors garantie. |
| Compilation | Gradle et vite build réussis. **npm run build reste en échec, code 2**, avec 13 erreurs axios dans PCM. Le lanceur test renvoie donc 1. PCM inchangé. |
| Restitution | Diff de reprise vérifié contre l’état reçu, fichiers nouveaux inclus. Base exacte avant 11B indisponible. Le diff corrompu de l’original reste historique. |

## Décomptes distincts

- Initial corrigé, 38 XML lisibles en incluant les essais, dont 17 finaux. 133 JVM, 84 Node et 10 autres réussites donnent **227 réussites distinctes**, une vérification TypeScript en échec et une simulation Fusion non rejouée. continuousAckCheck compte cinq tests et une suite. Les trois durées forfaitaires de 100 et 500 ms sont retirées.
- Passage `reprise` du CSV, **225 réussites et un échec**. Les 17 XML donnent 134 tests JVM réussis. Les 15 journaux Node donnent 84 tests réussis. S’y ajoutent les quatre simulations, vite build, buildFatJar et le refus attendu du JAR sans relais local. Les scénarios navigateur embarqués sont déjà comptés dans les XML.
- Les passages `session` et `redemarrage` contiennent chacun trois contrôles réussis, et `erreur` un contrôle de nettoyage réussi. Ils restent séparés de la campagne des suites. Les passages intermédiaires et essais échoués sont conservés sans addition aux résultats finaux. Les chemins CSV sont relatifs à la racine du ZIP extrait.

Les cinq originaux et les travaux 11A sont conservés. Aucun changement de règle métier, d’authentification produit ni de schéma du projet. Aucun déploiement, ajout à l’index ou commit. Arrêt pour revue externe du 11B.
