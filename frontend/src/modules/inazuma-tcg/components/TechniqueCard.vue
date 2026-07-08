<script setup lang="ts">
import type { TechniqueCard } from '../types/techniqueCard';
import { computed } from 'vue';

const BACKEND_URL = import.meta.env.VITE_BACKEND_URL;

const props = defineProps<{
  card: TechniqueCard
  calculateIsOwned?: boolean | undefined;
}>();

const isOwned = computed(() => {
  if (props.calculateIsOwned === undefined || !props.calculateIsOwned) {
    return true;
  }
  return props.card.isObtained === true;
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
      isOwned ? `owned border-2 ${rarityBorderClass} cursor-pointer` : 'unowned border border-gray-600 cursor-default'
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
        :src="card.technique.element.imageUrl"
        :alt="card.technique.element.label"
        class="w-3.5 h-3.5 object-contain drop-shadow-md"
      />
      <span class="font-bold text-[10px] truncate max-w-[85%] pl-2">
        {{ card.technique.name }}
      </span>
      <img
        :src="card.technique.type.imageUrl"
        :alt="card.technique.type.label"
        class="w-3.5 h-3.5 object-contain drop-shadow-md"
      />
    </div>

    <div class="w-full h-32 relative z-0"></div>

    <div class="p-2 relative z-10 backdrop-blur-[1px] bg-black/20 rounded border border-white/10 mt-auto">
      <div class="flex justify-center items-center text-gray-200 px-0.5">
        <span class="font-bold text-orange-500 text-[12px]">{{ card.technique.power }}</span>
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

.owned:hover {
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

