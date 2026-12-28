import test from 'node:test';
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';
import { createPinia, setActivePinia } from 'pinia';

const root = resolve('frontend/src/modules/inazuma-tcg');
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
    if (specifier === '../utils/market') {
      return { url: marketUtilsUrl, shortCircuit: true };
    }
    if (specifier === '../utils/marketRealtime') {
      return { url: rtUtilsUrl, shortCircuit: true };
    }
    if (specifier === './marketStore') {
      return { url: marketStoreUrl, shortCircuit: true };
    }
    if (specifier === './marketSignalStore') {
      return { url: marketSignalStoreUrl, shortCircuit: true };
    }
    if (specifier === '../services/marketService') {
      return {
        url: asModule(`
          export const fetchMarketBalance = async () => globalThis.__rtMocks.balance();
          export const fetchMarketAlerts = async () => globalThis.__rtMocks.alerts();
          export const fetchMarketCatalog = async () => globalThis.__rtMocks.catalog();
          export const fetchMarketAds = async (p) => globalThis.__rtMocks.ads(p);
          export const recheckMarketAds = async (ids, f) => globalThis.__rtMocks.recheck(ids, f);
          export const fetchAuctionDetail = async (id) => globalThis.__rtMocks.auctionDetail(id);
          export const fetchTradeDetail = async (id) => globalThis.__rtMocks.tradeDetail(id);
          export const issueMarketOperation = async () => ({ operationId: '00000000-0000-8000-8000-000000000001', serverTime: '2026-12-27T10:00:00Z' });
          export const setMarketFavorite = async () => ({ ok: true });
        `),
        shortCircuit: true,
      };
    }
    if (specifier === '../services/marketRealtimeService') {
      return {
        url: asModule(`
          export const fetchMarketNotices = (...args) => globalThis.__rtMocks.notices(...args);
          export const acknowledgeMarketNotices = async (ids, signal) => globalThis.__rtMocks.ack(ids, signal);
          export const openMarketEventStream = async (signal) => globalThis.__rtMocks.stream(signal);
        `),
        shortCircuit: true,
      };
    }
    return next(specifier, context);
  },
});

const rtUtils = await import(rtUtilsUrl);
const { ApiError } = await import('@/lib/api/api');
const { useMarketStore } = await import(marketStoreUrl);
const { useMarketRealtimeStore } = await import(realtimeStoreUrl);
const { loadReadAlertKeys, saveReadAlertKeys } = await import(marketUtilsUrl);
hooks.deregister();

function makeDefaultMocks() {
  return {
    balance: async () => ({ gold: '1000', lockedGold: '0', availableGold: '1000', serverTime: '2026-12-27T10:00:00Z' }),
    alerts: async () => ({ serverTime: '2026-12-27T10:00:00Z', sellerAdIds: [], participantEvents: [], hasPendingNotices: false }),
    catalog: async () => ({
      models: [{ id: '101', title: 'Gardien Legendaire', playerId: '2', rarityId: '5', expansionId: '1', teams: [], techniquesIds: [], general: 90, strike: 90, attack: 90, defense: 90, speed: 90, physical: 90, agility: 90, imageUrl: '', isAvailable: true, canBeFullArt: true }],
      expansions: [],
      ownedModelIds: ['101'],
    }),
    ads: async () => ({ serverTime: '2026-12-27T10:00:00Z', tab: 'MARKET', sort: 'TIME_ASC', items: [], nextCursor: null, reconstructed: false }),
    recheck: async () => ({ serverTime: '2026-12-27T10:00:00Z', items: [], members: { MARKET: [], MY_ADS: [], MY_OFFERS: [], FAVORITES: [] } }),
    auctionDetail: async (id) => ({ id, version: '2', state: 'ACTIVE', serverTime: '2026-12-27T10:00:00Z', beginAt: '2026-12-27T09:00:00Z', endAt: '2026-12-27T11:00:00Z', card: { modelId: '101', matchesPlayed: '0', isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false, techniques: [] }, favoriteCount: '0', isFavorite: false, isMine: false, isLeading: false, startingPrice: '10', currentPrice: '50', minimum: '53', step: '1', reserveReached: false, canBid: true, canCancel: false, canDecide: false, bids: [] }),
    tradeDetail: async () => { throw new Error('unexpected trade'); },
    notices: async () => ({ serverTime: '2026-12-27T10:00:00Z', notices: [], hasMore: false }),
    ack: async () => ({ ok: true }),
    stream: async () => { throw Object.assign(new Error('closed'), { status: 503 }); },
  };
}

function createFakeStreamResponse() {
  let controller;
  const body = new ReadableStream({
    start(c) { controller = c; },
  });
  const encoder = new TextEncoder();
  return {
    response: new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream; charset=utf-8' } }),
    push(text) { controller.enqueue(encoder.encode(text)); },
    pushBytes(bytes) { controller.enqueue(bytes); },
    close() { try { controller.close(); } catch {} },
  };
}

test('Y03 · SSE parser handles split multi-byte UTF-8, multiple frames per chunk, CRLF and comments', () => {
  const frames = [];
  const parser = rtUtils.createSseParser((f) => frames.push(f));
  const full = ': keepalive\r\nid: ev-1\r\nevent: market\r\ndata: {"msg":"Enchère réussie 🪙"}\r\n\r\nevent: market\nid: ev-2\ndata: {"a":1}\n\n';
  const bytes = new TextEncoder().encode(full);
  // Split intentionally right inside the multi-byte UTF-8 sequence of 'è' and '🪙'!
  for (let i = 0; i < bytes.length; i += 3) {
    parser.feed(bytes.slice(i, i + 3));
  }
  parser.flush();
  assert.equal(frames.length, 2);
  assert.equal(frames[0].id, 'ev-1');
  assert.equal(frames[0].event, 'market');
  assert.deepEqual(JSON.parse(frames[0].data), { msg: 'Enchère réussie 🪙' });
  assert.equal(frames[1].id, 'ev-2');
  assert.deepEqual(JSON.parse(frames[1].data), { a: 1 });
});

test('Y01/Y03 · Bounded deduplicator, jittered backoff, and 401/403 no-loop policy', () => {
  const dedup = new rtUtils.EventDeduplicator(3);
  assert.equal(dedup.accept('a'), true);
  assert.equal(dedup.accept('a'), false);
  assert.equal(dedup.accept('b'), true);
  assert.equal(dedup.accept('c'), true);
  assert.equal(dedup.accept('d'), true); // evicts 'a'
  assert.equal(dedup.size, 3);
  assert.equal(dedup.accept('a'), true);

  assert.equal(rtUtils.shouldReconnectAfterStatus(401), false);
  assert.equal(rtUtils.shouldReconnectAfterStatus(403), false);
  assert.equal(rtUtils.shouldReconnectAfterStatus(503), true);
  assert.equal(rtUtils.shouldReconnectAfterStatus(undefined), true);

  const d0 = rtUtils.computeReconnectDelay(0, { baseMs: 500, maxMs: 15000, random: () => 0.5 });
  const d1 = rtUtils.computeReconnectDelay(1, { baseMs: 500, maxMs: 15000, random: () => 0.5 });
  const dMax = rtUtils.computeReconnectDelay(20, { baseMs: 500, maxMs: 15000, random: () => 0.5 });
  assert.equal(d0, 500);
  assert.equal(d1, 1000);
  assert.equal(dMax, 15000);
  const dLow = rtUtils.computeReconnectDelay(1, { baseMs: 500, maxMs: 15000, random: () => 0 });
  const dHigh = rtUtils.computeReconnectDelay(1, { baseMs: 500, maxMs: 15000, random: () => 1 });
  assert.ok(dLow < d1 && dHigh > d1);
});

test('Y11 · Role-based notice formatting without username leaks and terminal refusal toast grouping', () => {
  const resolveName = (id) => (id === '101' ? 'Mark Evans' : `Modèle #${id}`);
  const won = rtUtils.formatMarketNotice(
    { id: '1', type: 'AUCTION_WON', createdAt: '2026-12-27T10:00:00Z', payload: { models: ['101'], amount: '9007199254740993' } },
    resolveName,
  );
  assert.equal(won.roleLabel, 'Acheteur');
  assert.ok(won.message.includes('Mark Evans'));
  assert.ok(won.message.includes('9\u202F007\u202F199\u202F254\u202F740\u202F993'));

  const unsoldSeller = rtUtils.formatMarketNotice(
    { id: '2', type: 'AUCTION_UNSOLD', createdAt: '2026-12-27T10:00:00Z', payload: { models: ['101'], role: 'SELLER' } },
    resolveName,
  );
  const unsoldBuyer = rtUtils.formatMarketNotice(
    { id: '3', type: 'AUCTION_UNSOLD', createdAt: '2026-12-27T10:00:00Z', payload: { models: ['101'], role: 'BUYER' } },
    resolveName,
  );
  assert.equal(unsoldSeller.roleLabel, 'Vendeur');
  assert.equal(unsoldBuyer.roleLabel, 'Enchérisseur');
  assert.notEqual(unsoldSeller.message, unsoldBuyer.message);

  // Terminal refusal grouping: 3 refusals collapse into 1 grouped toast
  let list = [];
  for (let i = 1; i <= 3; i++) {
    const t = rtUtils.formatEphemeralToast(
      { id: `rej-${i}`, type: 'toast', toastKind: 'offer_rejected', adId: String(i), serverTime: '2026-12-27T10:00:00Z' },
      1000 + i * 100,
    );
    list = rtUtils.mergeToastWithGrouping(list, t);
  }
  assert.equal(list.length, 1);
  assert.equal(list[0].count, 3);
  assert.equal(list[0].title, '3 offres refusées');
});

test('Y01 · Single SSE stream, no reconnect loop on 401/403, and A -> B -> A late response invalidation', async () => {
  setActivePinia(createPinia());
  globalThis.__rtMocks = makeDefaultMocks();
  const market = useMarketStore();
  const rt = useMarketRealtimeStore();

  let streamCalls = 0;
  const fakeA = createFakeStreamResponse();
  let resolveSlowNoticeA;
  globalThis.__rtMocks.stream = async () => {
    streamCalls++;
    if (streamCalls === 1) return fakeA.response;
    throw new ApiError('Interdit', 403, 'forbidden');
  };
  globalThis.__rtMocks.notices = () =>
    new Promise((resolve) => {
      if (market.accountId === 'user-a') {
        resolveSlowNoticeA = resolve;
      } else {
        resolve({ serverTime: '2026-12-27T10:00:00Z', notices: [], hasMore: false });
      }
    });

  market.ensureAccount('user-a');
  rt.connect('user-a');
  // Calling connect again with same account must NOT open a second stream
  rt.connect('user-a');
  await new Promise((r) => setTimeout(r, 20));
  assert.equal(streamCalls, 1);

  fakeA.push('event: connected\ndata: {"sessionId":"s1","serverTime":"2026-12-27T10:00:00Z"}\n\n');
  await new Promise((r) => setTimeout(r, 20));
  assert.equal(rt.status, 'connected');

  // Switch A -> B (403 stops reconnect loop) -> back to A; resolve A's old slow notice late!
  market.ensureAccount('user-b');
  rt.connect('user-b');
  await new Promise((r) => setTimeout(r, 30));
  assert.equal(rt.status, 'auth_stopped');
  await new Promise(resolve => setTimeout(resolve, 1500));
  assert.equal(streamCalls, 2); // NO reconnect loop on 403!

  const fresh = createFakeStreamResponse();
  globalThis.__rtMocks.stream = async () => { streamCalls++; return fresh.response; };
  globalThis.__rtMocks.notices = async () => ({ notices: [{ id: '777' }], hasMore: false });
  market.ensureAccount('user-a');
  rt.connect('user-a');
  fresh.push('event: connected\ndata: {}\n\n');
  await until(() => rt.pendingOfflineNotices[0]?.id === '777');
  const signals = (await import(marketSignalStoreUrl)).useMarketSignalStore();
  const versions = () => [signals.balanceVersion, signals.inventoryVersion, signals.lineupsVersion];
  const before = versions();
  fakeA.close();
  assert.equal(streamCalls, 3);
  resolveSlowNoticeA?.({
    serverTime: '2026-12-27T10:00:00Z',
    notices: [{ id: '999', type: 'AUCTION_WON', createdAt: '2026-12-27T09:00:00Z', payload: { models: ['101'], amount: '50' } }],
    hasMore: false,
  });
  await new Promise((r) => setTimeout(r, 20));
  assert.deepEqual(rt.pendingOfflineNotices.map(n => n.id), ['777']);
  assert.deepEqual(versions(), before);
  assert.equal(market.balance.gold, '1000');
  assert.equal(rt.activeStreamCount, 1);
  rt.disconnect();
  fresh.close();
  assert.equal(rt.activeStreamCount, 0);
  globalThis.__rtMocks.stream = async () => { streamCalls++; throw new ApiError('Unauthorized', 401); };
  rt.connect('user-a');
  await until(() => rt.status === 'auth_stopped');
  await new Promise(resolve => setTimeout(resolve, 1500));
  assert.equal(streamCalls, 4);
  rt.disconnect();
});

test('Y12/Y13 · Frozen recap subset ack, concurrent arrival preserved, ack retry only on presented IDs, cross-device sync', async () => {
  setActivePinia(createPinia());
  globalThis.__rtMocks = makeDefaultMocks();
  const market = useMarketStore();
  const rt = useMarketRealtimeStore();

  const serverNotices = [
    { id: '10', type: 'AUCTION_WON', createdAt: '2026-12-27T09:00:00Z', payload: { models: ['101'], amount: '50' } },
    { id: '11', type: 'AUCTION_SOLD', createdAt: '2026-12-27T09:05:00Z', payload: { models: ['101'], amount: '80' } },
  ];
  const ackCalls = [];
  let failNextAck = true;

  globalThis.__rtMocks.notices = async () => ({
    serverTime: '2026-12-27T10:00:00Z',
    notices: [...serverNotices],
    hasMore: false,
  });
  globalThis.__rtMocks.ack = async (ids) => {
    ackCalls.push([...ids]);
    if (failNextAck) {
      failNextAck = false;
      throw new Error('Réponse perdue sur ack');
    }
    for (const id of ids) {
      const idx = serverNotices.findIndex((n) => n.id === id);
      if (idx !== -1) serverNotices.splice(idx, 1);
    }
    return { ok: true };
  };

  const fakeStream = createFakeStreamResponse();
  globalThis.__rtMocks.stream = async () => fakeStream.response;

  market.ensureAccount('user-a');
  rt.connect('user-a');
  fakeStream.push('event: connected\ndata: {"sessionId":"s1","serverTime":"2026-12-27T10:00:00Z"}\n\n');
  await new Promise((r) => setTimeout(r, 30));

  // On Home (not inMarket): recap MUST NOT auto-open, home diode MUST be lit, ZERO ack sent!
  assert.equal(rt.recapOpen, false);
  assert.equal(market.hasHomeDiode, true);
  assert.equal(ackCalls.length, 0);

  // Enter Market -> recap opens with frozen [10, 11]
  await rt.onEnterMarket();
  assert.equal(rt.recapOpen, true);
  assert.deepEqual(rt.recapNotices.map((n) => n.id), ['10', '11']);

  // A concurrent notice #12 arrives on server while recap [10, 11] is already open!
  serverNotices.push({
    id: '12',
    type: 'AUCTION_UNSOLD',
    createdAt: '2026-12-27T10:00:01Z',
    payload: { models: ['101'], role: 'SELLER' },
  });
  fakeStream.push('id: n-12\nevent: market\ndata: {"id":"n-12","type":"notices.changed","noticeIds":["12"],"serverTime":"2026-12-27T10:00:01Z"}\n\n');
  await new Promise((r) => setTimeout(r, 30));

  // Frozen recap MUST still hold ONLY [10, 11] — NOT #12!
  assert.deepEqual(rt.recapNotices.map((n) => n.id), ['10', '11']);

  // Confirm DOM render of frozen [10, 11] -> first ack attempt fails (simulated network loss)
  rt.confirmRecapRendered(['10', '11']);
  await new Promise((r) => setTimeout(r, 20));
  assert.deepEqual(ackCalls, [['10', '11']]);
  // Notice #12 was NEVER included in the ack!

  // Retry ack (e.g., on reconnect/resync) -> retries ONLY ['10', '11'] and succeeds!
  await rt.acknowledgePresented(['10', '11']);
  assert.deepEqual(ackCalls, [['10', '11'], ['10', '11']]);
  assert.deepEqual(serverNotices.map((n) => n.id), ['12']);

  // Own ack triggers notices.changed echo -> recap MUST stay open until user explicitly dismisses it!
  fakeStream.push('id: n-own-echo\nevent: market\ndata: {"id":"n-own-echo","type":"notices.changed","serverTime":"2026-12-27T10:00:02Z"}\n\n');
  await new Promise((r) => setTimeout(r, 30));
  assert.equal(rt.recapOpen, true, 'Own ack echo must not auto-close recap while user reads it');

  // Closing recap now presents #12 (still unpresented!)
  rt.closeRecap();
  assert.equal(rt.recapOpen, true);
  assert.deepEqual(rt.recapNotices.map((n) => n.id), ['12']);

  // Simulate Device 2 acknowledging #12 -> server empties notices -> notices.changed arrives -> recap closes automatically!
  serverNotices.length = 0;
  fakeStream.push('id: n-ack-dev2\nevent: market\ndata: {"id":"n-ack-dev2","type":"notices.changed","serverTime":"2026-12-27T10:00:05Z"}\n\n');
  await new Promise((r) => setTimeout(r, 30));
  assert.equal(rt.recapOpen, false);
  assert.equal(rt.pendingOfflineNotices.length, 0);
  assert.equal(market.hasHomeDiode, false);

  rt.disconnect();
});

test('Y04/Y15 · Coalesced burst updates in place without reordering, ignores stale versions, purges on access loss', async () => {
  setActivePinia(createPinia());
  globalThis.__rtMocks = makeDefaultMocks();
  const market = useMarketStore();
  market.ensureAccount('user-a');

  const ad1 = { id: '1', version: '2', type: 'AUCTION', state: 'ACTIVE', beginAt: '2026-12-27T09:00:00Z', endAt: '2026-12-27T11:00:00Z', isMine: false, isFavorite: false, canFavorite: true, ineligibleByHistory: false, displayPrice: '100', hasWishes: false, cardCount: 1, previewCards: [], sellerActionRequired: false, participantAlertKeys: [] };
  const ad2 = { ...ad1, id: '2', version: '1', displayPrice: '200' };

  let recheckCalls = 0;
  let headCalls = 0;
  globalThis.__rtMocks.ads = async () => {
    headCalls++;
    return { serverTime: '2026-12-27T10:00:00Z', tab: 'MARKET', sort: 'TIME_ASC', items: [ad1, ad2], nextCursor: null, reconstructed: false };
  };
  globalThis.__rtMocks.recheck = async (ids) => {
    recheckCalls++;
    return {
      serverTime: '2026-12-27T10:00:02Z',
      items: [{ ...ad1, version: '5', displayPrice: '500' }],
      members: { MARKET: ids, MY_ADS: [], MY_OFFERS: [], FAVORITES: [] },
    };
  };

  await market.loadTab('MARKET');
  assert.equal(headCalls, 1);

  // Fire a burst of 20 rapid ad.updated events (including stale version 1 < 2!)
  for (let i = 0; i < 20; i++) {
    market.applyRealtimeEvent({
      id: `burst-${i}`,
      type: 'ad.updated',
      adId: '1',
      version: i === 0 ? '1' : String(i + 2),
      serverTime: '2026-12-27T10:00:01Z',
    });
  }
  await new Promise((r) => setTimeout(r, 120));

  // Coalesced to ONE recheck call and ONE head check, slots stayed in exact order [1, 2], price updated in place!
  assert.equal(recheckCalls, 1);
  assert.equal(headCalls, 2);
  assert.deepEqual(market.tabMemory.MARKET.slots.map((s) => s.id), ['1', '2']);
  assert.equal(market.tabMemory.MARKET.slots[0].ad.displayPrice, '500');

  // Isolated out-of-order event after the version 5 response.
  market.applyRealtimeEvent({ id: 'late', type: 'ad.updated', adId: '1', version: '4' });
  await until(() => headCalls === 3);
  assert.equal(recheckCalls, 1);
  assert.equal(market.tabMemory.MARKET.slots[0].ad.version, '5');
  assert.equal(market.tabMemory.MARKET.slots[0].ad.displayPrice, '500');

  // Access lost on ad 2 -> immediately replaced by neutral slot, ad 1 untouched!
  market.applyRealtimeEvent({ id: 'lost-2', type: 'ad.access_lost', adId: '2', serverTime: '2026-12-27T10:00:03Z' });
  assert.equal(market.tabMemory.MARKET.slots[1].kind, 'neutral');
  assert.equal(market.tabMemory.MARKET.slots[0].kind, 'ad');
  assert.equal(market.hasPendingRefresh, true);
});

test('Y10 · Storage helpers tolerate getItem and setItem failures', () => {
  const brokenStorage = {
    getItem() { throw new Error('Storage denied'); },
    setItem() { throw new Error('Storage denied'); },
  };
  assert.equal(loadReadAlertKeys('acct-x', brokenStorage).size, 0);
  assert.doesNotThrow(() => saveReadAlertKeys('acct-x', new Set(['ad:1:outbid:30']), brokenStorage));
});


async function until(predicate) {
  const end = Date.now() + 5000;
  while (!predicate()) {
    assert.ok(Date.now() < end, 'Expected state not reached');
    await new Promise(resolve => setTimeout(resolve, 10));
  }
}

test('Y03/A09 · Subscription gap and repeated SSE loss outside Market', async () => {
  setActivePinia(createPinia());
  const signals = (await import(marketSignalStoreUrl)).useMarketSignalStore();
  const market = useMarketStore(), rt = useMarketRealtimeStore();
  const streams = [];
  globalThis.__rtMocks = makeDefaultMocks();
  globalThis.__rtMocks.stream = async () => {
    const stream = createFakeStreamResponse();
    streams.push(stream);
    return stream.response;
  };
  market.ensureAccount('user-a');
  await market.loadBalance();
  assert.equal(market.balance.gold, '1000');
  rt.connect('user-a');
  try {
    for (let i = 1; i <= 3; i++) {
      await until(() => streams.length === i);
      const gold = String(1000 + i);
      globalThis.__rtMocks.balance = async () => ({ gold });
      streams[i - 1].push('event: connected\ndata: {}\n\n');
      await until(() => market.balance?.gold === gold);
      assert.deepEqual([signals.balanceVersion, signals.inventoryVersion, signals.lineupsVersion], [i,i,i]);
      assert.equal(rt.activeStreamCount, 1);
      streams[i - 1].close();
    }
  } finally { rt.disconnect(); }
});

test('Y13 · 101 notices in one recap, acknowledged in two batches with concurrent arrival preserved', async () => {
  setActivePinia(createPinia());
  const rt = useMarketRealtimeStore(), stream = createFakeStreamResponse();
  const ids = Array.from({length: 101}, (_, i) => String(i + 1));
  const remaining = new Set(ids), sent = [];
  globalThis.__rtMocks = makeDefaultMocks();
  globalThis.__rtMocks.stream = async () => stream.response;
  globalThis.__rtMocks.notices = async (_, recap) => ({
    notices: [...remaining].slice(0, recap ? remaining.size : 100).map(id => ({id})),
    hasMore: !recap && remaining.size > 100,
  });
  globalThis.__rtMocks.ack = async batch => {
    sent.push([...batch]);
    batch.forEach(id => remaining.delete(id));
  };
  useMarketStore().ensureAccount('user-a');
  rt.connect('user-a');
  try {
    stream.push('event: connected\ndata: {}\n\n');
    await until(() => rt.pendingOfflineNotices.length === 100);
    await rt.onEnterMarket();
    assert.deepEqual(sent, []);
    assert.deepEqual(rt.recapNotices.map(n => n.id), ids);
    // Concurrent 102nd notice arrives while the 101-notice recap is open (not part of frozen subset)
    remaining.add('102');
    stream.push('event: market\ndata: {"id":"nc-102","type":"notices.changed","serverTime":"2026-12-28T00:00:00Z"}\n\n');
    await until(() => rt.pendingOfflineNotices.some(n => n.id === '102'));
    assert.deepEqual(rt.recapNotices.map(n => n.id), ids);
    rt.confirmRecapRendered(ids);
    await until(() => remaining.size === 1 && remaining.has('102'));
    assert.deepEqual(sent.map(b => b.length), [100, 1]);
    assert.deepEqual(sent.flat(), ids);
    assert.equal(rt.pendingOfflineNotices.map(n => n.id).join(','), '102');
    // Closing the first recap presents the concurrent 102nd notice separately
    rt.closeRecap();
    assert.deepEqual(rt.recapNotices.map(n => n.id), ['102']);
    rt.confirmRecapRendered(['102']);
    await until(() => remaining.size === 0);
    assert.deepEqual(sent.map(b => b.length), [100, 1, 1]);
  } finally { rt.disconnect(); stream.close(); }
});

test('A09b · Signal inventaire des éditeurs après reconnexion SSE dans le marché', async () => {
  setActivePinia(createPinia());
  const market = useMarketStore(), rt = useMarketRealtimeStore();
  const external = (await import(marketSignalStoreUrl)).useMarketSignalStore();
  const streams = [];
  let balanceReads = 0;
  globalThis.__rtMocks = makeDefaultMocks();
  const read = globalThis.__rtMocks.balance;
  globalThis.__rtMocks.balance = async () => { balanceReads++; return read(); };
  globalThis.__rtMocks.stream = async () => {
    const s = createFakeStreamResponse();
    streams.push(s);
    return s.response;
  };
  market.ensureAccount('user-a');
  rt.connect('user-a');
  try {
    await until(() => streams.length === 1);
    streams[0].push('event: connected\ndata: {}\n\n');
    await until(() => rt.status === 'connected' && balanceReads > 0);
    await rt.onEnterMarket();
    assert.equal(rt.inMarket, true);
    const before = [market.inventoryVersion, external.inventoryVersion, balanceReads];
    streams[0].close();
    await until(() => streams.length === 2);
    streams[1].push('event: connected\ndata: {}\n\n');
    await until(() => rt.status === 'connected' && balanceReads > before[2]);
    console.log('A09b [market.inventoryVersion, signals.inventoryVersion, lectures solde]',
      before, [market.inventoryVersion, external.inventoryVersion, balanceReads]);
    await until(() => market.inventoryVersion > before[0]);
    assert.deepEqual([market.inventoryVersion, external.inventoryVersion, balanceReads], before.map(n => n + 1));
    assert.equal(rt.activeStreamCount, 1);
  } finally { rt.onLeaveMarket(); rt.disconnect(); streams.forEach(s => s.close()); }
});

test('Z11 · retry only the failed second batch and stop on account change', async () => {
  setActivePinia(createPinia());
  const rt = useMarketRealtimeStore(), stream = createFakeStreamResponse();
  const ids = Array.from({ length: 101 }, (_, i) => String(i + 1));
  const sent = [];
  globalThis.__rtMocks = makeDefaultMocks();
  globalThis.__rtMocks.stream = async () => stream.response;
  globalThis.__rtMocks.ack = async batch => {
    sent.push([...batch]);
    if (sent.length === 2) throw new Error('Second ACK lost');
  };
  useMarketStore().ensureAccount('user-a');
  rt.connect('user-a');
  try {
    await rt.acknowledgePresented(ids);
    await until(() => sent.length === 3);
    assert.deepEqual(sent, [ids.slice(0, 100), ['101'], ['101']]);
    globalThis.__rtMocks.ack = async batch => {
      sent.push([...batch]);
      rt.disconnect();
      useMarketStore().ensureAccount('user-b');
      rt.connect('user-b');
    };
    const next = ids.map(id => String(Number(id) + 101));
    await rt.acknowledgePresented(next);
    assert.deepEqual(sent.slice(3), [next.slice(0, 100)]);
  } finally { rt.disconnect(); stream.close(); }
});
