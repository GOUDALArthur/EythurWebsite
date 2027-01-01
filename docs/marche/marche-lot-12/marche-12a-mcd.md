# 12A · Modèle proposé et reprise locale

## MCD

Les noms des extensions sont indicatifs. COMPTE désigne le propriétaire logique. Le bloc attribution décrit le futur contrat, sans présumer du schéma des récompenses.

```mermaid
erDiagram
  COMPTE ||--o{ INVENTORY_TECHNIQUE : detient
  TECHNIQUE ||--o{ TECHNIQUE_CARD : editions
  TECHNIQUE_CARD ||--o{ INVENTORY_TECHNIQUE : modele
  INVENTORY_TECHNIQUE {
    uuid user_id PK
    bigint card_id PK
    int quantity_obtained
    int quantity_held
    int quantity_bound
    int quantity_consumed
    datetime obtained_at
  }
  COMPTE ||--o{ AD : publie
  AD ||--o| AD_AUCTION : specialise
  AD ||--o| AD_TRADE : specialise
  AD ||--o{ TO_SELL : annonce
  USER_CARD ||--o| TO_SELL : exemplaire
  AD ||--o{ TO_SELL_TECHNIQUE : annonce
  TECHNIQUE_CARD ||--o{ TO_SELL_TECHNIQUE : quantifie
  AD_TRADE ||--o{ TRADE_WISH : souhaite
  AD_TRADE ||--o{ TRADE_WISH_TECHNIQUE : souhaite
  TECHNIQUE_CARD ||--o{ TRADE_WISH_TECHNIQUE : cible
  AD_TRADE ||--o{ TRADE_OFFER : recoit
  COMPTE ||--o{ TRADE_OFFER : propose
  TRADE_OFFER ||--o{ TO_FORM : compose
  USER_CARD ||--o{ TO_FORM : exemplaire
  TRADE_OFFER ||--o{ TO_FORM_TECHNIQUE : compose
  TECHNIQUE_CARD ||--o{ TO_FORM_TECHNIQUE : quantifie
  INVENTORY_TECHNIQUE ||--o{ TRANCHE : differe
  TRANCHE ||--o{ IMPUTATION : couvre
  TO_FORM_TECHNIQUE ||--o{ IMPUTATION : affecte
  TECHNIQUE_CARD ||--o{ AUCTION_SALE_TECHNIQUE : historique
  INVENTORY_TECHNIQUE ||--o{ DEPENSE : apprend
  COLLECTION ||--o{ EXIGENCE : requiert
  TECHNIQUE_CARD ||--o{ EXIGENCE : modele
  COMPTE ||--o{ ATTRIBUTION : recoit
  COLLECTION ||--o{ ATTRIBUTION : valide
```

Chaque ligne enfant a exactement un parent de chaque côté indiqué. Spécialisation exclusive et totale de ad. Zéro ligne d’une famille est licite, les deux familles ne peuvent être vides ensemble dans un lot effectif. Les lignes techniques désignent le stock par le propriétaire du parent et le modèle. Aucun numéro d’exemplaire technique. Les associations joueur, historique individuel, mises et favoris restent en place.

## Relations et contraintes proposées

- inventory_technique conserve PK (user_id, card_id), FK card_id → technique_card.id et date initiale. Élargir les deux smallint à integer pour rester compatible Int, ajouter quantity_bound et quantity_consumed de même capacité. Nouvelle acquisition initiale q → (obtenu O, détenu H, lié B, consommé C) = (q,q,0,0). Conserver la ligne à H=0. O et C ne décroissent jamais en fonctionnement normal.
- to_sell_technique PK (ad_id, technique_card_id), to_form_technique PK (trade_offer_id, technique_card_id), trade_wish_technique PK (ad_id, technique_card_id). FK respectives vers ad.id, trade_offer.id et ad_trade.ad_id, suppression en cascade du parent opérationnel, modèle protégé par FK technique_card.id. quantity obligatoire, 1..16 sur les deux premières, bigint positif sur les souhaits. Agréger avant contrôle, un seul modèle par parent technique. Index inversés modèle/parent, recherche par auteur et état des offres, propriétaire des annonces.
- auction_sale_technique (id PK, technique_card_id FK, quantity = 1, price total, sold_at), mêmes domaines prix/date que auction_sale, index modèle/date. Historique indépendant de la disparition de l’annonce, aucune identité de compte. Insertion unique dans le dénouement gagnant.
- tranche (id PK, user_id, card_id FK composite vers stock, expires_at instant, remaining positif), unicité compte/modèle/échéance. Index par couple et échéance. remaining inclut les unités imputées. imputation (tranche_id FK, trade_offer_id et technique_card_id FK composite vers to_form_technique, quantity positive), PK des trois ids. Vérifier propriétaire et modèle identiques, offre validée uniquement. Une annonce ne peut prendre de tranche active. La part sans imputation d’une réservation provient du stock hors délai. Retrait du lien par cascade sur suppression de l’offre ou de la tranche, jamais suppression de la tranche par simple retrait d’offre.
- depense proposée pour les nouveaux apprentissages, clé unique compte/opération, modèle FK vers stock du compte, quantité, joueur cible, date et résultat validé durable. Conserver la preuve même si le joueur disparaît. Rapprocher C du socle historique attesté plus débits ultérieurs. EXIGENCE représente collection_technique_composition agrégée, distincte de collection_technique_reward. Pour le futur versement, exiger unicité durable compte/collection pour l’attribution et compte/opération pour le rejeu, empreinte et résultat. Vérifier les clés et relations réelles avant de choisir le support.

## Comptabilité sous verrou

R = somme des lignes vendeur des annonces engagées (programmées, actives, en décision) + somme des lignes d’offres VALIDATED du compte. Calculer séparément puis additionner, y compris si plusieurs engagements ont la même quantité. Ne pas multiplier les lignes par jointure avec les autres lots. Un parent échu encore non traité reste engagé jusqu’à transition. Pas de compteur R à resynchroniser. Grouper la lecture par couples sur une page, mesurer les plans et la latence sur copie.

À l’instant serveur t, D = somme des remaining dont expires_at > t, I = somme des imputations de ces mêmes tranches. Par tranche, somme imputée ≤ remaining. Par ligne validée, somme imputée ≤ quantité engagée. Vérifier avec calculs élargis et sans valeurs nulles après reprise :

- 0 ≤ B ≤ H, 0 ≤ C, H + C ≤ O ≤ 2 147 483 647.
- 0 ≤ R ≤ H − B, 0 ≤ I ≤ min(D,R), 0 ≤ D − I ≤ H − B − R.
- Apprendre H − R, proposer ou lier H − B − R, publier H − B − R − (D − I). La progression partagée vaut B + C. La découverte vaut O > 0.

Contrôles locaux de ligne en base, sommes intertables et taille des lots revérifiées dans la transaction sous verrou de stock, contrôle différé de cohérence avant validation et rapprochement indépendant en recette. Interdire les écritures directes contournant ces contrôles. À échéance, ignorer simultanément tranche et imputations puis les purger sous le même verrou. R reste entier. Une date unique sur le stock bloquerait les anciens exemplaires à chaque arrivée.

Exemple : H=7, B=0 dont deux récents. Validation de trois, dont deux récents, donne R=3, D=I=2, publiable 4. Retrait avant terme → R=I=0, D=2, publiable 5. Après terme, retrait → 7. Acceptation avant terme → H=4, R=D=I=0 chez le cédant et trois nouvelles unités différées chez le bénéficiaire. Aucune soustraction de R au détenu avant transfert.

## Trajectoire envisagée pour 12B, exclusivement sur copie jetable

1. Vérifier préalablement via MCP autorisé le schéma, domaines, FK, dates, droits, politiques, triggers et dépendances. Partir d’une copie locale déjà au niveau 11B. Sauvegarder et tester la restauration, figer les écritures, inventorier doublons, orphelins, nulls, bornes, cumuls, engagements joueur et attributions. Ne jamais rejouer 20261225154404_market.sql.
2. Préparer une fixture fidèle avant/après en parallèle de core.sql simplifié. Mesurer verrouillage et réécriture de l’élargissement. Ajouter les compteurs d’abord sans valeur historique implicite, relations, index et protections d’accès alignées sur le marché. Conserver les lignes joueur. Sauvegarder par paire les preuves et le point de coupure. Reprendre C selon l’audit et B selon les liaisons attestées ou l’absence vérifiée d’antécédents. Isoler les cas non résolus, bloquer la bascule si nécessaire.
3. Vérifier cardinalités, O/H/date inchangés, contraintes et rapprochements. Rendre obligatoires les compteurs résolus, zéro pour les nouvelles paires. Activer tous les chemins de suivi avant la première cession. Tester la reprise interrompue sans doubler le socle. Aucun versement à introduire ici.
4. Retour local avant nouvelles écritures : annuler la transaction ou restaurer la copie témoin et le code compatible, comparer stocks, propriétaires, soldes et historiques. Après nouveaux mouvements, figer, exporter les écarts et restaurer sur autre copie pour comparaison. Aucun rétrécissement si valeur > 32 767, aucune suppression de compteurs ou d’engagements vivants. Préférer une correction en avant si les mouvements doivent être conservés. Le rollback initial détruirait le marché reçu.
