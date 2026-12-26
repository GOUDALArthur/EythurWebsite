# Personnaliser les cartes Inazuma TCG

Tous les réglages des finitions sont dans **`frontend/src/modules/inazuma-tcg/styles/cardLight.css`**, au début du premier bloc **`.card-frame`**. Utiliser un point décimal. Conserver les unités et le point-virgule de fin de ligne. Aucune modification du serveur ni du JavaScript n’est nécessaire.

Pour essayer un réglage, lancer `npm run dev` dans `frontend`, ouvrir une carte améliorée ou un aperçu de fusion, puis enregistrer la feuille. Pour un essai temporaire, modifier la propriété dans l’inspecteur du navigateur. Recharger la page efface ces changements temporaires. Pour annuler une modification enregistrée, recopier les valeurs de la colonne « Initial » et les palettes ci-dessous, puis enregistrer à nouveau. Recompiler le frontend pour publier.

## Surface

B s’applique aux miniatures et aux grandes cartes au repos, même pendant le balayage. C prend le relais au survol ou au toucher. Le mode de réduction des animations conserve B fixe. Sur une carte classique, le reflet passe au-dessus du dégradé élémentaire et des fonds du bandeau et du panneau principal. Le PNG recouvre le reflet selon son alpha. Les zones opaques, le cadre de rareté, les icônes et les textes restent hors du reflet. Le bandeau flouté historique reste sur les cartes sans Foil. Sur une Full Art, la lumière passe sur l’illustration sous les informations.

| Propriété | Initial | Plage conseillée | En augmentant | En diminuant | États concernés |
|---|---:|---|---|---|---|
| `--foil-opacity-b` | .35 | .35–.70 sans unité | Plus de lumière | Fond plus visible | B des deux formats |
| `--foil-opacity-c` | .5 | .4–.95 sans unité | Reflet plus prononcé | Moins d’éblouissement | C des deux formats |
| `--foil-saturation` | 100% | 70–160% | Couleurs plus vives | Couleurs plus neutres | B et C |
| `--foil-band-width` | 40% | 20–65% | Halo blanc plus large | Halo resserré | B et C |
| `--foil-idle-duration` | 10s | 5–20s | Balayage plus lent | Plus rapide | B en détail visible, deux formats |
| `--foil-transition-duration` | 360ms | 120–650ms | Fondu plus long | Réponse plus directe | B ↔ C |

La lumière, les stries, le dégradé, les intensités et le cycle sont mutualisés dans `.card-frame .foil-light`. Il n’existe plus d’atténuation ni de réglage d’opacité propre au Full Art. Les deux formats utilisent .35 au repos et .5 en interaction, avec un cycle de 10 secondes.

La classe `.reverse` gère uniquement la superposition avec les illustrations classiques. Le repos vise environ 70 % de la sensation de survol, avec une inclinaison neutre. Le cycle se poursuit pendant le geste afin de reprendre sans saut. Les teintes claires peuvent réduire la lisibilité des petites statistiques. Les opacités vont de 0 à 1.

## Cadre et paillettes

Le cadre remplace le contour de rareté. Les paramètres sont identiques sur les deux formats, avec ou sans Foil.

| Propriété | Initial | Plage conseillée | En augmentant | En diminuant | États concernés |
|---|---:|---|---|---|---|
| `--prism-border-width` | 4px | 2–6px | Cadre épais, espace intérieur réduit | Cadre fin | Tous |
| `--prism-opacity` | .96 | .55–1 sans unité | Irisations opaques | Surface sous-jacente plus visible | Tous |
| `--prism-saturation` | 132% | 80–180% | Couleurs plus franches | Couleurs pastel | Tous |
| `--prism-cycle-duration` | 7s | 4–18s | Rotation et scintillement plus lents | Plus rapides | Rotation au repos détaillé, scintillement aussi en interaction |
| `--prism-sparkle-spacing` | 23px | 14–36px | Étoiles espacées | Plus d’étoiles | Tous |
| `--prism-sparkle-size` | 1.2px | .7–2px | Étoiles plus grandes | Points plus fins | Tous |
| `--prism-sparkle-opacity` | .96 | .35–1 sans unité | Éclats plus visibles | Plus discrets | Tous |
| `--prism-bleed` | 3px | 0–5px | Débordement plus large | Éclats confinés au cadre | Tous |

## Mouvement et palettes

| Propriété | Initial | Plage conseillée | En augmentant | En diminuant | États concernés |
|---|---:|---|---|---|---|
| `--card-resolution` | 3 | 1–3, entier sans unité | Textes et contours plus nets, consommation graphique accrue | Moins de pixels à calculer, flou possible au zoom | Survol, suivi tactile et fiche détaillée |
| `--tilt-max` | 9deg | 0–14deg | Plus de relief | Carte plus stable | Interaction, axe vertical et 80 % sur l’autre axe |
| `--card-zoom-duration` | 320ms | 180–500ms | Agrandissement et réduction plus progressifs | Zoom plus rapide | Survol des deux formats, déplacement et ombre inclus |
| `--tilt-return` | 400ms | 180–750ms | Retour lent | Retour rapide | Redressement de la carte et retour de la lumière |
| `--foil-spectrum` | Palette ci-dessous | Couleurs hexadécimales, positions 0–28% | Stop déplacé vers la fin de la bande | Vers son début | B et C |
| `--prism-spectrum` | Palette ci-dessous | Couleurs hexadécimales, positions 0–100% | Stop plus loin autour du cadre | Plus près du départ | Tous |

```css
--foil-spectrum: #ff4a96 0%, #ffb642 6%, #edff78 10%, #51ffc1 14%, #33bfff 18%, #ab6fff 23%, #ff4a96 28%;
--prism-spectrum: #ff66ae 0%, #ffea84 15%, #7bffcd 30%, #5aafff 47%, #b778ff 64%, #fff 80%, #ff66ae 100%;
```

Remplacer le code hexadécimal pour changer une teinte. Par exemple, remplacer le bleu Foil `#33bfff 18%` par `#539bff 19%` décale le bleu vers le violet. Garder les positions croissantes et la même couleur aux deux extrémités pour une jonction continue. La dernière position du Foil règle aussi la longueur du motif répété. Le blanc à 80 % du cadre crée le reflet clair.

Dans `styles/cardLight.css`, `.card-frame.owned.hover-zoom:hover` agrandit la carte (`scale: 1.6`) et la relève (`translate: 0 -16px`). Augmenter le facteur agrandit la carte, le réduire la rapproche de sa taille de repos. Une valeur verticale plus négative la relève davantage, une valeur proche de zéro la déplace moins. La rotation suit le pointeur indépendamment du zoom. Sa durée interne `--tilt-duration` vaut `110ms` pendant le suivi (`.card-frame[data-tracking]`), puis reprend `--tilt-return`. Une durée courte rend la réponse plus directe, une durée longue l’amortit davantage.

La surface interne `.card-face` utilise le facteur `--card-resolution` quand la carte est agrandie ou manipulée. Le facteur interne `--face-resolution` revient à 1 après la plus longue des deux durées de zoom et de redressement (immédiatement en mouvement réduit). L’augmenter accroît la résolution de dessin sans changer la taille affichée. Le diminuer allège le rendu. Le réglage à 1 permet de comparer avec la résolution standard. Une illustration de faible définition reste limitée par son fichier source.

Il n’y a pas de surcharge par taille. Les deux formats partagent exactement les mêmes paramètres Foil. Les miniatures ont une lumière fixe hors interaction. Le zoom de consultation et celui de survol agrandissent aussi le cadre et les paillettes. Les variables de position, de phase, de zoom et de taille de motif sont internes.

## Quatre essais effectués dans Chrome

| Objectif | Modification temporaire | Contrôle |
|---|---|---|
| Adoucir le Foil au repos | `--foil-opacity-b: .35` vers `.11` | Repos des deux formats à .11, interaction à .5 |
| Ralentir le cadre | `--prism-cycle-duration: 7s` → `11s` | Cycle de 11 secondes |
| Densifier les paillettes | `--prism-sparkle-spacing: 23px` → `16px` | Taille conservée à 1.2px |

Les essais de `frontend/tests/fusion.browser.mjs` emploient une surcharge temporaire dans la galerie de test. La page suivante recharge les valeurs de référence. Les captures de la galerie et des variantes sont enregistrées dans le dossier temporaire du système sous `fusion-gallery.png` et `fusion-variants.png`.

## Variables techniques de la reprise

Ces valeurs sont calculées par la mise en page et les gestes. Utiliser les réglages ci-dessus pour personnaliser les finitions.

| Fichier et sélecteur | Propriété, unité et valeur initiale | Rôle et sens de variation |
|---|---|---|
| `styles/cardLight.css`, `@property`, `.card-frame[data-lit].detailed .foil-light` | `--foil-phase` 0deg → 360deg | Avancer ou reculer dans le cycle autonome. Les miniatures fixes gardent 0deg. |
| Même feuille, `.card-frame .foil-light` | `--foil-weight` 1 au repos, 0 en interaction | Plus haut, davantage de mouvement autonome. Plus bas, priorité au geste. |
| Même sélecteur | `--foil-x`, `--foil-y` 50% au centre, puis 0–100% | Augmenter déplace la position vers la droite ou le bas, diminuer vers la gauche ou le haut. |
| Même sélecteur | `--x-pos`, `--y-pos` 50% et 62% à la phase zéro | Position finale du spectre après ajout du mouvement de 34 et 12 points de pourcentage. Même sens de variation. |
| `styles/style.css`, `.player-sizing` | `--player-columns` 2, 4, 5, 7 ou 8 selon la largeur, `--player-gap` 1.5rem | Augmenter le nombre de colonnes ou leur espacement réduit la largeur de référence. Diminuer l’un ou l’autre l’augmente. |
| `components/FusionSlots.vue`, `.slots` | `--slot-size`, `--slot-height` en px et `--slot-scale` sans unité | Calculés à chaque redimensionnement. Une hausse agrandit respectivement la case, la hauteur du groupe et son contenu. Une baisse les réduit. |
| Même composant, `.slots > div` | `--slot-x`, `--slot-y` en px, origine au centre horizontal et en haut | Valeurs croissantes vers la droite et le bas, décroissantes vers la gauche et le haut. |

Chemins relatifs à `frontend/src/modules/inazuma-tcg/`. Les mesures de la grille de fusion s’appliquent sur ordinateur à partir de 1024 px.

## Comparer la netteté au survol

Ces captures Chrome utilisent le même zoom visible de 1,6 et la même position du pointeur. Ouvrir les images à 100 % pour comparer les titres et les statistiques. La carte classique utilise un blason transparent de test.

| Format | Résolution standard | Résolution par défaut |
|---|---|---|
| Classique | [Facteur 1](fusion-captures/zoom-basic1.png) | [Facteur 3](fusion-captures/zoom-basic3.png) |
| Full Art | [Facteur 1](fusion-captures/zoom-full1.png) | [Facteur 3](fusion-captures/zoom-full3.png) |

## Captures de contrôle de la reprise précédente

La [comparaison à taille identique](fusion-captures/fusion-history.png) montre de gauche à droite le composant historique de la révision `9749bd1`, la carte restaurée, le Reverse Foil et son cumul avec Prismatique. Le blason de Raimon sert de PNG transparent de contrôle. La seconde ligne utilise une illustration opaque. Ce sont des données de test.

- [Repos](fusion-captures/reverse-0.png), [phase intermédiaire](fusion-captures/reverse-2.png), [fin de cycle](fusion-captures/reverse-4.png) et [survol](fusion-captures/reverse-hover.png).
- [Collection](fusion-captures/collection-reprise.png), [Fusion avec un doublon](fusion-captures/fusion-preview-1.png) et [Fusion avec vingt doublons](fusion-captures/fusion-preview-20.png).

Les captures ci-dessus précèdent la mutualisation Full Art. Le test navigateur régénère une galerie à jour dans le dossier temporaire du système.
