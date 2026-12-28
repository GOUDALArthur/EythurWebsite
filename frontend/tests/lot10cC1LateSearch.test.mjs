// Lot 10C · C1 · Client marketStore · Non-aborted late search/filter response ignored after rapid search change.
import { createPinia, setActivePinia } from 'pinia';
import test from 'node:test';
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';

const root = new URL('../src/modules/inazuma-tcg/', import.meta.url).pathname.replace(/^\/(.:)/, '$1');
const storeUrl = pathToFileURL(resolve(root, 'stores/marketStore.ts')).href;
const asModule = (code) => 'data:text/javascript;charset=utf-8,' + encodeURIComponent(code);

const replacements = new Map([
  ['@/lib/api/api', asModule('export class ApiError extends Error { constructor(m, s, c) { super(m); this.status = s; this.code = c; } }')],
  ['./cardRarityStore', asModule('export const useCardRarityStore = () => ({ getCardRarity: () => null })')],
  ['../utils/market', pathToFileURL(resolve(root, 'utils/market.ts')).href],
  ['../services/marketService', asModule(`
    export const fetchMarketBalance = async () => ({ serverTime: '2026-12-25T17:30:00Z', gold: '5000', lockedGold: '0', availableGold: '5000' });
    export const fetchMarketAlerts = async () => ({ serverTime: '2026-12-25T17:30:00Z', sellerAdIds: [], participantEvents: [], hasPendingNotices: false });
    export const fetchMarketCatalog = async () => ({ models: [], expansions: [], ownedModelIds: [] });
    export const fetchMarketAds = async (params) => globalThis.__c1FetchAds(params);
    export const recheckMarketAds = async () => ({ serverTime: '2026-12-25T17:30:00Z', items: [], members: { MARKET: [], MY_ADS: [], MY_OFFERS: [], FAVORITES: [] } });
    export const fetchAuctionDetail = async () => { throw new Error('unused'); };
    export const fetchTradeDetail = async () => { throw new Error('unused'); };
    export const issueMarketOperation = async () => ({ operationId: '00000000-0000-0000-0000-000000000001', serverTime: '2026-12-25T17:30:00Z' });
    export const setMarketFavorite = async () => ({ ok: true });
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

const makeAd = (id, type) => ({
  id: String(id),
  type,
  version: '1',
  state: 'ACTIVE',
  beginAt: '2026-12-25T17:30:00Z',
  endAt: '2026-12-25T18:30:00Z',
  decisionAt: null,
  displayPrice: type === 'AUCTION' ? '150' : null,
  cardCount: 1,
  previewCards: [],
  hasWishes: false,
  wishes: [],
  isMine: false,
  isFavorite: false,
  canFavorite: true,
  ineligibleByHistory: false,
  sellerActionRequired: false,
  participantAlertKeys: [],
});

test('C1 · Une réponse de recherche/filtre tardive non avortée est ignorée après changement de critères', async () => {
  setActivePinia(createPinia());
  const store = useMarketStore();
  store.ensureAccount('acct-c1');

  const slowFirst = Promise.withResolvers();
  let calls = 0;
  globalThis.__c1FetchAds = async (params) => {
    calls++;
    if (calls === 1) {
      assert.equal(params.filters?.modelId, '104');
      return slowFirst.promise;
    }
    assert.equal(params.filters?.modelId, '101');
    return {
      serverTime: '2026-12-25T17:30:01Z',
      items: [makeAd(201, 'AUCTION'), makeAd(202, 'AUCTION')],
      nextCursor: null,
    };
  };

  // Start slow search #1 (model 104), then immediately switch to fast search #2 (model 101)
  const p1 = store.updateFilters({ modelId: '104' });
  const p2 = store.updateFilters({ modelId: '101' });
  await p2;

  assert.deepEqual(
    store.tabMemory.MARKET.slots.map((s) => s.id),
    ['201', '202'],
    'Second search results should be active immediately',
  );

  // Now resolve the stale first response WITHOUT aborting it
  slowFirst.resolve({
    serverTime: '2026-12-25T17:30:00Z',
    items: [makeAd(999, 'TRADE')],
    nextCursor: 'stale-cursor',
  });
  await p1;

  assert.deepEqual(
    store.tabMemory.MARKET.slots.map((s) => s.id),
    ['201', '202'],
    'Late non-aborted response from previous search must NEVER overwrite newer results',
  );
  assert.equal(store.tabMemory.MARKET.nextCursor, null);
  assert.equal(store.filters.modelId, '101');
});
