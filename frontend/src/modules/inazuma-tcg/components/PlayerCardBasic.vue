<script setup lang="ts">
import { useLazyBackground } from '../composables/useLazyBackground';
import { vCardLight } from '../utils/cardLight';
import { computed } from "vue";
import { useCardRarityStore } from "../stores/cardRarityStore";
import { useElementStore } from '../stores/elementStore';
import { usePlayerStore } from '../stores/playerStore';
import { usePositionStore } from "../stores/positionStore";
import type { RenderedCard as PlayerCard } from '../utils/fusion';
import { getImageUrl, type ImageSize } from '../utils/imageHelper';

const cardRarityStore = useCardRarityStore();
const elementStore = useElementStore();
const positionStore = usePositionStore();
const playerStore = usePlayerStore();

const props = withDefaults(defineProps<{
  card: PlayerCard,
  imageSize?: ImageSize,
  lazyBackground?: boolean,
  isOwned?: boolean,
  detailed?: boolean,
  disableHover?: boolean
}>(), {
  isOwned: true,
  disableHover: false
});

const { backgroundTarget, backgroundImage } = useLazyBackground(
  () => getImageUrl(props.card.imageUrl, props.imageSize ?? (props.detailed ? 'large' : 'medium')),
  () => props.lazyBackground
);

const player = computed(() => playerStore.getPlayer(props.card.playerId));
const element = computed(() => {
  if (!player.value) return null;
  return elementStore.getElement(player.value.player.elementId);
});
const position = computed(() => {
  if (!player.value) return null;
  return positionStore.getPosition(player.value.positionId);
});
const rarity = computed(() =>
  props.card.rarityId == null ? null : cardRarityStore.getCardRarity(props.card.rarityId)
);

const isOwned = computed(() => {
  if (props.isOwned === undefined) {
    return true;
  }
  return props.isOwned;
});
</script>

<template>
  <div v-if="!player || !element || !position || (props.card.rarityId != null && !rarity)" class="flex items-center justify-center w-full h-full bg-gray-800 text-white text-sm font-bold rounded-lg">
    Erreur données
  </div>

  <div
      v-else v-card-light ref="backgroundTarget"
      class="card-frame aspect-[3/4] rounded-lg relative shadow-lg transition-all duration-300"
      :class="[
        { detailed, foil: card.isFoil, prism: card.isPrismatic, panorama: card.isFullArt },
        isOwned ? 'owned' : 'unowned cursor-default',
        isOwned && !disableHover ? 'cursor-pointer hover-zoom' : ''
      ]"
  >
    <div
      class="card-face p-1 rounded-lg flex flex-col justify-between"
      :class="[
        { 'overflow-hidden': !card.isPrismatic },
        `bg-${element.label}`,
        isOwned ? (rarity ? `border-3 border-${rarity.colorClass}` : 'border-3 border-gray-400') : 'border border-gray-600'
      ]"
    >
      <i v-if="card.isFoil" aria-hidden="true" class="foil-light reverse"></i>
      <div class="card-title-strip flex justify-between items-center bg-black/50 p-1 rounded-t" :class="{ 'backdrop-blur-md': !card.isFoil }">
        <img
            :src="getImageUrl(element.imageUrl)"
            :alt="element.label"
            class="w-3.5 h-3.5 object-contain drop-shadow-md"
        />
        <span class="font-bold text-[10px] truncate max-w-[70%] pl-2 text-white">
          {{ card.title || player.nickname || player.player.name }}
        </span>
        <span class="text-[9px] font-black bg-white/90 text-black px-1 rounded shadow">
          {{ position.label }}
        </span>
      </div>

      <div
          class="portrait relative flex-1 w-full bg-cover bg-center my-0.5 rounded"
          style="box-shadow: inset 0 0 0 2px rgba(0, 0, 0, 0.4);"
          :style="{ backgroundImage }"
      >
        <div v-if="!isOwned" class="absolute inset-0 bg-gray-900/40"></div>
      </div>

      <div class="card-stats p-1.5 pb-0.5">
        <div class="flex justify-between items-end mb-1.5 bg-black/20 p-1 rounded">
          <div class="flex flex-col items-center w-1/3">
            <span class="text-[7px] text-gray-300 uppercase tracking-wider font-bold">TIR</span>
            <span class="text-[12px] font-bold text-yellow-200 font-mono leading-none drop-shadow-sm">{{ card.strike }}</span>
          </div>
          <div class="flex flex-col items-center w-1/3 border-l border-r border-white/10">
            <span class="text-[7px] text-gray-300 uppercase tracking-wider font-bold">ATT</span>
            <span class="text-[12px] font-bold text-red-300 font-mono leading-none drop-shadow-sm">{{ card.attack }}</span>
          </div>
          <div class="flex flex-col items-center w-1/3">
            <span class="text-[7px] text-gray-300 uppercase tracking-wider font-bold">DEF</span>
            <span class="text-[12px] font-bold text-blue-300 font-mono leading-none drop-shadow-sm">{{ card.defense }}</span>
          </div>
        </div>

        <div class="flex justify-around items-center text-gray-200 px-0.5">
          <div class="flex gap-0.5 items-baseline">
            <span class="opacity-70 uppercase text-[7px]">VIT</span>
            <span class="font-mono font-bold text-white text-[8px] drop-shadow">{{ card.speed }}</span>
          </div>
          <div class="flex gap-0.5 items-baseline">
            <span class="opacity-70 uppercase text-[7px]">PHY</span>
            <span class="font-mono font-bold text-white text-[8px] drop-shadow">{{ card.physical }}</span>
          </div>
          <div class="flex gap-0.5 items-baseline">
            <span class="opacity-70 uppercase text-[7px]">AGI</span>
            <span class="font-mono font-bold text-white text-[8px] drop-shadow">{{ card.agility }}</span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.card-frame {
  transform-origin: center center;
}

.owned {
  opacity: 1;
  z-index: 49;
}

.unowned {
  filter: grayscale(100%);
  opacity: 0.6;
  transform: scale(0.75);
}

/* Le reflet traverse les fonds des bandeaux. Seuls leurs contenus et le portrait le recouvrent. */
.foil .portrait, .foil .card-title-strip > *, .foil .card-stats > div > * {
  position: relative;
  z-index: 2;
}

/* Gradients d'éléments obligatoires pour les cartes basiques */
.bg-Feu { background: linear-gradient(135deg, #7f1d1d, #ef4444); }
.bg-Air { background: linear-gradient(135deg, #1e3a8a, #3b82f6); }
.bg-Bois { background: linear-gradient(135deg, #14532d, #22c55e); }
.bg-Terre { background: linear-gradient(135deg, #713f12, #eab308); }
.bg-Néant { background: linear-gradient(135deg, #4b5563, #9ca3af); }
</style>
