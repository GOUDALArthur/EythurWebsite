<script setup lang="ts">
import { unitCount } from '../utils/market';
import { computed, watch } from 'vue';
import { useMarketStore } from '../stores/marketStore';
import type { MarketAdSummary, MarketTab } from '../types/market';
import { computeCountdown, formatExactAmount, sortMarketCards } from '../utils/market';
import FavoriteStar from './FavoriteStar.vue';
import MarketCardThumb from './MarketCardThumb.vue';
import MarketWishesTooltip from './MarketWishesTooltip.vue';

const props = defineProps<{
  ad: MarketAdSummary;
  tab: MarketTab;
}>();

const emit = defineEmits<{
  open: [ad: MarketAdSummary];
  toggleFavorite: [ad: MarketAdSummary];
}>();

const marketStore = useMarketStore();

const orderedFan = computed(() =>
  sortMarketCards(props.ad.previewCards, marketStore.rarityRankByModelId).slice(0, 3),
);

const hiddenCount = computed(() => Math.max(0, props.ad.cardCount - unitCount(orderedFan.value)));

const hasDiode = computed(() => marketStore.adHasDiode(props.ad, props.tab));

const isFavoriteBusy = computed(() => marketStore.favoriteInFlight.has(props.ad.id));

const countdown = computed(() => computeCountdown(props.ad, marketStore.serverNowMs));

watch(
  () => countdown.value.boundaryCrossed,
  (crossed) => {
    if (crossed) {
      marketStore.notifyBoundaryCrossed(props.ad.id, `${props.ad.state}:${props.ad.endAt}:${props.ad.decisionAt ?? ''}`);
    }
  },
);

const formattedDisplayPrice = computed(() =>
  props.ad.displayPrice != null ? formatExactAmount(props.ad.displayPrice) : '',
);
const isLongPrice = computed(() => formattedDisplayPrice.value.length > 12);

const themeClass = computed(() => {
  if (props.ad.isMine) return 'market-ad--mine';
  if (props.ad.ineligibleByHistory) return 'market-ad--ineligible';
  return props.ad.type === 'AUCTION' ? 'market-ad--auction' : 'market-ad--trade';
});

const accessibleLabel = computed(() => {
  const parts: string[] = [];
  parts.push(props.ad.type === 'AUCTION' ? 'Enchère' : 'Échange');
  if (props.ad.isMine) parts.push('votre annonce');
  if (props.ad.cardCount > 1) parts.push(`lot de ${props.ad.cardCount} cartes`);
  if (props.ad.type === 'AUCTION' && props.ad.displayPrice) {
    parts.push(`prix ${formatExactAmount(props.ad.displayPrice)} golds`);
  }
  if (props.ad.ineligibleByHistory && !props.ad.isMine) {
    parts.push('participation impossible par détention antérieure');
  }
  parts.push(`${countdown.value.prefix} ${countdown.value.formatted}`.trim());
  return parts.join(', ');
});

function fanCardClass(index: number, total: number): string {
  if (total === 2) {
    return index === 0 ? 'fan-2-a' : 'fan-2-b';
  }
  if (total >= 3) {
    if (index === 0) return 'fan-3-a';
    if (index === 1) return 'fan-3-b';
    return 'fan-3-c';
  }
  return '';
}

function handleActivate() {
  emit('open', props.ad);
}
</script>

<template>
  <article
    :data-ad-id="ad.id"
    tabindex="0"
    role="button"
    :aria-label="accessibleLabel"
    class="market-ad group relative flex cursor-pointer flex-col justify-between rounded-2xl border-2 p-4 transition-shadow duration-200 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-yellow-400"
    :class="themeClass"
    @click="handleActivate"
    @keydown.enter.prevent="handleActivate"
    @keydown.space.prevent="handleActivate"
  >
    <!-- Screen-reader context only: no visible type or personal label -->
    <span class="sr-only">{{ accessibleLabel }}</span>

    <!-- Alert diode (with dark border for contrast on yellow personal background) -->
    <span
      v-if="hasDiode"
      class="market-diode absolute right-3 top-3 z-[70] h-3.5 w-3.5 rounded-full bg-yellow-400"
      :class="ad.isMine ? 'border-2 border-gray-950 ring-2 ring-gray-950/80' : 'border border-gray-950/90'"
      role="status"
      aria-label="Notification active"
    />

    <!-- Card stage: identical height for single auction, single trade, and multi-card lots -->
    <div
      class="ad-stage relative flex min-h-[214px] w-full items-center justify-center py-2"
      :class="{ 'grayscale opacity-75': ad.ineligibleByHistory && !ad.isMine }"
    >
      <!-- Single card -->
      <div v-if="orderedFan.length === 1" class="single-card-wrap w-[136px] sm:w-[144px]">
        <MarketCardThumb
          :technique-card-id="orderedFan[0].techniqueCardId" :quantity="orderedFan[0].quantity" :model-id="orderedFan[0].modelId"
          :is-foil="orderedFan[0].isFoil"
          :is-prismatic="orderedFan[0].isPrismatic"
          :is-full-art="orderedFan[0].isFullArt"
          :is-upgraded="orderedFan[0].isUpgraded"
          :is-maxed="orderedFan[0].isMaxed"
          :lazy="true"
        />
      </div>

      <!-- Fan of 2 or 3 cards -->
      <div v-else-if="orderedFan.length > 1" class="fan-stage relative flex h-[194px] w-full items-center justify-center">
        <div
          v-for="(card, idx) in orderedFan"
          :key="`${ad.id}-fan-${idx}-${card.modelId}`"
          class="fan-item absolute w-[112px] sm:w-[118px]"
          :class="fanCardClass(idx, orderedFan.length)"
        >
          <MarketCardThumb
            :technique-card-id="card.techniqueCardId" :quantity="card.quantity" :model-id="card.modelId"
            :is-foil="card.isFoil"
            :is-prismatic="card.isPrismatic"
            :is-full-art="card.isFullArt"
            :is-upgraded="card.isUpgraded"
            :is-maxed="card.isMaxed"
            :lazy="true"
          />
        </div>

        <!-- +x pill ONLY when cards are hidden beyond the 3 visible fan cards -->
        <span
          v-if="hiddenCount > 0"
          data-testid="hidden-count"
          class="pointer-events-none absolute bottom-1 right-1 z-[65] rounded-full border border-gray-950 bg-gray-900/95 px-2.5 py-0.5 text-xs font-extrabold tracking-wide text-yellow-300 shadow-lg"
        >
          +{{ hiddenCount }}
        </span>
      </div>
    </div>

    <!-- Stable footer strip: Price or Wishes icon | Countdown | Favorite button -->
    <div
      class="mt-3 flex min-h-[64px] flex-wrap items-center justify-between gap-x-2 gap-y-1 border-t border-white/10 pt-2.5"
    >
      <!-- Left slot: exact auction price OR trade wishes icon -->
      <div class="flex min-w-[36px] items-center" :class="{ 'w-full justify-between': isLongPrice }">
        <div
          v-if="ad.type === 'AUCTION' && ad.displayPrice != null"
          class="inline-flex items-center gap-1.5 whitespace-nowrap font-mono font-extrabold text-yellow-300"
          :class="isLongPrice ? 'text-xs' : 'text-sm'"
          data-testid="ad-price"
        >
          <span
            class="inline-block h-2.5 w-2.5 shrink-0 rounded-full bg-yellow-400 shadow-[0_0_6px_rgba(250,204,21,0.7)]"
            aria-hidden="true"
          />
          <span>{{ formattedDisplayPrice }}</span>
        </div>

        <MarketWishesTooltip
          v-else-if="ad.type === 'TRADE' && ad.hasWishes"
          :wishes="ad.wishes ?? []" :technique-wishes="ad.techniqueWishes"
          placement="top"
        />

        <!-- For ultra-long bigint prices, keep favorite aligned on row 1 so countdown sits cleanly below -->
        <button
          v-if="isLongPrice && ad.canFavorite"
          type="button"
          :disabled="isFavoriteBusy"
          :aria-pressed="ad.isFavorite"
          :aria-label="ad.isFavorite ? 'Retirer des favoris' : 'Ajouter aux favoris'"
          data-testid="favorite-toggle"
          class="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-gray-900/60 transition-transform hover:scale-110 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-400 disabled:opacity-50"
          @click.stop="emit('toggleFavorite', ad)"
        >
          <FavoriteStar :active="ad.isFavorite" class="!h-5 !w-5" />
        </button>
      </div>

      <!-- Center slot: live monotone local countdown (no last-minute emphasis) -->
      <div
        class="whitespace-nowrap text-center text-xs font-semibold text-gray-200"
        :class="{ 'w-full text-left': isLongPrice }"
        data-testid="ad-countdown"
      >
        <span v-if="countdown.prefix" class="mr-1 text-gray-400">{{ countdown.prefix }}</span>
        <span class="font-mono text-gray-100">{{ countdown.formatted }}</span>
      </div>

      <!-- Right slot: discreet favorite toggle for others' ads only -->
      <div v-if="!isLongPrice" class="flex min-w-[34px] items-center justify-end">
        <button
          v-if="ad.canFavorite"
          type="button"
          :disabled="isFavoriteBusy"
          :aria-pressed="ad.isFavorite"
          :aria-label="ad.isFavorite ? 'Retirer des favoris' : 'Ajouter aux favoris'"
          data-testid="favorite-toggle"
          class="inline-flex h-8 w-8 items-center justify-center rounded-full bg-gray-900/60 transition-transform hover:scale-110 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-400 disabled:opacity-50"
          @click.stop="emit('toggleFavorite', ad)"
        >
          <FavoriteStar :active="ad.isFavorite" class="!h-5 !w-5" />
        </button>
      </div>
    </div>
  </article>
</template>

<style scoped>
.market-ad {
  overflow: visible;
  z-index: 1;
}

.market-ad:hover,
.market-ad:focus-within {
  z-index: 40;
}

.market-ad--auction {
  background: linear-gradient(165deg, rgba(23, 37, 84, 0.72), rgba(15, 23, 42, 0.9));
  border-color: rgba(96, 165, 250, 0.65);
  box-shadow: 0 0 24px rgba(59, 130, 246, 0.28), 0 8px 20px rgba(0, 0, 0, 0.4);
}

.market-ad--trade {
  background: linear-gradient(165deg, rgba(59, 7, 100, 0.68), rgba(17, 24, 39, 0.9));
  border-color: rgba(192, 132, 252, 0.65);
  box-shadow: 0 0 24px rgba(168, 85, 247, 0.28), 0 8px 20px rgba(0, 0, 0, 0.4);
}

.market-ad--mine {
  background: linear-gradient(165deg, rgba(113, 63, 18, 0.68), rgba(28, 25, 23, 0.9));
  border-color: rgba(250, 204, 21, 0.8);
  box-shadow: 0 0 24px rgba(234, 179, 8, 0.34), 0 8px 20px rgba(0, 0, 0, 0.4);
}

.market-ad--ineligible {
  background: linear-gradient(165deg, rgba(55, 65, 81, 0.65), rgba(17, 24, 39, 0.92));
  border-color: rgba(156, 163, 175, 0.45);
  box-shadow: 0 4px 14px rgba(0, 0, 0, 0.35);
}

.market-diode {
  box-shadow: 0 0 10px rgba(250, 204, 21, 0.9), 0 0 0 2px rgba(3, 7, 18, 0.9);
}

/* Fan card positioning: top card (#0) stays centered & prominent */
.fan-item {
  transition: transform 0.2s ease, z-index 0s;
}

.fan-item:hover {
  z-index: 60 !important;
}

.fan-2-a {
  transform: translateX(-26px) translateY(4px) rotate(-8deg);
  z-index: 3;
}

.fan-2-b {
  transform: translateX(26px) translateY(4px) rotate(8deg);
  z-index: 2;
}

.fan-3-a {
  transform: translateY(-6px) rotate(0deg);
  z-index: 4;
}

.fan-3-b {
  transform: translateX(-40px) translateY(8px) rotate(-12deg);
  z-index: 3;
}

.fan-3-c {
  transform: translateX(40px) translateY(8px) rotate(12deg);
  z-index: 2;
}
</style>
