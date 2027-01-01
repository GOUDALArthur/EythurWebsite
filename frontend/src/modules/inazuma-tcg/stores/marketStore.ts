import { defineStore } from 'pinia';
import { computed, ref, shallowRef } from 'vue';
import { ApiError } from '@/lib/api/api';
import {
  fetchAuctionDetail,
  fetchMarketAds,
  recheckMarketAds,
  fetchMarketAlerts,
  fetchMarketBalance,
  fetchMarketCatalog,
  fetchTradeDetail,
  issueMarketOperation,
  setMarketFavorite,
} from '../services/marketService';
import type {
  AuctionDetailResponse,
  MarketAdSummary,
  MarketAdType,
  MarketAlertsResponse,
  MarketBalance,
  MarketCatalog,
  MarketCatalogModel,
  MarketTechniqueCatalogModel,
  MarketFilterState,
  MarketRealtimeEvent,
  MarketSort,
  MarketTab,
  TradeDetailResponse,
} from '../types/market';
import type { RenderedCard } from '../utils/fusion';
import {
  type ClockSync,
  createClockSync,
  defaultMarketFilters,
  defaultMarketSorts,
  extractAuctionDetailAlertKeys,
  extractTradeDetailAlertKeys,
  getSyncedServerNow,
  loadReadAlertKeys,
  loadSessionPrefs,
  saveReadAlertKeys,
  saveSessionPrefs,
  validatePriceBounds,
} from '../utils/market';
import { useCardRarityStore } from './cardRarityStore';

export type GridSlot =
  | { kind: 'ad'; id: string; ad: MarketAdSummary }
  | { kind: 'neutral'; id: string };

export interface TabMemory {
  slots: GridSlot[];
  nextCursor: string | null;
  loaded: boolean;
  pendingRefresh: boolean;
  scrollY: number;
  anchorId: string | null;
  anchorOffset: number;
  anchorNeighbors: string[];
  focusAdId: string | null;
}

export type OpenDetailState =
  | {
      adId: string;
      type: 'AUCTION';
      loading: boolean;
      error: string | null;
      data: AuctionDetailResponse | null;
    }
  | {
      adId: string;
      type: 'TRADE';
      loading: boolean;
      error: string | null;
      data: TradeDetailResponse | null;
    };

function emptyTabMemory(): TabMemory {
  return {
    slots: [],
    nextCursor: null,
    loaded: false,
    pendingRefresh: false,
    scrollY: 0,
    anchorId: null,
    anchorOffset: 0,
    anchorNeighbors: [],
    focusAdId: null,
  };
}

function createAllTabMemory(): Record<MarketTab, TabMemory> {
  return {
    MARKET: emptyTabMemory(),
    MY_ADS: emptyTabMemory(),
    MY_OFFERS: emptyTabMemory(),
    FAVORITES: emptyTabMemory(),
  };
}

const ALL_TABS: MarketTab[] = ['MARKET', 'MY_ADS', 'MY_OFFERS', 'FAVORITES'];

export const useMarketStore = defineStore('market', () => {
  const accountId = ref<string | null>(null);
  const activeTab = ref<MarketTab>('MARKET');
  const filters = ref<MarketFilterState>(defaultMarketFilters());
  const sorts = ref<Record<MarketTab, MarketSort>>(defaultMarketSorts());
  const tabMemory = ref<Record<MarketTab, TabMemory>>(createAllTabMemory());

  const balance = ref<MarketBalance | null>(null);
  const balanceMissingProfile = ref(false);
  const balanceError = ref<string | null>(null);

  const catalog = shallowRef<MarketCatalog | null>(null);
  const catalogLoaded = ref(false);
  const catalogError = ref<string | null>(null);

  const alerts = ref<MarketAlertsResponse>({
    serverTime: '',
    sellerAdIds: [],
    participantEvents: [],
    hasPendingNotices: false,
  });
  const readAlertKeys = ref<Set<string>>(new Set());

  const isLoadingList = ref(false);
  const isLoadingMore = ref(false);
  const listError = ref<string | null>(null);
  const hasPendingRefresh = computed(() => tabMemory.value[activeTab.value].pendingRefresh);
  const closedNotice = ref<string | null>(null);
  const tradeConcurrencyNotice = ref<string | null>(null);
  const editingTradeContext = ref<{ adId: string; mode: 'create' | 'edit'; offerId?: string } | null>(null);

  const openDetail = ref<OpenDetailState | null>(null);
  const auctionBidDrafts = ref<Map<string, { value: string; custom: boolean }>>(new Map());
  const favoriteInFlight = ref<Set<string>>(new Set());
  const favoriteOps = new Map<string, { target: boolean; operationId: string }>();
  const purgedAdIds = new Set<string>();
  const suppressedCloseAdIds = new Set<string>();

  const balanceVersion = ref(0);
  const inventoryVersion = ref(0);
  const lineupsVersion = ref(0);

  let rtAdBatchTimer: ReturnType<typeof setTimeout> | null = null;
  let rtAdInFlight = false;
  let rtAdRescanNeeded = false;
  const rtPendingAdIds = new Set<string>();
  let rtNeedHeadCheck = false;
  let rtAlertsInFlight = false;
  let rtAlertsPending = false;
  let rtBalanceInFlight = false;
  let rtBalancePending = false;
  let rtCatalogInFlight = false;
  let rtCatalogPending = false;
  let rtDetailInFlight = false;
  let rtDetailPending = false;

  const clockSync = ref<ClockSync | null>(null);
  const monoTick = ref<number>(typeof performance !== 'undefined' ? performance.now() : Date.now());
  let tickTimer: ReturnType<typeof setInterval> | null = null;
  let tickSubscribers = 0;

  const awaitingValidation = ref(false);
  let tabGen = 0;
  let session = 0;
  let syncGen = 0;
  let revision = 0;
  const changedAt = new Map<string, number>();
  const changedSince = (id: string, start: number) => (changedAt.get(id) ?? 0) > start;
  let listGen = 0;
  let detailGen = 0;
  let alertsGen = 0;
  let balanceGen = 0;
  let catalogGen = 0;
  let listAbort: AbortController | null = null;
  let moreAbort: AbortController | null = null;
  let detailAbort: AbortController | null = null;
  let alertsAbort: AbortController | null = null;
  let balanceAbort: AbortController | null = null;
  let catalogAbort: AbortController | null = null;
  const lastBoundarySync = new Map<string, number>();

  const currentTabMemory = computed(() => tabMemory.value[activeTab.value]);
  const currentSort = computed(() => sorts.value[activeTab.value]);
  const serverNowMs = computed(() => getSyncedServerNow(clockSync.value, monoTick.value));

  const modelsById = computed(() => {
    const map = new Map<string, MarketCatalogModel>();
    if (catalog.value) {
      for (const m of catalog.value.models) map.set(m.id, m);
    }
    return map;
  });

  const availableModels = computed(() => catalog.value?.models.filter((model) => model.isAvailable) ?? []);
  const ownedModelSet = computed(() => new Set(catalog.value?.ownedModelIds ?? []));

  const techniqueModelsById = computed(() => {
    const map = new Map<string, MarketTechniqueCatalogModel>();
    if (catalog.value?.techniqueModels) {
      for (const m of catalog.value.techniqueModels) map.set(m.id, m);
    }
    return map;
  });
  const availableTechniqueModels = computed(
    () => catalog.value?.techniqueModels?.filter((model) => model.isAvailable) ?? [],
  );
  const ownedTechniqueCardSet = computed(() => new Set(catalog.value?.ownedTechniqueCardIds ?? []));
  const discoveredTechniqueCardSet = computed(
    () => new Set(catalog.value?.discoveredTechniqueCardIds ?? []),
  );

  const rarityRankByModelId = computed(() => {
    const rarityStore = useCardRarityStore();
    const map = new Map<string, number | null>();
    if (catalog.value) {
      for (const m of catalog.value.techniqueModels ?? []) {
        map.set('T:' + m.id, m.rarityId == null ? null : rarityStore.getCardRarity(Number(m.rarityId))?.level ?? null);
      }
      for (const m of catalog.value.models) {
        if (m.rarityId == null) {
          map.set(m.id, null);
        } else {
          const r = rarityStore.getCardRarity(Number(m.rarityId));
          map.set(m.id, r ? r.level : null);
        }
      }
    }
    return map;
  });

  const sellerAlertSet = computed(() => new Set(alerts.value.sellerAdIds));

  const unreadParticipantAdIds = computed(() => {
    const set = new Set<string>();
    const reads = readAlertKeys.value;
    for (const ev of alerts.value.participantEvents) {
      if (ev.keys.some((k) => !reads.has(k))) {
        set.add(ev.adId);
      }
    }
    return set;
  });

  const hasSellerTabDiode = computed(() => alerts.value.sellerAdIds.length > 0);
  const hasOffersTabDiode = computed(() => unreadParticipantAdIds.value.size > 0);
  const hasHomeDiode = computed(
    () => hasSellerTabDiode.value || hasOffersTabDiode.value || alerts.value.hasPendingNotices,
  );

  function updateClock(serverTimeIso: string | undefined) {
    if (!serverTimeIso) return;
    const mono = typeof performance !== 'undefined' ? performance.now() : Date.now();
    clockSync.value = createClockSync(serverTimeIso, mono);
    monoTick.value = mono;
  }

  function startClockTicker() {
    tickSubscribers++;
    if (tickTimer !== null) return;
    tickTimer = setInterval(() => {
      monoTick.value = typeof performance !== 'undefined' ? performance.now() : Date.now();
    }, 1000);
  }

  function stopClockTicker() {
    tickSubscribers = Math.max(0, tickSubscribers - 1);
    if (tickSubscribers === 0 && tickTimer !== null) {
      clearInterval(tickTimer);
      tickTimer = null;
    }
  }

  function abortAll() {
    listAbort?.abort();
    moreAbort?.abort();
    detailAbort?.abort();
    alertsAbort?.abort();
    balanceAbort?.abort();
    catalogAbort?.abort();
    listAbort = null;
    moreAbort = null;
    detailAbort = null;
    alertsAbort = null;
    balanceAbort = null;
    catalogAbort = null;
  }

  function purgeAccountMemory() {
    abortAll();
    listGen++;
    detailGen++;
    alertsGen++;
    balanceGen++;
    catalogGen++;
    activeTab.value = 'MARKET';
    filters.value = defaultMarketFilters();
    sorts.value = defaultMarketSorts();
    tabMemory.value = createAllTabMemory();
    balance.value = null;
    balanceMissingProfile.value = false;
    balanceError.value = null;
    catalog.value = null;
    catalogLoaded.value = false;
    catalogError.value = null;
    alerts.value = {
      serverTime: '',
      sellerAdIds: [],
      participantEvents: [],
      hasPendingNotices: false,
    };
    readAlertKeys.value = new Set();
    isLoadingList.value = false;
    isLoadingMore.value = false;
    listError.value = null;
    closedNotice.value = null;
    tradeConcurrencyNotice.value = null;
    editingTradeContext.value = null;
    openDetail.value = null;
    auctionBidDrafts.value = new Map();
    favoriteInFlight.value = new Set();
    favoriteOps.clear();
    session++;
    tabGen++;
    awaitingValidation.value = false;
    clearTimeout(retry);
    retry = undefined;
    syncGen++;
    changedAt.clear();
    purgedAdIds.clear();
    suppressedCloseAdIds.clear();
    lastBoundarySync.clear();
    if (rtAdBatchTimer) {
      clearTimeout(rtAdBatchTimer);
      rtAdBatchTimer = null;
    }
    rtPendingAdIds.clear();
    rtNeedHeadCheck = false;
    rtAdInFlight = false;
    rtAdRescanNeeded = false;
    rtAlertsInFlight = false;
    rtAlertsPending = false;
    rtBalanceInFlight = false;
    rtBalancePending = false;
    rtCatalogInFlight = false;
    rtCatalogPending = false;
    rtDetailInFlight = false;
    rtDetailPending = false;
  }

  function ensureAccount(userId: string | null) {
    if (userId === accountId.value) return;
    purgeAccountMemory();
    accountId.value = userId;
    if (userId) {
      const prefs = loadSessionPrefs(userId);
      filters.value = prefs.filters;
      sorts.value = prefs.sorts;
      readAlertKeys.value = loadReadAlertKeys(userId);
    }
  }

  function persistSession() {
    if (!accountId.value) return;
    saveSessionPrefs(accountId.value, {
      filters: filters.value,
      sorts: sorts.value,
    });
  }

  function toRenderedCard(
    modelId: string,
    flags?: { isFoil?: boolean; isPrismatic?: boolean; isFullArt?: boolean },
  ): RenderedCard | null {
    const m = modelsById.value.get(modelId);
    if (!m) return null;
    return {
      id: Number(m.id),
      title: m.title,
      general: m.general,
      strike: m.strike,
      attack: m.attack,
      defense: m.defense,
      speed: m.speed,
      physical: m.physical,
      agility: m.agility,
      imageUrl: m.imageUrl,
      isAvailable: m.isAvailable,
      canBeFullArt: m.canBeFullArt,
      playerId: Number(m.playerId),
      rarityId: m.rarityId == null ? null : Number(m.rarityId),
      teams: m.teams.map((t) => ({ teamId: Number(t.teamId), teamOrder: t.teamOrder })),
      techniquesIds: m.techniquesIds.map((id) => Number(id)),
      isObtained: ownedModelSet.value.has(m.id),
      isFoil: Boolean(flags?.isFoil),
      isPrismatic: Boolean(flags?.isPrismatic),
      isFullArt: Boolean(flags?.isFullArt),
    };
  }

  function adHasDiode(ad: MarketAdSummary, tab: MarketTab): boolean {
    if (ad.isMine) {
      return ad.sellerActionRequired || sellerAlertSet.value.has(ad.id);
    }
    if (tab === 'MY_OFFERS' || tab === 'FAVORITES' || tab === 'MARKET') {
      const reads = readAlertKeys.value;
      if (ad.participantAlertKeys.some((k) => !reads.has(k))) return true;
      return unreadParticipantAdIds.value.has(ad.id);
    }
    return false;
  }

  async function loadBalance() {
    if (!accountId.value) return;
    const gen = ++balanceGen;
    const acct = accountId.value;
    balanceAbort?.abort();
    balanceAbort = new AbortController();
    balanceError.value = null;
    try {
      const res = await fetchMarketBalance(balanceAbort.signal);
      if (gen !== balanceGen || acct !== accountId.value) return;
      balance.value = res;
      balanceMissingProfile.value = false;
      updateClock(res.serverTime);
    } catch (e) {
      if (gen !== balanceGen || acct !== accountId.value) return;
      if (e instanceof DOMException && e.name === 'AbortError') return;
      if (e instanceof ApiError && e.code === 'missing_profile') {
        balance.value = null;
        balanceMissingProfile.value = true;
        return;
      }
      balanceError.value = e instanceof Error ? e.message : 'Impossible de charger le solde.';
    }
  }

  async function loadCatalog(force = false) {
    if (!accountId.value) return;
    if (catalogLoaded.value && !force) return;
    const gen = ++catalogGen;
    const acct = accountId.value;
    catalogAbort?.abort();
    catalogAbort = new AbortController();
    catalogError.value = null;
    try {
      const res = await fetchMarketCatalog(catalogAbort.signal);
      if (gen !== catalogGen || acct !== accountId.value) return;
      catalog.value = res;
      catalogLoaded.value = true;
    } catch (e) {
      if (gen !== catalogGen || acct !== accountId.value) return;
      if (e instanceof DOMException && e.name === 'AbortError') return;
      catalogError.value = e instanceof Error ? e.message : 'Impossible de charger le catalogue.';
    }
  }

  let noticeHintRevision = 0;

  async function loadAlerts() {
    if (!accountId.value) return;
    const gen = ++alertsGen;
    const revision = noticeHintRevision;
    const acct = accountId.value;
    alertsAbort?.abort();
    alertsAbort = new AbortController();
    try {
      const res = await fetchMarketAlerts(alertsAbort.signal);
      if (gen !== alertsGen || acct !== accountId.value) return;
      alerts.value = revision === noticeHintRevision ? res : { ...res, hasPendingNotices: alerts.value.hasPendingNotices };
      updateClock(res.serverTime);
    } catch (e) {
      if (gen !== alertsGen || acct !== accountId.value) return;
      if (e instanceof DOMException && e.name === 'AbortError') return;
    }
  }

  function currentOrNewer(next: {version: string; state: string}, prev: {version: string; state: string}) {
    const phases = ['SCHEDULED', 'ACTIVE', 'AWAITING_DECISION'];
    return BigInt(next.version) >= BigInt(prev.version) && phases.indexOf(next.state) >= phases.indexOf(prev.state);
  }

  function mergePage(slots: GridSlot[], items: MarketAdSummary[], start: number) {
    const byId = new Map(slots.map((slot, i) => [slot.id, i]));
    for (const ad of items) {
      if (changedSince(ad.id, start)) continue;
      purgedAdIds.delete(ad.id);
      const index = byId.get(ad.id);
      const next: GridSlot = { kind: 'ad', id: ad.id, ad };
      if (index === undefined) {
        byId.set(ad.id, slots.length);
        slots.push(next);
      } else {
        const previous = slots[index];
        if (previous.kind === 'neutral' || currentOrNewer(ad, previous.ad)) slots[index] = next;
      }
    }
  }

  async function loadTab(tab: MarketTab = activeTab.value, options: { reset?: boolean } = {}): Promise<void> {
    if (!accountId.value) return;
    if (tab === 'MARKET' && filters.value.type !== 'TRADE') {
      const err = validatePriceBounds(filters.value.minPrice, filters.value.maxPrice);
      if (err) {
        listError.value = err;
        return;
      }
    }

    const start = revision;
    const pageSync = syncGen;
    const gen = ++listGen;
    const acct = accountId.value;
    listAbort?.abort();
    moreAbort?.abort();
    listAbort = new AbortController();
    isLoadingList.value = true;
    isLoadingMore.value = false;
    listError.value = null;
    if (options.reset) {
      tabMemory.value[tab].loaded = false;
      tabMemory.value[tab].pendingRefresh = false;
      tabMemory.value[tab].slots = [];
      tabMemory.value[tab].nextCursor = null;
    }

    try {
      const page = await fetchMarketAds(
        {
          tab,
          sort: sorts.value[tab],
          filters: tab === 'MARKET' ? filters.value : undefined,
          limit: 24,
        },
        listAbort.signal,
      );
      if (gen !== listGen || acct !== accountId.value) return;
      updateClock(page.serverTime);
      if (pageSync !== syncGen) return await loadTab(tab, options);
      const slots: GridSlot[] = [];
      mergePage(slots, page.items, start);
      const mem = tabMemory.value[tab];
      mem.slots = slots;
      mem.nextCursor = page.nextCursor;
      mem.loaded = true;
      mem.pendingRefresh = false;
      if (options.reset) {
        mem.scrollY = 0;
        mem.anchorId = null;
        mem.anchorOffset = 0;
        mem.anchorNeighbors = [];
      }
    } catch (e) {
      if (gen !== listGen || acct !== accountId.value) return;
      if (e instanceof DOMException && e.name === 'AbortError') return;
      listError.value = e instanceof Error ? e.message : 'Impossible de charger les annonces.';
    } finally {
      if (gen === listGen && acct === accountId.value) {
        isLoadingList.value = false;
      }
    }
  }

  async function loadMore(tab: MarketTab = activeTab.value): Promise<void> {
    if (!accountId.value || isLoadingList.value || isLoadingMore.value) return;
    const mem = tabMemory.value[tab];
    if (!mem.nextCursor) return;

    const start = revision;
    const pageSync = syncGen;
    const gen = listGen;
    const acct = accountId.value;
    const cursor = mem.nextCursor;
    const adSlots = mem.slots.filter((s): s is { kind: 'ad'; id: string; ad: MarketAdSummary } => s.kind === 'ad');
    const anchor = adSlots.length > 0 ? adSlots[adSlots.length - 1].id : null;
    const neighbors = adSlots.slice(-4, -1).reverse().map((s) => s.id);

    moreAbort?.abort();
    moreAbort = new AbortController();
    isLoadingMore.value = true;
    listError.value = null;

    try {
      const page = await fetchMarketAds(
        {
          tab,
          sort: sorts.value[tab],
          filters: tab === 'MARKET' ? filters.value : undefined,
          limit: 24,
          cursor,
          anchor,
          neighbors,
        },
        moreAbort.signal,
      );
      if (gen !== listGen || acct !== accountId.value || activeTab.value !== tab) return;
      updateClock(page.serverTime);
      if (pageSync !== syncGen) {
        isLoadingMore.value = false;
        return await loadMore(tab);
      }
      mergePage(mem.slots, page.items, start);
      mem.nextCursor = page.nextCursor;
    } catch (e) {
      if (gen !== listGen || acct !== accountId.value) return;
      if (e instanceof DOMException && e.name === 'AbortError') return;
      listError.value = e instanceof Error ? e.message : 'Impossible de charger la suite des annonces.';
    } finally {
      if (gen === listGen && acct === accountId.value) {
        isLoadingMore.value = false;
      }
    }
  }

  async function setTab(tab: MarketTab) {
    const choice = ++tabGen;
    if (activeTab.value === tab && tabMemory.value[tab].loaded) return;
    activeTab.value = tab;
    listError.value = null;
    if (tabMemory.value[tab].loaded) {
      await syncMarket({ validate: true, tab });
      if (choice !== tabGen) return;
    } else {
      await loadTab(tab, { reset: true });
    }
  }

  async function setSort(sort: MarketSort, tab: MarketTab = activeTab.value) {
    if (sorts.value[tab] === sort) return;
    sorts.value = { ...sorts.value, [tab]: sort };
    persistSession();
    await loadTab(tab, { reset: true });
  }

  async function updateFilters(patch: Partial<MarketFilterState>) {
    const next: MarketFilterState = { ...filters.value, ...patch };
    if (next.type === 'TRADE') {
      next.minPrice = '';
      next.maxPrice = '';
    }
    filters.value = next;
    persistSession();
    if (activeTab.value === 'MARKET') {
      await loadTab('MARKET', { reset: true });
    } else {
      tabMemory.value.MARKET.loaded = false;
    }
  }

  async function resetFilters() {
    filters.value = defaultMarketFilters();
    persistSession();
    listError.value = null;
    if (activeTab.value === 'MARKET') {
      await loadTab('MARKET', { reset: true });
    } else {
      tabMemory.value.MARKET.loaded = false;
    }
  }

  function saveScrollAnchor(
    tab: MarketTab,
    anchor: { scrollY: number; anchorId: string | null; anchorOffset: number; anchorNeighbors: string[]; focusAdId?: string | null },
  ) {
    const mem = tabMemory.value[tab];
    mem.scrollY = anchor.scrollY;
    mem.anchorId = anchor.anchorId;
    mem.anchorOffset = anchor.anchorOffset;
    mem.anchorNeighbors = anchor.anchorNeighbors;
    if (anchor.focusAdId !== undefined) mem.focusAdId = anchor.focusAdId;
  }

  function purgeInaccessibleAd(adId: string, options: { notifyIfOpen?: boolean } = {}) {
    changedAt.set(adId, ++revision);
    alertsGen++;
    favoriteOps.delete(adId);
    purgedAdIds.add(adId);
    const reads = new Set([...readAlertKeys.value].filter(key => !key.startsWith(`ad:${adId}:`)));
    if (reads.size !== readAlertKeys.value.size && accountId.value) {
      readAlertKeys.value = reads;
      saveReadAlertKeys(accountId.value, reads);
    }
    for (const tab of ALL_TABS) {
      const mem = tabMemory.value[tab];
      mem.slots.forEach((slot, index) => {
        if (slot.id === adId) mem.slots[index] = { kind: 'neutral', id: adId };
      });
    }
    alerts.value = {
      ...alerts.value,
      sellerAdIds: alerts.value.sellerAdIds.filter((id) => id !== adId),
      participantEvents: alerts.value.participantEvents.filter((ev) => ev.adId !== adId),
    };
    if (openDetail.value?.adId === adId) {
      detailAbort?.abort();
      detailGen++;
      openDetail.value = null;
      if (editingTradeContext.value?.adId === adId) {
        const ctx = editingTradeContext.value;
        editingTradeContext.value = null;
        if (options.notifyIfOpen) {
          closedNotice.value = null;
          tradeConcurrencyNotice.value =
            ctx.mode === 'edit'
              ? 'Votre offre n’est plus modifiable car cette annonce a été clôturée.'
              : 'Votre proposition ne peut plus être envoyée car cette annonce a été clôturée.';
        }
      } else if (options.notifyIfOpen) {
        closedNotice.value = "Cette annonce n'est plus accessible.";
      }
    }
  }

  function dismissClosedNotice() {
    closedNotice.value = null;
  }

  function setEditingTradeContext(ctx: { adId: string; mode: 'create' | 'edit'; offerId?: string } | null) {
    editingTradeContext.value = ctx;
  }

  function setTradeConcurrencyNotice(message: string | null) {
    if (message) closedNotice.value = null;
    tradeConcurrencyNotice.value = message;
  }

  function dismissTradeConcurrencyNotice() {
    tradeConcurrencyNotice.value = null;
  }

  async function openAdDetail(adId: string, type: MarketAdType): Promise<void> {
    if (!accountId.value || purgedAdIds.has(adId)) return;
    closedNotice.value = null;
    const gen = ++detailGen;
    const started = revision;
    const acct = accountId.value;
    detailAbort?.abort();
    detailAbort = new AbortController();

    openDetail.value =
      type === 'AUCTION'
        ? { adId, type: 'AUCTION', loading: true, error: null, data: null }
        : { adId, type: 'TRADE', loading: true, error: null, data: null };

    try {
      if (type === 'AUCTION') {
        const data = await fetchAuctionDetail(adId, detailAbort.signal);
        if (gen !== detailGen || acct !== accountId.value || purgedAdIds.has(adId)) return;
        if (changedSince(adId, started)) return openAdDetail(adId, type);
        updateClock(data.serverTime);
        openDetail.value = { adId, type: 'AUCTION', loading: false, error: null, data };
        syncSummaryFromAuctionDetail(data);
      } else {
        const data = await fetchTradeDetail(adId, detailAbort.signal);
        if (gen !== detailGen || acct !== accountId.value || purgedAdIds.has(adId)) return;
        if (changedSince(adId, started)) return openAdDetail(adId, type);
        updateClock(data.serverTime);
        openDetail.value = { adId, type: 'TRADE', loading: false, error: null, data };
        syncSummaryFromTradeDetail(data);
      }
    } catch (e) {
      if (gen !== detailGen || acct !== accountId.value) return;
      if (e instanceof DOMException && e.name === 'AbortError') return;
      if (e instanceof ApiError && e.status === 404) {
        purgeInaccessibleAd(adId, { notifyIfOpen: true });
        return;
      }
      if (openDetail.value?.adId === adId) {
        openDetail.value = {
          ...openDetail.value,
          loading: false,
          error: e instanceof Error ? e.message : "Impossible de charger le détail de l'annonce.",
        };
      }
    }
  }

  function closeAdDetail() {
    if (openDetail.value?.type === 'AUCTION') {
      clearAuctionBidDraft(openDetail.value.adId);
    }
    detailAbort?.abort();
    detailGen++;
    openDetail.value = null;
  }

  function bidDraftKey(adId: string): string {
    return `${accountId.value ?? ''}:${adId}`;
  }

  function getAuctionBidDraft(adId: string): { value: string; custom: boolean } | undefined {
    if (!accountId.value) return undefined;
    return auctionBidDrafts.value.get(bidDraftKey(adId));
  }

  function setAuctionBidDraft(adId: string, value: string, custom: boolean) {
    if (!accountId.value) return;
    const next = new Map(auctionBidDrafts.value);
    next.set(bidDraftKey(adId), { value, custom });
    auctionBidDrafts.value = next;
  }

  function clearAuctionBidDraft(adId: string) {
    if (!accountId.value) return;
    const key = bidDraftKey(adId);
    if (!auctionBidDrafts.value.has(key)) return;
    const next = new Map(auctionBidDrafts.value);
    next.delete(key);
    auctionBidDrafts.value = next;
  }

  function syncSummaryFromAuctionDetail(detail: AuctionDetailResponse) {
    for (const tab of ALL_TABS) {
      const slot = tabMemory.value[tab].slots.find((s) => s.kind === 'ad' && s.id === detail.id);
      if (slot && slot.kind === 'ad' && currentOrNewer(detail, slot.ad)) {
        slot.ad = {
          ...slot.ad,
          version: detail.version,
          state: detail.state,
          beginAt: detail.beginAt,
          endAt: detail.endAt,
          decisionAt: detail.decisionAt ?? null,
          displayPrice: detail.currentPrice ?? detail.startingPrice,
          isFavorite: detail.isFavorite,
          participantAlertKeys: extractAuctionDetailAlertKeys(detail),
        };
      }
    }
  }

  function syncSummaryFromTradeDetail(detail: TradeDetailResponse) {
    for (const tab of ALL_TABS) {
      const slot = tabMemory.value[tab].slots.find((s) => s.kind === 'ad' && s.id === detail.id);
      if (slot && slot.kind === 'ad' && currentOrNewer(detail, slot.ad)) {
        slot.ad = {
          ...slot.ad,
          version: detail.version,
          state: detail.state,
          beginAt: detail.beginAt,
          endAt: detail.endAt,
          decisionAt: detail.decisionAt ?? null,
          isFavorite: detail.isFavorite,
          hasWishes: detail.wishes.length > 0 || (detail.techniqueWishes?.length ?? 0) > 0,
          wishes: detail.wishes,
          techniqueWishes: detail.techniqueWishes,
          cardCount:
            detail.cards.length +
            (detail.techniques ?? []).reduce((acc, t) => acc + Number(t.quantity || 0), 0),
          participantAlertKeys: extractTradeDetailAlertKeys(detail),
        };
      }
    }
  }

  /**
   * Marks ONLY the participant alert keys actually rendered in the opened detail modal as read.
   * Never touches seller alerts (which are strictly server-driven).
   */
  function markDetailRenderedRead(detail: AuctionDetailResponse | TradeDetailResponse, type: MarketAdType) {
    if (!accountId.value || detail.isMine) return;
    const keys =
      type === 'AUCTION'
        ? extractAuctionDetailAlertKeys(detail as AuctionDetailResponse)
        : extractTradeDetailAlertKeys(detail as TradeDetailResponse);
    if (keys.length === 0) return;
    const next = new Set(readAlertKeys.value);
    let changed = false;
    for (const k of keys) {
      if (!next.has(k)) {
        next.add(k);
        changed = true;
      }
    }
    if (changed) {
      readAlertKeys.value = next;
      saveReadAlertKeys(accountId.value, next);
    }
  }

  async function toggleFavorite(adId: string, currentFavorite: boolean) {
    if (!accountId.value || purgedAdIds.has(adId) || favoriteInFlight.value.has(adId)) return;
    const epoch = session;
    const started = revision;
    const target = !currentFavorite;
    const acct = accountId.value;
    const nextFlight = new Set(favoriteInFlight.value);
    nextFlight.add(adId);
    favoriteInFlight.value = nextFlight;

    try {
      let pending = favoriteOps.get(adId);
      if (!pending || pending.target !== target) {
        const op = await issueMarketOperation();
        if (epoch !== session || acct !== accountId.value || changedSince(adId, started)) return;
        updateClock(op.serverTime);
        pending = { target, operationId: op.operationId };
        favoriteOps.set(adId, pending);
      }
      await setMarketFavorite(adId, target, pending.operationId);
      if (epoch !== session || acct !== accountId.value || changedSince(adId, started)) return;
      favoriteOps.delete(adId);

      changedAt.set(adId, ++revision);
      // Update grid summaries in place
      for (const tab of ALL_TABS) {
        const mem = tabMemory.value[tab];
        const idx = mem.slots.findIndex((s) => s.kind === 'ad' && s.id === adId);
        if (idx !== -1) {
          const slot = mem.slots[idx];
          if (slot.kind === 'ad') {
            slot.ad = { ...slot.ad, isFavorite: target };
            if (tab === 'FAVORITES' && !target) {
              mem.slots[idx] = { kind: 'neutral', id: adId };
            }
          }
        }
      }

      // Update open detail modal if matching
      if (openDetail.value?.adId === adId && openDetail.value.data) {
        const prevCount = BigInt(openDetail.value.data.favoriteCount);
        const delta = target === openDetail.value.data.isFavorite ? 0n : target ? 1n : -1n;
        const nextCount = prevCount + delta < 0n ? 0n : prevCount + delta;
        openDetail.value = {
          ...openDetail.value,
          data: {
            ...openDetail.value.data,
            isFavorite: target,
            favoriteCount: nextCount.toString(),
          },
        } as OpenDetailState;
      }

      // If unfavoriting or favoriting, mark FAVORITES tab for reload if not currently active
      if (activeTab.value !== 'FAVORITES') {
        tabMemory.value.FAVORITES.loaded = false;
      }
    } catch (e) {
      if (epoch !== session || acct !== accountId.value || changedSince(adId, started)) return;
      if (e instanceof ApiError && e.status === 404) {
        favoriteOps.delete(adId);
        purgeInaccessibleAd(adId, { notifyIfOpen: true });
        return;
      }
      if (e instanceof ApiError && (e.code === 'expired_command' || e.code === 'command_conflict')) {
        favoriteOps.delete(adId);
      }
      listError.value = e instanceof Error ? e.message : 'Impossible de mettre à jour le favori.';
    } finally {
      if (session !== epoch) return;
      const done = new Set(favoriteInFlight.value);
      done.delete(adId);
      favoriteInFlight.value = done;
    }
  }

  /**
   * Reusable synchronization routine (also serves as hook for Lot 09 SSE).
   * - Updates visible items IN PLACE without reordering or inserting.
   * - Immediately purges ads that lost access and closes open detail ONCE.
   * - Keeps open detail alive and refreshed in place if access is retained.
   */
  async function syncMarket(options: { forceFullRefresh?: boolean; validate?: boolean; tab?: MarketTab } = {}) {
    if (!accountId.value) return;
    const acct = accountId.value;
    if (options.validate) awaitingValidation.value = true;
    const sync = ++syncGen;
    let failed = false;
    function transientFailure() {
      if (sync !== syncGen) return;
      failed = true;
      scheduleRetry();
    }
    const start = revision;
    const tasks: Promise<unknown>[] = [loadBalance(), loadAlerts(), loadCatalog(true)];

    if (openDetail.value?.loading) {
      tasks.push(openAdDetail(openDetail.value.adId, openDetail.value.type));
    } else if (openDetail.value) {
      const targetId = openDetail.value.adId;
      const targetType = openDetail.value.type;
      const gen = ++detailGen;
      detailAbort?.abort();
      detailAbort = new AbortController();
      tasks.push(
        (async () => {
          try {
            if (targetType === 'AUCTION') {
              const fresh = await fetchAuctionDetail(targetId, detailAbort!.signal);
              if (gen !== detailGen || acct !== accountId.value || purgedAdIds.has(targetId)) return;
              if (changedSince(targetId, start) || (openDetail.value?.data && !currentOrNewer(fresh, openDetail.value.data))) return;
              updateClock(fresh.serverTime);
              openDetail.value = { adId: targetId, type: 'AUCTION', loading: false, error: null, data: fresh };
              syncSummaryFromAuctionDetail(fresh);
            } else {
              const fresh = await fetchTradeDetail(targetId, detailAbort!.signal);
              if (gen !== detailGen || acct !== accountId.value || purgedAdIds.has(targetId)) return;
              if (changedSince(targetId, start) || (openDetail.value?.data && !currentOrNewer(fresh, openDetail.value.data))) return;
              updateClock(fresh.serverTime);
              openDetail.value = { adId: targetId, type: 'TRADE', loading: false, error: null, data: fresh };
              syncSummaryFromTradeDetail(fresh);
            }
          } catch (e) {
            if (gen !== detailGen || acct !== accountId.value) return;
            if (e instanceof DOMException && e.name === 'AbortError') return;
            if (e instanceof ApiError && e.status === 404) {
              purgeInaccessibleAd(targetId, { notifyIfOpen: true });
            } else transientFailure();
          }
        })(),
      );
    }

    const tab = options.tab ?? activeTab.value;
    if (options.forceFullRefresh) {
      tasks.push(loadTab(tab, { reset: true }));
    }
    const gen = listGen;
    const valid = () => sync === syncGen && gen === listGen && acct === accountId.value;
    const positions = ALL_TABS.map(scope => ({
      scope, indices: new Map(tabMemory.value[scope].slots.flatMap((slot, index) =>
        slot.kind === 'ad' ? [[slot.id, index] as const] : [])),
    }));
    const ids = [...new Set(positions.flatMap(({ indices }) => [...indices.keys()]))];
    const hasInvalidPriceFilter =
      tab === 'MARKET' &&
      filters.value.type !== 'TRADE' &&
      Boolean(validatePriceBounds(filters.value.minPrice, filters.value.maxPrice));
    if (!options.forceFullRefresh && tabMemory.value[tab].loaded && !hasInvalidPriceFilter) {
      tasks.push(fetchMarketAds({
        tab, sort: sorts.value[tab], filters: tab === 'MARKET' ? filters.value : undefined, limit: 24,
      }).then(page => {
        if (!valid() || activeTab.value !== tab) return;
        updateClock(page.serverTime);
        const mem = tabMemory.value[tab];
        const slots = mem.slots;
        if (slots.length === 0) {
          if (page.items.length > 0) {
            mergePage(mem.slots, page.items, start);
            mem.nextCursor = page.nextCursor;
          }
          mem.pendingRefresh = false;
          return;
        }
        const headChanged =
          page.items.some((ad, index) => slots[index]?.kind !== 'ad' || slots[index]?.id !== ad.id) ||
          page.items.length < Math.min(slots.length, 24);
        if (headChanged) mem.pendingRefresh = true;
      }).catch(transientFailure));
    }
    tasks.push((async () => {
      for (let i = 0; i < ids.length && valid(); i += 60) {
        const batch = ids.slice(i, i + 60);
        const result = await recheckMarketAds(batch, filters.value);
        if (!valid()) return;
        updateClock(result.serverTime);
        const found = new Map(result.items.map(ad => [ad.id, ad]));
        for (const id of batch) {
          if (changedSince(id, start)) continue;
          const ad = found.get(id);
          if (!ad) {
            for (const { scope, indices } of positions) {
              if (indices.has(id)) tabMemory.value[scope].pendingRefresh = true;
            }
            purgeInaccessibleAd(id, { notifyIfOpen: true });
            continue;
          }
          for (const { scope, indices } of positions) {
            const slots = tabMemory.value[scope].slots;
            const index = indices.get(id);
            if (index === undefined || slots[index]?.id !== id) continue;
            const slot = slots[index];
            if (slot?.kind !== 'ad' || !currentOrNewer(ad, slot.ad)) continue;
            if (result.members[scope].includes(id)) slot.ad = ad;
            else {
              slots[index] = { kind: 'neutral', id };
              tabMemory.value[scope].pendingRefresh = true;
            }
          }
        }
      }
    })().catch(transientFailure));

    await Promise.all(tasks);
    if (sync === syncGen && !failed) {
      if (valid()) {
        awaitingValidation.value = false;
        clearTimeout(retry);
        retry = undefined;
      } else scheduleRetry();
    }
  }

  let retry: ReturnType<typeof setTimeout> | undefined;
  function scheduleRetry() {
    if (retry) return;
    const epoch = session;
    retry = setTimeout(() => {
      retry = undefined;
      if (epoch === session) void syncMarket();
    }, 4000);
  }

  let queued = false;
  function notifyBoundaryCrossed(adId: string, boundaryKey: string) {
    const key = `${adId}:${boundaryKey}`;
    const now = Date.now();
    const prev = lastBoundarySync.get(key) ?? 0;
    if (now - prev < 4000) return;
    lastBoundarySync.set(key, now);
    if (queued) return;
    queued = true;
    queueMicrotask(() => {
      queued = false;
      void syncMarket();
    });
  }

  function setPendingNoticeHint(hasPending: boolean) {
    noticeHintRevision++;
    if (alerts.value.hasPendingNotices !== hasPending) {
      alerts.value = { ...alerts.value, hasPendingNotices: hasPending };
    }
  }

  async function refreshAlertsCoalesced() {
    if (!accountId.value) return;
    if (rtAlertsInFlight) {
      rtAlertsPending = true;
      return;
    }
    const epoch = session;
    rtAlertsInFlight = true;
    try {
      do {
        rtAlertsPending = false;
        await loadAlerts();
      } while (rtAlertsPending && epoch === session);
    } finally {
      if (epoch === session) rtAlertsInFlight = false;
    }
  }

  async function refreshBalanceCoalesced() {
    if (!accountId.value) return;
    if (rtBalanceInFlight) {
      rtBalancePending = true;
      return;
    }
    const epoch = session;
    rtBalanceInFlight = true;
    try {
      do {
        rtBalancePending = false;
        await loadBalance();
      } while (rtBalancePending && epoch === session);
    } finally {
      if (epoch === session) rtBalanceInFlight = false;
    }
  }

  async function refreshCatalogCoalesced() {
    if (!accountId.value || !catalogLoaded.value) return;
    if (rtCatalogInFlight) {
      rtCatalogPending = true;
      return;
    }
    const epoch = session;
    rtCatalogInFlight = true;
    try {
      do {
        rtCatalogPending = false;
        await loadCatalog(true);
      } while (rtCatalogPending && epoch === session);
    } finally {
      if (epoch === session) rtCatalogInFlight = false;
    }
  }

  async function refreshOpenDetailTargeted(adId: string) {
    if (!accountId.value || openDetail.value?.adId !== adId) return;
    if (rtDetailInFlight) {
      rtDetailPending = true;
      return;
    }
    const epoch = session;
    const acct = accountId.value;
    rtDetailInFlight = true;
    try {
      do {
        rtDetailPending = false;
        const cur: OpenDetailState | null = openDetail.value;
        if (!cur || cur.adId !== adId || purgedAdIds.has(adId)) return;
        const started = revision;
        const gen = ++detailGen;
        detailAbort?.abort();
        detailAbort = new AbortController();
        try {
          if (cur.type === 'AUCTION') {
            const fresh = await fetchAuctionDetail(adId, detailAbort.signal);
            if (epoch !== session || gen !== detailGen || acct !== accountId.value || purgedAdIds.has(adId)) return;
            if (changedSince(adId, started) || (openDetail.value?.data && !currentOrNewer(fresh, openDetail.value.data))) {
              continue;
            }
            updateClock(fresh.serverTime);
            openDetail.value = { adId, type: 'AUCTION', loading: false, error: null, data: fresh };
            syncSummaryFromAuctionDetail(fresh);
          } else {
            const fresh = await fetchTradeDetail(adId, detailAbort.signal);
            if (epoch !== session || gen !== detailGen || acct !== accountId.value || purgedAdIds.has(adId)) return;
            if (changedSince(adId, started) || (openDetail.value?.data && !currentOrNewer(fresh, openDetail.value.data))) {
              continue;
            }
            updateClock(fresh.serverTime);
            openDetail.value = { adId, type: 'TRADE', loading: false, error: null, data: fresh };
            syncSummaryFromTradeDetail(fresh);
          }
        } catch (e) {
          if (epoch !== session || gen !== detailGen || acct !== accountId.value) return;
          if (e instanceof DOMException && e.name === 'AbortError') return;
          if (e instanceof ApiError && e.status === 404) {
            purgeInaccessibleAd(adId, { notifyIfOpen: !suppressedCloseAdIds.delete(adId) });
            return;
          }
        }
      } while (rtDetailPending && epoch === session);
    } finally {
      if (epoch === session) rtDetailInFlight = false;
    }
  }

  async function flushRealtimeAdUpdates() {
    if (!accountId.value) return;
    if (rtAdInFlight) {
      rtAdRescanNeeded = true;
      return;
    }
    const epoch = session;
    const acct = accountId.value;
    rtAdInFlight = true;
    try {
      do {
        rtAdRescanNeeded = false;
        const idsToCheck = Array.from(rtPendingAdIds);
        const needHead = rtNeedHeadCheck;
        rtPendingAdIds.clear();
        rtNeedHeadCheck = false;

        const positions = ALL_TABS.map((scope) => ({
          scope,
          indices: new Map(
            tabMemory.value[scope].slots.flatMap((slot, index) =>
              slot.kind === 'ad' ? [[slot.id, index] as const] : [],
            ),
          ),
        }));
        const loadedIds = idsToCheck.filter((id) => positions.some(({ indices }) => indices.has(id)));
        const start = revision;
        const gen = listGen;

        if (loadedIds.length > 0) {
          for (let i = 0; i < loadedIds.length && epoch === session && acct === accountId.value; i += 60) {
            const batch = loadedIds.slice(i, i + 60);
            try {
              const result = await recheckMarketAds(batch, filters.value);
              if (epoch !== session || gen !== listGen || acct !== accountId.value) return;
              updateClock(result.serverTime);
              const found = new Map(result.items.map((ad) => [ad.id, ad]));
              for (const id of batch) {
                if (changedSince(id, start)) continue;
                const ad = found.get(id);
                if (!ad) {
                  for (const { scope, indices } of positions) {
                    if (indices.has(id)) tabMemory.value[scope].pendingRefresh = true;
                  }
                  purgeInaccessibleAd(id, { notifyIfOpen: !suppressedCloseAdIds.delete(id) });
                  continue;
                }
                for (const { scope, indices } of positions) {
                  const slots = tabMemory.value[scope].slots;
                  const index = indices.get(id);
                  if (index === undefined || slots[index]?.id !== id) continue;
                  const slot = slots[index];
                  if (slot?.kind !== 'ad' || !currentOrNewer(ad, slot.ad)) continue;
                  if (result.members[scope].includes(id)) {
                    slot.ad = ad;
                  } else {
                    slots[index] = { kind: 'neutral', id };
                    tabMemory.value[scope].pendingRefresh = true;
                  }
                }
              }
            } catch {
              // Transient error: keep current visible state, next reconnect/resync reconciles.
            }
          }
        }

        const tab = activeTab.value;
        const mem = tabMemory.value[tab];
        const hasInvalidPriceFilter =
          tab === 'MARKET' &&
          filters.value.type !== 'TRADE' &&
          Boolean(validatePriceBounds(filters.value.minPrice, filters.value.maxPrice));
        if (needHead && mem.loaded && !hasInvalidPriceFilter && epoch === session && acct === accountId.value) {
          try {
            const page = await fetchMarketAds({
              tab,
              sort: sorts.value[tab],
              filters: tab === 'MARKET' ? filters.value : undefined,
              limit: 24,
            });
            if (epoch !== session || gen !== listGen || acct !== accountId.value || activeTab.value !== tab) return;
            updateClock(page.serverTime);
            const slots = mem.slots;
            if (slots.length === 0) {
              if (page.items.length > 0) {
                mergePage(mem.slots, page.items, start);
                mem.nextCursor = page.nextCursor;
              }
              mem.pendingRefresh = false;
            } else {
              const headChanged =
                page.items.some((ad, index) => slots[index]?.kind !== 'ad' || slots[index]?.id !== ad.id) ||
                page.items.length < Math.min(slots.length, 24);
              if (headChanged) mem.pendingRefresh = true;
            }
          } catch {
            // Keep existing grid stable on transient network failure.
          }
        }
      } while ((rtAdRescanNeeded || rtPendingAdIds.size > 0 || rtNeedHeadCheck) && epoch === session);
    } finally {
      if (epoch === session) rtAdInFlight = false;
    }
  }

  function scheduleRealtimeAdFlush() {
    if (rtAdBatchTimer !== null) return;
    const epoch = session;
    rtAdBatchTimer = setTimeout(() => {
      rtAdBatchTimer = null;
      if (epoch === session) void flushRealtimeAdUpdates();
    }, 50);
  }

  function applyRealtimeEvent(ev: MarketRealtimeEvent) {
    if (!accountId.value) return;
    updateClock(ev.serverTime);

    switch (ev.type) {
      case 'ad.updated': {
        const adId = ev.adId;
        if (!adId) return;
        // If open detail matches this ad, check version monotonicity before targeted detail refresh.
        if (openDetail.value?.adId === adId) {
          const cur = openDetail.value.data;
          if (!cur || !ev.version || BigInt(ev.version) >= BigInt(cur.version)) {
            void refreshOpenDetailTargeted(adId);
          }
        }
        // Check if this ad is present in any loaded tab or might affect active tab head/order.
        let inAnyLoadedTab = false;
        let versionFresh = true;
        for (const tab of ALL_TABS) {
          const slot = tabMemory.value[tab].slots.find((s) => s.id === adId);
          if (slot) {
            inAnyLoadedTab = true;
            if (slot.kind === 'ad' && ev.version && BigInt(ev.version) < BigInt(slot.ad.version)) {
              versionFresh = false;
            }
          }
        }
        if (inAnyLoadedTab && versionFresh) {
          rtPendingAdIds.add(adId);
        }
        if (tabMemory.value[activeTab.value].loaded) {
          rtNeedHeadCheck = true;
        }
        if (rtPendingAdIds.size > 0 || rtNeedHeadCheck) {
          scheduleRealtimeAdFlush();
        }
        break;
      }

      case 'ad.removed':
      case 'ad.access_lost': {
        const adId = ev.adId;
        if (!adId) return;
        const suppress = suppressedCloseAdIds.delete(adId);
        for (const tab of ALL_TABS) {
          if (tabMemory.value[tab].slots.some((s) => s.kind === 'ad' && s.id === adId)) {
            tabMemory.value[tab].pendingRefresh = true;
          }
        }
        purgeInaccessibleAd(adId, { notifyIfOpen: !suppress });
        break;
      }

      case 'alerts.changed': {
        void refreshAlertsCoalesced();
        break;
      }

      case 'balance.changed': {
        balanceVersion.value++;
        void refreshBalanceCoalesced();
        break;
      }

      case 'inventory.changed': {
        inventoryVersion.value++;
        void refreshCatalogCoalesced();
        break;
      }

      case 'lineups.changed': {
        lineupsVersion.value++;
        break;
      }

      case 'resync': {
        balanceVersion.value++;
        inventoryVersion.value++;
        lineupsVersion.value++;
        void syncMarket();
        break;
      }
    }
  }

  return {
    balanceVersion,
    inventoryVersion,
    invalidateInventory() { inventoryVersion.value++; },
    lineupsVersion,
    awaitingValidation,
    accountId,
    activeTab,
    filters,
    sorts,
    tabMemory,
    currentTabMemory,
    currentSort,
    balance,
    balanceMissingProfile,
    balanceError,
    catalog,
    catalogLoaded,
    catalogError,
    modelsById,
    availableModels,
    ownedModelSet,
    techniqueModelsById,
    availableTechniqueModels,
    ownedTechniqueCardSet,
    discoveredTechniqueCardSet,
    rarityRankByModelId,
    alerts,
    readAlertKeys,
    sellerAlertSet,
    unreadParticipantAdIds,
    hasSellerTabDiode,
    hasOffersTabDiode,
    hasHomeDiode,
    isLoadingList,
    isLoadingMore,
    listError,
    hasPendingRefresh,
    closedNotice,
    tradeConcurrencyNotice,
    editingTradeContext,
    openDetail,
    favoriteInFlight,
    clockSync,
    serverNowMs,
    ensureAccount,
    purgeAccountMemory,
    startClockTicker,
    stopClockTicker,
    toRenderedCard,
    updateClock,
    async showPublished() {
      ++tabGen;
      activeTab.value = 'MY_ADS';
      tabMemory.value.MY_ADS = emptyTabMemory();
      await loadTab('MY_ADS', { reset: true });
    },
    invalidateAfterMutation(
      kind:
        | 'publish'
        | 'cancel'
        | 'wishes'
        | 'bid'
        | 'accept'
        | 'reject'
        | 'publish_auction'
        | 'publish_trade'
        | 'auction_bid'
        | 'auction_cancel'
        | 'auction_accept'
        | 'auction_reject'
        | 'trade_cancel'
        | 'trade_wishes'
        | 'trade_offer_create'
        | 'trade_offer_edit'
        | 'trade_offer_withdraw'
        | 'trade_offer_validate'
        | 'trade_offer_reject'
        | 'trade_offer_accept',
      adId?: string,
    ) {
      if (!accountId.value) return;
      if (kind === 'publish' || kind === 'publish_auction' || kind === 'publish_trade') {
        if (activeTab.value !== 'MY_ADS') {
          tabMemory.value.MY_ADS = emptyTabMemory();
        }
        void syncMarket();
        return;
      }
      // NEVER purge a trade ad solely because of trade_offer_reject or trade_offer_withdraw:
      // only unconditionally terminal ad mutations purge locally before syncMarket().
      if (
        adId &&
        (kind === 'cancel' ||
          kind === 'accept' ||
          kind === 'reject' ||
          kind === 'auction_cancel' ||
          kind === 'auction_accept' ||
          kind === 'auction_reject' ||
          kind === 'trade_cancel' ||
          kind === 'trade_offer_accept')
      ) {
        suppressedCloseAdIds.add(adId);
        purgeInaccessibleAd(adId, { notifyIfOpen: false });
      }
      if (kind === 'bid' || kind === 'auction_bid') {
        if (adId) clearAuctionBidDraft(adId);
        if (activeTab.value !== 'MY_OFFERS') {
          tabMemory.value.MY_OFFERS.loaded = false;
        }
      }
      if (
        kind === 'trade_offer_create' ||
        kind === 'trade_offer_edit' ||
        kind === 'trade_offer_withdraw' ||
        kind === 'trade_offer_accept'
      ) {
        if (activeTab.value !== 'MY_OFFERS') {
          tabMemory.value.MY_OFFERS.loaded = false;
        }
      }
      void syncMarket();
    },
    async afterAuctionBidSuccess(adId: string) {
      clearAuctionBidDraft(adId);
      if (activeTab.value !== 'MY_OFFERS') {
        tabMemory.value.MY_OFFERS.loaded = false;
      }
      await syncMarket();
    },
    async afterTradeMutationSuccess(
      action:
        | 'trade_cancel'
        | 'trade_wishes'
        | 'trade_offer_create'
        | 'trade_offer_edit'
        | 'trade_offer_withdraw'
        | 'trade_offer_validate'
        | 'trade_offer_reject'
        | 'trade_offer_accept',
      adId: string,
    ) {
      if (action === 'trade_cancel' || action === 'trade_offer_accept') {
        suppressedCloseAdIds.add(adId);
        purgeInaccessibleAd(adId, { notifyIfOpen: false });
      }
      if (
        action === 'trade_offer_create' ||
        action === 'trade_offer_edit' ||
        action === 'trade_offer_withdraw' ||
        action === 'trade_offer_accept'
      ) {
        if (activeTab.value !== 'MY_OFFERS') {
          tabMemory.value.MY_OFFERS.loaded = false;
        }
      }
      await syncMarket();
    },
    getAuctionBidDraft,
    setAuctionBidDraft,
    clearAuctionBidDraft,
    adHasDiode,
    loadBalance,
    loadCatalog,
    loadAlerts,
    loadTab,
    loadMore,
    setTab,
    setSort,
    updateFilters,
    resetFilters,
    saveScrollAnchor,
    purgeInaccessibleAd,
    dismissClosedNotice,
    setEditingTradeContext,
    setTradeConcurrencyNotice,
    dismissTradeConcurrencyNotice,
    openAdDetail,
    closeAdDetail,
    markDetailRenderedRead,
    toggleFavorite,
    syncMarket,
    notifyBoundaryCrossed,
    setPendingNoticeHint,
    applyRealtimeEvent,
  };
});
