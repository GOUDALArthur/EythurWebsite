# Inazuma TCG · Reprise ciblée du lot 12D · Synthèse

## 1. Périmètre, cadre et état de l’arbre

- **Référence Git reçue :** `HEAD 68dcb72787f17674e8d216d574a88f80eaeaf31a` (état reçu conservé intégralement : 95 fichiers modifiés hors index, 59 suppressions hors index, 16 suppressions dans l’index et 136 fichiers non suivis avant intervention ; relevés complets dans `etat/`).
- **Préservation et isolation :** les 15 fichiers concernés ont été sauvegardés hors dépôt avant toute modification ; 13 fichiers ont effectivement été modifiés (tous côté `frontend/`). Aucun changement de schéma SQL, de migration, de route, de service Kotlin de production, de configuration privée, de `.env`, de `frontend/dist`, de JAR ou d’anciens livrables (`docs/marche/marche-lot-12/*`). Aucun `git commit`, `git add`, `git reset`, déploiement ni appel Supabase distant.
- **Environnement local vérifié :** banc 11B isolé, PostgreSQL `17.12` jetable neuf (`cluster_name = inazuma_market_disposable`, `127.0.0.1`, ports `55432`/`55434`, contrôlé par `PgE2eHelper` avant toute lecture/écriture SQL), JDK `21.0.6`, Node `24.22.1`, Microsoft Edge local via `pw-edge-shim.cjs`, variables distantes neutralisées. Tous les répertoires jetables et processus créés ont été nettoyés (`cleanup.json` : `remaining=[]`, `removed=true`).

## 2. Décisions appliquées et corrections livrées

Les acquis 12B, 12C, 12C-reprise (transactions, verrou de graphe/propriétaire `R03`, disponibilité par quantité, protections de session, non-régression joueur) et décisions 324–339 sont intégralement conservés.

### 2.1 Indisponibilités techniques serveur (`POST /trades/{id}/selection`)
- **Défaut reproduit avant correction :** avec un vendeur à capacité restante de `1` sur l’édition `#207` (`quantity_obtained = 2147483646`) et un offrant proposant `×2`, `POST /api/inazuma/market/trades/1/selection` renvoie `200` avec `compatible: true`, `unavailable: {}` et `unavailableTechniques: {"207": "CAPACITY"}`. Avant correction, `MarketTradeOfferEditor.vue` ignorait `unavailableTechniques`, laissait « Envoyer l’offre » et la confirmation actifs, et laissait partir `POST /offers` (rejeté `409 capacity_exceeded` par la transaction serveur).
- **Correction :**
  - `utils/trade.ts` : ajout de `formatTradeTechniqueBlockReason` (`CAPACITY`, `INSUFFICIENT`, `INCOMPATIBLE`), `normalizeUnavailableTechniques`, `hasBlockedTechniqueRow`, et extension de `evaluateTradeOfferSubmit` (`technique_invalid`, `technique_blocked`). Le message `CAPACITY` (« Cette quantité ne peut pas être reçue dans cet échange. ») reste court, accessible (`role="alert"`, `aria-describedby`) et ne divulgue ni le stock ni le cumul obtenu du tiers.
  - `components/MarketTradeOfferEditor.vue` : `exactCheckCache` conserve désormais `unavailableTechniques` séparément de `unavailable` (aucune collision entre un exemplaire joueur et une technique de même identifiant numérique). Les vérifications partielles de candidats joueurs (`checkCandidateCopies` / `recordCandidateResult`) ne touchent jamais `serverTechBlocks`, `exactCheckStatus`, `exactCheckKey`, `exactCheckVersion` ni `previouslyRejected`. Les réponses tardives sont écartées par génération/abort (y compris sur cache hit). Les blocages serveur sont liés exactement au triplet `(version, currentSelectionKey, status==='done')`, supprimant tout blocage obsolète dès la correction (`×2 → ×1`) et réinitialisant le cache sur changement de compte, de version ou d’inventaire.

### 2.2 Lisibilité des cartes techniques, sélections et souhaits
- **Icônes cassées sur `TechniqueCard` et `Technique` :** cause racine identifiée côté client : `TechniqueCard.vue` et `Technique.vue` utilisaient `:src="element.imageUrl"` et `:src="type.imageUrl"` sans `getImageUrl(...)`, contrairement à `PlayerCardBasic.vue`, `PlayerCardFullArt.vue`, `PlayerCardDetail.vue` et à l’arrière-plan même de `TechniqueCard.vue`. Les chemins relatifs `/images/...` servis par Ktor échouaient sur l’origine Vite (`naturalWidth === 0`). Correction via `getImageUrl(...)` (étendu dans `utils/imageHelper.ts` pour préserver `http:`, `https:`, `data:` et `blob:`) et ajout d’un repli accessible propre en cas d’image manquante avérée (`@error`), sans masquer les pictogrammes valides. Les fixtures du banc utilisent désormais des noms/éditions crédibles, des noms longs et des ressources servies existantes, avec contrôle systématique `complete && naturalWidth > 0 && naturalHeight > 0`.
- **Compteur global unique de souhaits :** `MarketPublish.vue` et `MarketSeller.vue` partagent désormais un seul compteur `Souhaits indicatifs · X/16` dans une section unifiée (disparition du second plafond `Souhaits facultatifs · 0/15` via la propriété `hideHeader` de `MarketWishEditor.vue`). Les variantes joueur et quantités exactes jusqu’à `9 223 372 036 854 775 807` (`BigInt`) sont conservées indépendamment des 16 places.
- **Sélecteur de famille cohérent et `MarketTechniquePicker.vue` :** onglets compacts `Joueurs` / `Techniques` (style `Collection`, `role="group"` + `aria-pressed` afin de préserver les sélecteurs `[role="tab"]` historiques du Marché) dans la publication, l’éditeur d’offre et les souhaits, avec conservation de la sélection et résumé commun des deux familles. Chaque ligne technique affiche une vignette `TechniqueCard`, le nom, l’édition utile (désambiguïsation `#id` uniquement si nécessaire), la disponibilité utile à l’action (`Publiables` / `Proposables` / `Déjà dans le lot adverse`), et relègue les compteurs détaillés dans un bloc dépliable `Détails`. Les listes sont bornées en hauteur (`max-h-60` / `max-h-56`) afin que 16 lignes ne fassent jamais disparaître les actions principales.
- **Contrôles de quantité et grandes valeurs :** boutons `−`, champ numérique, `+` et `Retirer` alignés, focus visible, noms accessibles distincts par édition, support clavier (`ArrowUp`/`ArrowDown`). Une saisie invalide reste affichée sans rétablissement silencieux et bloque l’envoi. Lorsque le maximum tombe à `0`, `describeQuantityError` évite tout message « de 1 à 0 » et laisse toujours `Retirer` actif. Dans `MarketWishesTooltip.vue`, `MarketCardThumb.vue` et la confirmation de publication, les quantités jusqu’à `Long.MAX_VALUE` sont formatées exactement (`formatExactAmount`) sans chevauchement.
- **Brouillon et clés d’opération :** le brouillon `sessionStorage` joueur seul (`market.publish.v1.<account>`) est préservé ; aucune persistance des offres ni des sélections/souhaits techniques ; les clés d’opérations ambiguës restent isolées par compte.

## 3. Verdict final sur l’arbre figé

Toutes les exécutions finales ci-dessous ont été réalisées sur le **même arbre final** (manifeste dans `manifeste-sources.json` de [marche-12d-reprise-sources.zip](marche-12d-reprise-sources.zip)), détaillées dans la [recette](marche-12d-reprise-recette.md) et le [registre CSV](marche-12d-reprise-tests.csv).

| Campagne finale | Résultat |
|---|---|
| `jvm_final` (Kotlin, `:site-backend:test`, `:inazuma-tcg:test`, fat JAR, contrôle négatif relais absent) | **169 / 169 OK**, 0 échec, 0 ignoré (21 XML) |
| `jvm_legacy_final` (9 cas historiques de retour arrière) | **9 / 9 OK**, 0 échec (2 XML) |
| `node_final` (21 suites Node 24) | **126 / 126 OK** (123 historiques + 3 nouveaux tests de reprise dans `market12d.test.mjs`) |
| Builds frontend séparés (`npm run build` avec `vue-tsc`, puis `vite build`, hors `dist/`) | **2 / 2 OK** |
| Simulations navigateur Edge (`market`, `auction.sim`, `trade.sim`, `realtime.sim`) | **4 / 4 OK** |
| Parcours de banc 11B/12B/12C (`learning`, `check`, `opening`, `historic`, `oldpack`, `probe12c`) | **6 / 6 OK** |
| Recette réelle finale (`e2e_capacity_editors`, `e2e_d01_d02_d03`, `e2e_d04_d05`) | **3 / 3 OK** (D01–D05 et §2/§3 clos, 33 captures finales + 4 avant + incidents dans [marche-12d-reprise-visuels.zip](marche-12d-reprise-visuels.zip)) |

## 4. Limites et réserves maintenues

1. **Refus de certification de la migration 12C sur base déjà peuplée :** inchangé. Les marqueurs historiques de `market_settlement_block` restent à qualifier manuellement par requête SQL et `recoverBlocked` avant toute migration d’une base peuplée (voir la [recette](marche-12d-reprise-recette.md)).
2. **Périmètre local :** authentification GoTrue synthétique locale, comptes synthétiques (`AlphaE2E`, `BetaE2E`, `GammaE2E`), horloge et déclenchements d’expiration préparés sur PostgreSQL 17.12 jetable. Aucune base distante ni session Supabase réelle n’a été sollicitée.
3. **Vérifications visuelles :** contrôles réalisés à `1440×900`, `1920×1080` et contrôle ciblé à `375×812` ; aucune refonte mobile générale n’a été entreprise. Le débordement préexistant du bandeau général `MainHeader` hors Marché demeure hors périmètre.
4. **Arrêt pour revue externe :** aucun déploiement, aucun commit, aucun ajout à l’index.
