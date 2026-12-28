<script setup lang="ts">
import { watch } from 'vue';
import { useMarketRealtimeStore } from '../stores/marketRealtimeStore';
import type { MarketToastItem } from '../types/market';

const realtime = useMarketRealtimeStore();

// Acknowledge durable live-presented notices ONLY after Vue commits the DOM nodes.
watch(
  () => realtime.toasts.map((t) => t.id),
  (ids) => {
    for (const id of ids) {
      realtime.markToastRendered(id);
    }
  },
  { flush: 'post', immediate: true },
);

function accentClass(accent: MarketToastItem['accent']): string {
  switch (accent) {
    case 'emerald':
      return 'border-emerald-400/70 border-t-emerald-400';
    case 'blue':
      return 'border-sky-400/70 border-t-sky-400';
    case 'purple':
      return 'border-purple-400/70 border-t-purple-400';
    case 'rose':
      return 'border-rose-400/70 border-t-rose-400';
    default:
      return 'border-yellow-500/70 border-t-yellow-500';
  }
}
</script>

<template>
  <Teleport to="body">
    <div
      v-if="realtime.toasts.length > 0"
      data-testid="market-toast-host"
      aria-live="polite"
      aria-atomic="false"
      class="pointer-events-none fixed bottom-3 right-3 z-[320] flex w-[calc(100vw-1.5rem)] max-w-sm flex-col gap-1 sm:gap-2.5 sm:bottom-auto sm:right-5 sm:top-5"
    >
      <div
        v-for="toast in realtime.toasts"
        :key="toast.id"
        role="status"
        :data-testid="`market-toast-${toast.kind}`"
        :data-toast-id="toast.id"
        :data-notice-id="toast.noticeId ?? undefined"
        class="rounded-2xl border border-t-4 bg-gray-900/95 p-2 sm:p-3.5 text-left text-white shadow-2xl backdrop-blur-md transition-opacity"
        :class="accentClass(toast.accent)"
      >
        <div class="flex items-start justify-between gap-2.5">
          <div class="min-w-0 flex-1">
            <p class="text-sm font-bold text-yellow-200">{{ toast.title }}</p>
            <p class="mt-0.5 break-words text-xs leading-relaxed text-gray-200">{{ toast.message }}</p>
          </div>
          <button
            type="button"
            aria-label="Fermer l’avis"
            class="pointer-events-auto shrink-0 rounded-lg px-2 py-0.5 text-xs font-bold text-gray-400 transition-colors hover:bg-gray-800 hover:text-white focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
            @click="realtime.dismissToast(toast.id)"
          >
            ✕
          </button>
        </div>
      </div>
    </div>
  </Teleport>
</template>
