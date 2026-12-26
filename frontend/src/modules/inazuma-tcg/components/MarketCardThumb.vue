<script setup lang="ts">
import { computed } from 'vue';
import { useMarketStore } from '../stores/marketStore';
import BadgeMax from './BadgeMax.vue';
import BadgeUpgrade from './BadgeUpgrade.vue';
import PlayerCardBasic from './PlayerCardBasic.vue';
import PlayerCardFullArt from './PlayerCardFullArt.vue';

const props = withDefaults(
  defineProps<{
    modelId: string;
    isFoil?: boolean;
    isPrismatic?: boolean;
    isFullArt?: boolean;
    isUpgraded?: boolean;
    isMaxed?: boolean;
    isWish?: boolean;
    detailed?: boolean;
    disableHover?: boolean;
    mini?: boolean;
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
  },
);

const marketStore = useMarketStore();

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
    class="market-card-thumb relative aspect-[3/4] w-full select-none"
    :class="{ 'market-card-thumb--mini': mini }"
  >
    <div
      v-if="!rendered"
      class="flex h-full w-full items-center justify-center rounded-lg border border-gray-700 bg-gray-800 text-xs font-semibold text-gray-300"
    >
      #{{ modelId }}
    </div>

    <div v-else-if="mini" class="mini-card-shell">
      <component
        :is="rendered.isFullArt ? PlayerCardFullArt : PlayerCardBasic"
        :card="rendered"
        :is-owned="true"
        :disable-hover="true"
        class="mini-card-inner"
      />
    </div>

    <component
      v-else
      :is="rendered.isFullArt ? PlayerCardFullArt : PlayerCardBasic"
      :card="rendered"
      :is-owned="true"
      :detailed="detailed"
      :disable-hover="disableHover"
      class="h-full w-full"
    />

    <!-- Status badges in top-right corner, cleanly above own card (z-49) and isolated per card -->
    <div
      v-if="showUpBadge || showMaxBadge"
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

.market-card-thumb:hover {
  z-index: 55;
}

.market-card-thumb--mini {
  width: 78px;
  height: 104px;
}

.mini-card-shell {
  position: relative;
  width: 78px;
  height: 104px;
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
