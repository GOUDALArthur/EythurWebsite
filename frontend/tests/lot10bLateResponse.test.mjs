// Lot 10B · B4 · Preuve client déterministe (Pinia marketStore) : une réponse tardive NON avortée
// de l'ancienne session A qui résout après bascule vers B est ignorée par le garde de session
// (zéro contamination de openDetail, balance, alerts, slots ni des préférences locales).
import { createPinia, setActivePinia } from 'pinia';
import test from 'node:test';
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';

const makeStorage = () => {
  const m = new Map();
  return {
    getItem: (k) => (m.has(k) ? m.get(k) : null),
    setItem: (k, v) => m.set(k, String(v)),
    removeItem: (k) => m.delete(k),
    clear: () => m.clear(),
    key: (i) => Array.from(m.keys())[i] ?? null,
    get length() { return m.size; },
  };
};
if (!globalThis.localStorage) globalThis.localStorage = makeStorage();
if (!globalThis.sessionStorage) globalThis.sessionStorage = makeStorage();

const root = new URL('../src/modules/inazuma-tcg/', import.meta.url).pathname.replace(/^\/(.:)/, '$1');
const storeUrl = pathToFileURL(resolve(root, 'stores/marketStore.ts')).href;
const asModule = (code) => 'data:text/javascript;charset=utf-8,' + encodeURIComponent(code);

const replacements = new Map([
  ['@/lib/api/api', asModule('export class ApiError extends Error { constructor(m, s, c) { super(m); this.status = s; this.code = c; } }')],
  ['./cardRarityStore', asModule('export const useCardRarityStore = () => ({ getCardRarity: () => ({ level: 5 }) })')],
  ['../utils/market', pathToFileURL(resolve(root, 'utils/market.ts')).href],
  ['../services/marketService', asModule(`
    const h = () => globalThis.__lot10bServiceMock;
    export const fetchAuctionDetail = (...a) => h().fetchAuctionDetail(...a);
    export const fetchTradeDetail = (...a) => h().fetchTradeDetail(...a);
    export const fetchMarketAds = (...a) => h().fetchMarketAds(...a);
    export const recheckMarketAds = (...a) => h().recheckMarketAds(...a);
    export const fetchMarketAlerts = (...a) => h().fetchMarketAlerts(...a);
    export const fetchMarketBalance = (...a) => h().fetchMarketBalance(...a);
    export const fetchMarketCatalog = (...a) => h().fetchMarketCatalog(...a);
    export const issueMarketOperation = (...a) => h().issueMarketOperation(...a);
    export const setMarketFavorite = (...a) => h().setMarketFavorite(...a);
  `)],
]);

const hooks = registerHooks({
  resolve(specifier, context, next) {
    if (context.parentURL === storeUrl && replacements.has(specifier)) {
      return { url: replacements.get(specifier), shortCircuit: true };
    }
    return next(specifier, context);
  },
});
const { useMarketStore } = await import(storeUrl);
hooks.deregister();

test('B4 · Client marketStore · Réponse tardive non avortée sur bascule A -> B -> A sans vider les préférences', async () => {
  globalThis.localStorage.clear();
  globalThis.sessionStorage.clear();
  setActivePinia(createPinia());
  const store = useMarketStore();

  const dDetailA = Promise.withResolvers();
  const dBalanceA = Promise.withResolvers();
  const dAdsA = Promise.withResolvers();
  const dAlertsA = Promise.withResolvers();
  let currentMockAccount = 'A';

  globalThis.__lot10bServiceMock = {
    fetchAuctionDetail: () => {
      if (currentMockAccount === 'A') return dDetailA.promise;
      return Promise.resolve({
        id: '1', version: '1', state: 'ACTIVE', serverTime: '2026-12-25T17:30:00Z',
        beginAt: '2026-12-25T17:30:00Z', endAt: '2026-12-25T18:30:00Z',
        card: { modelId: '101', matchesPlayed: '2', isFoil: true, isPrismatic: false, isFullArt: true, isUpgraded: true, isMaxed: false, techniques: [] },
        favoriteCount: '0', isFavorite: false, isMine: false, isLeading: false,
        startingPrice: '50', currentPrice: null, minimum: '50', step: '1',
        reserveReached: false, canBid: true, canCancel: false, canDecide: false, bids: [],
      });
    },
    fetchTradeDetail: () => Promise.resolve(null),
    fetchMarketAds: () => {
      if (currentMockAccount === 'A') return dAdsA.promise;
      return Promise.resolve({
        serverTime: '2026-12-25T17:30:00Z',
        items: [{ id: '2', version: '1', type: 'TRADE', state: 'ACTIVE', isMine: true, isFavorite: false, canFavorite: false, ineligibleByHistory: false, hasWishes: false, cardCount: 1, previewCards: [], wishes: [], sellerActionRequired: false, participantAlertKeys: [] }],
        nextCursor: null,
      });
    },
    recheckMarketAds: () => Promise.resolve({ serverTime: '2026-12-25T17:30:00Z', items: [] }),
    fetchMarketAlerts: () => {
      if (currentMockAccount === 'A') return dAlertsA.promise;
      return Promise.resolve({ serverTime: '2026-12-25T17:30:00Z', sellerAdIds: [], participantEvents: [], hasPendingNotices: false });
    },
    fetchMarketBalance: () => {
      if (currentMockAccount === 'A') return dBalanceA.promise;
      return Promise.resolve({ gold: '10000', lockedGold: '0', availableGold: '10000', serverTime: '2026-12-25T17:30:00Z' });
    },
    fetchMarketCatalog: () => Promise.resolve({ models: [], expansions: [], ownedModelIds: [] }),
    issueMarketOperation: () => Promise.resolve({ operationId: 'op-1' }),
    setMarketFavorite: () => Promise.resolve({ ok: true }),
  };

  // 1. Account A sets A-specific filter (AUCTION) and launches in-flight requests
  store.ensureAccount('acct-A');
  store.updateFilters({ type: 'AUCTION' });
  const pDetailA = store.openAdDetail('1', 'AUCTION');
  const pBalA = store.loadBalance();
  const pAdsA = store.loadTab();
  const pAlertsA = store.loadAlerts();

  // 2. Switch to Account B BEFORE A's promises resolve (WITHOUT clearing localStorage/sessionStorage!)
  currentMockAccount = 'B';
  store.ensureAccount('acct-B');
  assert.equal(store.filters.type, null, 'B must NOT inherit A filter');
  store.updateFilters({ type: 'TRADE' });
  await store.loadBalance();
  await store.loadTab();
  await store.loadAlerts();
  assert.equal(store.balance?.gold, '10000');
  assert.equal(store.openDetail, null);

  // 3. NOW resolve ALL late promises from old session A (simulating non-aborted late HTTP responses with A's confidential reservePrice=200!)
  dDetailA.resolve({
    id: '1', version: '1', state: 'ACTIVE', serverTime: '2026-12-25T17:30:00Z',
    beginAt: '2026-12-25T17:30:00Z', endAt: '2026-12-25T18:30:00Z',
    card: { modelId: '101', matchesPlayed: '2', isFoil: true, isPrismatic: false, isFullArt: true, isUpgraded: true, isMaxed: false, techniques: [] },
    favoriteCount: '0', isFavorite: false, isMine: true, isLeading: false,
    startingPrice: '50', currentPrice: null, minimum: '50', step: '1',
    reserveReached: false, canBid: false, canCancel: true, canDecide: false,
    reservePrice: '200', autoReject: false, bids: [],
  });
  dBalanceA.resolve({ gold: '5000', lockedGold: '0', availableGold: '5000', serverTime: '2026-12-25T17:30:00Z' });
  dAdsA.resolve({
    serverTime: '2026-12-25T17:30:00Z',
    items: [{ id: '999', version: '1', type: 'AUCTION', state: 'ACTIVE', isMine: true, isFavorite: false, canFavorite: false, ineligibleByHistory: false, hasWishes: false, cardCount: 1, previewCards: [], wishes: [], sellerActionRequired: true, participantAlertKeys: [] }],
    nextCursor: null,
  });
  dAlertsA.resolve({ serverTime: '2026-12-25T17:30:00Z', sellerAdIds: ['999'], participantEvents: [], hasPendingNotices: true });

  await Promise.allSettled([pDetailA, pBalA, pAdsA, pAlertsA]);

  // 4. PROVE ZERO CONTAMINATION OF SESSION B!
  assert.equal(store.accountId, 'acct-B');
  assert.equal(store.balance?.gold, '10000', 'Late A balance must NOT overwrite B balance');
  assert.equal(store.openDetail, null, 'Late A seller detail (with reservePrice=200) must NOT contaminate B openDetail');
  assert.deepEqual(store.tabMemory.MARKET.slots.map((s) => s.id), ['2'], 'Late A ads list must NOT overwrite B grid');
  assert.deepEqual(store.alerts.sellerAdIds, [], 'Late A alerts must NOT light B seller diode');
  assert.equal(store.alerts.hasPendingNotices, false, 'Late A pending notice flag must NOT leak into B');

  // 5. Switch BACK B -> A without clearing storage: A's filter (AUCTION) is restored intact!
  store.ensureAccount('acct-A');
  assert.equal(store.filters.type, 'AUCTION', 'A session filter must be restored intact after A->B->A');
});
