import { defineStore } from 'pinia';
import { ref } from 'vue';

/**
 * Lightweight, zero-API reactive signal bus for cross-module realtime updates
 * (Collection, Fusion, BoostersHome, TeamBuilder, LineupEditor) without pulling marketStore.
 */
export const useMarketSignalStore = defineStore('marketSignals', () => {
  const balanceVersion = ref(0);
  const inventoryVersion = ref(0);
  const lineupsVersion = ref(0);

  function bumpBalance() {
    balanceVersion.value++;
  }

  function bumpInventory() {
    inventoryVersion.value++;
  }

  function bumpLineups() {
    lineupsVersion.value++;
  }

  return {
    balanceVersion,
    inventoryVersion,
    lineupsVersion,
    bumpBalance,
    bumpInventory,
    bumpLineups,
  };
});
