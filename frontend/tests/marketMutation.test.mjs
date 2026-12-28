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
      export const recheckMarketAds = async (ids) => globalThis.__recheckReply ? globalThis.__recheckReply(ids) : ({ serverTime: '2026-12-26T12:00:00Z', items: [], members: { MARKET: [], MY_ADS: [], MY_OFFERS: [], FAVORITES: [] } })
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
const { useMarketMutation, validPathForScope, classifyMutationPath } = await import(mutationUrl);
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
  globalThis.__recheckReply = null;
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

for (const mode of ['normal', 'quota', 'interdit']) {
  test(`A06 · perte de réponse (stockage ${mode}), remontage sans auto-renvoi, rejeu identique et A->B->A`, async () => {
    const { store } = setup(`acct-a06-${mode}`);
    const values = new Map();
    const block = () => {
      throw new Error('Stockage indisponible');
    };
    globalThis.sessionStorage = {
      getItem: mode === 'interdit' ? block : (k) => (values.has(k) ? values.get(k) : null),
      setItem: mode === 'normal' ? (k, v) => values.set(k, String(v)) : block,
      removeItem: mode === 'interdit' ? block : (k) => values.delete(k),
    };

    const requests = [];
    let issued = 0;
    globalThis.__issueOp = async () => ({
      serverTime: '2026-12-26T12:00:00.000Z',
      validMinutes: 60,
      minimumMinutes: 30,
      startLimitMinutes: 720,
      endLimitMinutes: 1440,
      operationId: `00000000-0000-8000-8000-${String(++issued).padStart(12, '0')}`,
    });
    globalThis.__submitMarket = async (path, body) => {
      requests.push({ path, body });
      if (requests.length === 1) throw new Error('Réponse perdue après émission');
      return { ok: true };
    };

    let successCount = 0;
    const m1 = useMarketMutation(
      'auctions/55',
      () => {
        successCount++;
      },
      () => {},
    );
    await m1.send('auctions/55/bids', () => ({ version: '3', amount: '158', anonymous: true }));
    assert.equal(issued, 1);
    assert.equal(requests.length, 1);
    assert.equal(successCount, 0);
    assert.equal(m1.busy.value, false);
    assert.ok(m1.pending.value, `L'intention en mémoire doit être préservée (${mode})`);
    assert.match(m1.error.value, /Résultat inconnu/);
    if (mode !== 'normal') {
      assert.equal(m1.storageUnavailable.value, true);
      assert.match(m1.error.value, /rechargement complet/);
    } else {
      assert.equal(m1.storageUnavailable.value, false);
    }

    // Concurrent new command on same scope is blocked while pending
    await m1.send('auctions/55/bids', () => ({ version: '3', amount: '200', anonymous: true }));
    assert.equal(issued, 1);
    assert.equal(requests.length, 1);

    // Unmount and switch account A -> B -> A
    unmountHandlers.pop()();
    store.ensureAccount('acct-b-isolated');
    const mB = useMarketMutation('auctions/55', () => {}, () => {});
    assert.equal(mB.pending.value, undefined, 'Le compte B ne doit jamais voir la commande en mémoire de A');
    unmountHandlers.pop()();

    // Return to A and remount: NEVER auto-resend on mount, still holds exact pending intent!
    store.ensureAccount(`acct-a06-${mode}`);
    let replaySuccess = 0;
    const m2 = useMarketMutation(
      'auctions/55',
      () => {
        replaySuccess++;
      },
      () => {},
    );
    assert.equal(requests.length, 1, 'Aucun renvoi automatique au remontage');
    assert.ok(m2.pending.value);
    assert.equal(m2.pending.value.operationId, JSON.parse(requests[0].body).operationId);

    // Explicit replay sends strictly identical key and bytes
    await m2.send();
    assert.equal(issued, 1);
    assert.equal(requests.length, 2);
    assert.deepEqual(requests[1], requests[0]);
    assert.equal(replaySuccess, 1);
    assert.equal(m2.pending.value, undefined);
    unmountHandlers.pop()();
  });
}

test('A06 · jamais d’ancienne intention persistée, clé corps/enveloppe, anti-résurrection et 5 issues distinctes', async () => {
  const { store } = setup('acct-a06-guard');
  const map = new Map();
  let failSet = false;
  let failRemove = false;
  globalThis.sessionStorage = {
    getItem: (k) => (map.has(k) ? map.get(k) : null),
    setItem: (k, v) => {
      if (failSet) throw new Error('QuotaExceededError');
      map.set(k, String(v));
    },
    removeItem: (k) => {
      if (failRemove) throw new Error('RemoveFailed');
      map.delete(k);
    },
  };

  // 1) Envelope vs body key mismatch rejected
  map.set(
    'market.intent.v1.acct-a06-guard.auctions/70',
    JSON.stringify({
      account: 'acct-a06-guard',
      scope: 'auctions/70',
      operationId: '00000000-0000-8000-8000-000000000111',
      path: 'auctions/70/bids',
      body: JSON.stringify({ operationId: '00000000-0000-8000-8000-000000000222', version: '1', amount: '10', anonymous: false }),
      expires: Date.parse('2026-12-26T13:00:00Z'),
    }),
  );
  const mismatched = useMarketMutation('auctions/70', () => {}, () => {});
  assert.equal(mismatched.pending.value, undefined, 'Une divergence clé enveloppe/corps doit être écartée');
  unmountHandlers.pop()();

  // 2) Pre-emission key acquisition failure: NO pending created, distinct message
  globalThis.__issueOp = async () => {
    throw new Error('offline before issue');
  };
  let submits = 0;
  globalThis.__submitMarket = async () => {
    submits++;
    return { ok: true };
  };
  const mKeyFail = useMarketMutation('auctions/71', () => {}, () => {});
  await mKeyFail.send('auctions/71/bids', () => ({ version: '1', amount: '100', anonymous: false }));
  assert.equal(submits, 0);
  assert.equal(mKeyFail.pending.value, undefined);
  assert.match(mKeyFail.error.value, /Aucun envoi/);
  unmountHandlers.pop()();

  // 3) Never substitute an older persisted intent when setItem fails on a newer in-flight intent
  map.set(
    'market.intent.v1.acct-a06-guard.auctions/72',
    JSON.stringify({
      account: 'acct-a06-guard',
      scope: 'auctions/72',
      operationId: '00000000-0000-8000-8000-000000000001',
      path: 'auctions/72/accept',
      body: JSON.stringify({ operationId: '00000000-0000-8000-8000-000000000001', version: '1' }),
      expires: Date.parse('2026-12-26T13:00:00Z'),
    }),
  );
  // First forget old intent while removeItem fails -> consumedOpIds prevents resurrection!
  failRemove = true;
  const mRes = useMarketMutation('auctions/72', () => {}, () => {});
  assert.equal(mRes.pending.value?.operationId, '00000000-0000-8000-8000-000000000001');
  mRes.forget();
  assert.equal(mRes.pending.value, undefined);
  unmountHandlers.pop()();

  // Remount: consumed intent STILL in storage due to failed removeItem MUST NOT resurrect!
  const mRes2 = useMarketMutation('auctions/72', () => {}, () => {});
  assert.equal(mRes2.pending.value, undefined, 'Une commande consommée ne doit pas ressusciter si removeItem échoue');

  // Now send a newer intent while setItem fails (older op001 still sits in storage!)
  failSet = true;
  globalThis.__issueOp = async () => ({
    serverTime: '2026-12-26T12:00:00.000Z',
    validMinutes: 60,
    minimumMinutes: 30,
    startLimitMinutes: 720,
    endLimitMinutes: 1440,
    operationId: '00000000-0000-8000-8000-000000000099',
  });
  globalThis.__submitMarket = async () => {
    throw new Error('timeout');
  };
  await mRes2.send('auctions/72/reject', () => ({ version: '2' }));
  assert.equal(mRes2.pending.value?.operationId, '00000000-0000-8000-8000-000000000099');
  assert.equal(mRes2.pending.value?.path, 'auctions/72/reject');

  // Contradictory decision (accept) blocked while reject is pending!
  let blockedCalls = 0;
  globalThis.__submitMarket = async () => {
    blockedCalls++;
    return { ok: true };
  };
  await mRes2.send('auctions/72/accept', () => ({ version: '2' }));
  assert.equal(blockedCalls, 0, 'Aucune décision contradictoire tant que l’issue est incertaine');

  // 4) Read failure AFTER certain positive ack must NOT resurrect intent or replay!
  let postSuccessExec = 0;
  const mPostFail = useMarketMutation(
    'auctions/72',
    async () => {
      postSuccessExec++;
      throw new Error('GET detail failed after 200 ok');
    },
    () => {},
  );
  await mPostFail.send();
  assert.equal(blockedCalls, 1);
  assert.equal(postSuccessExec, 1);
  assert.equal(mPostFail.pending.value, undefined, 'Une panne de relecture après succès ne doit jamais ressusciter la commande');
  assert.match(mPostFail.error.value, /enregistrée par le serveur/);
  unmountHandlers.pop()();
  unmountHandlers.pop()();

  // 5) Expiration of in-memory intent when storage is unavailable
  failSet = true;
  globalThis.__issueOp = async () => ({
    serverTime: '2026-12-26T12:00:00.000Z',
    validMinutes: 1,
    minimumMinutes: 30,
    startLimitMinutes: 720,
    endLimitMinutes: 1440,
    operationId: '00000000-0000-8000-8000-000000000555',
  });
  globalThis.__submitMarket = async () => {
    throw new Error('lost');
  };
  let expReloads = 0;
  const mExp = useMarketMutation('auctions/73', () => {}, () => {
    expReloads++;
  });
  await mExp.send('auctions/73/bids', () => ({ version: '1', amount: '50', anonymous: false }));
  assert.ok(mExp.pending.value);
  store.updateClock('2026-12-26T12:05:00.000Z');
  let afterExpPosts = 0;
  globalThis.__submitMarket = async () => {
    afterExpPosts++;
    return { ok: true };
  };
  await mExp.send();
  assert.equal(afterExpPosts, 0);
  assert.equal(mExp.pending.value, undefined);
  assert.equal(expReloads, 1);
  assert.match(mExp.error.value, /Délai expiré/);
  unmountHandlers.pop()();
});

test('A07 · lecture/suppression/vérification momentanément illisibles : succès, refus certain, nettoyage différé et A->B->A', async () => {
  const { store } = setup('acct-a07-main');
  const map = new Map();
  let getBlocked = false;
  let removeBlocked = false;
  let verifyReadThrows = false;
  let getCountAfterRemove = 0;

  globalThis.sessionStorage = {
    getItem(k) {
      if (getBlocked) throw new Error('lecture temporairement indisponible');
      if (verifyReadThrows && getCountAfterRemove > 0) {
        getCountAfterRemove = 0;
        throw new Error('vérification post-retrait illisible');
      }
      return map.has(k) ? map.get(k) : null;
    },
    setItem(k, v) {
      map.set(k, String(v));
    },
    removeItem(k) {
      if (removeBlocked) throw new Error('suppression temporairement indisponible');
      map.delete(k);
      if (verifyReadThrows) getCountAfterRemove = 1;
    },
  };

  // 1) Positive ack while getItem & removeItem throw -> unmount -> storage recovers -> NO resurrection AND deferred cleanup removes stale key!
  const sent1 = [];
  globalThis.__submitMarket = async (path, body) => {
    sent1.push({ path, body });
    getBlocked = true;
    removeBlocked = true;
    return { ok: true };
  };
  let ok1 = 0;
  const m1 = useMarketMutation('trades/45', () => { ok1++; }, () => {});
  await m1.send('trades/45/offers/9/validate', () => ({ version: '2', offerVersion: '1' }));
  assert.equal(ok1, 1);
  assert.equal(m1.pending.value, undefined);
  assert.ok(map.has('market.intent.v1.acct-a07-main.trades/45'), 'Clé encore présente en stockage tant que bloqué');
  unmountHandlers.pop()();

  // Switch A -> B -> A while storage recovers
  store.ensureAccount('acct-b-other');
  const mB = useMarketMutation('trades/45', () => {}, () => {});
  assert.equal(mB.pending.value, undefined);
  unmountHandlers.pop()();

  getBlocked = false;
  removeBlocked = false;
  store.ensureAccount('acct-a07-main');
  const m1Reopen = useMarketMutation('trades/45', () => {}, () => {});
  assert.equal(m1Reopen.pending.value, undefined, 'A07: aucune réapparition de la commande confirmée');
  assert.equal(map.has('market.intent.v1.acct-a07-main.trades/45'), false, 'A07: nettoyage retenté dès que le stockage redevient lisible');
  assert.equal(sent1.length, 1);
  unmountHandlers.pop()();

  // 2) Certain refusal (409) while storage unreadable -> unmount -> storage recovers -> NO resurrection + cleanup!
  globalThis.__submitMarket = async () => {
    getBlocked = true;
    removeBlocked = true;
    throw { status: 409, code: 'version_changed' };
  };
  const m2 = useMarketMutation('trades/46', () => {}, () => {});
  await m2.send('trades/46/offers', () => ({ version: '1', cards: ['10'], anonymous: false }));
  assert.equal(m2.pending.value, undefined);
  unmountHandlers.pop()();

  getBlocked = false;
  removeBlocked = false;
  const m2Reopen = useMarketMutation('trades/46', () => {}, () => {});
  assert.equal(m2Reopen.pending.value, undefined, 'A07: aucun retour d’un refus certain');
  assert.equal(map.has('market.intent.v1.acct-a07-main.trades/46'), false);
  unmountHandlers.pop()();

  // 3) Replaced operationId: consuming opA MUST NOT delete a newer opB stored in sessionStorage!
  const postedA = Promise.withResolvers();
  const ackA = Promise.withResolvers();
  globalThis.__submitMarket = () => {
    postedA.resolve();
    return ackA.promise;
  };
  const m3 = useMarketMutation('trades/47', () => {}, () => {});
  const p3 = m3.send('trades/47/offers/3/validate', () => ({ version: '1', offerVersion: '1' }));
  await postedA.promise;
  const newerOpId = '00000000-0000-8000-8000-000000009999';
  map.set(
    'market.intent.v1.acct-a07-main.trades/47',
    JSON.stringify({
      account: 'acct-a07-main',
      scope: 'trades/47',
      operationId: newerOpId,
      path: 'trades/47/offers/4/validate',
      body: JSON.stringify({ operationId: newerOpId, version: '2', offerVersion: '1' }),
      expires: Date.parse('2026-12-26T14:00:00Z'),
    }),
  );
  unmountHandlers.pop()();
  ackA.resolve({ ok: true });
  await p3;
  const m3Reopen = useMarketMutation('trades/47', () => {}, () => {});
  assert.equal(m3Reopen.pending.value?.operationId, newerOpId, 'Une intention plus récente doit être préservée');
  unmountHandlers.pop()();

  // 4) Post-removal verification failure keeps protection without resurrecting
  verifyReadThrows = true;
  globalThis.__submitMarket = async () => ({ ok: true });
  const m4 = useMarketMutation('trades/48', () => {}, () => {});
  await m4.send('trades/48/offers/5/reject', () => ({ version: '1', offerVersion: '1' }));
  assert.equal(m4.pending.value, undefined);
  verifyReadThrows = false;
  unmountHandlers.pop()();
  const m4Reopen = useMarketMutation('trades/48', () => {}, () => {});
  assert.equal(m4Reopen.pending.value, undefined);
  unmountHandlers.pop()();

  // 5) Unknown outcome (network drop) while storage unreadable -> explicit replay preserved, no auto-replay
  const drops = [];
  globalThis.__submitMarket = async (path, body) => {
    drops.push({ path, body });
    if (drops.length === 1) {
      getBlocked = true;
      removeBlocked = true;
      throw new Error('Perte réseau');
    }
    return { ok: true };
  };
  let dropOk = 0;
  const m5 = useMarketMutation('trades/49', () => { dropOk++; }, () => {});
  await m5.send('trades/49/offers/6/accept', () => ({ version: '3', offerVersion: '2' }));
  assert.equal(dropOk, 0);
  assert.ok(m5.pending.value);
  unmountHandlers.pop()();
  getBlocked = false;
  removeBlocked = false;
  const m5Reopen = useMarketMutation('trades/49', () => { dropOk++; }, () => {});
  assert.equal(drops.length, 1, 'Aucun rejeu automatique');
  assert.ok(m5Reopen.pending.value);
  await m5Reopen.send();
  assert.equal(drops.length, 2);
  assert.deepEqual(drops[1], drops[0]);
  assert.equal(dropOk, 1);
  assert.equal(m5Reopen.pending.value, undefined);
  unmountHandlers.pop()();
});

test('Lot 08 · distinction stricte des routes d’échange et refus d’offre non terminal (ne jamais purger sur /reject)', async () => {
  const { store, sess } = setup('acct-trade-routes');
  // Route validation
  assert.equal(validPathForScope('trades/10', 'trades/10/cancel'), true);
  assert.equal(validPathForScope('trades/10', 'trades/10/wishes'), true);
  assert.equal(validPathForScope('trades/10', 'trades/10/offers'), true);
  assert.equal(validPathForScope('trades/10', 'trades/10/offers/22/edit'), true);
  assert.equal(validPathForScope('trades/10', 'trades/10/offers/22/withdraw'), true);
  assert.equal(validPathForScope('trades/10', 'trades/10/offers/22/validate'), true);
  assert.equal(validPathForScope('trades/10', 'trades/10/offers/22/reject'), true);
  assert.equal(validPathForScope('trades/10', 'trades/10/offers/22/accept'), true);

  assert.equal(validPathForScope('trades/10', 'trades/10/bids'), false);
  assert.equal(validPathForScope('trades/10', 'trades/10/reject'), false);
  assert.equal(validPathForScope('trades/10', 'trades/10/accept'), false);
  assert.equal(validPathForScope('trades/10', 'trades/11/offers/22/reject'), false);
  assert.equal(validPathForScope('trades/10', 'trades/10/offers/0/reject'), false);
  assert.equal(validPathForScope('trades/10', 'trades/10/offers/abc/reject'), false);

  assert.equal(classifyMutationPath('auctions/10', 'auctions/10/reject')?.closesAdForActor, true);
  assert.equal(classifyMutationPath('trades/10', 'trades/10/offers/22/reject')?.closesAdForActor, false);
  assert.equal(classifyMutationPath('trades/10', 'trades/10/offers/22/withdraw')?.closesAdForActor, false);
  assert.equal(classifyMutationPath('trades/10', 'trades/10/offers/22/validate')?.closesAdForActor, false);
  assert.equal(classifyMutationPath('trades/10', 'trades/10/offers/22/accept')?.closesAdForActor, true);
  assert.equal(classifyMutationPath('trades/10', 'trades/10/cancel')?.closesAdForActor, true);

  // Late trade offer reject after unmount MUST NOT purge ad 10 when ad stays alive!
  const ad10Alive = { id: '10', version: '3', type: 'TRADE', state: 'ACTIVE' };
  globalThis.__recheckReply = () => ({
    serverTime: '2026-12-26T12:00:00Z',
    items: [ad10Alive],
    members: { MARKET: ['10'], MY_ADS: ['10'], MY_OFFERS: [], FAVORITES: [] },
  });
  store.tabMemory.MY_ADS.loaded = true;
  store.tabMemory.MY_ADS.slots = [
    { kind: 'ad', id: '10', ad: { id: '10', version: '2', type: 'TRADE', state: 'ACTIVE' } },
  ];
  store.tabMemory.MY_OFFERS.loaded = true;
  const postedRej = Promise.withResolvers();
  const ackRej = Promise.withResolvers();
  globalThis.__submitMarket = () => {
    postedRej.resolve();
    return ackRej.promise;
  };
  const mRej = useMarketMutation('trades/10', () => {}, () => {});
  const pRej = mRej.send('trades/10/offers/22/reject', () => ({ version: '2', offerVersion: '1' }));
  await postedRej.promise;
  unmountHandlers.pop()();
  ackRej.resolve({ ok: true });
  await pRej;
  await new Promise((r) => setTimeout(r, 0));
  assert.equal(sess.getItem('market.intent.v1.acct-trade-routes.trades/10'), null);
  assert.equal(store.tabMemory.MY_ADS.slots[0].kind, 'ad', 'Le refus d’une offre d’échange ne doit JAMAIS purger l’annonce');

  // Late trade offer withdraw after unmount invalidates MY_OFFERS without purging ad 10!
  const postedWd = Promise.withResolvers();
  const ackWd = Promise.withResolvers();
  globalThis.__submitMarket = () => {
    postedWd.resolve();
    return ackWd.promise;
  };
  const mWd = useMarketMutation('trades/10', () => {}, () => {});
  const pWd = mWd.send('trades/10/offers/23/withdraw', () => ({ version: '3', offerVersion: '1' }));
  await postedWd.promise;
  unmountHandlers.pop()();
  ackWd.resolve({ ok: true });
  await pWd;
  await new Promise((r) => setTimeout(r, 0));
  assert.equal(store.tabMemory.MY_ADS.slots[0].kind, 'ad', 'Le retrait ne purge pas aveuglément l’annonce');
  assert.equal(store.tabMemory.MY_OFFERS.loaded, false, 'Mes offres déjà chargé doit être invalidé');

  // When rejecting the last validated offer in decision actually closes the ad, recheck purges it!
  globalThis.__recheckReply = () => ({
    serverTime: '2026-12-26T12:00:00Z',
    items: [],
    members: { MARKET: [], MY_ADS: [], MY_OFFERS: [], FAVORITES: [] },
  });
  const postedLastRej = Promise.withResolvers();
  const ackLastRej = Promise.withResolvers();
  globalThis.__submitMarket = () => {
    postedLastRej.resolve();
    return ackLastRej.promise;
  };
  const mLastRej = useMarketMutation('trades/10', () => {}, () => {});
  const pLastRej = mLastRej.send('trades/10/offers/25/reject', () => ({ version: '4', offerVersion: '2' }));
  await postedLastRej.promise;
  unmountHandlers.pop()();
  ackLastRej.resolve({ ok: true });
  await pLastRej;
  await new Promise((r) => setTimeout(r, 0));
  assert.equal(store.tabMemory.MY_ADS.slots[0].kind, 'neutral', 'Si le dernier refus clôt l’annonce en base, la relecture la purge');

  // Late trade offer accept after unmount immediately purges ad 11 cleanly!
  globalThis.__recheckReply = null;
  store.tabMemory.MY_ADS.slots = [
    { kind: 'ad', id: '11', ad: { id: '11', version: '4', type: 'TRADE', state: 'ACTIVE' } },
  ];
  const postedAcc = Promise.withResolvers();
  const ackAcc = Promise.withResolvers();
  globalThis.__submitMarket = () => {
    postedAcc.resolve();
    return ackAcc.promise;
  };
  const mAcc = useMarketMutation('trades/11', () => {}, () => {});
  const pAcc = mAcc.send('trades/11/offers/24/accept', () => ({ version: '4', offerVersion: '1' }));
  await postedAcc.promise;
  unmountHandlers.pop()();
  ackAcc.resolve({ ok: true });
  await pAcc;
  assert.equal(store.tabMemory.MY_ADS.slots[0].kind, 'neutral', 'L’acceptation d’une offre clôture l’annonce');
  assert.equal(store.closedNotice, null);
});
