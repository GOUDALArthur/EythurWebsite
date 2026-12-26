<script setup lang="ts">
import { vCardLight } from '../utils/cardLight';
import { computed, ref, watch } from 'vue';
import { useCardRarityStore } from "../stores/cardRarityStore";
import { useElementStore } from '../stores/elementStore';
import { useTechniqueStore } from '../stores/techniqueStore';
import { useTechniqueTypeStore } from '../stores/techniqueTypeStore';
import type { TechniqueCard } from '../types/techniqueCard';
import { getImageUrl } from '../utils/imageHelper';

const cardRarityStore = useCardRarityStore();
const elementStore = useElementStore();
const techniqueStore = useTechniqueStore();
const techniqueTypeStore = useTechniqueTypeStore();

const props = defineProps<{
  card: TechniqueCard
  calculateIsOwned?: boolean | undefined,
  disableHover?: boolean
}>();

const technique = computed(() => techniqueStore.getTechnique(props.card.techniqueId));
const rarity = computed(() => cardRarityStore.getCardRarity(props.card.rarityId));
const element = computed(() => {
  if (!technique.value) return null;
  return elementStore.getElement(technique.value.elementId);
})
const type = computed(() => {
  if (!technique.value) return null;
  return techniqueTypeStore.getTechniqueType(technique.value.typeId);
});

const isOwned = computed(() => {
  if (props.calculateIsOwned === undefined || !props.calculateIsOwned) {
    return true;
  }
  return props.card.quantityObtained > 0;
});

const titleRef = ref<HTMLSpanElement | null>(null);

watch([titleRef, () => technique.value?.name], ([element], _, onCleanup) => {
  if (!element) return;

  const fitTitle = () => {
    element.style.fontSize = '';
    const availableWidth = element.clientWidth;
    const textWidth = element.scrollWidth;
    if (availableWidth > 0 && textWidth > availableWidth) {
      const baseFontSize = parseFloat(getComputedStyle(element).fontSize);
      let fittedFontSize = baseFontSize * availableWidth / textWidth;
      element.style.fontSize = `${fittedFontSize}px`;
      if (element.scrollWidth > element.clientWidth) {
        fittedFontSize = fittedFontSize * element.clientWidth / element.scrollWidth;
        element.style.fontSize = `${fittedFontSize}px`;
      }
    }
  };

  let observer: ResizeObserver | null = null;
  if (typeof ResizeObserver !== 'undefined') {
    observer = new ResizeObserver(fitTitle);
    observer.observe(element);
  }
  fitTitle();

  let active = true;
  document.fonts?.ready.then(() => {
    if (active) fitTitle();
  });

  onCleanup(() => {
    active = false;
    observer?.disconnect();
  });
}, { flush: 'post' });
</script>

<template>
  <div v-if="!technique || !element || !rarity || !type" class="flex items-center justify-center w-full h-full bg-gray-800 text-white text-sm font-bold rounded-lg">
    Erreur données
  </div>

  <div
    v-else v-card-light
    class="card-frame aspect-[3/4] rounded-lg relative shadow-lg transition-all duration-300"
    :class="[
      isOwned ? 'owned' : 'unowned cursor-default',
      isOwned && !disableHover ? 'cursor-pointer hover-zoom' : ''
    ]"
  >
    <div
      class="card-face p-1 rounded-lg flex flex-col justify-between overflow-hidden"
      :class="[
        isOwned ? `border-3 border-${rarity.colorClass}` : 'border border-gray-600'
      ]"
      :style="{
        backgroundImage:`url('${getImageUrl(card.imageUrl)}')`,
        backgroundSize: 'cover',
        backgroundPosition: 'center'
      }"
    >
      <div v-if="!isOwned" class="absolute inset-0 bg-gray-900/70 z-0"></div>

      <div class="absolute inset-0 bg-gradient-to-b from-black/30 via-transparent to-black/60 z-0 pointer-events-none"></div>

      <div class="flex justify-between items-center gap-1 bg-black/40 p-1 rounded relative z-10 border border-white/10 shadow-sm">
        <img
          :src="element.imageUrl"
          :alt="element.label"
          class="w-3.5 h-3.5 shrink-0 object-contain drop-shadow-md"
        />
        <span
          ref="titleRef"
          class="flex-1 min-w-0 font-bold text-[10px] text-center truncate"
        >
          {{ technique.name }}
        </span>
        <img
          :src="type.imageUrl"
          :alt="type.label"
          class="w-3.5 h-3.5 shrink-0 object-contain drop-shadow-md"
        />
      </div>

      <div class="w-full h-32 relative z-0"></div>

      <div class="p-2 relative z-10 backdrop-blur-[1px] bg-black/20 rounded border border-white/10 mt-auto">
        <div class="flex justify-center items-center text-gray-200 px-0.5">
          <span class="font-bold text-orange-500 text-[12px]">{{ technique.power }}</span>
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
</style>

