<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useAuthStore } from '@/modules/auth/stores/authStore';
import MarketPublish from '../components/MarketPublish.vue';
const publishing = ref(false);
const publishRef = ref<InstanceType<typeof MarketPublish> | null>(null);
import BackButton from '../components/BackButton.vue';
import ConfirmationDialog from '../components/ConfirmationDialog.vue';
import MarketAdCard from '../components/MarketAdCard.vue';
import MarketAdDetailModal from '../components/MarketAdDetailModal.vue';
import MarketFilterBar from '../components/MarketFilterBar.vue';
import MarketRecapDialog from '../components/MarketRecapDialog.vue';
import { useMarketRealtimeStore } from '../stores/marketRealtimeStore';
import { useMarketStore } from '../stores/marketStore';
import type { MarketAdSummary, MarketTab } from '../types/market';
import { loadStores } from '../utils/loadStores';
import { formatMarketBalance, hasActivePublicFilters } from '../utils/market';
import '../styles/style.css';

const authStore = useAuthStore();
const marketStore = useMarketStore();
const realtimeStore = useMarketRealtimeStore();

const gridEl = ref<HTMLElement | null>(null);
const sentinelEl = ref<HTMLElement | null>(null);
const storesReady = ref(false);
const storesError = ref<string | null>(null);
let observer: IntersectionObserver | null = null;

interface TabDef {
  id: MarketTab | 'PUBLISH';
  label: string;
  disabled?: boolean;
}

const tabs: TabDef[] = [
  { id: 'MARKET', label: 'Marché' },
  { id: 'MY_ADS', label: 'Mes annonces' },
  { id: 'MY_OFFERS', label: 'Mes offres' },
  { id: 'FAVORITES', label: 'Favoris' },
  { id: 'PUBLISH', label: 'Publier une annonce' },
];

const activeTab = computed(() => marketStore.activeTab);
const currentMem = computed(() => marketStore.currentTabMemory);
const slots = computed(() => currentMem.value.slots);
const hasVisibleAds = computed(() => slots.value.some((s) => s.kind === 'ad'));

const formattedBalance = computed(() => {
  if (!marketStore.balance) return null;
  return formatMarketBalance(marketStore.balance.availableGold, marketStore.balance.lockedGold);
});

const emptyMessage = computed(() => {
  if (activeTab.value === 'MARKET') {
    return hasActivePublicFilters(marketStore.filters)
      ? 'Aucune annonce ne correspond à vos critères actuels.'
      : 'Aucune annonce disponible pour le moment.';
  }
  if (activeTab.value === 'MY_ADS') return "Vous n'avez aucune annonce active ou programmée.";
  if (activeTab.value === 'MY_OFFERS') return "Vous n'avez aucune participation consultable en cours.";
  return "Vous n'avez aucune annonce accessible en favoris.";
});

function captureAnchor(focusAdId?: string | null) {
  if (publishing.value) return;
  const container = gridEl.value;
  if (!container) {
    marketStore.saveScrollAnchor(activeTab.value, {
      scrollY: typeof window !== 'undefined' ? window.scrollY : 0,
      anchorId: focusAdId ?? null,
      anchorOffset: 0,
      anchorNeighbors: [],
      focusAdId: focusAdId ?? null,
    });
    return;
  }
  const nodes = Array.from(container.querySelectorAll<HTMLElement>('[data-ad-id]'));
  const targetNode =
    (focusAdId ? nodes.find((n) => n.dataset.adId === focusAdId) : null) ??
    nodes.find((n) => n.getBoundingClientRect().bottom > 0) ??
    nodes[0] ??
    null;

  if (!targetNode) {
    marketStore.saveScrollAnchor(activeTab.value, {
      scrollY: window.scrollY,
      anchorId: null,
      anchorOffset: 0,
      anchorNeighbors: [],
      focusAdId: focusAdId ?? null,
    });
    return;
  }

  const idx = nodes.indexOf(targetNode);
  const neighbors: string[] = [];
  for (let delta = 1; delta <= 4; delta++) {
    if (idx + delta < nodes.length) neighbors.push(nodes[idx + delta].dataset.adId!);
    if (idx - delta >= 0) neighbors.push(nodes[idx - delta].dataset.adId!);
  }

  marketStore.saveScrollAnchor(activeTab.value, {
    scrollY: window.scrollY,
    anchorId: targetNode.dataset.adId ?? null,
    anchorOffset: targetNode.getBoundingClientRect().top,
    anchorNeighbors: neighbors,
    focusAdId: focusAdId ?? targetNode.dataset.adId ?? null,
  });
}

async function restoreAnchor(options: { focus?: boolean } = {}) {
  await nextTick();
  const mem = marketStore.tabMemory[activeTab.value];
  const container = gridEl.value;
  if (!container) return;

  const candidates = [mem.anchorId, ...mem.anchorNeighbors].filter((id): id is string => Boolean(id));
  let matchedEl: HTMLElement | null = null;
  for (const id of candidates) {
    const el = container.querySelector<HTMLElement>(`[data-ad-id="${CSS.escape(id)}"]`);
    if (el) {
      matchedEl = el;
      break;
    }
  }

  if (matchedEl) {
    const rect = matchedEl.getBoundingClientRect();
    const desiredTop = mem.anchorOffset || 120;
    const targetScrollY = Math.max(0, window.scrollY + rect.top - desiredTop);
    window.scrollTo({ top: targetScrollY, behavior: 'instant' as ScrollBehavior });
    if (options.focus) {
      matchedEl.focus({ preventScroll: true });
    }
  } else if (mem.scrollY > 0) {
    window.scrollTo({ top: mem.scrollY, behavior: 'instant' as ScrollBehavior });
  }
}

async function handleSelectTab(tab: TabDef) {
  if (!publishing.value) captureAnchor();
  publishing.value = tab.id === 'PUBLISH';
  if (tab.id === 'PUBLISH') return;
  await marketStore.setTab(tab.id);
  await restoreAnchor({ focus: false });
}

function onPublished() {
  publishing.value = false;
  window.scrollTo(0, 0);
  void marketStore.showPublished();
}

function handleOpenAd(ad: MarketAdSummary) {
  captureAnchor(ad.id);
  void marketStore.openAdDetail(ad.id, ad.type);
}

async function handleCloseDetail() {
  marketStore.closeAdDetail();
  await restoreAnchor({ focus: true });
}

function handleToggleFavorite(ad: MarketAdSummary) {
  void marketStore.toggleFavorite(ad.id, ad.isFavorite);
}

function handleManualRefresh() {
  if (publishing.value) {
    void publishRef.value?.refresh();
    void marketStore.loadBalance();
    void marketStore.loadAlerts();
    void marketStore.loadCatalog(true);
    return;
  }
  void marketStore.syncMarket({ forceFullRefresh: true });
}

function setupObserver() {
  observer?.disconnect();
  if (typeof IntersectionObserver === 'undefined' || !sentinelEl.value) return;
  observer = new IntersectionObserver(
    (entries) => {
      if (entries.some((e) => e.isIntersecting) && currentMem.value.nextCursor && !marketStore.isLoadingMore && !marketStore.isLoadingList) {
        void marketStore.loadMore(activeTab.value);
      }
    },
    { rootMargin: '280px 0px' },
  );
  observer.observe(sentinelEl.value);
}

watch(sentinelEl, () => setupObserver());

// If the open detail is forcibly closed (e.g. access loss), restore anchor/focus on the surviving neighbor
watch(
  () => marketStore.openDetail,
  (val, prev) => {
    if (prev && !val) {
      void restoreAnchor({ focus: true });
    }
  },
);

let bootstrapGen = 0;
async function bootstrapAccount(userId: string | null) {
  const generation = ++bootstrapGen;
  publishing.value = false;
  storesReady.value = false;
  marketStore.ensureAccount(userId);
  if (!userId) return;
  storesError.value = null;
  try {
    await loadStores();
    if (generation !== bootstrapGen) return;
    if (marketStore.currentTabMemory.loaded) {
      await marketStore.syncMarket({ validate: true });
      if (generation !== bootstrapGen) return;
      storesReady.value = true;
      await restoreAnchor({ focus: false });
      void realtimeStore.onEnterMarket();
      return;
    }
    if (generation !== bootstrapGen) return;
    storesReady.value = true;
  } catch (e) {
    if (generation !== bootstrapGen) return;
    storesError.value = e instanceof Error ? e.message : 'Impossible de charger les référentiels.';
    return;
  }

  const tasks: Promise<unknown>[] = [
    marketStore.loadBalance(),
    marketStore.loadCatalog(),
    marketStore.loadAlerts(),
  ];
  if (!marketStore.currentTabMemory.loaded) {
    tasks.push(marketStore.loadTab(activeTab.value, { reset: true }));
  }
  await Promise.all(tasks);
  if (generation !== bootstrapGen) return;
  await restoreAnchor({ focus: false });
  void realtimeStore.onEnterMarket();
}

function onVisibilityChange() {
  if (document.visibilityState === 'visible' && authStore.user?.id) {
    if (publishing.value && realtimeStore.status !== 'connected') {
      void publishRef.value?.refresh();
    } else if (realtimeStore.status !== 'connected') {
      void marketStore.syncMarket({ validate: true });
    }
  }
}

function onOnline() {
  if (authStore.user?.id) {
    if (publishing.value) {
      void publishRef.value?.refresh();
    } else if (realtimeStore.status !== 'connected') {
      void marketStore.syncMarket({ validate: true });
    }
  }
}

watch(
  () => authStore.user?.id ?? null,
  (userId, prevUserId) => {
    if (userId !== prevUserId) {
      void bootstrapAccount(userId);
    }
  },
);

onMounted(async () => {
  marketStore.startClockTicker();
  document.addEventListener('visibilitychange', onVisibilityChange);
  window.addEventListener('online', onOnline);
  await bootstrapAccount(authStore.user?.id ?? null);
  setupObserver();
});

onBeforeUnmount(() => {
  captureAnchor();
  observer?.disconnect();
  realtimeStore.onLeaveMarket();
  marketStore.stopClockTicker();
  document.removeEventListener('visibilitychange', onVisibilityChange);
  window.removeEventListener('online', onOnline);
});
</script>

<template>
  <div class="min-h-screen bg-gray-900 pb-24 text-white">


    <div class="fixed bottom-0 left-0 z-50">
      <BackButton class="!absolute" aria-label="Retour à l’accueil" :to="{ name: 'InazumaHome' }" />
    </div>

    <div class="mx-auto max-w-[1600px] px-4 pt-5 sm:px-6">
      <!-- Header: Title, exact gold balance, manual refresh -->
      <header class="mb-6 flex flex-wrap items-center justify-between gap-4 border-b border-yellow-500/30 pb-4">
        <div class="flex items-center gap-3 text-left">
          <h1 class="text-2xl font-extrabold uppercase tracking-wider text-yellow-400 sm:text-3xl">
            Marché des transferts
          </h1>
        </div>

        <div class="flex flex-wrap items-center gap-3">
          <!-- Exact balance display: available (locked) -->
          <div
            v-if="formattedBalance"
            data-testid="market-balance"
            aria-label="Solde disponible et montant immobilisé"
            class="inline-flex items-center gap-2 rounded-full border border-yellow-500/50 bg-gray-800/90 px-4 py-1.5 font-mono text-sm font-bold text-yellow-200 shadow"
          >
            <span class="inline-block h-2.5 w-2.5 rounded-full bg-yellow-400" aria-hidden="true" />
            <span>{{ formattedBalance }}</span>
          </div>
          <div
            v-else-if="marketStore.balanceMissingProfile"
            data-testid="market-balance-missing"
            class="rounded-full border border-amber-500/50 bg-amber-950/50 px-3.5 py-1.5 text-xs font-semibold text-amber-200"
          >
            Profil de solde non initialisé
          </div>
          <div
            v-else-if="marketStore.balanceError"
            class="rounded-full border border-red-500/50 bg-red-950/50 px-3.5 py-1.5 text-xs font-semibold text-red-200"
          >
            Solde indisponible
          </div>

          <button
            type="button"
            data-testid="market-refresh"
            :disabled="publishing ? Boolean(publishRef?.loading) : marketStore.isLoadingList"
            class="rounded-full border border-gray-600 bg-gray-800 px-4 py-1.5 text-xs font-bold uppercase tracking-wider text-gray-200 transition-colors hover:border-yellow-400 hover:text-yellow-200 disabled:opacity-50"
            @click="handleManualRefresh"
          >
            Actualiser
          </button>
        </div>
      </header>

      <!-- Unauthenticated fallback -->
      <div
        v-if="!authStore.user"
        role="alert"
        data-testid="market-unauthenticated"
        class="mx-auto my-12 max-w-lg rounded-2xl border border-red-500/40 bg-red-950/30 p-6 text-center"
      >
        <p class="text-sm font-semibold text-red-200">
          Connexion requise pour accéder au Marché des transferts.
        </p>
      </div>

      <template v-else>
        <!-- Five navigation tabs (NO counters on tabs; diodes on MY_ADS and MY_OFFERS) -->
        <nav class="mb-6 flex flex-wrap justify-center gap-3" role="tablist" aria-label="Vues du marché">
          <button
            v-for="tab in tabs"
            :key="tab.id"
            type="button"
            role="tab"
            :data-testid="`tab-${tab.id}`"
            :disabled="tab.disabled"
            :aria-disabled="tab.disabled ? 'true' : undefined"
            :aria-selected="!tab.disabled && (publishing ? 'PUBLISH' : activeTab) === tab.id"
  
            class="relative inline-flex items-center gap-2 rounded-full border-2 px-5 py-2 text-xs font-bold uppercase tracking-wider transition-colors duration-75 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-400 sm:px-6 sm:text-sm"
            :class="[
              tab.disabled
                ? 'cursor-not-allowed border-gray-700/70 bg-gray-800/40 text-gray-500'
                : (publishing ? 'PUBLISH' : activeTab) === tab.id
                  ? 'border-yellow-500 bg-yellow-500 text-gray-900 shadow-[0_0_15px_rgba(234,179,8,0.4)]'
                  : 'border-gray-700 bg-gray-800 text-gray-300 hover:border-yellow-500/50 hover:text-yellow-100',
            ]"
            @click="handleSelectTab(tab)"
          >
            <span>{{ tab.label }}</span>
            <span
              v-if="tab.id === 'MY_ADS' && marketStore.hasSellerTabDiode"
              data-testid="tab-diode-MY_ADS"
              role="status"
              aria-label="Actions vendeur attendues"
              class="h-2.5 w-2.5 rounded-full border border-gray-950 bg-yellow-400 shadow-[0_0_8px_rgba(250,204,21,0.9)]"
            />
            <span
              v-if="tab.id === 'MY_OFFERS' && marketStore.hasOffersTabDiode"
              data-testid="tab-diode-MY_OFFERS"
              role="status"
              aria-label="Nouvelles alertes sur vos offres"
              class="h-2.5 w-2.5 rounded-full border border-gray-950 bg-yellow-400 shadow-[0_0_8px_rgba(250,204,21,0.9)]"
            />
          </button>
        </nav>

        <!-- Discreet banners for access loss closure or deferred list updates -->
        <div
          v-if="marketStore.closedNotice"
          role="status"
          data-testid="market-closed-notice"
          class="mb-4 flex items-center justify-between gap-3 rounded-xl border border-amber-400/50 bg-amber-950/50 px-4 py-2.5 text-sm text-amber-100"
        >
          <span>{{ marketStore.closedNotice }}</span>
          <button
            type="button"
            class="rounded-lg px-2 py-0.5 text-xs font-bold text-amber-200 hover:bg-amber-900/60"
            @click="marketStore.dismissClosedNotice()"
          >
            Fermer
          </button>
        </div>

        <div
          v-if="!publishing && marketStore.hasPendingRefresh"
          role="status"
          data-testid="market-pending-refresh"
          class="pointer-events-none fixed inset-x-3 top-3 z-[80] flex justify-center sm:inset-x-6 sm:bottom-6 sm:top-auto"
        >
          <div class="pointer-events-auto flex max-w-full flex-wrap items-center justify-center gap-x-3 gap-y-1.5 rounded-2xl border border-sky-400/70 bg-gray-900/95 px-4 py-2 text-xs text-sky-100 shadow-2xl backdrop-blur-md sm:rounded-full sm:text-sm">
            <span>La liste a été mise à jour sur le serveur.</span>
            <button
              type="button"
              class="rounded-full bg-sky-400 px-3.5 py-1 text-xs font-bold text-gray-950 transition-colors hover:bg-sky-300 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-sky-300"
              @click="handleManualRefresh"
            >
              Actualiser la grille
            </button>
          </div>
        </div>

        <!-- Search, filters (MARKET tab only) and Sort (all 4 tabs) -->
        <MarketPublish
          v-if="publishing && marketStore.accountId"
          ref="publishRef"
          :key="marketStore.accountId"
          @published="onPublished"
        />
        <template v-if="!publishing">
        <MarketFilterBar :tab="activeTab" />

        <!-- Reference stores error -->
        <div
          v-if="storesError"
          role="alert"
          class="my-8 rounded-2xl border border-red-500/50 bg-red-950/30 p-6 text-center"
        >
          <p class="mb-3 text-sm font-semibold text-red-300">{{ storesError }}</p>
          <button
            type="button"
            class="rounded-full bg-yellow-500 px-5 py-2 text-xs font-bold uppercase text-gray-950 hover:bg-yellow-400"
            @click="bootstrapAccount(authStore.user?.id ?? null)"
          >
            Réessayer
          </button>
        </div>

        <!-- Initial loading state -->
        <div
          v-else-if="!storesReady || (marketStore.isLoadingList && slots.length === 0)"
          data-testid="market-loading"
          class="flex min-h-[280px] flex-col items-center justify-center gap-3 text-gray-300"
        >
          <div class="h-10 w-10 animate-spin rounded-full border-4 border-yellow-400/30 border-t-yellow-400" />
          <p class="text-sm font-semibold">Chargement des annonces…</p>
        </div>

        <!-- Recoverable list error -->
        <div
          v-else-if="marketStore.listError && slots.length === 0"
          role="alert"
          data-testid="market-error"
          class="my-8 rounded-2xl border border-red-500/50 bg-red-950/30 p-6 text-center"
        >
          <p class="mb-4 text-sm font-semibold text-red-200">{{ marketStore.listError }}</p>
          <button
            type="button"
            data-testid="market-retry"
            class="rounded-full bg-yellow-500 px-5 py-2 text-xs font-bold uppercase text-gray-950 hover:bg-yellow-400"
            @click="marketStore.loadTab(activeTab, { reset: true })"
          >
            Réessayer
          </button>
        </div>

        <!-- Empty result state -->
        <div
          v-else-if="!marketStore.isLoadingList && !hasVisibleAds && !marketStore.currentTabMemory.nextCursor"
          data-testid="market-empty"
          class="my-10 rounded-2xl border border-gray-700/80 bg-gray-800/40 p-10 text-center"
        >
          <p class="text-base font-semibold text-gray-300">{{ emptyMessage }}</p>
          <button
            v-if="activeTab === 'MARKET' && hasActivePublicFilters(marketStore.filters)"
            type="button"
            class="mt-4 rounded-full border border-yellow-400/60 bg-yellow-500/15 px-5 py-2 text-xs font-bold uppercase tracking-wider text-yellow-200 hover:bg-yellow-500/25"
            @click="marketStore.resetFilters()"
          >
            Réinitialiser les filtres
          </button>
        </div>

        <!-- Ads Grid (generous breathing room, NO overflow clipping for hover-zoom / glow / prism bleed!) -->
        <div v-else :class="{ invisible: marketStore.awaitingValidation }">
          <div
            v-if="marketStore.listError"
            role="alert"
            class="mb-4 flex items-center justify-between gap-3 rounded-xl border border-red-500/50 bg-red-950/40 px-4 py-2.5 text-sm text-red-200"
          >
            <span>{{ marketStore.listError }}</span>
            <button
              type="button"
              class="rounded-full bg-red-500/20 px-3 py-1 text-xs font-bold text-red-100 hover:bg-red-500/30"
              @click="marketStore.loadMore(activeTab)"
            >
              Réessayer
            </button>
          </div>

          <div
            ref="gridEl"
            data-testid="market-grid"
            class="market-grid grid grid-cols-1 gap-7 py-2 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4"
          >
            <template v-for="slot in slots" :key="slot.id">
              <MarketAdCard
                v-if="slot.kind === 'ad'"
                :ad="slot.ad"
                :tab="activeTab"
                @open="handleOpenAd"
                @toggle-favorite="handleToggleFavorite"
              />
              <!-- Neutral tombstone slot after access loss (zero private data retained) -->
              <div
                v-else
                :data-neutral-ad-id="slot.id"
                class="flex min-h-[296px] items-center justify-center rounded-2xl border border-dashed border-gray-700 bg-gray-800/30 p-4 text-center text-xs font-semibold text-gray-500"
              >
                Annonce retirée de cette liste
              </div>
            </template>
          </div>

          <!-- Infinite scroll sentinel + load more / end-of-list state -->
          <div ref="sentinelEl" class="mt-8 flex flex-col items-center justify-center gap-3 py-4">
            <div
              v-if="marketStore.isLoadingMore"
              data-testid="market-loading-more"
              class="inline-flex items-center gap-2 text-xs font-semibold text-gray-300"
            >
              <span class="h-4 w-4 animate-spin rounded-full border-2 border-yellow-400/30 border-t-yellow-400" />
              <span>Chargement des annonces suivantes…</span>
            </div>

            <button
              v-else-if="currentMem.nextCursor"
              type="button"
              data-testid="market-load-more"
              class="rounded-full border border-yellow-500/60 bg-gray-800 px-6 py-2 text-xs font-bold uppercase tracking-wider text-yellow-200 transition-colors hover:bg-yellow-500/20"
              @click="marketStore.loadMore(activeTab)"
            >
              Charger plus d'annonces
            </button>

            <p v-else data-testid="market-end-of-list" class="text-xs font-semibold uppercase tracking-wider text-gray-500">
              Fin de la liste
            </p>
          </div>
        </div>
      </template>
      </template>
    </div>

    <!-- Detail Modal -->
    <MarketAdDetailModal v-if="storesReady && marketStore.openDetail" v-show="!marketStore.awaitingValidation" @close="handleCloseDetail" />

    <!-- Concurrency explanation modal (takes priority over generic closedNotice) -->
    <ConfirmationDialog
      v-if="marketStore.tradeConcurrencyNotice"
      hide-cancel
      confirm-label="Compris"
      @confirm="marketStore.dismissTradeConcurrencyNotice()"
      @cancel="marketStore.dismissTradeConcurrencyNotice()"
    >
      <template #title>Offre non modifiable</template>
      <p data-testid="trade-concurrency-message" class="text-center text-sm text-gray-200">
        {{ marketStore.tradeConcurrencyNotice }}
      </p>
    </ConfirmationDialog>

    <!-- Temporary offline outcomes recap (opens ONLY inside Market, never on Home) -->
    <MarketRecapDialog v-if="storesReady && !marketStore.tradeConcurrencyNotice" />
  </div>
</template>

<style scoped>
.market-grid {
  overflow: visible;
}
</style>
