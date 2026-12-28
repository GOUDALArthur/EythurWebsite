# Recette finale du marché · 28 décembre 2026

**Verdict local proposé — Partiel.** Le défaut confirmé d’acquittement des avis expirés est corrigé. Les 104 tests JVM, dont quatre intégrations Chrome, les 71 tests Node, 13 diagnostics, cinq simulations Chrome et trois builds réussissent sur le passage final. Un ancien diagnostic R2 est ignoré et son remplacement passe.

Le [contrôle de couverture](marche-10-couverture.csv) retrouve les 220 références des 22 sections. Il donne 11 démontrées, 208 partielles et une non exécutée. Ce classement prudent reflète les limites du rapprochement des assertions avec chaque condition. Il ne chiffre pas un taux de défauts du produit. Le contrôle automatisé des exclusions reste à faire.

- **Produit, rétention** — À sept jours exactement, un ACK pouvait effacer prématurément une ligne déjà invisible et provoquer des signaux superflus. Le serveur laisse cette ligne à la purge. Aucun transfert ni solde affecté par cette correction.
- **Banc** — Port 5491 indisponible sur la simulation Marché initiale. Rejeu réussi avec sorties séparées. La simulation ne vaut pas preuve de règlement réel.
- **Restent ouverts** — Parcours continus de deux comptes depuis la publication jusqu’aux collections finales, contrôle systématique du tiers et des échecs, revue manuelle exhaustive des assertions multiples, du tactile et du focus. La volumétrie au-delà des 101 avis mesurés demeure inconnue. A07 reste limité en cas de rechargement complet sans stockage.
- **Avant bascule** — Inspection autorisée du schéma, rôles JDBC et RLS, contrat Auth/profil et crédit initial, sauvegarde et retour, connexion persistante LISTEN, proxy SSE, essais interprocessus et charge réelle. Voir le [guide](../marche-deploiement.md) et le [rapport](marche-10-rapport-recette.md). Aucun accès distant ni déploiement.

Lot 09 validé sur banc local, A09 et A09b levées pour les scénarios vérifiés. Lot 10 soumis à revue externe.
