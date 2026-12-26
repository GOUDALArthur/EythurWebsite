// Copie adaptée du diagnostic 06 après correction du branchement R2 dans Market.vue.
// L'original diagnostic-06.mjs reste intact. Différence unique : R2 vérifie le nouveau
// branchement de handleManualRefresh (appel à publishRef.value?.refresh() sans forceFullRefresh
// sur la grille masquée quand publishing.value est vrai).
import test from 'node:test';
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

process.env.TZ = 'Europe/Paris';
const url = (file) => pathToFileURL(resolve('frontend/src/modules/inazuma-tcg', file)).href;
const storeUrl = url('stores/marketStore.ts');
const commandUrl = url('utils/marketMutation.ts');
const moduleText = (code) => 'data:text/javascript;charset=utf-8,' + encodeURIComponent(code);
const replacements = new Map([
  [
    'vue',
    moduleText(`
    export const ref = value => ({value}), shallowRef = ref
    export const computed = f => ({get value(){return f()}})
    export const onBeforeUnmount = fn => {globalThis.destroy = fn}
  `),
  ],
  ['pinia', moduleText('export const defineStore = (id, factory) => factory')],
  ['@/lib/api/api', moduleText('export class ApiError extends Error {}')],
  ['./cardRarityStore', moduleText('export const useCardRarityStore = () => ({})')],
  ['../utils/market', url('utils/market.ts')],
  ['../stores/marketStore', moduleText('export const useMarketStore = () => globalThis.actor')],
  [
    '../services/marketService',
    moduleText(`
    export const fetchMarketBalance = async () => ({})
    export const fetchMarketCatalog = async () => ({models:[]})
    export const fetchMarketAlerts = async () => ({participantEvents:[],sellerAdIds:[],hasPendingNotices:false})
    export const fetchMarketAds = async params => globalThis.page(params)
    export const recheckMarketAds = async ids => globalThis.check(ids)
    export const issueMarketOperation = async () => ({
      serverTime:new Date().toISOString(), validMinutes:60, operationId:'00000000-0000-8000-8000-000000000001'
    })
    export const submitMarket = async (path, body) => globalThis.submit(path, body)
    export const fetchAuctionDetail = () => {throw Error('lecture imprévue')}
    export const fetchTradeDetail = fetchAuctionDetail, setMarketFavorite = fetchAuctionDetail
  `),
  ],
]);
const hooks = registerHooks({
  resolve(name, context, next) {
    if ([storeUrl, commandUrl].includes(context.parentURL) && replacements.has(name))
      return { url: replacements.get(name), shortCircuit: true };
    return next(name, context);
  },
});
const { useMarketStore } = await import(storeUrl);
const { useMarketMutation } = await import(commandUrl);
hooks.deregister();
const { localMinute, maximum } = await import(url('utils/publication.ts'));
const ad = (id) => ({ id, version: '1', state: 'ACTIVE', type: 'AUCTION', isMine: true });
function init() {
  const s = useMarketStore();
  s.accountId.value = 'synthetic';
  globalThis.check = (ids) => ({
    items: ids.map(ad),
    members: { MARKET: ids, MY_ADS: ids, MY_OFFERS: [], FAVORITES: [] },
  });
  return s;
}

test('R1 · Après publication, la grille publique vide peut découvrir le nouvel élément', async () => {
  const s = init();
  let live = false;
  const read = [];
  globalThis.page = ({ tab }) => {
    read.push(tab);
    return { items: live ? [ad('2')] : [], nextCursor: null };
  };
  await s.loadTab('MARKET');
  live = true;
  await s.showPublished();
  assert.equal(s.tabMemory.value.MY_ADS.slots[0].id, '2');
  await s.setTab('MARKET');
  const visible = s.tabMemory.value.MARKET.slots.some((x) => x.kind === 'ad' && x.id === '2');
  assert.ok(visible || s.hasPendingRefresh.value, 'Grille vide sans invitation à actualiser. Lectures ' + read.join(' → '));
});

test('R2 · Actualiser depuis la publication appelle publishRef.refresh et préserve la grille cachée', async () => {
  const view = readFileSync(new URL(url('views/Market.vue')), 'utf8');
  const fnBody = view.match(/function handleManualRefresh\(\)\s*\{([\s\S]*?)\n\}/)?.[1] ?? '';
  assert.ok(fnBody.includes('if (publishing.value)'), 'handleManualRefresh doit traiter publishing.value séparément');
  assert.ok(fnBody.includes('publishRef.value?.refresh()'), 'handleManualRefresh doit rafraîchir le formulaire');
  assert.ok(fnBody.includes('return;'), 'handleManualRefresh ne doit pas appeler syncMarket({ forceFullRefresh: true }) en publication');

  const s = init();
  globalThis.page = ({ cursor }) => (cursor ? { items: [ad('2')], nextCursor: null } : { items: [ad('1')], nextCursor: 'page2' });
  await s.loadTab('MARKET');
  await s.loadMore();
  s.saveScrollAnchor('MARKET', { anchorId: '2', anchorOffset: 118, anchorNeighbors: ['1'], scrollY: 840 });
  // Simulate the calls performed by handleManualRefresh when publishing = true:
  await Promise.all([s.loadBalance(), s.loadAlerts(), s.loadCatalog(true)]);
  const m = s.tabMemory.value.MARKET;
  assert.deepEqual([m.slots.map((x) => x.id), m.anchorId, m.scrollY], [['1', '2'], '2', 840]);
});

test('R3 · Un succès reçu après démontage ne doit plus proposer de renvoi', async () => {
  const storage = new Map();
  globalThis.sessionStorage = {
    getItem: (k) => storage.get(k) ?? null,
    setItem: (k, v) => storage.set(k, v),
    removeItem: (k) => storage.delete(k),
  };
  globalThis.actor = { accountId: 'synthetic', clockSync: null, updateClock() {} };
  const posted = Promise.withResolvers(),
    ack = Promise.withResolvers();
  globalThis.submit = () => {
    posted.resolve();
    return ack.promise;
  };
  const first = useMarketMutation('publish', () => {}, () => {});
  const sending = first.send('auctions', () => ({
    cards: ['1'],
    durationMinutes: 30,
    anonymous: false,
    startingPrice: '42',
    reservePrice: '42',
    autoReject: true,
  }));
  await posted.promise;
  assert.ok(first.pending.value);
  globalThis.destroy();
  ack.resolve({ ok: true });
  await sending;
  const reopened = useMarketMutation('publish', () => {}, () => {});
  assert.equal(Boolean(reopened.pending.value), false, 'Le succès confirmé est encore présenté comme un envoi à reprendre');
});

test('R4 · Heure répétée à Paris, caractérisation du problème de conversion', () => {
  const now = Date.parse('2026-10-25T01:10:00Z');
  const wanted = Date.parse('2026-10-25T01:30:00Z');
  const local = localMinute(wanted);
  assert.equal(local, '2026-10-25T02:30');
  assert.equal(wanted - now, 20 * 60000);
  assert.equal(
    maximum(now, local, { startLimitMinutes: 720, endLimitMinutes: 1440 }),
    1420,
    'La seconde occurrence dans 20 min doit pouvoir être programmée avec une durée maximale de 23 h 40',
  );
});
