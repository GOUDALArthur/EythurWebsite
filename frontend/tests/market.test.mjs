import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildMarketAdsQuery,
  computeCountdown,
  createClockSync,
  defaultMarketFilters,
  extractAuctionDetailAlertKeys,
  extractTradeDetailAlertKeys,
  formatExactAmount,
  formatMarketBalance,
  getSyncedServerNow,
  loadReadAlertKeys,
  loadSessionPrefs,
  saveReadAlertKeys,
  saveSessionPrefs,
  sortMarketCards,
  validatePriceBounds,
} from '../src/modules/inazuma-tcg/utils/market.ts';

function memoryStorage() {
  const map = new Map();
  return {
    getItem: (k) => (map.has(k) ? map.get(k) : null),
    setItem: (k, v) => map.set(k, String(v)),
    removeItem: (k) => map.delete(k),
    clear: () => map.clear(),
    key: (i) => Array.from(map.keys())[i] ?? null,
    get length() {
      return map.size;
    },
  };
}

test('balance hides zero locked gold', () => {
  assert.equal(formatMarketBalance('70000', '0'), '70\u202F000');
  assert.equal(formatMarketBalance('0', '0'), '0');
});

test('exact bigint balance and price bounds never round via Number', () => {
  assert.equal(formatExactAmount('9007199254740993'), '9\u202F007\u202F199\u202F254\u202F740\u202F993');
  assert.equal(
    formatMarketBalance('70000', '30000'),
    '70\u202F000 (30\u202F000)',
  );
  assert.equal(
    formatMarketBalance('9007199254740999', '9007199254740993'),
    '9\u202F007\u202F199\u202F254\u202F740\u202F999 (9\u202F007\u202F199\u202F254\u202F740\u202F993)',
  );
  assert.equal(validatePriceBounds('9007199254740993', '9007199254740999'), null);
  assert.notEqual(validatePriceBounds('9007199254740999', '9007199254740993'), null);
  assert.notEqual(validatePriceBounds('0', '100'), null);
  assert.notEqual(validatePriceBounds('-5', '100'), null);
  assert.notEqual(validatePriceBounds('12.5', '100'), null);
});

test('sortMarketCards orders by rarity DESC, Full Art, Foil, Prismatic, modelId ASC with missing rarity last', () => {
  const ranks = new Map([
    ['101', 5],
    ['102', 4],
    ['104', null],
  ]);
  const cards = [
    { modelId: '104', isFullArt: true, isFoil: true, isPrismatic: true, tag: 'no-rarity' },
    { modelId: '101', isFullArt: false, isFoil: false, isPrismatic: true, tag: 'r5-prism' },
    { modelId: '101', isFullArt: false, isFoil: true, isPrismatic: false, tag: 'r5-foil' },
    { modelId: '101', isFullArt: true, isFoil: false, isPrismatic: false, tag: 'r5-fullart' },
    { modelId: '102', isFullArt: true, isFoil: true, isPrismatic: true, tag: 'r4-all' },
  ];
  const sorted = sortMarketCards(cards, ranks);
  assert.deepEqual(
    sorted.map((c) => c.tag),
    ['r5-fullart', 'r5-foil', 'r5-prism', 'r4-all', 'no-rarity'],
  );
});

test('buildMarketAdsQuery transmits public filters only on MARKET and strips prices on TRADE', () => {
  const filters = {
    ...defaultMarketFilters(),
    type: 'AUCTION',
    minPrice: '100',
    maxPrice: '500',
    modelId: '101',
    isFoil: true,
    ownership: 'MISSING',
  };
  const publicQs = new URLSearchParams(
    buildMarketAdsQuery({ tab: 'MARKET', sort: 'PRICE_DESC', filters }),
  );
  assert.equal(publicQs.get('type'), 'AUCTION');
  assert.equal(publicQs.get('minPrice'), '100');
  assert.equal(publicQs.get('maxPrice'), '500');
  assert.equal(publicQs.get('modelId'), '101');
  assert.equal(publicQs.get('isFoil'), 'true');
  assert.equal(publicQs.get('ownership'), 'MISSING');

  const tradeQs = new URLSearchParams(
    buildMarketAdsQuery({ tab: 'MARKET', sort: 'TIME_ASC', filters: { ...filters, type: 'TRADE' } }),
  );
  assert.equal(tradeQs.get('type'), 'TRADE');
  assert.equal(tradeQs.get('minPrice'), null);
  assert.equal(tradeQs.get('maxPrice'), null);

  for (const tab of ['MY_ADS', 'MY_OFFERS', 'FAVORITES']) {
    const qs = new URLSearchParams(buildMarketAdsQuery({ tab, sort: 'LOT_DESC', filters }));
    assert.equal(qs.get('tab'), tab);
    assert.equal(qs.get('sort'), 'LOT_DESC');
    assert.equal(qs.get('type'), null);
    assert.equal(qs.get('minPrice'), null);
    assert.equal(qs.get('modelId'), null);
    assert.equal(qs.get('isFoil'), null);
    assert.equal(qs.get('ownership'), null);
  }
});

test('monotone clock sync and countdown transitions across scheduled, active, and decision', () => {
  const sync = createClockSync('2026-12-25T17:30:00Z', 1000);
  const t0 = getSyncedServerNow(sync, 1000);
  const tPlus70 = getSyncedServerNow(sync, 71000);
  assert.equal(tPlus70 - t0, 70000);

  const scheduled = {
    state: 'SCHEDULED',
    beginAt: '2026-12-25T17:31:00Z',
    endAt: '2026-12-25T18:01:00Z',
  };
  const beforeOpen = computeCountdown(scheduled, t0);
  assert.equal(beforeOpen.phase, 'SCHEDULED');
  assert.equal(beforeOpen.boundaryCrossed, false);
  assert.equal(beforeOpen.prefix, 'Ouvre dans');

  const afterOpen = computeCountdown(scheduled, tPlus70);
  assert.equal(afterOpen.phase, 'ACTIVE');
  assert.equal(afterOpen.boundaryCrossed, true);
  assert.equal(afterOpen.prefix, 'Fin dans');

  const decision = {
    state: 'AWAITING_DECISION',
    beginAt: '2026-12-25T17:00:00Z',
    endAt: '2026-12-25T17:30:00Z',
    decisionAt: '2026-12-25T18:00:00Z',
  };
  const inDecision = computeCountdown(decision, t0);
  assert.equal(inDecision.phase, 'AWAITING_DECISION');
  assert.equal(inDecision.prefix, 'Décision');
  assert.equal(inDecision.boundaryCrossed, false);
});

test('alert key extraction distinguishes new outbids and offer transitions without relying on ad version', () => {
  const auctionBase = {
    id: '42',
    version: '4',
    state: 'ACTIVE',
    serverTime: '2026-12-25T17:30:00Z',
    beginAt: '2026-12-25T17:00:00Z',
    endAt: '2026-12-25T18:00:00Z',
    card: { modelId: '101', matchesPlayed: '0', isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false, techniques: [] },
    favoriteCount: '1',
    isFavorite: false,
    isMine: false,
    isLeading: false,
    startingPrice: '50',
    currentPrice: '90',
    minimum: '95',
    step: '5',
    reserveReached: false,
    canBid: true,
    canCancel: false,
    canDecide: false,
    bids: [
      { amount: '90', createdAt: '2026-12-25T17:25:00Z', isMine: false },
      { amount: '80', createdAt: '2026-12-25T17:20:00Z', isMine: true },
      { amount: '60', createdAt: '2026-12-25T17:10:00Z', isMine: true },
    ],
  };
  assert.deepEqual(extractAuctionDetailAlertKeys(auctionBase), ['ad:42:outbid:80']);
  assert.deepEqual(extractAuctionDetailAlertKeys({ ...auctionBase, isMine: true }), []);

  const tradeBase = {
    id: '9',
    version: '5',
    state: 'AWAITING_DECISION',
    serverTime: '2026-12-25T17:30:00Z',
    beginAt: '2026-12-25T17:00:00Z',
    endAt: '2026-12-25T17:30:00Z',
    decisionAt: '2026-12-25T18:00:00Z',
    isMine: false,
    isParticipating: true,
    favoriteCount: '2',
    isFavorite: true,
    canOffer: false,
    canCancel: false,
    canEditWishes: false,
    cards: [],
    wishes: [],
    offers: [
      { id: '15', version: '2', state: 'VALIDATED', createdAt: '', updatedAt: '', isMine: true, canEdit: false, canWithdraw: true, canValidate: false, canAccept: false, canReject: false, cards: [] },
      { id: '14', version: '2', state: 'REJECTED', createdAt: '', updatedAt: '', isMine: true, canEdit: false, canWithdraw: false, canValidate: false, canAccept: false, canReject: false, cards: [] },
      { id: '16', version: '1', state: 'VALIDATED', createdAt: '', updatedAt: '', isMine: false, canEdit: false, canWithdraw: false, canValidate: false, canAccept: false, canReject: false, cards: [] },
    ],
  };
  assert.deepEqual(extractTradeDetailAlertKeys(tradeBase), [
    'ad:9:offer:15:VALIDATED',
    'ad:9:offer:14:REJECTED',
    'ad:9:decision',
  ]);
  // Bumping version due to card evolution produces the exact same keys
  assert.deepEqual(extractTradeDetailAlertKeys({ ...tradeBase, version: '99' }), [
    'ad:9:offer:15:VALIDATED',
    'ad:9:offer:14:REJECTED',
    'ad:9:decision',
  ]);
});

test('sessionStorage prefs and localStorage read markers are strictly isolated per account', () => {
  const sess = memoryStorage();
  const local = memoryStorage();

  saveSessionPrefs(
    'acct-A',
    {
      filters: { ...defaultMarketFilters(), modelId: '101', isFoil: true },
      sorts: { MARKET: 'PRICE_DESC', MY_ADS: 'LOT_ASC', MY_OFFERS: 'TIME_DESC', FAVORITES: 'TIME_ASC' },
    },
    sess,
  );
  saveReadAlertKeys('acct-A', new Set(['ad:3:outbid:60']), local);

  // Account B sees completely clean defaults!
  assert.equal(loadSessionPrefs('acct-B', sess).filters.modelId, null);
  assert.equal(loadSessionPrefs('acct-B', sess).sorts.MARKET, 'TIME_ASC');
  assert.equal(loadReadAlertKeys('acct-B', local).size, 0);

  // Account A restores its own prefs and read markers
  assert.equal(loadSessionPrefs('acct-A', sess).filters.modelId, '101');
  assert.equal(loadSessionPrefs('acct-A', sess).sorts.MY_ADS, 'LOT_ASC');
  assert.ok(loadReadAlertKeys('acct-A', local).has('ad:3:outbid:60'));

  // New browser session (empty sessionStorage) drops filters/sorts while preserving localStorage reads
  const freshSess = memoryStorage();
  assert.equal(loadSessionPrefs('acct-A', freshSess).filters.modelId, null);
  assert.ok(loadReadAlertKeys('acct-A', local).has('ad:3:outbid:60'));
});
