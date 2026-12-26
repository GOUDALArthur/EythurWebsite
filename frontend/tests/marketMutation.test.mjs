import { createPinia, setActivePinia } from 'pinia';
import { ref as vueRef } from 'vue';
import test from 'node:test';
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';

globalThis.__vueRef = vueRef;

const root = new URL('../src/modules/inazuma-tcg/', import.meta.url).pathname.replace(/^\/(.:)/, '$1');
const storeUrl = pathToFileURL(resolve(root, 'stores/marketStore.ts')).href;
const mutationUrl = pathToFileURL(resolve(root, 'utils/marketMutation.ts')).href;
const asModule = (code) => 'data:text/javascript;charset=utf-8,' + encodeURIComponent(code);

let unmountHandlers = [];
let opSeq = 0;

const replacements = new Map([
  ['@/lib/api/api', asModule('export class ApiError extends Error { constructor(m, status, code){ super(m); this.status = status; this.code = code; } }')],
  ['./cardRarityStore', asModule('export const useCardRarityStore = () => ({})')],
  ['../utils/market', pathToFileURL(resolve(root, 'utils/market.ts')).href],
  ['../stores/marketStore', storeUrl],
  [
    '../services/marketService',
    asModule(`
      export const fetchMarketBalance = async () => ({ gold: '100', lockedGold: '0', availableGold: '100', serverTime: '2026-12-26T12:00:00Z' })
      export const fetchMarketCatalog = async () => ({ models: [], expansions: [], ownedModelIds: [] })
      export const fetchMarketAlerts = async () => ({ serverTime: '2026-12-26T12:00:00Z', participantEvents: [], sellerAdIds: [], hasPendingNotices: false })
      export const fetchMarketAds = async (params) => globalThis.__adsReply ? globalThis.__adsReply(params) : ({ serverTime: '2026-12-26T12:00:00Z', items: [], nextCursor: null })
      export const recheckMarketAds = async (ids) => ({ serverTime: '2026-12-26T12:00:00Z', items: [], members: { MARKET: [], MY_ADS: [], MY_OFFERS: [], FAVORITES: [] } })
      export const fetchAuctionDetail = async () => { throw Error('unexpected') }
      export const fetchTradeDetail = async () => { throw Error('unexpected') }
      export const setMarketFavorite = async () => ({ ok: true })
      export const issueMarketOperation = async () => globalThis.__issueOp()
      export const submitMarket = async (path, body) => globalThis.__submitMarket(path, body)
    `),
  ],
]);

// Use real vue for pinia/marketStore, intercept only marketMutation's onBeforeUnmount and marketService
const hooks = registerHooks({
  resolve(specifier, context, next) {
    if (context.parentURL === mutationUrl && specifier === 'vue') {
      return {
        url: asModule(`
          export const ref = (...args) => globalThis.__vueRef(...args);
          export const onBeforeUnmount = (fn) => { globalThis.__registerUnmount(fn); };
        `),
        shortCircuit: true,
      };
    }
    if ((context.parentURL === storeUrl || context.parentURL === mutationUrl) && replacements.has(specifier)) {
      return { url: replacements.get(specifier), shortCircuit: true };
    }
    return next(specifier, context);
  },
});

const { useMarketStore } = await import(storeUrl);
const { useMarketMutation } = await import(mutationUrl);
hooks.deregister();

function makeStorage() {
  const map = new Map();
  return {
    map,
    getItem: (k) => (map.has(k) ? map.get(k) : null),
    setItem: (k, v) => map.set(k, String(v)),
    removeItem: (k) => map.delete(k),
    clear: () => map.clear(),
  };
}

function setup(account = 'acct-a') {
  const sess = makeStorage();
  globalThis.sessionStorage = sess;
  unmountHandlers = [];
  globalThis.__registerUnmount = (fn) => {
    unmountHandlers.push(fn);
  };
  globalThis.__adsReply = () => ({ serverTime: '2026-12-26T12:00:00Z', items: [], nextCursor: null });
  globalThis.__issueOp = async () => ({
    serverTime: '2026-12-26T12:00:00.000Z',
    validMinutes: 60,
    minimumMinutes: 30,
    startLimitMinutes: 720,
    endLimitMinutes: 1440,
    operationId: `00000000-0000-8000-8000-${String(++opSeq).padStart(12, '0')}`,
  });
  setActivePinia(createPinia());
  const store = useMarketStore();
  store.ensureAccount(account);
  return { store, sess };
}

test('R3 · départ avant accusé, résolution tardive {ok:true}, brouillon intact effacé et pas de bascule forcée', async () => {
  const { store, sess } = setup('acct-a');
  store.tabMemory.MY_ADS.loaded = true;
  store.tabMemory.MY_ADS.slots = [{ kind: 'ad', id: '1', ad: { id: '1', version: '1', type: 'AUCTION', state: 'ACTIVE' } }];
  const draft = JSON.stringify({ type: 'auctions', cards: ['10'] });
  sess.setItem('market.publish.v1.acct-a', draft);

  const posted = Promise.withResolvers();
  const ack = Promise.withResolvers();
  globalThis.__submitMarket = () => {
    posted.resolve();
    return ack.promise;
  };

  let forcedSuccess = 0;
  const first = useMarketMutation(
    'publish',
    () => { forcedSuccess++; },
    () => {},
    { draftSignature: () => draft },
  );
  const sending = first.send('auctions', () => ({ cards: ['10'], durationMinutes: 30, anonymous: false, startingPrice: '10', reservePrice: '10', autoReject: true }));
  await posted.promise;
  assert.ok(first.pending.value);

  // User leaves Publish tab (unmounts component) while staying on MARKET
  unmountHandlers.pop()();
  ack.resolve({ ok: true });
  await sending;

  assert.equal(forcedSuccess, 0, 'Ne pas forcer de changement d’écran après démontage');
  assert.equal(store.activeTab, 'MARKET');
  assert.equal(store.tabMemory.MY_ADS.loaded, false, 'MY_ADS doit être invalidé pour la prochaine consultation');
  assert.equal(sess.getItem('market.publish.v1.acct-a'), null, 'Le brouillon non modifié doit être consommé');

  const reopened = useMarketMutation('publish', () => {}, () => {});
  assert.equal(reopened.pending.value, undefined, 'Aucun renvoi ne doit être proposé après succès confirmé');
  unmountHandlers.pop()();
});

test('R3 · départ puis remontage AVANT réponse : la nouvelle instance résout son état dès réception de l’accusé', async () => {
  const { sess } = setup('acct-a');
  const draft = JSON.stringify({ type: 'auctions', cards: ['11'] });
  sess.setItem('market.publish.v1.acct-a', draft);

  const posted = Promise.withResolvers();
  const ack = Promise.withResolvers();
  globalThis.__submitMarket = () => {
    posted.resolve();
    return ack.promise;
  };

  const first = useMarketMutation('publish', () => {}, () => {}, { draftSignature: () => draft });
  const sending = first.send('auctions', () => ({ cards: ['11'], durationMinutes: 30, anonymous: false, startingPrice: '10', reservePrice: '10', autoReject: true }));
  await posted.promise;
  unmountHandlers.pop()();

  // Remount BEFORE server ack arrives
  let lateCalls = 0;
  let reloadCalls = 0;
  const reopened = useMarketMutation(
    'publish',
    () => {},
    () => { reloadCalls++; },
    { onLateSuccess: () => { lateCalls++; } },
  );
  assert.equal(reopened.busy.value, true, 'La nouvelle instance doit voir la requête en vol');
  assert.ok(reopened.pending.value);

  ack.resolve({ ok: true });
  await sending;

  assert.equal(reopened.busy.value, false);
  assert.equal(reopened.pending.value, undefined, 'La nouvelle instance doit effacer l’état en attente');
  assert.equal(lateCalls, 1);
  assert.equal(reloadCalls, 1);
  unmountHandlers.pop()();
});

test('R3 · aller-retour A -> B -> A pendant l’envoi : isolation stricte des comptes et stockages', async () => {
  const { store, sess } = setup('acct-a');
  const draftA = JSON.stringify({ type: 'auctions', cards: ['10'] });
  const draftB = JSON.stringify({ type: 'trades', cards: ['20'] });
  sess.setItem('market.publish.v1.acct-a', draftA);
  sess.setItem('market.publish.v1.acct-b', draftB);

  const posted = Promise.withResolvers();
  const ack = Promise.withResolvers();
  globalThis.__submitMarket = () => {
    posted.resolve();
    return ack.promise;
  };

  const mutA = useMarketMutation('publish', () => {}, () => {}, { draftSignature: () => draftA });
  const sending = mutA.send('auctions', () => ({ cards: ['10'], durationMinutes: 30, anonymous: false, startingPrice: '10', reservePrice: '10', autoReject: true }));
  await posted.promise;

  // Switch account A -> B before ack
  unmountHandlers.pop()();
  store.ensureAccount('acct-b');

  ack.resolve({ ok: true });
  await sending;

  assert.equal(store.accountId, 'acct-b');
  assert.equal(store.activeTab, 'MARKET');
  assert.equal(sess.getItem('market.publish.v1.acct-b'), draftB, 'Le stockage de B ne doit jamais être touché');
  assert.equal(sess.getItem('market.publish.v1.acct-a'), null, 'Le brouillon de A est consommé');
  assert.equal(sess.getItem('market.intent.v1.acct-a.publish'), null, 'L’intention de A est consommée');

  // Switch back B -> A
  store.ensureAccount('acct-a');
  const reopenedA = useMarketMutation('publish', () => {}, () => {});
  assert.equal(reopenedA.pending.value, undefined);
  unmountHandlers.pop()();
});

test('R3 · ne jamais effacer une commande plus récente ni un brouillon modifié depuis l’envoi', async () => {
  const { sess } = setup('acct-a');
  const draft1 = JSON.stringify({ type: 'auctions', cards: ['10'], startingPrice: '10' });
  const draft2 = JSON.stringify({ type: 'auctions', cards: ['12'], startingPrice: '99' });
  sess.setItem('market.publish.v1.acct-a', draft1);

  const posted1 = Promise.withResolvers();
  const ack1 = Promise.withResolvers();
  globalThis.__submitMarket = () => {
    posted1.resolve();
    return ack1.promise;
  };

  const first = useMarketMutation('publish', () => {}, () => {}, { draftSignature: () => draft1 });
  const sending1 = first.send('auctions', () => ({ cards: ['10'], durationMinutes: 30, anonymous: false, startingPrice: '10', reservePrice: '10', autoReject: true }));
  await posted1.promise;
  unmountHandlers.pop()();

  // Simulate newer intent & modified draft already in storage before late ack1 arrives
  const newerIntent = {
    account: 'acct-a',
    scope: 'publish',
    operationId: '00000000-0000-8000-8000-999999999999',
    path: 'trades',
    body: JSON.stringify({ operationId: '00000000-0000-8000-8000-999999999999', cards: ['12'] }),
    expires: Date.now() + 3600000,
  };
  sess.setItem('market.intent.v1.acct-a.publish', JSON.stringify(newerIntent));
  sess.setItem('market.publish.v1.acct-a', draft2);

  ack1.resolve({ ok: true });
  await sending1;

  assert.equal(JSON.parse(sess.getItem('market.intent.v1.acct-a.publish')).operationId, newerIntent.operationId);
  assert.equal(sess.getItem('market.publish.v1.acct-a'), draft2);
});

test('R3 · refus certain (409), perte de réponse avec rechargement/rejeu identique et expiration', async () => {
  const { store, sess } = setup('acct-a');
  const draft = JSON.stringify({ type: 'auctions', cards: ['10'] });
  sess.setItem('market.publish.v1.acct-a', draft);

  // 1) Certain refusal after unmount consumes intent while preserving draft
  const posted = Promise.withResolvers();
  const refuse = Promise.withResolvers();
  globalThis.__submitMarket = () => {
    posted.resolve();
    return refuse.promise;
  };
  const m1 = useMarketMutation('publish', () => {}, () => {}, { draftSignature: () => draft });
  const p1 = m1.send('auctions', () => ({ cards: ['10'], durationMinutes: 30, anonymous: false, startingPrice: '10', reservePrice: '10', autoReject: true }));
  await posted.promise;
  unmountHandlers.pop()();
  refuse.reject({ status: 409, code: 'card_engaged' });
  await p1;
  assert.equal(sess.getItem('market.intent.v1.acct-a.publish'), null);
  assert.equal(sess.getItem('market.publish.v1.acct-a'), draft, 'Le brouillon doit être conservé sur refus');

  // 2) Unknown outcome (network drop) keeps exact key & body across remount, no auto-resend, explicit replay identical
  const sentBodies = [];
  let failOnce = true;
  globalThis.__submitMarket = async (path, body) => {
    sentBodies.push({ path, body });
    if (failOnce) {
      failOnce = false;
      throw new Error('network lost');
    }
    return { ok: true };
  };
  const m2 = useMarketMutation('publish', () => {}, () => {}, { draftSignature: () => draft });
  await m2.send('auctions', () => ({ cards: ['10'], durationMinutes: 30, anonymous: false, startingPrice: '10', reservePrice: '10', autoReject: true }));
  assert.ok(m2.pending.value);
  assert.match(m2.error.value, /Résultat inconnu/);
  unmountHandlers.pop()();

  // Remount (simulates full page reload reading sessionStorage): NEVER auto-resends!
  let succeeded = false;
  const m3 = useMarketMutation('publish', () => { succeeded = true; }, () => {}, { draftSignature: () => draft });
  assert.equal(sentBodies.length, 1, 'Aucun renvoi automatique au montage');
  assert.ok(m3.pending.value);
  await m3.send();
  assert.equal(sentBodies.length, 2);
  assert.deepEqual(sentBodies[0], sentBodies[1], 'Rejeu avec exactement la même clé et le même corps');
  assert.equal(succeeded, true);
  assert.equal(m3.pending.value, undefined);
  unmountHandlers.pop()();

  // 3) Expiration rejects replay without network POST
  let postCount = 0;
  globalThis.__submitMarket = async () => { postCount++; return { ok: true }; };
  const expiredIntent = {
    account: 'acct-a',
    scope: 'publish',
    operationId: '00000000-0000-8000-8000-000000000777',
    path: 'auctions',
    body: JSON.stringify({ operationId: '00000000-0000-8000-8000-000000000777', cards: ['10'] }),
    expires: Date.parse('2026-12-26T11:00:00Z'),
  };
  sess.setItem('market.intent.v1.acct-a.publish', JSON.stringify(expiredIntent));
  store.updateClock('2026-12-26T12:30:00Z');
  let reloaded = 0;
  const m4 = useMarketMutation('publish', () => {}, () => { reloaded++; });
  await m4.send();
  assert.equal(postCount, 0, 'Une intention expirée ne doit jamais être réémise');
  assert.equal(m4.pending.value, undefined);
  assert.equal(reloaded, 1);
  assert.match(m4.error.value, /Délai expiré/);
  unmountHandlers.pop()();
});

test('R3 · modification des souhaits et annulation vendeur : accusé tardif consommé et purge locale', async () => {
  const { store, sess } = setup('acct-a');
  store.tabMemory.MY_ADS.loaded = true;
  store.tabMemory.MY_ADS.slots = [
    { kind: 'ad', id: '7', ad: { id: '7', version: '1', type: 'TRADE', state: 'ACTIVE' } },
  ];

  // 1) Late cancel ack after unmount purges ad 7 locally and consumes intent
  const postedCancel = Promise.withResolvers();
  const ackCancel = Promise.withResolvers();
  globalThis.__submitMarket = () => {
    postedCancel.resolve();
    return ackCancel.promise;
  };
  const sellerCancel = useMarketMutation('trades/7', () => {}, () => {});
  const cancelling = sellerCancel.send('trades/7/cancel', () => ({ version: '1' }));
  await postedCancel.promise;
  unmountHandlers.pop()();
  ackCancel.resolve({ ok: true });
  await cancelling;

  assert.equal(sess.getItem('market.intent.v1.acct-a.trades/7'), null);
  assert.equal(store.tabMemory.MY_ADS.slots[0].kind, 'neutral', 'L’annonce annulée tardivement est purgée localement');
  assert.equal(store.closedNotice, null, 'Annulation volontaire sans avis de perte de droits imprévue');

  // 2) Late wishes ack after unmount consumes intent cleanly
  const postedWishes = Promise.withResolvers();
  const ackWishes = Promise.withResolvers();
  globalThis.__submitMarket = () => {
    postedWishes.resolve();
    return ackWishes.promise;
  };
  const sellerWishes = useMarketMutation('trades/8', () => {}, () => {});
  const editing = sellerWishes.send('trades/8/wishes', () => ({ version: '1', wishes: [] }));
  await postedWishes.promise;
  unmountHandlers.pop()();
  ackWishes.resolve({ ok: true });
  await editing;
  assert.equal(sess.getItem('market.intent.v1.acct-a.trades/8'), null);
});
