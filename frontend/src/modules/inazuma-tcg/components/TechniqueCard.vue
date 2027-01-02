<script setup lang="ts">
import { useLazyBackground } from '../composables/useLazyBackground';
import { vCardLight } from '../utils/cardLight';
import { computed, ref, watch } from 'vue';
import { useCardRarityStore } from "../stores/cardRarityStore";
import { useElementStore } from '../stores/elementStore';
import { useTechniqueStore } from '../stores/techniqueStore';
import { useTechniqueTypeStore } from '../stores/techniqueTypeStore';
import type { TechniqueCard } from '../types/techniqueCard';
import { getImageUrl, type ImageSize } from '../utils/imageHelper';

const cardRarityStore = useCardRarityStore();
const elementStore = useElementStore();
const techniqueStore = useTechniqueStore();
const techniqueTypeStore = useTechniqueTypeStore();

const props = defineProps<{
  card: TechniqueCard
  imageSize?: ImageSize
  lazyBackground?: boolean
  calculateIsOwned?: boolean | undefined,
  disableHover?: boolean
}>();

const { backgroundTarget, backgroundImage } = useLazyBackground(
  () => getImageUrl(props.card.imageUrl, props.imageSize),
  () => props.lazyBackground
);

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

const elementIconUrl = computed(() => getImageUrl(element.value?.imageUrl));
const typeIconUrl = computed(() => getImageUrl(type.value?.imageUrl));
const elementIconFailed = ref(false);
const typeIconFailed = ref(false);

watch(elementIconUrl, () => {
  elementIconFailed.value = false;
});

watch(typeIconUrl, () => {
  typeIconFailed.value = false;
});

const techniqueBadges = computed(() => {
  const current = technique.value;
  if (!current) return [];

  const badges: Array<{ label: string; title: string; colorClass: string }> = [];
  if (current.blockade) {
    badges.push({ label: 'B', title: 'Blocage', colorClass: 'bg-red-600' });
  }
  if (current.longShot) {
    badges.push({ label: 'T', title: 'Tir de loin', colorClass: 'bg-green-600' });
  }
  if (current.chain) {
    badges.push({ label: 'C', title: 'Chaîne', colorClass: 'bg-blue-900' });
  }
  return badges;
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
    v-else v-card-light ref="backgroundTarget"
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
        '--card-bg': backgroundImage,
        backgroundImage: 'var(--card-bg)',
        backgroundSize: 'cover',
        backgroundPosition: 'center'
      }"
    >
      <div v-if="!isOwned" class="absolute inset-0 bg-gray-900/70 z-0"></div>

      <div class="absolute inset-0 bg-gradient-to-b from-black/30 via-transparent to-black/60 z-0 pointer-events-none"></div>

      <div class="flex justify-between items-center gap-1 bg-black/40 p-1 rounded relative z-10 border border-white/10 shadow-sm">
        <img
          v-if="elementIconUrl && !elementIconFailed"
          :src="elementIconUrl"
          :alt="element.label"
          class="w-3.5 h-3.5 shrink-0 object-contain drop-shadow-md"
          @error="elementIconFailed = true"
        />
        <span
          v-else
          data-testid="technique-element-fallback"
          :title="element.label"
          :aria-label="element.label"
          class="inline-flex h-3.5 w-3.5 shrink-0 items-center justify-center rounded-full border border-white/30 bg-gray-800/90 text-[8px] font-black leading-none text-white"
        >
          {{ element.label.slice(0, 1).toUpperCase() }}
        </span>
        <span
          ref="titleRef"
          class="flex-1 min-w-0 font-bold text-[10px] text-center truncate"
        >
          {{ technique.name }}
        </span>
        <img
          v-if="typeIconUrl && !typeIconFailed"
          :src="typeIconUrl"
          :alt="type.label"
          class="w-3.5 h-3.5 shrink-0 object-contain drop-shadow-md"
          @error="typeIconFailed = true"
        />
        <span
          v-else
          data-testid="technique-type-fallback"
          :title="type.label"
          :aria-label="type.label"
          class="inline-flex h-3.5 w-3.5 shrink-0 items-center justify-center rounded-full border border-white/30 bg-gray-800/90 text-[8px] font-black leading-none text-white"
        >
          {{ type.label.slice(0, 1).toUpperCase() }}
        </span>
      </div>

      <div class="w-full h-32 relative z-0"></div>

      <div class="p-2 relative z-10 overflow-hidden rounded border border-white/10 mt-auto">
        <div aria-hidden="true" class="power-backdrop">
          <div v-if="!isOwned" class="absolute inset-0 bg-gray-900/70"></div>
          <div class="absolute inset-0 bg-gradient-to-b from-black/30 via-transparent to-black/60"></div>
        </div>
        <div aria-hidden="true" class="absolute inset-0 bg-black/20 pointer-events-none"></div>
        <div class="relative z-10 flex justify-center items-center text-gray-200 px-0.5">
          <span class="font-bold text-orange-500 text-[12px]">{{ technique.power }}</span>
        </div>
        <div
          v-if="techniqueBadges.length > 0"
          class="absolute right-1 top-1/2 -translate-y-1/2 z-10 flex items-center gap-0.5"
        >
          <span
            v-for="badge in techniqueBadges"
            :key="badge.label"
            :title="badge.title"
            class="inline-flex items-center justify-center w-3.5 h-3.5 rounded-sm text-[9px] font-black leading-none text-white border border-white/25 shadow-sm select-none"
            :class="badge.colorClass"
          >
            {{ badge.label }}
          </span>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.card-frame {
  transform-origin: center center;
}

.card-face {
  container-type: size;
}

.power-backdrop {
  position: absolute;
  left: calc(-0.25rem - 1px);
  right: calc(-0.25rem - 1px);
  bottom: calc(-0.25rem - 1px);
  height: calc(100cqh + 0.5rem);
  background-image: var(--card-bg);
  background-size: cover;
  background-position: center;
  filter: blur(1px);
  pointer-events: none;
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

