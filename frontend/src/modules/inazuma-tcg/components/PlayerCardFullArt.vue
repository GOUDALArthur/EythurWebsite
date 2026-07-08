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
  switch (props.card.rarity.level) {
    case 1: return 'border-gray-400';
    case 2: return 'border-green-500';
    case 3: return 'border-blue-500';
    case 4: return 'border-purple-500';
    case 5: return 'border-yellow-400';
    default: return 'border-yellow-500';
  }
});
</script>

<template>
  <div
      class="card-frame aspect-[3/4] p-1 rounded-lg relative overflow-hidden shadow-lg transition-all duration-300 flex flex-col justify-between"
      :class="[
        isOwned ? `owned border-3 ${rarityBorderClass}` : 'unowned border border-gray-600 cursor-default',
        isOwned && !disableHover ? 'cursor-pointer hover-zoom' : ''
      ]"
      :style="{
        backgroundImage:`url('${BACKEND_URL}${card.imageUrl}')`,
        backgroundSize: 'cover',
        backgroundPosition: 'center'
      }"
  >
    <div v-if="!isOwned" class="absolute inset-0 bg-gray-900/70 z-0"></div>

    <div class="absolute inset-0 bg-gradient-to-b from-black/30 via-transparent to-black/60 z-0 pointer-events-none"></div>

    <div class="flex justify-between items-center bg-black/40 p-1 rounded relative z-10 border border-white/10 shadow-sm">
      <img
          :src="player.element.imageUrl"
          :alt="player.element.label"
          class="w-3.5 h-3.5 object-contain drop-shadow-md"
      />
      <span class="font-bold text-[10px] truncate max-w-[70%] pl-2 text-yellow-300">
        {{ card.title }}
      </span>
      <span class="text-[9px] font-black bg-white/90 text-black px-1 rounded shadow">
        {{ player.position.label }}
      </span>
    </div>

    <div class="w-full h-32 relative z-0"></div>

    <div class="p-1 relative z-10 backdrop-blur-[1px] bg-black/20 rounded border border-white/10 mt-auto">
      <div class="flex justify-between items-end mb-1.5 bg-black/50 p-1 rounded">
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
</style>