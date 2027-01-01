<script setup lang="ts">
import { computed, nextTick, watch } from 'vue';
import { useMarketRealtimeStore } from '../stores/marketRealtimeStore';
import { formatMarketNotice } from '../utils/marketRealtime';
import ConfirmationDialog from './ConfirmationDialog.vue';

const realtime = useMarketRealtimeStore();

const formattedRows = computed(() =>
  realtime.recapNotices.map((notice) => ({
    ...formatMarketNotice(notice, realtime.resolveModelName, realtime.resolveTechniqueName),
    createdAt: notice.createdAt,
  })),
);

function formatDate(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  return d.toLocaleString('fr-FR', {
    day: '2-digit',
    month: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  });
}

// Confirm presentation ONLY after DOM render of the exact frozen recap subset.
watch(
  () => [realtime.recapOpen, realtime.recapNotices.map((n) => n.id).join(',')] as const,
  async ([isOpen]) => {
    if (!isOpen || realtime.recapNotices.length === 0) return;
    const frozenIds = realtime.recapNotices.map((n) => n.id);
    await nextTick();
    if (!realtime.recapOpen) return;
    realtime.confirmRecapRendered(frozenIds);
  },
  { flush: 'post', immediate: true },
);
</script>

<template>
  <ConfirmationDialog
    v-if="realtime.recapOpen && formattedRows.length > 0"
    hide-cancel
    confirm-label="Fermer"
    @confirm="realtime.closeRecap()"
    @cancel="realtime.closeRecap()"
  >
    <template #title>Résultats du marché</template>
    <div data-testid="market-recap-dialog" class="space-y-2.5 text-left">
      <p class="text-center text-xs text-gray-400">
        Voici les résultats survenus pendant votre absence.
      </p>
      <ul class="max-h-[55dvh] space-y-2 overflow-y-auto pr-1">
        <li
          v-for="row in formattedRows"
          :key="row.id"
          :data-recap-notice-id="row.id"
          class="rounded-xl border border-gray-700/80 bg-gray-800/70 p-3"
        >
          <div class="flex flex-wrap items-center justify-between gap-2">
            <span class="text-sm font-bold text-yellow-300">{{ row.title }}</span>
            <span class="rounded-full bg-gray-900/80 px-2 py-0.5 text-[11px] font-semibold text-gray-300">
              {{ row.roleLabel }}
            </span>
          </div>
          <p class="mt-1 break-words text-xs leading-relaxed text-gray-100">{{ row.message }}</p>
          <p v-if="formatDate(row.createdAt)" class="mt-1 text-[11px] text-gray-400">
            {{ formatDate(row.createdAt) }}
          </p>
        </li>
      </ul>
    </div>
  </ConfirmationDialog>
</template>
