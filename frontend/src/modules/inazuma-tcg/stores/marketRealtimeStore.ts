import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { ApiError } from '@/lib/api/api';
import {
  acknowledgeMarketNotices,
  fetchMarketNotices,
  openMarketEventStream,
} from '../services/marketRealtimeService';
import type {
  MarketNotice,
  MarketRealtimeEvent,
  MarketToastItem,
} from '../types/market';
import {
  computeReconnectDelay,
  createSseParser,
  EventDeduplicator,
  formatEphemeralToast,
  formatMarketNotice,
  mergeToastWithGrouping,
  selectAckSubset,
  shouldReconnectAfterStatus,
} from '../utils/marketRealtime';
import { useMarketSignalStore } from './marketSignalStore';
import { useMarketStore } from './marketStore';
import { usePlayerStore } from './playerStore';

export type RealtimeStatus = 'idle' | 'connecting' | 'connected' | 'reconnecting' | 'auth_stopped';

const TOAST_AUTO_DISMISS_MS = 6500;

export const useMarketRealtimeStore = defineStore('marketRealtime', () => {
  const accountId = ref<string | null>(null);
  const status = ref<RealtimeStatus>('idle');
  const inMarket = ref(false);

  const toasts = ref<MarketToastItem[]>([]);
  const pendingOfflineNotices = ref<MarketNotice[]>([]);
  const recapNotices = ref<MarketNotice[]>([]);
  const recapOpen = ref(false);

  // Observability counters (no tokens or private content)
  const connectCount = ref(0);
  const activeStreamCount = ref(0);
  const receivedFrames = ref(0);
  const reconnectAttempts = ref(0);
  const lastEventAtMs = ref<number | null>(null);

  const hasUnpresentedNotices = computed(() => pendingOfflineNotices.value.length > 0);

  const dedup = new EventDeduplicator(2048);
  const knownNoticeIds = new Set<string>();
  const presentedNoticeIds = new Set<string>();
  const ackedNoticeIds = new Set<string>();
  const pendingAckRetryIds = new Set<string>();
  const renderedToastIds = new Set<string>();
  const toastTimers = new Map<string, ReturnType<typeof setTimeout>>();

  let epoch = 0;
  let streamAbort: AbortController | null = null;
  let noticesAbort: AbortController | null = null;
  let reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  let ackRetryTimer: ReturnType<typeof setTimeout> | null = null;
  let noticesInFlight = false;
  let noticesPendingRescan = false;
  let moreNotices = false;
  let hasConnectedOnce = false;
  let backoffAttempt = 0;
  let ackRetryAttempt = 0;
  let listenersBound = false;

  function isDocumentVisible(): boolean {
    if (typeof document === 'undefined') return true;
    return document.visibilityState === 'visible';
  }

  function resolveModelName(modelId: string): string {
    const marketStore = useMarketStore();
    const playerStore = usePlayerStore();
    const model = marketStore.modelsById.get(modelId);
    if (model) {
      const variant = playerStore.getPlayer(Number(model.playerId));
      return model.title || variant?.nickname || variant?.player.name || `Modèle #${modelId}`;
    }
    return `Modèle #${modelId}`;
  }

  function resolveTechniqueName(techniqueCardId: string): string {
    const marketStore = useMarketStore();
    const model = marketStore.techniqueModelsById.get(techniqueCardId);
    return model?.name || `Technique #${techniqueCardId}`;
  }

  function clearAllTimers() {
    if (reconnectTimer !== null) {
      clearTimeout(reconnectTimer);
      reconnectTimer = null;
    }
    if (ackRetryTimer !== null) {
      clearTimeout(ackRetryTimer);
      ackRetryTimer = null;
    }
    for (const t of toastTimers.values()) clearTimeout(t);
    toastTimers.clear();
  }

  function resetState() {
    epoch++;
    activeStreamCount.value = 0;
    streamAbort?.abort();
    noticesAbort?.abort();
    streamAbort = null;
    noticesAbort = null;
    clearAllTimers();
    dedup.clear();
    knownNoticeIds.clear();
    presentedNoticeIds.clear();
    ackedNoticeIds.clear();
    moreNotices = false;
    pendingAckRetryIds.clear();
    renderedToastIds.clear();
    toasts.value = [];
    pendingOfflineNotices.value = [];
    recapNotices.value = [];
    recapOpen.value = false;
    status.value = 'idle';
    noticesInFlight = false;
    noticesPendingRescan = false;
    hasConnectedOnce = false;
    backoffAttempt = 0;
    ackRetryAttempt = 0;
  }

  function pushToast(item: MarketToastItem) {
    toasts.value = mergeToastWithGrouping(toasts.value, item, 5);
    const existingTimer = toastTimers.get(item.id);
    if (existingTimer) clearTimeout(existingTimer);
    const curEpoch = epoch;
    const timer = setTimeout(() => {
      toastTimers.delete(item.id);
      if (curEpoch !== epoch) return;
      dismissToast(item.id);
    }, TOAST_AUTO_DISMISS_MS);
    toastTimers.set(item.id, timer);
  }

  function dismissToast(id: string) {
    const t = toastTimers.get(id);
    if (t) {
      clearTimeout(t);
      toastTimers.delete(id);
    }
    toasts.value = toasts.value.filter((item) => item.id !== id);
  }

  function syncPendingHint() {
    const marketStore = useMarketStore();
    const hasPending = pendingOfflineNotices.value.length > 0;
    marketStore.setPendingNoticeHint(hasPending);
  }

  function scheduleAckRetry(curEpoch: number) {
    if (ackRetryTimer !== null || curEpoch !== epoch || pendingAckRetryIds.size === 0) return;
    const delayMs = computeReconnectDelay(ackRetryAttempt++, { baseMs: 1200, maxMs: 15_000 });
    ackRetryTimer = setTimeout(() => {
      ackRetryTimer = null;
      if (curEpoch !== epoch || pendingAckRetryIds.size === 0) return;
      void acknowledgePresented(Array.from(pendingAckRetryIds));
    }, delayMs);
  }

  async function acknowledgePresented(ids: readonly string[]) {
    if (!accountId.value) return;
    const curEpoch = epoch;
    const acct = accountId.value;
    const subset = selectAckSubset(ids, ackedNoticeIds);
    if (subset.length === 0) return;

    if (subset.length > 100) {
      for (let i = 0; i < subset.length && curEpoch === epoch; i += 100) {
        await acknowledgePresented(subset.slice(i, i + 100));
      }
      return;
    }
    try {
      await acknowledgeMarketNotices(subset);
      if (curEpoch !== epoch || acct !== accountId.value) return;
      ackRetryAttempt = 0;
      for (const id of subset) {
        ackedNoticeIds.add(id);
        pendingAckRetryIds.delete(id);
      }
      pendingOfflineNotices.value = pendingOfflineNotices.value.filter((n) => !ackedNoticeIds.has(n.id));
      syncPendingHint();
      if (moreNotices) await syncNotices({ openRecap: inMarket.value });
    } catch (e) {
      if (curEpoch !== epoch || acct !== accountId.value) return;
      if (e instanceof ApiError && (e.status === 401 || e.status === 403)) return;
      // Only retry the exact already-presented IDs for this account.
      for (const id of subset) {
        if (!ackedNoticeIds.has(id)) pendingAckRetryIds.add(id);
      }
      scheduleAckRetry(curEpoch);
    }
  }

  function markToastRendered(toastId: string) {
    if (renderedToastIds.has(toastId)) return;
    const toast = toasts.value.find((t) => t.id === toastId);
    if (!toast || !toast.noticeId) return;
    if (!isDocumentVisible()) return;
    renderedToastIds.add(toastId);
    presentedNoticeIds.add(toast.noticeId);
    void acknowledgePresented([toast.noticeId]);
  }

  function confirmRecapRendered(frozenIds: readonly string[]) {
    if (!accountId.value || !recapOpen.value || !isDocumentVisible()) return;
    const validFrozen = frozenIds.filter((id) => recapNotices.value.some((n) => n.id === id));
    if (validFrozen.length === 0) return;
    for (const id of validFrozen) {
      presentedNoticeIds.add(id);
    }
    void acknowledgePresented(validFrozen);
  }

  function closeRecap() {
    recapOpen.value = false;
    recapNotices.value = [];
    // If new notices arrived while recap was open, keep them pending for next presentation.
    syncPendingHint();
    if (inMarket.value && isDocumentVisible() && pendingOfflineNotices.value.length > 0) {
      openRecapIfReady();
    }
  }

  function openRecapIfReady() {
    if (!inMarket.value || !isDocumentVisible() || recapOpen.value) return;
    const unpresented = pendingOfflineNotices.value.filter(
      (n) => !presentedNoticeIds.has(n.id) && !ackedNoticeIds.has(n.id),
    );
    if (unpresented.length === 0) return;
    // Freeze the exact snapshot presented in this recap modal; concurrent arrivals stay outside!
    recapNotices.value = [...unpresented];
    recapOpen.value = true;
  }

  async function syncNotices(options: { initial?: boolean; fromRealtime?: boolean; openRecap?: boolean } = {}) {
    if (!accountId.value || status.value === 'auth_stopped') return;
    if (noticesInFlight) {
      noticesPendingRescan = true;
      return;
    }
    const curEpoch = epoch;
    const acct = accountId.value;
    noticesInFlight = true;
    noticesAbort?.abort();
    noticesAbort = new AbortController();

    try {
      let firstPass = true;
      do {
        noticesPendingRescan = false;
        let res = await fetchMarketNotices(noticesAbort.signal);
        if (curEpoch !== epoch || acct !== accountId.value) return;
        if (res.hasMore && inMarket.value) res = await fetchMarketNotices(noticesAbort.signal, true);
        if (curEpoch !== epoch || acct !== accountId.value) return;
        moreNotices = Boolean(res?.hasMore);
        const list = Array.isArray(res?.notices) ? res.notices : [];

        const marketStore = useMarketStore();
        marketStore.updateClock(res?.serverTime);

        const serverIds = new Set(list.map((n) => n.id));

        // Drop notices already acknowledged on another device or expired at J+7!
        for (const id of Array.from(pendingAckRetryIds)) {
          if (!serverIds.has(id)) {
            pendingAckRetryIds.delete(id);
            ackedNoticeIds.add(id);
          }
        }
        if (recapOpen.value) {
          // Keep rows already presented by THIS device open until the user explicitly dismisses the recap;
          // only prune rows acknowledged remotely before this device presented them.
          const remainingRecap = recapNotices.value.filter(
            (n) => serverIds.has(n.id) || presentedNoticeIds.has(n.id),
          );
          if (remainingRecap.length === 0) {
            recapOpen.value = false;
            recapNotices.value = [];
          } else if (remainingRecap.length !== recapNotices.value.length) {
            recapNotices.value = remainingRecap;
          }
        }

        const isInitialStock = firstPass && Boolean(options.initial);
        const allowLiveToast = Boolean(options.fromRealtime) && !isInitialStock;
        const visible = isDocumentVisible();

        const nextOffline: MarketNotice[] = [];
        for (const notice of list) {
          if (ackedNoticeIds.has(notice.id)) continue;
          const isNew = !knownNoticeIds.has(notice.id);
          knownNoticeIds.add(notice.id);

          if (allowLiveToast && isNew && visible && !recapOpen.value && !presentedNoticeIds.has(notice.id)) {
            const formatted = formatMarketNotice(notice, resolveModelName, resolveTechniqueName);
            pushToast({
              id: `notice-toast:${notice.id}`,
              dedupKey: `notice:${notice.id}`,
              kind: notice.type.toLowerCase(),
              title: formatted.title,
              message: formatted.message,
              accent: formatted.accent,
              noticeId: notice.id,
              createdAtMs: Date.now(),
            });
            // Keep in pendingOfflineNotices until actually rendered & acked so an interruption never loses it.
            nextOffline.push(notice);
          } else {
            nextOffline.push(notice);
          }
        }

        pendingOfflineNotices.value = nextOffline;
        syncPendingHint();

        if (options.openRecap || (inMarket.value && !allowLiveToast)) {
          openRecapIfReady();
        }
        firstPass = false;
      } while (noticesPendingRescan && curEpoch === epoch && acct === accountId.value);
    } catch (e) {
      if (curEpoch !== epoch || acct !== accountId.value) return;
      if (e instanceof DOMException && e.name === 'AbortError') return;
    } finally {
      if (curEpoch === epoch) noticesInFlight = false;
    }
  }

  function invalidateResources() {
    const signals = useMarketSignalStore();
    signals.bumpBalance();
    signals.bumpInventory();
    signals.bumpLineups();
  }

  function reconcileResources() {
    invalidateResources();
    const market = useMarketStore();
    if (inMarket.value || market.openDetail) {
      market.invalidateInventory();
      void market.syncMarket();
    } else {
      void market.loadBalance();
      void market.loadAlerts();
    }
  }

  function handleIncomingEvent(ev: MarketRealtimeEvent) {
    if (!dedup.accept(ev.id)) return;
    receivedFrames.value++;
    lastEventAtMs.value = Date.now();
    const marketStore = useMarketStore();

    if (ev.type === 'toast') {
      marketStore.updateClock(ev.serverTime);
      if (isDocumentVisible()) {
        const toast = formatEphemeralToast(ev, Date.now());
        if (toast) pushToast(toast);
      }
      return;
    }

    if (ev.type === 'notices.changed') {
      marketStore.updateClock(ev.serverTime);
      void syncNotices({ fromRealtime: true });
      return;
    }

    if (ev.type === 'resync') {
      invalidateResources();
      marketStore.applyRealtimeEvent(ev);
      void syncNotices({ fromRealtime: false, openRecap: inMarket.value });
      if (pendingAckRetryIds.size > 0) {
        void acknowledgePresented(Array.from(pendingAckRetryIds));
      }
      return;
    }

    if (ev.type === 'balance.changed') useMarketSignalStore().bumpBalance();
    else if (ev.type === 'inventory.changed') useMarketSignalStore().bumpInventory();
    else if (ev.type === 'lineups.changed') useMarketSignalStore().bumpLineups();

    marketStore.applyRealtimeEvent(ev);
  }

  function scheduleReconnect(curEpoch: number) {
    if (curEpoch !== epoch || !accountId.value || status.value === 'auth_stopped') return;
    if (reconnectTimer !== null) return;
    const delayMs = computeReconnectDelay(backoffAttempt++);
    reconnectAttempts.value++;
    status.value = 'reconnecting';
    reconnectTimer = setTimeout(() => {
      reconnectTimer = null;
      if (curEpoch === epoch && accountId.value) {
        void startStream(curEpoch);
      }
    }, delayMs);
  }

  async function startStream(curEpoch: number) {
    if (curEpoch !== epoch || !accountId.value) return;
    streamAbort?.abort();
    const controller = new AbortController();
    streamAbort = controller;
    status.value = hasConnectedOnce ? 'reconnecting' : 'connecting';
    connectCount.value++;

    let countedActive = false;
    try {
      const response = await openMarketEventStream(controller.signal);
      if (curEpoch !== epoch || controller.signal.aborted) {
        try {
          await response.body?.cancel();
        } catch {}
        return;
      }

      const reader = response.body?.getReader();
      if (!reader) {
        throw new Error('Flux SSE sans corps lisible');
      }

      activeStreamCount.value++;
      countedActive = true;

      const parser = createSseParser((frame) => {
        if (curEpoch !== epoch || controller.signal.aborted) return;
        if (frame.event === 'connected') {
          const isReconnect = hasConnectedOnce;
          hasConnectedOnce = true;
          backoffAttempt = 0;
          status.value = 'connected';
          try {
            const payload = JSON.parse(frame.data);
            if (payload?.serverTime) {
              useMarketStore().updateClock(payload.serverTime);
            }
          } catch {}
          // Reconcile immediately after subscription (zero gap between subscribe and initial read)
          reconcileResources();
          void syncNotices({ initial: !isReconnect, fromRealtime: false, openRecap: inMarket.value });
          if (pendingAckRetryIds.size > 0) {
            void acknowledgePresented(Array.from(pendingAckRetryIds));
          }
          return;
        }

        if (frame.event === 'market' || frame.event === 'message') {
          try {
            const ev = JSON.parse(frame.data) as MarketRealtimeEvent;
            if (ev && typeof ev.type === 'string') {
              if (!ev.id && frame.id) ev.id = frame.id;
              handleIncomingEvent(ev);
            }
          } catch {
            // Ignore malformed frame safely
          }
        }
      });

      while (curEpoch === epoch && !controller.signal.aborted) {
        const { done, value } = await reader.read();
        if (done) break;
        if (value) parser.feed(value);
      }
      parser.flush();

      if (curEpoch === epoch && !controller.signal.aborted) {
        scheduleReconnect(curEpoch);
      }
    } catch (e) {
      if (curEpoch !== epoch || controller.signal.aborted) return;
      if (e instanceof ApiError && !shouldReconnectAfterStatus(e.status)) {
        status.value = 'auth_stopped';
        return;
      }
      scheduleReconnect(curEpoch);
    } finally {
      if (countedActive && curEpoch === epoch) {
        activeStreamCount.value = Math.max(0, activeStreamCount.value - 1);
      }
    }
  }

  function handleVisibilityChange() {
    if (!accountId.value || !isDocumentVisible()) return;
    const curEpoch = epoch;
    if (pendingAckRetryIds.size > 0) {
      void acknowledgePresented(Array.from(pendingAckRetryIds));
    }
    if (status.value === 'reconnecting' || status.value === 'idle') {
      if (reconnectTimer !== null) {
        clearTimeout(reconnectTimer);
        reconnectTimer = null;
      }
      backoffAttempt = 0;
      void startStream(curEpoch);
    } else if (status.value === 'connected') {
      void syncNotices({ fromRealtime: false, openRecap: inMarket.value });
      reconcileResources();
    }
  }

  function handleOnline() {
    if (!accountId.value || status.value === 'auth_stopped') return;
    const curEpoch = epoch;
    if (reconnectTimer !== null) {
      clearTimeout(reconnectTimer);
      reconnectTimer = null;
    }
    backoffAttempt = 0;
    if (status.value !== 'connected') {
      void startStream(curEpoch);
    } else {
      void syncNotices({ fromRealtime: false, openRecap: inMarket.value });
      if (pendingAckRetryIds.size > 0) {
        void acknowledgePresented(Array.from(pendingAckRetryIds));
      }
    }
  }

  function bindGlobalListeners() {
    if (listenersBound || typeof window === 'undefined' || typeof document === 'undefined') return;
    listenersBound = true;
    document.addEventListener('visibilitychange', handleVisibilityChange);
    window.addEventListener('online', handleOnline);
  }

  function unbindGlobalListeners() {
    if (!listenersBound || typeof window === 'undefined' || typeof document === 'undefined') return;
    listenersBound = false;
    document.removeEventListener('visibilitychange', handleVisibilityChange);
    window.removeEventListener('online', handleOnline);
  }

  function connect(userId: string | null) {
    if (userId === accountId.value) {
      if (userId && status.value === 'idle') {
        void startStream(epoch);
      }
      return;
    }
    resetState();
    accountId.value = userId;
    if (!userId) {
      unbindGlobalListeners();
      return;
    }
    bindGlobalListeners();
    void startStream(epoch);
  }

  function disconnect() {
    accountId.value = null;
    inMarket.value = false;
    unbindGlobalListeners();
    resetState();
  }

  async function onEnterMarket() {
    inMarket.value = true;
    if (!accountId.value) return;
    await syncNotices({ fromRealtime: false, openRecap: true });
  }

  function onLeaveMarket() {
    inMarket.value = false;
    // Close recap dialog on leaving market without forging presentation/ack
    recapOpen.value = false;
    recapNotices.value = [];
  }

  return {
    accountId,
    status,
    inMarket,
    toasts,
    pendingOfflineNotices,
    recapNotices,
    recapOpen,
    hasUnpresentedNotices,
    connectCount,
    activeStreamCount,
    receivedFrames,
    reconnectAttempts,
    lastEventAtMs,
    connect,
    disconnect,
    onEnterMarket,
    onLeaveMarket,
    dismissToast,
    markToastRendered,
    confirmRecapRendered,
    closeRecap,
    syncNotices,
    acknowledgePresented,
    handleIncomingEvent,
    resolveModelName,
    resolveTechniqueName,
  };
});
