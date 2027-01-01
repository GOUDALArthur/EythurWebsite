<script setup lang="ts">
import { unitCount } from '../utils/market';
import { computed } from 'vue';
import { useMarketStore } from '../stores/marketStore';
import type { MarketPreviewCard } from '../types/market';
import { sortMarketCards } from '../utils/market';
import MarketCardThumb from './MarketCardThumb.vue';

const props = defineProps<{
  givenCards: MarketPreviewCard[];
  receivedCards: MarketPreviewCard[];
  givenTitle?: string;
  receivedTitle?: string;
}>();

const store = useMarketStore();

const orderedGiven = computed(() => sortMarketCards(props.givenCards, store.rarityRankByModelId));
const orderedReceived = computed(() => sortMarketCards(props.receivedCards, store.rarityRankByModelId));
</script>

<template>
  <div
    data-testid="trade-lot-comparison"
    class="grid min-w-0 grid-cols-1 gap-4 md:grid-cols-2"
  >
    <section
      data-testid="trade-comparison-given"
      class="min-w-0 rounded-2xl border border-amber-400/35 bg-gray-950/75 p-3.5"
    >
      <h3 class="mb-3 flex items-center justify-between gap-2 text-xs font-bold uppercase tracking-wider text-amber-300">
        <span>{{ givenTitle || 'Vous cédez' }}</span>
        <span class="rounded-full bg-amber-500/20 px-2 py-0.5 font-mono text-[11px] text-amber-200">
          {{ unitCount(orderedGiven) }}
        </span>
      </h3>
      <div class="custom-scrollbar flex max-h-[42dvh] flex-wrap justify-start gap-2.5 overflow-y-auto p-1">
        <MarketCardThumb
          v-for="(card, idx) in orderedGiven"
          :key="`given-${idx}-${card.modelId}`"
          :technique-card-id="card.techniqueCardId" :quantity="card.quantity" :model-id="card.modelId"
          :is-foil="card.isFoil"
          :is-prismatic="card.isPrismatic"
          :is-full-art="card.isFullArt"
          :is-upgraded="card.isUpgraded"
          :is-maxed="card.isMaxed"
          :mini="true"
        />
      </div>
    </section>

    <section
      data-testid="trade-comparison-received"
      class="min-w-0 rounded-2xl border border-emerald-400/35 bg-gray-950/75 p-3.5"
    >
      <h3 class="mb-3 flex items-center justify-between gap-2 text-xs font-bold uppercase tracking-wider text-emerald-300">
        <span>{{ receivedTitle || 'Vous recevez' }}</span>
        <span class="rounded-full bg-emerald-500/20 px-2 py-0.5 font-mono text-[11px] text-emerald-200">
          {{ unitCount(orderedReceived) }}
        </span>
      </h3>
      <div class="custom-scrollbar flex max-h-[42dvh] flex-wrap justify-start gap-2.5 overflow-y-auto p-1">
        <MarketCardThumb
          v-for="(card, idx) in orderedReceived"
          :key="`recv-${idx}-${card.modelId}`"
          :technique-card-id="card.techniqueCardId" :quantity="card.quantity" :model-id="card.modelId"
          :is-foil="card.isFoil"
          :is-prismatic="card.isPrismatic"
          :is-full-art="card.isFullArt"
          :is-upgraded="card.isUpgraded"
          :is-maxed="card.isMaxed"
          :mini="true"
        />
      </div>
    </section>
  </div>
</template>
