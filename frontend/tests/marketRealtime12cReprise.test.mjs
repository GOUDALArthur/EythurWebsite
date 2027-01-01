import test from 'node:test';
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';
import { pathToFileURL, fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
import { createPinia, setActivePinia } from 'pinia';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '../src/modules/inazuma-tcg');
const rtUtilsUrl = pathToFileURL(resolve(root, 'utils/marketRealtime.ts')).href;
const marketUtilsUrl = pathToFileURL(resolve(root, 'utils/market.ts')).href;
const marketStoreUrl = pathToFileURL(resolve(root, 'stores/marketStore.ts')).href;
const marketSignalStoreUrl = pathToFileURL(resolve(root, 'stores/marketSignalStore.ts')).href;
const realtimeStoreUrl = pathToFileURL(resolve(root, 'stores/marketRealtimeStore.ts')).href;

const asModule = (code) => 'data:text/javascript;charset=utf-8,' + encodeURIComponent(code);

const hooks = registerHooks({
  resolve(specifier, context, next) {
    if (specifier === './market' && context.parentURL === rtUtilsUrl) {
      return { url: marketUtilsUrl, shortCircuit: true };
    }
    if (specifier === '@/lib/api/api') {
      return {
        url: asModule(`
          export class ApiError extends Error {
            constructor(message, status, code) {
              super(message);
              this.status = status;
              this.code = code;
            }
          }
        `),
        shortCircuit: true,
      };
    }
    if (specifier === './cardRarityStore' || specifier === './playerStore') {
      return {
        url: asModule(`
          export const useCardRarityStore = () => ({ getCardRarity: () => null });
          export const usePlayerStore = () => ({ getPlayer: () => null });
        `),
        shortCircuit: true,
      };
    }
    if (specifier === '../utils/market') return { url: marketUtilsUrl, shortCircuit: true };
    if (specifier === '../utils/marketRealtime') return { url: rtUtilsUrl, shortCircuit: true };
    if (specifier === './marketStore') return { url: marketStoreUrl, shortCircuit: true };
    if (specifier === './marketSignalStore') return { url: marketSignalStoreUrl, shortCircuit: true };
    if (specifier === '../services/marketService') {
      return {
        url: asModule(`
          export const fetchMarketBalance = async () => globalThis.__rt12c.balance();
          export const fetchMarketAlerts = async () => globalThis.__rt12c.alerts();
          export const fetchMarketCatalog = async () => globalThis.__rt12c.catalog();
          export const fetchMarketAds = async (p) => globalThis.__rt12c.ads(p);
          export const recheckMarketAds = async (ids, f) => globalThis.__rt12c.recheck(ids, f);
          export const fetchAuctionDetail = async (id) => globalThis.__rt12c.auctionDetail(id);
          export const fetchTradeDetail = async (id) => globalThis.__rt12c.tradeDetail(id);
          export const issueMarketOperation = async () => ({ operationId: '00000000-0000-8000-8000-000000000001', serverTime: '2026-12-30T10:00:00Z' });
          export const setMarketFavorite = async () => ({ ok: true });
        `),
        shortCircuit: true,
      };
    }
    if (specifier === '../services/marketRealtimeService') {
      return {
        url: asModule(`
          export const fetchMarketNotices = (...args) => globalThis.__rt12c.notices(...args);
          export const acknowledgeMarketNotices = async (ids, signal) => globalThis.__rt12c.ack(ids, signal);
          export const openMarketEventStream = async (signal) => globalThis.__rt12c.stream(signal);
        `),
        shortCircuit: true,
      };
    }
    return next(specifier, context);
  },
});

const { useMarketRealtimeStore } = await import(realtimeStoreUrl);
const { useMarketStore } = await import(marketStoreUrl);
const { useMarketSignalStore } = await import(marketSignalStoreUrl);

function marketSseFrame(id, payload) {
  return `id: ${id}\nevent: market\ndata: ${JSON.stringify({ id, serverTime: '2026-12-30T10:15:00Z', ...payload })}\n\n`;
}

function makeStreamController() {
  let controller;
  const body = new ReadableStream({
    start(c) {
      controller = c;
    },
  });
  const enc = new TextEncoder();
  return {
    response: new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } }),
    push(text) {
      controller.enqueue(enc.encode(text));
    },
    close() {
      try { controller.close(); } catch {}
    },
  };
}

const flush = () => new Promise((r) => setTimeout(r, 50));

test('12C reprise C14 client chain: explicit duplicate event, stale-version event, resync and unique v2 notice ack', async () => {
  setActivePinia(createPinia());

  const streamCtrl = makeStreamController();
  let recheckCalls = 0;
  let balanceReads = 0;
  let alertsReads = 0;
  const ackedBatches = [];
  let authoritativeAd = {
    id: '42',
    type: 'TRADE',
    state: 'ACTIVE',
    version: '5',
    beginAt: '2026-12-30T10:00:00Z',
    endAt: '2026-12-30T11:00:00Z',
    cardCount: 3,
    isFavorite: true,
    isOwn: false,
    previewCards: [
      { family: 'PLAYER', modelId: '101', title: 'Mark', quantity: '1' },
      { family: 'TECHNIQUE', techniqueCardId: '71', name: 'Main Celeste', quantity: '2' },
    ],
  };

  let noticeQueue = [
    {
      id: '901',
      type: 'TRADE_COMPLETED',
      createdAt: '2026-12-30T10:15:00Z',
      payload: {
        payloadVersion: 2,
        models: ['101'],
        given: ['102'],
        items: [
          { family: 'PLAYER', modelId: '101', quantity: '1' },
          { family: 'TECHNIQUE', techniqueCardId: '71', quantity: '2' },
        ],
        givenItems: [
          { family: 'PLAYER', modelId: '102', quantity: '1' },
        ],
      },
    },
  ];

  globalThis.__rt12c = {
    balance: async () => {
      balanceReads++;
      return { gold: '1500', lockedGold: '0', availableGold: '1500', serverTime: '2026-12-30T10:16:00Z' };
    },
    alerts: async () => {
      alertsReads++;
      return {
        decisionCount: 0,
        pendingOfferCount: 0,
        hasPendingNotices: noticeQueue.length > 0,
        serverTime: '2026-12-30T10:16:00Z',
      };
    },
    catalog: async () => ({
      models: [{ id: '101', title: 'Mark', isAvailable: true, playerId: '1' }],
      techniqueModels: [{ id: '71', techniqueId: '9', name: 'Main Celeste', isAvailable: true }],
      ownedModelIds: [],
      discoveredModelIds: [],
      ownedTechniqueCardIds: ['71'],
      discoveredTechniqueCardIds: ['71'],
    }),
    ads: async () => ({
      items: authoritativeAd ? [authoritativeAd] : [],
      nextCursor: null,
      total: authoritativeAd ? 1 : 0,
      serverTime: '2026-12-30T10:16:00Z',
    }),
    recheck: async (ids) => {
      recheckCalls++;
      return {
        items: authoritativeAd && ids.includes(authoritativeAd.id) ? [authoritativeAd] : [],
        members: {
          MARKET: authoritativeAd ? [authoritativeAd.id] : [],
          MY_ADS: [],
          MY_OFFERS: [],
          FAVORITES: authoritativeAd ? [authoritativeAd.id] : [],
        },
        serverTime: '2026-12-30T10:16:00Z',
      };
    },
    auctionDetail: async () => ({}),
    tradeDetail: async () => ({
      id: '42',
      version: authoritativeAd?.version ?? '5',
      state: 'ACTIVE',
      isOwn: false,
      cards: [],
      techniques: [],
      offers: [],
      serverTime: '2026-12-30T10:16:00Z',
    }),
    notices: async () => ({
      serverTime: '2026-12-30T10:16:00Z',
      notices: [...noticeQueue],
      hasMore: false,
    }),
    ack: async (ids) => {
      ackedBatches.push([...ids]);
      noticeQueue = noticeQueue.filter((n) => !ids.includes(n.id));
      return { ok: true };
    },
    stream: async () => streamCtrl.response,
  };

  const marketStore = useMarketStore();
  const signalStore = useMarketSignalStore();
  const realtime = useMarketRealtimeStore();

  marketStore.ensureAccount('00000000-0000-0000-0000-000000000002');
  await marketStore.loadCatalog();
  await marketStore.loadTab('MARKET');
  assert.equal(marketStore.currentTabMemory.slots.length, 1);
  assert.equal(marketStore.currentTabMemory.slots[0].ad.version, '5');

  realtime.connect('00000000-0000-0000-0000-000000000002');
  streamCtrl.push('event: connected\ndata: {"sessionId":"s1","serverTime":"2026-12-30T10:15:00Z"}\n\n');
  await flush();
  assert.equal(realtime.status, 'connected');
  await realtime.onEnterMarket();
  await flush();

  // Offline v2 mixed-lot notice presented in recap and acknowledged ONCE upon render confirmation
  assert.deepEqual(realtime.recapNotices.map((n) => n.id), ['901']);
  realtime.confirmRecapRendered(['901']);
  await flush();
  assert.deepEqual(ackedBatches.flat(), ['901'], 'v2 notice must be acknowledged exactly once');

  // 1) INJECTED DUPLICATE EVENT: exact same event id 'evt-dup-1' pushed TWICE for an ephemeral offer_validated toast
  const dupToast = {
    type: 'toast',
    toastKind: 'offer_validated',
    adId: '42',
    adType: 'TRADE',
    version: '6',
    offerId: '701',
  };
  streamCtrl.push(marketSseFrame('evt-dup-1', dupToast));
  streamCtrl.push(marketSseFrame('evt-dup-1', dupToast));
  await flush();
  const validatedToasts = realtime.toasts.filter((t) => t.kind === 'offer_validated');
  assert.equal(validatedToasts.length, 1, 'Duplicate SSE event id must produce at most 1 toast');

  // 2) Advance ad 42 to version 6 via real ad.updated frame, then INJECT STALE-VERSION EVENT (version 3 < 6)
  authoritativeAd = { ...authoritativeAd, version: '6' };
  streamCtrl.push(marketSseFrame('evt-upd-6', {
    type: 'ad.updated',
    adId: '42',
    adType: 'TRADE',
    version: '6',
    state: 'ACTIVE',
  }));
  for (let i = 0; i < 30 && marketStore.currentTabMemory.slots[0]?.ad.version !== '6'; i++) {
    await new Promise((r) => setTimeout(r, 40));
  }
  const recheckAfterV6 = recheckCalls;
  assert.equal(marketStore.currentTabMemory.slots[0].ad.version, '6');

  // Inject explicit stale-version event (new event id, older version '3' < '6')
  streamCtrl.push(marketSseFrame('evt-stale-3', {
    type: 'ad.updated',
    adId: '42',
    adType: 'TRADE',
    version: '3',
    state: 'ACTIVE',
  }));
  await new Promise((r) => setTimeout(r, 450));
  assert.equal(marketStore.currentTabMemory.slots[0].ad.version, '6', 'Stale-version SSE event must never roll back newer ad version');
  assert.equal(recheckCalls, recheckAfterV6, 'Stale-version SSE event must not trigger redundant recheck');

  // 3) Inject private invalidations (inventory.changed + balance.changed + alerts.changed) + ad.access_lost + resync
  const invBefore = signalStore.inventoryVersion;
  const balBefore = balanceReads;
  const alertsBefore = alertsReads;
  authoritativeAd = null;
  streamCtrl.push(marketSseFrame('evt-inv-1', { type: 'inventory.changed' }));
  streamCtrl.push(marketSseFrame('evt-bal-1', { type: 'balance.changed' }));
  streamCtrl.push(marketSseFrame('evt-al-1', { type: 'alerts.changed' }));
  streamCtrl.push(marketSseFrame('evt-lost-1', { type: 'ad.access_lost', adId: '42', adType: 'TRADE' }));
  streamCtrl.push(marketSseFrame('evt-resync-1', { type: 'resync', reason: 'relay_reconnected' }));
  await new Promise((r) => setTimeout(r, 450));

  assert.ok(signalStore.inventoryVersion > invBefore, 'inventoryVersion must increment on inventory.changed/resync');
  assert.ok(balanceReads > balBefore, 'Authoritative balance must be re-read');
  assert.ok(alertsReads > alertsBefore, 'Authoritative alerts must be re-read');
  assert.ok(
    marketStore.currentTabMemory.slots.length === 0 || marketStore.currentTabMemory.slots[0].kind === 'neutral',
    'Closed/inaccessible ad must be removed or neutralized on access_lost/resync',
  );

  streamCtrl.close();
  realtime.disconnect();
  realtime.toasts.map((t) => t.id).forEach((id) => realtime.dismissToast(id));
  hooks.deregister();
});
