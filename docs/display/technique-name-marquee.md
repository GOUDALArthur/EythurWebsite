# Défilement des noms de techniques

## Objectif

Afficher chaque technique dans une largeur bornée, en conservant ses icônes, son nom et sa puissance. Les noms trop longs restent sur une seule ligne et défilent dans l'espace qui leur est réservé, sans scrollbar horizontale. Ce document décrit aussi le mécanisme assez précisément pour qu'un autre agent puisse le maintenir ou le reprendre.

## Contrat visuel et structure

- `PlayerCardDetail.vue` place la liste des techniques et le panneau des manuscrits côte à côte dans `.learning-area-grid`. La liste des techniques occupe la première colonne ; le panneau des manuscrits occupe la seconde.
- La zone centrale a une largeur de `40%` dans les deux états. Le panneau de liste des instances la remplit entièrement ; en mode apprentissage, la somme des deux colonnes et de leur espacement remplit la même zone. Les deux états ont également la même marge droite et aucune marge gauche.
- `.learning-area-grid` utilise `minmax(0, 2fr) minmax(186px, 1fr)` avec un espace de `1.25rem`. Cela donne plus de largeur à la liste des techniques tout en réservant au panneau des manuscrits assez de place pour la carte à sa taille existante (`w-32 md:w-40`).
- La zone centrale ne porte pas de `overflow-x-auto`.
- `Technique.vue` conserve une ligne composée de l'icône du type, de l'icône de l'élément, du nom et de la puissance. Le padding et les espaces existants de `.technique-container` restent en place.
- Le conteneur du nom reçoit seulement l'espace restant. Il est rétrécissable (`flex-1 min-w-0`), reste sur une ligne (`whitespace-nowrap`) et masque son débordement (`overflow-hidden`).
- Le texte du nom est aligné à gauche (`text-left`) afin que les libellés courts commencent au même endroit.
- Les icônes et la puissance ne rétrécissent pas (`shrink-0`). Leurs dimensions et leur emplacement restent stables quand le nom est long.
- Le texte complet est conservé dans le DOM et dans l'attribut `title` du conteneur du nom.

## Structure DOM attendue

Dans chaque ligne `.technique-container`, les éléments sont répartis ainsi :

1. Un conteneur flex `min-w-0 flex-1` contenant les deux icônes et la fenêtre du nom.
2. Deux icônes `.technique-icon` avec `shrink-0`.
3. La fenêtre `.technique-name`, avec `min-w-0 flex-1 overflow-hidden whitespace-nowrap`.
4. À l'intérieur de cette fenêtre, `.technique-name-track`, un `inline-block whitespace-nowrap` qui contient le texte complet et peut être transformé.
5. La puissance `.technique-power`, avec `shrink-0`.

Le clipping s'applique à `.technique-name` uniquement. Ne pas déplacer `overflow-hidden` sur toute la ligne : cela pourrait couper les icônes, la puissance, les bordures ou les espacements internes.

## Mesure et cycle de vie

`Technique.vue` gère les mesures localement pour chaque instance :

| État ou référence | Rôle |
| --- | --- |
| `nameViewport` | Référence DOM à la fenêtre visible du nom (`.technique-name`). |
| `nameTrack` | Référence DOM au texte complet qui défile (`.technique-name-track`). |
| `isNameOverflowing` | Active la classe CSS d'animation seulement lorsque le débordement dépasse 1 px. |
| `prefersReducedMotion` | Reflète la préférence système et empêche le démarrage de l'animation quand le mouvement est réduit. |
| `nameOverflowDistance` | Distance horizontale à parcourir, en pixels CSS. |
| `nameResizeObserver` | Observe les dimensions du viewport et du texte, puis est déconnecté au démontage. |
| `nameAnimation` | Instance Web Animations API active ; elle est annulée avant recalcul ou démontage. |
| `reducedMotionQuery` | `MediaQueryList` écoutée pour réagir à un changement de préférence pendant l'affichage. |

La mesure est :

```ts
const overflowDistance = Math.max(0, nameTrack.scrollWidth - nameViewport.clientWidth);
```

Elle est recalculée au montage, après une modification de `props.technique.name` (`watch` avec `flush: 'post'`) et à chaque notification du `ResizeObserver`. Cela couvre les changements de largeur de la colonne, ainsi que les changements de largeur du texte, par exemple après le chargement d'une police.

Le `ResizeObserver` observe le viewport et la piste. La piste reste en `inline-block` à largeur intrinsèque afin que `scrollWidth` représente la largeur complète du texte, tandis que le viewport conserve la largeur disponible dans la ligne.

## Animation et vitesse

L'animation utilise la Web Animations API sur `nameTrack`, plutôt qu'une animation CSS alternée. Le texte avance depuis son début vers sa fin, marque une pause, puis revient instantanément à son début. Il ne repart pas en sens inverse.

Les constantes déclarées en tête de `Technique.vue` définissent le mouvement :

- `NAME_MARQUEE_SPEED_PIXELS_PER_SECOND = 20` : vitesse de déplacement commune à tous les noms, en pixels CSS par seconde.
- `NAME_MARQUEE_START_PAUSE_MS = 500` : pause avant le premier déplacement.
- `NAME_MARQUEE_END_PAUSE_MS = 1500` : pause au bout du nom, avant le retour instantané.
- `NAME_MARQUEE_RESET_MS = 16` : durée d'une seule image pour réinitialiser la piste au début.

La durée de déplacement est calculée par `distance / vitesse * 1000`. Elle varie donc avec la distance ; le rapport pixels/seconde reste identique pour les noms courts et longs. La durée totale du cycle additionne la pause initiale, le déplacement, la pause finale et la réinitialisation.

Les keyframes Web Animations API utilisent cinq positions : début au temps 0, début après la pause initiale, fin du déplacement, fin de la pause finale, puis début après la réinitialisation. Les deux positions du début et les deux positions de la fin maintiennent le texte immobile pendant leurs pauses. L'animation est linéaire (`easing: 'linear'`) pour éviter les variations de vitesse en cours de déplacement. L'intervalle de reset utilise `easing: 'steps(1, end)'`, donc la piste reste à la fin pendant les 16 ms prévues puis saute au début sans interpoler le trajet inverse.

`startNameAnimation()` annule l'animation précédente avant d'en créer une nouvelle. Le recalcul dû au redimensionnement ou au changement de nom repart donc du début avec une mesure à jour. `updateReducedMotionPreference()` annule aussi le mouvement si la préférence passe à `reduce`. La classe `is-overflowing`, qui applique `will-change: transform`, n'est ajoutée que si le nom déborde et si le mouvement n'est pas réduit.

Les noms qui ne dépassent pas la fenêtre n'obtiennent pas la classe `is-overflowing` et ne sont donc pas animés. Sous `prefers-reduced-motion: reduce`, le texte reste complet dans le DOM et l'attribut `title` fournit une lecture au survol.

## Fichiers concernés

- `frontend/src/modules/inazuma-tcg/components/PlayerCardDetail.vue` : zone centrale de largeur fixe entre les deux états et grille des techniques/manuscrits.
- `frontend/src/modules/inazuma-tcg/components/Technique.vue` : distribution flex de la ligne, mesure du débordement, cycle de vie de `ResizeObserver` et animation.

## Points à préserver lors d'une évolution

- Ne pas remettre `overflow-x-auto` sur `.technique-list` ou sur la ligne de technique ; le défilement est une transformation du texte dans une fenêtre masquée, pas un scroll de conteneur.
- Garder `min-w-0` sur les éléments flex qui contiennent le nom. Sans cette propriété, la largeur intrinsèque du texte peut agrandir la ligne et déplacer les colonnes voisines.
- Garder les icônes et la puissance en `shrink-0`, et ne pas enlever les paddings/gaps internes de `.technique-container`.
- Si le nom est déplacé vers un autre nœud DOM, mettre à jour les références mesurées et vérifier que `scrollWidth` est mesuré sur la piste complète et `clientWidth` sur la fenêtre découpée.
- Si l'on change la vitesse, modifier `NAME_MARQUEE_SPEED_PIXELS_PER_SECOND`. La durée de déplacement doit rester proportionnelle à `nameOverflowDistance` pour conserver un débit visuel identique entre les noms.
- Si l'on change la direction ou le cycle, modifier les keyframes passés à `nameTrack.animate()` et préserver le reset final instantané ainsi que les pauses fixes.
- Garder `text-left` sur `.technique-name` : le conteneur flex hérite d'un alignement centré dans certains layouts.

## Vérifications manuelles recommandées

1. Un nom plus court que la fenêtre reste immobile.
2. Un nom long défile jusqu'à son dernier caractère, marque une pause puis réaffiche son début sans trajet inverse.
3. La puissance, les deux icônes, les paddings et les marges restent visibles pendant le défilement.
4. Aucun scrollbar horizontal n'apparaît dans la liste ou dans les lignes.
5. Redimensionner la fenêtre met à jour la mesure et n'anime que les noms désormais trop longs.
6. Avec la réduction des mouvements activée, le texte ne s'anime plus et reste disponible via le DOM et `title`.
7. Basculer entre la liste des instances et l'encart d'apprentissage ne déplace ni le groupe de gauche ni le panneau de droite.
8. La largeur de la liste des instances égale la largeur combinée de la liste des techniques, de l'espacement central et du panneau des manuscrits.

