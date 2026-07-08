<script setup lang="ts">
import type { PlayerCard } from '../types/playerCard';
import { computed } from "vue";

const BACKEND_URL = import.meta.env.VITE_BACKEND_URL;

const props = defineProps<{
  card: PlayerCard,
  calculateIsOwned?: boolean | undefined,
  disableHover?: boolean
}>();

const player = props.card.player;

const isOwned = computed(() => {
  if (props.calculateIsOwned === undefined || !props.calculateIsOwned) {
    return true;
  }
  return props.card.isObtained;
});

const rarityBorderClass = computed(() => {
  switch (props.card.rarity?.level) {
    case 1: return 'border-gray-400';       // Commun
    case 2: return 'border-green-500';      // Peu commun
    case 3: return 'border-blue-500';       // Rare
    case 4: return 'border-purple-500';     // Épique
    case 5: return 'border-yellow-400';     // Légendaire
    default: return 'border-yellow-600/60';
  }
});

// Helper pour formater l'URL de l'image proprement
const getImageUrl = (path?: string) => {
  if (!path) return '';
  return path.startsWith('http') ? path : `${BACKEND_URL}${path}`;
};
</script>

<template>
  <div
      v-if="player"
      class="card-frame aspect-[3/4] p-1 rounded-lg relative overflow-hidden shadow-lg transition-all duration-300 flex flex-col justify-between"
      :class="[
        `bg-${player.element.label}`,
        isOwned ? `owned border-3 ${rarityBorderClass}` : 'unowned border border-gray-600 cursor-default',
        isOwned && !disableHover ? 'cursor-pointer hover-zoom' : ''
      ]"
  >
    <div class="flex justify-between items-center bg-black/50 p-1 rounded-t backdrop-blur-md">
      <img
          :src="getImageUrl(player.element.imageUrl)"
          :alt="player.element.label"
          class="w-3.5 h-3.5 object-contain drop-shadow-md"
      />
      <span class="font-bold text-[10px] truncate max-w-[70%] pl-2 text-white">
        {{ card.title || player.nickname || player.player.name }}
      </span>
      <span class="text-[9px] font-black bg-white/90 text-black px-1 rounded shadow">
        {{ player.position.label }}
      </span>
    </div>

    <div
        class="relative flex-1 w-full bg-cover bg-center my-0.5 rounded"
        style="box-shadow: inset 0 0 0 2px rgba(0, 0, 0, 0.4);"
        :style="{ backgroundImage: `url('${getImageUrl(card.imageUrl)}')` }"
    >
      <div v-if="!isOwned" class="absolute inset-0 bg-gray-900/40"></div>
    </div>

    <div class="p-1.5 pb-0.5 relative z-10">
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
</template>

<style scoped>
.card-frame {
  transform-origin: center center;
}

.owned {
  opacity: 1;
  transform: scale(1);
  z-index: 49;
}

.hover-zoom:hover {
  transform: scale(1.6) translateY(-10px);
  box-shadow: 0 25px 50px 0 rgba(0, 0, 0, 0.9);
  z-index: 50;
}

.unowned {
  filter: grayscale(100%);
  opacity: 0.6;
  transform: scale(0.75);
}

/* Gradients d'éléments obligatoires pour les cartes basiques */
.bg-Feu { background: linear-gradient(135deg, #7f1d1d, #ef4444); }
.bg-Air { background: linear-gradient(135deg, #1e3a8a, #3b82f6); }
.bg-Bois { background: linear-gradient(135deg, #14532d, #22c55e); }
.bg-Terre { background: linear-gradient(135deg, #713f12, #eab308); }
.bg-Néant { background: linear-gradient(135deg, #4b5563, #9ca3af); }
</style>