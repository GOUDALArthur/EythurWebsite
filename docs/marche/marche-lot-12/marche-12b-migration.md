# 12B · Migration et restauration sur PostgreSQL jetable

## Point de départ

Les chemins Kotlin et SQL sont relatifs à backend-root/inazuma-tcg. Le contrat local avant évolution est reproduit dans src/test/resources/technique-11b.sql. On y trouve la clé (user_id uuid, card_id bigint), la FK vers technique_card.id avec ON UPDATE CASCADE, deux smallint obligatoires, détenu par défaut à zéro et au plus égal au cumul, obtained_at timestamptz obligatoire par défaut now(). L’ancien core.sql utilisait int, timestamp sans zone et une table sans clé. Le nouveau core.sql conserve les données de scénario et s’exécute après la fixture structurelle. Le mapping InventoryTechniques utilise timestampWithTimeZone et une date générée en base.

Le périmètre est celui du banc 11B. Aucune consultation de Supabase, aucune hypothèse de parité complète du catalogue, des privilèges ou des données distantes. Décision 339 appliquée aux données synthétiques préexistantes, sans lecture des maîtrises pour calculer C.

## Lancement contrôlé

Depuis la racine Windows avec les dépendances hors ligne 11B, Node 24, JDK 21, Python, Edge et PostgreSQL 17 disponibles. Les commandes de session utilisent deux terminaux. Lancer les modes de test séparément. Le mode stock est indépendant de la session interactive.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/market11b/bench.ps1 stock -Lot12B
powershell -NoProfile -ExecutionPolicy Bypass -File tools/market11b/bench.ps1 test -Lot12B
powershell -NoProfile -ExecutionPolicy Bypass -File tools/market11b/bench.ps1 start -Lot12B
# Autre terminal, après affichage de l’URL
powershell -NoProfile -ExecutionPolicy Bypass -File tools/market11b/bench.ps1 learning -Lot12B
powershell -NoProfile -ExecutionPolicy Bypass -File tools/market11b/bench.ps1 check -Lot12B
powershell -NoProfile -ExecutionPolicy Bypass -File tools/market11b/bench.ps1 stop -Lot12B
```

Utiliser le commutateur du lot pour la suite complète. Il écarte les scénarios historiques de réinstallation ou de rollback du marché initial. La commande test peut rendre un code non nul même quand les contrôles de stock passent, voir recette. Exécuter learning et check une fois sur une session neuve. Le premier consomme chez Beta, le second agit sur une autre carte joueur.

tools/market11b/bench.py construit une copie temporaire, prend une liste blanche de variables, désactive les téléchargements npm et Gradle, écarte les .env, compile PgE2eHelper.java puis initialise un répertoire neuf. Le lanceur contrôle les ports avant ouverture. Le PostgreSQL trust du banc n’écoute que sur 127.0.0.1. Réserver son usage à un poste de confiance. Test complet sur 55432, session et banc ciblé sur 55434. Auth synthétique sur 54321, Vite sur 5183, témoin CORS sur 5184, Ktor sur 18082 car 8080 était déjà occupé. Le processus existant n’a pas été arrêté.

PgE2eHelper confronte le chemin réel et le system_identifier lu dans pg_control à pg_control_system(), contrôle adresse, port, nom inazuma_market_disposable, postgres et bases système. Après création, il vérifie bench_auth, bench_tcg et les rôles postgres, anon, authenticated, market_inherited et service_role. Les tests JVM créent ensuite leurs bases temporaires par scénario. Les preuves setup.log et verify.log dans preuves/browser2, preuves/final et preuves/stock donnent les identifiants réels. cleanup.json concerne uniquement les ports et racines du passage. Les journaux sont conservés à part. Les copies témoins réutilisent le contrôle du helper reçu, moins bavard.

## Chemins vérifiés

1. **Neuf** — PgE2eHelper.setup construit sur base vide la fixture marché, les prérequis, les données puis le marché initial une seule fois. Il pose ensuite technique-11b.sql, core.sql et la migration incrémentale. SiteBackendLocalBenchTest installe aussi la structure et la migration sur son profil minimal, sans scénarios core.
2. **Mise à niveau** — MarketPostgresTest.database fournit une base 11B. MarketScenario, MarketCoreTest et MarketRestartRecoveryTest chargent la structure technique puis core et le seul delta 12B. TechniqueStockTest exerce aussi le delta sur un stock antérieur explicitement peuplé. Sur 11B constitué, ne relancer ni les fixtures, ni le marché initial, ni son retour arrière.
3. **Delta** — migrations/20261229120000_technique_stock.sql, transaction unique, verrou exclusif sur le stock. Vérification des clés et types essentiels, élargissement à integer, ajout conditionnel de quantity_consumed et quantity_bound avec zéro obligatoire. Aucun recalcul des valeurs déjà présentes. La contrainte impose B et C non négatifs, B ≤ H et H::bigint + C ≤ O. Les quatre entiers sont bornés par 2 147 483 647. Une valeur négative incompatible bloque la migration. Aucune correction implicite.
4. **Relance** — B02 simule une interruption par annulation explicite du préfixe de migration puis relance, avant et après renseignement. B05 recommence après un vrai débit et une liaison. Comparaison du stock complet, dates comprises, et relecture du même reçu. Ces scénarios ciblent les interruptions transactionnelles, sans prétendre réparer une installation manuelle partielle de structure inconnue.

## Garanties et limites

| Niveau | Contrôle |
|---|---|
| Tables | PK par parent et modèle sur to_sell_technique, to_form_technique et trade_wish_technique. FK vers ad, trade_offer, ad_trade et technique_card. Quantités effectives 1..16, souhait strictement positif bigint. auction_sale_technique garde prix, date et une unité. Aucune identité de propriétaire dans les ventes. |
| Stock et temps | technique_delay référence le stock par la paire, unicité par échéance. technique_allocation référence tranche et ligne d’offre. Une suppression de ligne d’offre retire ses imputations. Pour purger une tranche expirée, retirer d’abord ses imputations dans la même transaction. L’échéance est logique même sans purge. Index inversés par édition, offre, date et clé de stock. |
| Contrôle différé | technique_check examine l’état final des mutations concernées. Il contrôle les lots mixtes quand une ligne technique existe, les 16 clés de souhaits y compris variantes joueur, le chevauchement des modèles entre les deux lots, l’existence des stocks engagés, le propriétaire, le modèle, l’état VALIDATED et les plafonds de tranche et d’offre même après échéance. Il vérifie B + R ≤ H et 0 ≤ D − I ≤ H − B − R. Les erreurs annulent le commit. |
| Application | Les commandes doivent sérialiser la découverte des participants et les lignes affectées. Le contrôle différé complète les verrous, sans remplacer le protocole applicatif. Les chemins joueur existants gardent la gestion des lots vides, critères et verrous. Le futur 12C devra agréger avant insertion, vérifier les minima et les disponibilités lors des transitions et assurer l’unicité du règlement. Aucun endpoint technique de marché en 12B. |
| Preuve | technique_spend conserve compte/opération, modèle, id cible sans FK destructrice, résultat et date. booster_receipt mémorise le résultat du tirage et le booster. PK compte/opération distinctes par commande. Pour service_role, lecture et insertion des reçus, sans mise à jour ni suppression. |
| Accès | RLS sur les nouvelles tables, révocation des droits publics par défaut, contrôle des droits hérités des clients sur les tables créées, fonctions et séquences restreintes. La fixture utilise service_role BYPASSRLS. Stock existant privé, mise à jour applicative limitée aux compteurs. B01 contrôle les droits effectifs sur les tables et la fonction de lecture. Les scénarios applicatifs tournent sous service_role. |

La fonction technique_stock regroupe séparément annonces et validations par compte puis les additionne avec UNION ALL. Tranches et imputations actives sont agrégées à part. Une lecture d’inventaire par compte pour la collection, sans boucle SQL par modèle. groupedPlanAndLimits conserve EXPLAIN ANALYZE BUFFERS du corps de la fonction dans la sortie XML. C’est une mesure synthétique, sans garantie de temps en production.

## Retour local

rollback/20261229120000_technique_stock.sql vérifie cluster, port, adresse et nom de base. À utiliser uniquement via le banc identifié, écritures arrêtées. Il verrouille le périmètre et refuse le retrait si B ou C est renseigné hors zéro, si les valeurs dépassent smallint, ou si subsiste une preuve, un engagement, une tranche, une imputation, un souhait ou une vente technique. Aucune purge pour forcer le retour. Le chemin propre retire seulement les objets 12B et rétablit les types et le droit UPDATE de la fixture.

B01 compare les lignes avant et après aller-retour, y compris les exemplaires, maîtrises et instants. restoreLogicalSnapshotOnAnotherCopy sérialise le stock 11B, démontre le refus après liaison et restaure le cliché sur une seconde base distincte aux prérequis identiques. Il s’agit d’une restauration logique du stock synthétique. Elle ne démontre ni sauvegarde complète d’un cluster ni conservation des mouvements ultérieurs. Si ces derniers doivent être conservés, figer les écritures, exporter et rapprocher les événements sur une copie indépendante, privilégier la correction en avant.

## Avant toute éventuelle bascule

Relever via MCP autorisé les définitions et contraintes réelles, types, valeurs par défaut, données incompatibles, vues, séquences, politiques, héritages et droits par colonne. Vérifier la dénomination des FK, les fonctions et leurs search_path, la couverture de tous les producteurs de stock, les relations d’attribution et la politique de conservation des reçus. Confirmer spécifiquement la règle de reprise hors tests. Répéter sauvegarde complète, restauration, mesure de la durée du verrou exclusif et des plans sous charge réelle sur une copie autorisée. Aucune autorisation distante n’est déduite du lot local.
