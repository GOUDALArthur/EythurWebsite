<script lang="ts">
import { ref } from 'vue';

function detectInitialTouchMode(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false;
  return window.matchMedia('(hover: none), (pointer: coarse)').matches;
}

const marketTouchMode = ref<boolean>(detectInitialTouchMode());
// Scale the title, portrait and stats together from a 168 x 224 layout.
const cardSizes = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver((entries) => {
  for (const { target, contentRect } of entries) {
    if (target instanceof HTMLElement && contentRect.width > 0) {
      target.style.setProperty('--card-scale', String(contentRect.width / 168));
    }
  }
});

let activeThumbInstances = 0;
let mediaQueryList: MediaQueryList | null = null;

function handleGlobalPointerDown(e: PointerEvent) {
  if (e.pointerType === 'touch') {
    marketTouchMode.value = true;
  } else if (e.pointerType === 'mouse' || e.pointerType === 'pen') {
    marketTouchMode.value = false;
  }
}

function handleGlobalPointerMove(e: PointerEvent) {
  if (e.pointerType === 'mouse' || e.pointerType === 'pen') {
    marketTouchMode.value = false;
  }
}

function handleMediaChange(e: MediaQueryListEvent) {
  marketTouchMode.value = e.matches;
}

function retainPointerModeListeners() {
  if (typeof window === 'undefined') return;
  if (activeThumbInstances === 0) {
    marketTouchMode.value = detectInitialTouchMode();
    window.addEventListener('pointerdown', handleGlobalPointerDown, { capture: true, passive: true });
    window.addEventListener('pointermove', handleGlobalPointerMove, { capture: true, passive: true });
    if (typeof window.matchMedia === 'function') {
      mediaQueryList = window.matchMedia('(hover: none), (pointer: coarse)');
      mediaQueryList.addEventListener?.('change', handleMediaChange);
    }
  }
  activeThumbInstances++;
}

function releasePointerModeListeners() {
  if (typeof window === 'undefined') return;
  activeThumbInstances = Math.max(0, activeThumbInstances - 1);
  if (activeThumbInstances === 0) {
    window.removeEventListener('pointerdown', handleGlobalPointerDown, { capture: true });
    window.removeEventListener('pointermove', handleGlobalPointerMove, { capture: true });
    mediaQueryList?.removeEventListener?.('change', handleMediaChange);
    mediaQueryList = null;
  }
}
</script>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted } from 'vue';
import { useMarketStore } from '../stores/marketStore';
import { formatExactAmount } from '../utils/market';
import TechniqueCard from './TechniqueCard.vue';
import BadgeMax from './BadgeMax.vue';
import BadgeUpgrade from './BadgeUpgrade.vue';
import PlayerCardBasic from './PlayerCardBasic.vue';
import PlayerCardFullArt from './PlayerCardFullArt.vue';

const props = withDefaults(
  defineProps<{
    modelId: string;
    techniqueCardId?: string;
    quantity?: string;
    isFoil?: boolean;
    isPrismatic?: boolean;
    isFullArt?: boolean;
    isUpgraded?: boolean;
    isMaxed?: boolean;
    isWish?: boolean;
    detailed?: boolean;
    disableHover?: boolean;
    mini?: boolean;
    lazy?: boolean;
  }>(),
  {
    isFoil: false,
    isPrismatic: false,
    isFullArt: false,
    isUpgraded: false,
    isMaxed: false,
    isWish: false,
    detailed: false,
    disableHover: false,
    mini: false,
    lazy: false,
  },
);

const marketStore = useMarketStore();
const thumbEl = ref<HTMLElement | null>(null);
const visualReady = ref(!props.lazy || typeof IntersectionObserver === 'undefined');
let lazyObserver: IntersectionObserver | null = null;

onMounted(() => {
  retainPointerModeListeners();
  if (thumbEl.value && !props.mini && !props.detailed) cardSizes?.observe(thumbEl.value);
  if (visualReady.value || !thumbEl.value || typeof IntersectionObserver === 'undefined') {
    visualReady.value = true;
    return;
  }
  const rect = thumbEl.value.getBoundingClientRect();
  if (rect.top < window.innerHeight + 250 && rect.bottom > -250) {
    visualReady.value = true;
    return;
  }
  lazyObserver = new IntersectionObserver(
    (entries) => {
      if (entries.some((e) => e.isIntersecting)) {
        visualReady.value = true;
        lazyObserver?.disconnect();
        lazyObserver = null;
      }
    },
    { rootMargin: '250px 0px' },
  );
  lazyObserver.observe(thumbEl.value);
});

onBeforeUnmount(() => {
  if (thumbEl.value) cardSizes?.unobserve(thumbEl.value);
  releasePointerModeListeners();
  lazyObserver?.disconnect();
  lazyObserver = null;
});

const effectiveDisableHover = computed(() => props.disableHover || marketTouchMode.value);

const technique = computed(() => {
  const m = props.techniqueCardId && marketStore.techniqueModelsById.get(props.techniqueCardId);
  return m ? { ...m, id: Number(m.id), techniqueId: Number(m.techniqueId), rarityId: Number(m.rarityId),
    quantityHeld: 0, quantityObtained: 0 } : null;
});

const rendered = computed(() =>
  marketStore.toRenderedCard(props.modelId, {
    isFoil: props.isFoil,
    isPrismatic: props.isPrismatic,
    isFullArt: props.isFullArt,
  }),
);

// For real instances, MAX implies UP (single MAX badge like UserCardRow).
// For wishes, UP and MAX are independent badges and can overlap when both are checked.
const showUpBadge = computed(() => (props.isWish ? props.isUpgraded : props.isUpgraded && !props.isMaxed));
const showMaxBadge = computed(() => props.isMaxed);
</script>

<template>
  <div
    ref="thumbEl"
    class="market-card-thumb relative aspect-[3/4] w-full shrink-0 self-start select-none"
    :class="{
      'market-card-thumb--mini': mini,
      'market-card-thumb--hoverable': !mini && !effectiveDisableHover,
    }"
  >
    <template v-if="techniqueCardId">
      <TechniqueCard v-if="technique" :card="technique" :disable-hover="mini || effectiveDisableHover" class="h-full w-full" />
      <span v-else>Technique #{{ techniqueCardId }}</span>
      <span v-if="quantity && quantity !== '1'" class="absolute bottom-1 right-1 z-[65] pointer-events-none rounded-full bg-gray-950 px-2 py-0.5 font-mono font-bold text-white ring-1 ring-white/40" :class="mini ? 'text-xs' : 'text-sm'">×{{ formatExactAmount(quantity) }}</span>
    </template>
    <div
      v-else-if="!rendered"
      class="flex h-full w-full items-center justify-center rounded-lg border border-gray-700 bg-gray-800 text-xs font-semibold text-gray-300"
    >
      #{{ modelId }}
    </div>

    <div
      v-else-if="!visualReady"
      data-testid="market-card-lazy-placeholder"
      aria-hidden="true"
      class="h-full w-full rounded-lg border border-gray-700/70 bg-gray-800/60"
    />

    <div v-else-if="mini" class="mini-card-shell">
      <component
        :is="rendered.isFullArt ? PlayerCardFullArt : PlayerCardBasic"
        :card="rendered"
        :is-owned="true"
        :disable-hover="true"
        class="mini-card-inner"
      />
    </div>

    <div v-else class="absolute inset-0" style="zoom: var(--card-scale, 1)">
      <component
        :is="rendered.isFullArt ? PlayerCardFullArt : PlayerCardBasic"
        :card="rendered"
        :is-owned="true"
        :detailed="detailed"
        :disable-hover="effectiveDisableHover"
        class="h-full w-full"
      />
    </div>

    <!-- Status badges in top-right corner, cleanly above own card (z-49) and isolated per card -->
    <div
      v-if="!techniqueCardId && (showUpBadge || showMaxBadge)"
      class="market-badge-overlay pointer-events-none absolute -right-2 -top-2 z-[60] flex items-center"
      aria-hidden="true"
    >
      <div v-if="showUpBadge" class="badge-slot">
        <BadgeUpgrade class="badge-scale" :class="{ 'badge-scale--mini': mini }" />
      </div>
      <div v-if="showMaxBadge" class="badge-slot" :class="showUpBadge ? (mini ? '-ml-0.5' : '-ml-1') : ''">
        <BadgeMax class="badge-scale" :class="{ 'badge-scale--mini': mini }" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.market-card-thumb {
  overflow: visible;
  isolation: isolate;
  z-index: 1;
}

.market-card-thumb--hoverable:hover {
  z-index: 55;
}

.market-card-thumb--mini {
  width: 78px;
}

.mini-card-shell {
  position: relative;
  width: 100%;
  height: 100%;
  overflow: visible;
  pointer-events: none;
}

.mini-card-inner {
  width: 156px;
  height: 208px;
  transform-origin: top left;
  transform: scale(0.5) !important;
  transition: none !important;
  animation: none !important;
  pointer-events: none;
}

.mini-card-inner :deep(.foil-light),
.mini-card-inner :deep(.card-face) {
  animation: none !important;
  transition: none !important;
}

.badge-slot {
  width: 28px;
  height: 28px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.market-card-thumb--mini .badge-slot {
  width: 20px;
  height: 20px;
}

.badge-scale {
  transform: scale(0.28);
  transform-origin: center center;
  flex-shrink: 0;
}

.badge-scale--mini {
  transform: scale(0.2);
}
</style>
