# Marché · Reprise ciblée 09 · 27 décembre 2026

**Verdict proposé — Partiel.** A09 est corrigé et démontré sur Collection et LineupEditor. Le diagnostic initial reste en échec dans les preuves avant correction. Après la vente sur l’autre serveur et la seule reconnexion des flux interrompus, Alpha possède trois modèles au lieu de quatre, retrouve 5 075 golds et conserve le titre saisi avec un avertissement pour la carte cédée. Les vérifications SQL confirment propriété, détachement et soldes.

La correction réveille les consommateurs hors marché après abonnement, reconnexion et retour visible. Elle protège les lectures concurrentes, la pagination des avis après ACK, les accès au stockage et la stabilité de la grille. Les boutons de composition ont été replacés dans la largeur mobile. Les tests ajoutent notamment la coupure de LISTEN avec écriture pendant la barrière, les trois pages filtrées, le clavier, la vente refusée, les changements d’offres, la décision à zéro, les acquittements simultanés et les 101 avis.

Le passage verified totalise 104 tests JVM, 69 tests Node, 13 diagnostics, cinq simulations Chrome et trois builds réussis. Un ancien R2 reste ignoré avec reprise réussie. Les quatre intégrations Chrome sont comprises dans les 104 JVM.

Les réserves principales concernent les sélecteurs ouverts pendant une coupure, les remontages complets du layout, la convergence DOM après perte SQL, les soldes intermédiaires, l’ancre et les replis lors d’un refus, les diodes hors pagination et entre comptes, la suspension système réelle et le rendu des 101 avis dans Chrome. La visibilité est simulée sur transport réel. Les durées sont des intervalles du pilote. Les écrans montés peuvent relire un inventaire déjà récent lors du premier abonnement.

Banc exclusivement local, Node 24.22.1, Chrome, PostgreSQL 17.12 jetable et deux Netty dans une JVM. Le relais requiert une session PostgreSQL persistante. L’infrastructure distante reste non vérifiée. Aucune migration, publication ou modification de l’historique Git. Les sorties initiales restent intactes. Voir la [recette détaillée](marche-09-reprise-recette.md) et le [relevé](marche-09-reprise-tests.csv). Arrêt au 09.
