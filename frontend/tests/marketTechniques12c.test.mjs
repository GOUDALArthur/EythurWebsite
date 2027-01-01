import test from 'node:test';
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { dirname, resolve } from 'node:path';

const here = dirname(fileURLToPath(import.meta.url));
const inazumaRoot = resolve(here, '../src/modules/inazuma-tcg');
const marketUtilsUrl = pathToFileURL(resolve(inazumaRoot, 'utils/market.ts')).href;
const rtUtilsUrl = pathToFileURL(resolve(inazumaRoot, 'utils/marketRealtime.ts')).href;

const hooks = registerHooks({
  resolve(specifier, context, next) {
    if (specifier === './market' && context.parentURL === rtUtilsUrl) {
      return { url: marketUtilsUrl, shortCircuit: true };
    }
    return next(specifier, context);
  },
});

const { buildMarketAdsQuery, defaultMarketFilters, hasActivePublicFilters } = await import(marketUtilsUrl);
const { formatMarketNotice, summarizeNoticeItems } = await import(rtUtilsUrl);

test('12C family and technique query parameters are emitted on MARKET only', () => {
  const filters = {
    ...defaultMarketFilters(),
    family: 'TECHNIQUE',
    techniqueCardId: '71',
    techniqueId: '9',
    techniqueTypeIds: ['1', '2'],
  };
  assert.equal(hasActivePublicFilters(filters), true);

  const marketQs = new URLSearchParams(
    buildMarketAdsQuery({ tab: 'MARKET', sort: 'LOT_DESC', filters }),
  );
  assert.equal(marketQs.get('family'), 'TECHNIQUE');
  assert.equal(marketQs.get('techniqueCardId'), '71');
  assert.equal(marketQs.get('techniqueId'), '9');
  assert.equal(marketQs.get('techniqueTypeIds'), '1,2');

  for (const tab of ['MY_ADS', 'MY_OFFERS', 'FAVORITES']) {
    const qs = new URLSearchParams(
      buildMarketAdsQuery({ tab, sort: 'TIME_ASC', filters }),
    );
    assert.equal(qs.get('family'), null);
    assert.equal(qs.get('techniqueCardId'), null);
    assert.equal(qs.get('techniqueId'), null);
    assert.equal(qs.get('techniqueTypeIds'), null);
  }
});

test('12C versioned v2 notices format technique auctions, pure technique trades, and mixed lots while preserving v1 player notices', () => {
  const resolvePlayer = (id) => ({ '101': 'Mark Evans', '102': 'Axel Blaze' }[id] ?? `Joueur #${id}`);
  const resolveTech = (id) => ({ '71': 'Main Celeste', '72': 'Main Celeste (Alt)' }[id] ?? `Technique #${id}`);

  // Legacy v1 notice (no payloadVersion) still read as players
  const v1 = formatMarketNotice(
    {
      id: '1',
      type: 'TRADE_COMPLETED',
      createdAt: '2026-12-25T18:00:00Z',
      payload: { models: ['101', '101'], given: ['102'] },
    },
    resolvePlayer,
    resolveTech,
  );
  assert.equal(v1.title, 'Échange réalisé');
  assert.match(v1.message, /Mark Evans ×2/);
  assert.match(v1.message, /Axel Blaze/);

  // v2 technique auction won
  const v2Auction = formatMarketNotice(
    {
      id: '2',
      type: 'AUCTION_WON',
      createdAt: '2026-12-25T18:05:00Z',
      payload: {
        payloadVersion: 2,
        items: [{ family: 'TECHNIQUE', techniqueCardId: '71', quantity: '1' }],
        models: [],
        amount: '150',
      },
    },
    resolvePlayer,
    resolveTech,
  );
  assert.equal(v2Auction.title, 'Enchère remportée');
  assert.match(v2Auction.message, /Main Celeste/);
  assert.match(v2Auction.message, /150 golds/);

  // v2 mixed trade completed with distinct family keys (id 71 player vs id 71 technique)
  const v2Mixed = formatMarketNotice(
    {
      id: '3',
      type: 'TRADE_COMPLETED',
      createdAt: '2026-12-25T18:10:00Z',
      payload: {
        payloadVersion: 2,
        items: [
          { family: 'PLAYER', modelId: '101', quantity: '1' },
          { family: 'TECHNIQUE', techniqueCardId: '71', quantity: '3' },
        ],
        givenItems: [
          { family: 'TECHNIQUE', techniqueCardId: '72', quantity: '2' },
        ],
        models: ['101'],
      },
    },
    resolvePlayer,
    resolveTech,
  );
  assert.equal(v2Mixed.title, 'Échange réalisé');
  assert.match(v2Mixed.message, /Mark Evans, Main Celeste ×3/);
  assert.match(v2Mixed.message, /Main Celeste \(Alt\) ×2/);

  // Polymorphic key separation: PLAYER:8 and TECHNIQUE:8 never collide
  const poly = summarizeNoticeItems(
    [
      { family: 'PLAYER', modelId: '8', quantity: '1' },
      { family: 'TECHNIQUE', techniqueCardId: '8', quantity: '4' },
    ],
    (id) => `P${id}`,
    (id) => `T${id}`,
  );
  assert.equal(poly, 'P8, T8 ×4');
});

test.after(() => hooks.deregister());
