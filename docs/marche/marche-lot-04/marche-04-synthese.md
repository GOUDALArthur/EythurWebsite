# Lot 04 · Synthèse de transmission

26 décembre 2026 · **Lot 03 validé localement · Lot 04 à relire**

Les deux moteurs partagent les commandes, les règles et le travailleur. Les échanges ne déplacent ni monnaie ni badge. À la fin de l’ouverture, le serveur refuse les offres en attente avant de compter les engagements. En décision, passer de deux validations à une laisse le choix ouvert. Si cette offre est encore seule à la dernière échéance, le serveur l’accepte. Le transfert des deux lots et les deux avis durables sont atomiques.

La [recette](marche-04-recette.md) distingue les cinq échecs initiaux R1–R3 et leurs corrections, les tests T01–T16, les simulations et les limites. La [preuve anonymisée par test](marche-04-tests.csv) identifie le dernier passage par **verified**. Les sept XML finaux donnent 79 succès, aucun échec, erreur ou ignoré. Les neuf tests Node et les contrôles Vue, Vite et Chrome ont réussi. Sur trois connexions et une annonce partagée, 108 demandes de remplacement de souhaits ont produit 36 succès et 72 conflits, soit 616,45 demandes/s et 205,48 succès/s. Pour 40 offres, la médiane mesurée est passée de 26,714 à 13,229 ms après regroupement des libérations.

## Périmètre des sources

L’[archive](marche-04-sources.zip) se lit depuis la racine du dépôt. Son inventaire distingue créations, modifications locales et références inchangées. Le diff joint compare les fichiers à la copie initiale, y compris les sources non suivies. **Aucune suppression** dans cette intervention. Les 77 modifications, deux suppressions, un renommage modifié et 656 fichiers non suivis initiaux sont antérieurs au lot.

- Dans backend-root/inazuma-tcg/src/main/kotlin/inazuma, création de controller/MarketHttp.kt, controller/TradeRoutes.kt, service/TradeService.kt et service/TradeDetail.kt. Adaptation de InazumaModule.kt et controller/AuctionRoutes.kt. Dans service, corrections de GoldService.kt, MarketDeadlines.kt, AuctionDetail.kt et AuctionService.kt, protection des échéances et libérations dans MarketCards.kt, DebugService.kt et LineupService.kt.
- Dans src/test/kotlin/inazuma/service, création de MarketScenario.kt et TradeTest.kt. Adaptation de AuctionTest.kt, MarketCoreTest.kt et de la fixture réduite de LineupPostgresTest.kt. Les ressources SQL, migrations et paramètres fournis comme contexte sont inchangés.
- Dans docs/marche, suivi, architecture, cette synthèse, recette, relevé et archive. Aucun changement de composant Vue. Aucun commit ni déploiement.

La revue doit tenir compte des limites locales. Auth et diffusion réelles ne sont pas exercées. Vérifier séparément la capacité des vendeurs existants et les droits JDBC avant toute bascule autorisée. Arrêt après le lot 04.
