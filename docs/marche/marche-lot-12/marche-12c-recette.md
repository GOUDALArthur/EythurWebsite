# Inazuma TCG · Lot 12C — Recette C01–C14, preuves réelles et non-régression

---

## 1. Nature des preuves et séparation stricte

| Nature | Ce qui est prouvé | Emplacement dans `marche-12c-sources.zip` |
|---|---|---|
| **Preuves réelles PostgreSQL 17.12 + Ktor HTTP + SSE** | Delta SQL 12C, rollback/rejeu, C01–C14 complets (`MarketLot12cTest`), banc complet 11B/12C (`final-session` : 33 requêtes HTTP authentifiées, 2 flux SSE Alpha/Beta, vente technique, échange technique pur, échange mixte, `expectedUserId` booster, coupure relais + reconnexion), 160 tests JVM, 9 méthodes historiques séparées. | `preuves/final-jvm/`, `preuves/final-legacy/`, `preuves/final-session/` |
| **Fixtures contrôlées** | Horloge contrôlée (`C05`, `C09`, `C10`, `C11`, `C12`), liaison de stock synthétique (`bind` dans `C06` et `B08`/`B09`/`B11`/`B12` — **ne constitue pas un versement de récompense**), injection de dépassement de capacité tardif et d’échec au dernier crédit (`C13`), barrières déterministes sur verrous (`C07`, `C13`). | `final/backend-root/inazuma-tcg/src/test/kotlin/inazuma/service/MarketLot12cTest.kt` |
| **Tests unitaires Node 24 & simulations navigateur Edge** | 118 tests Node 24 (19 fichiers TAP dont 2 nouveaux 12C), 4 simulations Edge (`market`, `auction`, `trade`, `realtime`), 2 compilations front séparées (`npm run build` et `vite build`) sur copies propres. | `preuves/final-node-builds-sims/` |

---

## 2. Matrice de correspondance C01 à C14 et variantes

Tous les scénarios de `marche-12a-recette.md` (C01 à C14, variantes et rejeu B08/B09/B11/B12 avec engagements réels) ont été exécutés sur l’arbre final unique :

| Scénario | Variantes et points vérifiés | Test(s) exécuté(s) | Durée finale | Preuve ZIP |
|---|---|---|---:|---|
| **Migration 12C** | Base 12B peuplée (`B>0, C>0, O>32767`, reçus, souhaits, annonces joueur, favoris, avis), coupure simulée, idempotence, RLS/grants `market_settlement_block`, refus rollback si blocage actif, retour local propre, conservation 12B et refus rollback 12B. | `MarketLot12cTest.migration12cDeltaRollbackAndReplay` | `0.883 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C01** | Enchère technique ×1 admise ; ×2, mixte, vide, `0`, négatif, fraction, dépassement rejetés. Échange & proposition `2 joueurs + 7 + 7 = 16` (1 ligne agrégée ×14) admis, `17` rejeté. Tout technique `16/17`, doublon joueur rejeté. Préservation empreinte requête joueur historique + rejeu idempotent. | `MarketLot12cTest.C01_lotLimitsAndAggregation` | `1.063 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C02** | `15` souhaits joueur + `1` technique (`14+20=34` sur 1 place) = `16` admis, `17e` rejeté. Clés polymorphes `PLAYER:#8` et `TECHNIQUE:#8` distinctes. Variantes `foil`/`maxed` sur places distinctes. `Long.MAX_VALUE` admis, `+1` rejeté. `MarketWishTest` conservé. | `MarketLot12cTest.C02_wishesBothFamiliesAndLimits`, `MarketWishTest` | `0.938 s` / `0.000 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml`, `TEST-com.example.inazuma.service.MarketWishTest.xml` |
| **C03** | Annonce `71×2` (technique `9`) souhaitant `71×5` : offre `71×1` rejetée (décision 331) et marquée `INCOMPATIBLE` ; offre `72×1` (autre édition de la même technique `9`, hors souhait) admise. Acceptation tout technique sans ligne joueur, `O/H`, dates, délais `72 h`, `0` gold, `0` `auction_sale`, avis v2. | `MarketLot12cTest.C03_overlapRuleSameTechniqueDifferentEditionAndPureTechTrade` | `0.997 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C04** | Refus `{joueurs 30,31 ; 71×3}` : recréation et édition en ordre inverse + `71×1+2` + anonymat inversé → `previously_rejected`. Quantité `71×2` ou remplacement `30→32` admis. Répété sans joueur. Indépendance auteurs/annonces. Détail d’offre refusée lisible après épuisement `H=0`. | `MarketLot12cTest.C04_previouslyRejectedSignatureAndIndependence` | `1.119 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C05** | Lot programmé `×2` → `R=2` dès création, `H` stable, aucun double débit à l’activation, annulation après début → `R=0` et `2` unités différées `72 h` depuis clôture effective. Répété avec annulation **avant** début (`beginAt`). Expiration vérifiée à l’instant exact de chaque clôture `+72 h`. | `MarketLot12cTest.C05_scheduledReservationActivationAndCancelCooldown` | `0.960 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C06** | `H=5` (`R=3` : `2` annoncées + `1` validée, `F=2`). `3` `PENDING` sur annonces distinctes (`×2` mixte avec joueur `11`, `×2`, `×1`). Apprentissage libre → `H=4, R=3, F=1` : les deux `×2` supprimées physiquement en entier (joueur `11` inclus), `×1` conservée sans incrément de version parasite. Crédit ultérieur ne restaure rien. Répété avec `bind` (baisse `F`), apprentissage lié (`B>0`, `F` stable → `×1` survit), baisse debug, et `protectExpiry`. | `MarketLot12cTest.C06_pendingPruningOnFreeDropBoundAndBoundLearning` | `1.323 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C07** | Courses déterministes (deux ordres imposés par barrières) : (a) apprentissage vs validation sur dernière unité ; (b) apprentissage vs acceptation directe ; (c) deux validations concurrentes sur dernière unité ; (d) rejeu `B08`, `B09`, `B11`, `B12` avec vrais engagements marché 12C. | `MarketLot12cTest.C07_deterministicRacesLearnVsValidateAndDirectAcceptAndDualValidate` | `7.232 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C08** | Acceptation validée (`H=R=3`) vs acceptation directe (`H=3, R=0`) : même état final (`H=0` offrant, `+3` bénéficiaire une seule fois, validation perdante libérée), rejeu idempotent même clé, conflit même clé modifiée (`command_conflict`), version périmée rejetée sans effet (`version_changed`). | `MarketLot12cTest.C08_validatedAcceptVsDirectAcceptAndReplayAndStaleVersion` | `2.122 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C09** | `5` anciennes + achat réel de `2` à `T` (2 enchères techniques), annonce d’échange ouverte à `T+68 h` (durée `10 h`, active jusqu’à `T+78 h` — **pas** d’annonce de `73 h`), validation `×3` à `T+70 h` (`P: 5→4`, `D=2, I=2`). Comparaison exacte `WITHDRAW` à `T+71 h` (`P=5`) vs `T+73 h` (`P=7`), `REJECT` à `T+71 h` (`P=5`) vs `T+73 h` (`P=7`), `ACCEPT` à `T+71 h` (`4` anciennes publiables, bénéficiaire différé jusqu’à `T+143 h` pile). | `MarketLot12cTest.C09_exactCooldownAtT71hAndT73hWithdrawRejectAccept` | `5.373 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C10** | `2` unités à `T+10 h` + `3` à `T+20 h`. Validation `×1` + apprentissage libre `×1` prélèvent tous deux sur `T+20 h`. À `T+10 h` pile → `P=2`. À `T+20 h` pile → `P=3, R=1` (tranche et imputation ignorées ensemble). Libération à `T+20 h` → `P=4, R=0`. | `MarketLot12cTest.C10_latestExpiryPriorityAndExactBoundary` | `1.115 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C11** | Matrice complète de fin d’échange : fin active `0` offre (pas de délai vendeur), `PENDING` seule (refus conservé → délai vendeur), offre retirée sans autre ligne (pas de délai vendeur), `1` validée (auto-acceptée), `≥2` validées (`AWAITING_DECISION` : retrait laissant `1` n’accepte qu’au terme `decision_at` ; retrait de la dernière clôture immédiatement ; silence avec `2` clôture invendu avec délai). | `MarketLot12cTest.C11_tradeEndingsAndDecisionPrivateMatrix` | `1.458 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C12** | Enchère technique sans mise, sous réserve avec/sans `autoReject`, décision `ACCEPT`/`REJECT`/silence, réserve atteinte + prolongation dernière minute (`T+29m50s`). Golds immobilisés/restitués, exactement `2` lignes anonymes dans `auction_sale_technique` (`30 + 60 = 90` golds), `0` `auction_sale` joueur, redémarrage `MarketDeadlines` sans double règlement. | `MarketLot12cTest.C12_techniqueAuctionLifecycleSaleHistoryAndRestart` | `1.243 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C13** | (1) Deux lots mixtes en ordre inverse + crédit concurrent de booster → zéro deadlock, crédit conservé. (2) Échec injecté sur dernier crédit (`technique_delay`) → rollback atomique complet. (3) Reprise transitoire `40001` bornée à un seul commit. (4) Dépassement de capacité à l’engagement (rejeté) puis tardif (`O=Int.MAX_VALUE`) → rollback atomique, `market_settlement_block`, règlement normal de l’autre annonce, reprise idempotente après correction sur fixture. | `MarketLot12cTest.C13_reverseMixedLotsConcurrentBoosterLastCreditFailureAndCapacityOverflow` | `1.458 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml` |
| **C14** | Routes HTTP authentifiées réelles + 2 flux SSE Alpha/Beta : vente technique, échange technique pur, échange mixte, catalogue sans compteurs privés, filtres `family=PLAYER`/`TECHNIQUE` sans doublon, critères cumulés sur même carte compatible, favori technique, coupure SSE Beta + arrêt relais PG pendant clôtures, reconnexion + `resync`, relecture inventaire/accès privé fermé (`404`)/avis v2 hors ligne dédupliqués et acquittés. | `MarketLot12cTest.C14_httpRoutesFiltersPaginationAndDualAccountSseRecovery`, `final-session/probe12c`, `marketTechniques12c.test.mjs` | `1.559 s` / `4.242 s` / `0.205 s` | `preuves/final-jvm/xml/TEST-com.example.inazuma.service.MarketLot12cTest.xml`, `preuves/final-session/live-12c-proof.json`, `preuves/final-node-builds-sims/tap/marketTechniques12c.test.tap` |

---

## 3. Bilans SQL avant/après — Preuve réelle HTTP + SSE (`final-session`)

Extrait vérifié de `preuves/final-session/live-12c-proof.json` (serveur Ktor réel, PG 17.12 `id=7725075903078739836`, `33` appels HTTP authentifiés, `33` trames SSE Alpha, `32` trames SSE Beta, zéro compteur personnel dans les signaux SSE) :

| Étape | Alpha (`gold`, `71`, `72`, joueurs) | Beta (`gold`, `71`, `72`, joueurs) | `auction_sale_technique` | Avis créés (`payloadVersion: 2`) |
|---|---|---|---|---|
| **`00_initial`** | `2040` g · `71`: `O=6,H=6` · `72`: absent · `#401` | `777` g · `71`: absent · `72`: `O=6,H=6` · `#402` | `0` | `0` |
| **`01` Vente enchère technique** (`71×1`, `30` g, décision `ACCEPT`) | `2070` g · `71`: `O=6,H=5` · `#401` | `747` g · `71`: `O=1,H=1` (`D=1`, 72 h) · `72`: `O=6,H=6` · `#402` | `1` ligne (`id=1`, `card=71`, `qty=1`, `price=30`) | `2` (`AUCTION_WON` Beta, `AUCTION_SOLD` Alpha) |
| **`02` Échange technique pur** (`71×2 ↔ 72×2`, `0` joueur) | `2070` g · `71`: `O=6,H=3` · `72`: `O=2,H=2` (`D=2`) · `#401` | `747` g · `71`: `O=3,H=3` (`D=1+2`) · `72`: `O=6,H=4` · `#402` | inchangée (`1`) | `+2` (`TRADE_COMPLETED` Alpha & Beta, `models=[]`, `items`/`givenItems` techniques) |
| **`03` Échange mixte** (`#401+71×2 ↔ #402+72×1`) | `2070` g · `71`: `O=6,H=1` · `72`: `O=3,H=3` (`D=2+1`) · `#402` | `747` g · `71`: `O=5,H=5` (`D=1+2+2`) · `72`: `O=6,H=3` · `#401` | inchangée (`1`) | `+2` (`TRADE_COMPLETED` mixtes, `models` + `given` + `items` + `givenItems`) |

### Comparaison exacte C09 (`T+71 h` vs `T+73 h`, horloge contrôlée)
Stock initial de `b` sur `71` : `5` anciennes (`2025-12-01`) + achat réel de `2` à `T` (expiration `T+72 h`) ⇒ `O=7, H=7, D=2, P=5`. Annonce d’échange ouverte à `T+68 h` (durée `10 h`), validation `×3` à `T+70 h` ⇒ `R=3, D=2, I=2, P=4`.

| Action à l’instant | `b` après (`O, H, R, D, I, P`) | Bénéficiaire `a` après |
|---|---|---|
| `WITHDRAW` à `T+71 h` | `O=7, H=7, R=0, D=2, I=0, P=5` | inchangé |
| `WITHDRAW` à `T+73 h` | `O=7, H=7, R=0, D=0, I=0, P=7` | inchangé |
| `REJECT` à `T+71 h` | `O=7, H=7, R=0, D=2, I=0, P=5` | inchangé |
| `REJECT` à `T+73 h` | `O=7, H=7, R=0, D=0, I=0, P=7` | inchangé |
| `ACCEPT` à `T+71 h` | `O=7, H=4, R=0, D=0, I=0, P=4` | `O=3, H=3, D=3, P=0` jusqu’à `T+143 h − 1 s`, puis `P=3` à `T+143 h` pile |

---

## 4. Chronologies des courses déterministes (`C07` et `C13`)

Les courses sont orchestrées par `ordered` (barrière de départ sur le verrou de graphe réel imposant l’ordre `T1 → T2` puis l’ordre inversé `T2 → T1`) :

1. **C07(a) Apprentissage vs Validation sur la dernière unité (`H=1, R=0, F=1`) :**
   - *Ordre Apprentissage → Validation :* `T1` consomme l’unité (`H=0, C=1`) et purge physiquement l’offre `PENDING` ; `T2` échoue (`offer_not_found` / stock insuffisant), `R=0`, aucun transfert.
   - *Ordre Validation → Apprentissage :* `T1` réserve l’unité (`H=1, R=1, F=0`) ; `T2` échoue (`InsufficientStock`), aucun token dépensé, `C=0`, `R=1`.
2. **C07(b) Apprentissage vs Acceptation directe sur la dernière unité :**
   - *Ordre Apprentissage → Acceptation :* `T1` consomme et purge l’offre ; `T2` échoue sans transfert.
   - *Ordre Acceptation → Apprentissage :* `T1` transfère l’unité une seule fois (`H=0`, bénéficiaire `+1`) ; `T2` échoue sans dépenser de token.
3. **C07(c) Deux validations concurrentes sur la dernière unité libre (`F=1`) :**
   - Dans les deux ordres (`ad1 → ad2` et `ad2 → ad1`), la première valide (`R=1, F=0`) et purge l’autre `PENDING`, la seconde échoue ; `R` reste exactement `1`.
4. **C13(1) Deux lots mixtes en ordre inverse + crédit concurrent de booster :**
   - Exécution concurrente des deux acceptations mixtes croisées (couples `(a,b)` et `(b,a)` sur cartes joueur et techniques en ordres d’entrée inversés) et d’un crédit booster indépendant sur un modèle tiers → l’ordre canonique de verrouillage 12A élimine tout deadlock (`0` échec de verrou inversé), les trois commits aboutissent et le crédit booster est intégralement préservé.

---

## 5. Conservation des échecs intermédiaires et campagne finale de non-régression

### 5.1 Passages intermédiaires conservés (aucun échec masqué)
| Passage | Résultat | Cause racine identifiée et corrigée |
|---|---|---|
| `targeted-1` | `29/35` (`6` échecs `MarketLot12cTest`) | Ordre `validate` (`state_id=2` avant `takeFree`), horloge `UserCardService`, `exp` JWT de test dans le passé. |
| `targeted-2` | `34/35` (`1` échec `C06`) | Incrément de version parasite sur annonce `PENDING` survivante → séparation `lockRoots` vs `changedRoots`. |
| `targeted-3` | Interrompu (reprise serveur + `C06` `B=1`) | Consommation préalable de l’unité liée dans le sous-cas `protectExpiry` de `C06`. |
| `targeted-4` | `15/15` (`MarketLot12cTest`) | Validation ciblée 12C verte avant campagnes complètes. |
| `interm-node-builds-sims-1` | `20/25` (`5` échecs) | Hook d’import TS manquant dans `marketTechniques12c.test.mjs`, variables `VITE_*` synthétiques manquantes pour sims Edge. |
| `interm-node-builds-sims-2` | `21/25` (`4` sims Edge) | Images statiques backend non copiées dans la racine Vite temporaire du script de simulation. |
| `interm-jvm-1` | `159/160` (`1` échec `MarketRestartRecoveryTest`) | `MarketRestartRecoveryTest.kt` amorçait PostgreSQL sans appliquer `20261230120000_market_techniques_12c.sql`. |
| `interm-session-1` | `2/3` (`probe12c` échec) | `psql.exe` absent du binaire `@embedded-postgres` → remplacé par le helper JDBC `SqlExec12c.java` vérifiant le cluster. |

### 5.2 Campagne finale séquentielle sur l’arbre final unique (100 % verte)

| Campagne | Référence 12B | Résultat 12C final | Écart expliqué |
|---|---:|---:|---|
| **Tests JVM complets** (`final-jvm`, PG 17.12 `id=7725068755101078924`) | `145` | **`160 / 160`** (`20` XML, `523 690 ms`) | `+15` tests `MarketLot12cTest` (dont `19/19` `TechniqueStockTest`, `21/21` `AuctionTest`, `22/22` `TradeTest`, `17/17` `MarketNavigationTest`, `7/7` `MarketRealtimeTest`, `1/1` `MarketRestartRecoveryTest`, `6/6` `UserProfileInitializationTest`, `3/3` `SiteBackendLocalBenchTest`, etc.). |
| **Compilations Kotlin, fat JAR & garde relais** | `OK` | **`OK`** (`jarCount=1`, `market.conf`, `profile.conf`, relais manquant `exit=1`) | Identique. |
| **Méthodes historiques séparées** (`final-legacy`, PG 17.12 `id=7725071300171274660`) | `9` | **`9 / 9`** (`legacy0`..`legacy8`) | Identique. |
| **Tests Node 24** (`final-node-builds-sims`, Node `24.22.1`) | `116` (`18` TAP) | **`118 / 118`** (`19` TAP) | `+2` tests `marketTechniques12c.test.mjs`. |
| **Builds frontend séparés** (copies propres, routeur intact) | `2` | **`2 / 2`** (`npm run build` `18 362 ms`, `vite build` `9 312 ms`) | Identique. |
| **Simulations navigateur Edge** | `4` | **`4 / 4`** (`market`, `auction`, `trade`, `realtime`) | Identique. |
| **Banc de session local 11B/12C** (`final-session`, PG 17.12 `id=7725075903078739836`) | `4` | **`3 / 3`** (`learning` `6 159 ms`, `check` `7 860 ms`, `probe12c` `4 242 ms`) | Voir §6 de `marche-12c-synthese.md` : le dépôt reçu expose `learning` + `check` dans `check.mjs` ; `probe12c` couvre `opening` (`expectedUserId`) + les 3 flux 12C réels, tandis que `stockSession` (`18/18`) et `stockViews` (`10/10`) couvrent les protections session/reçus côté client. |
