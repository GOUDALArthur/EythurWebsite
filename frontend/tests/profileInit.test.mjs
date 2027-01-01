// Complément local lot 11A · C02-02 · Tests unitaires Pinia pour inazumaProfileStore :
// - Initialisation unique par compte (aucun POST redondant sur appels successifs)
// - Aucune requête pour session anonyme / nulle
// - Déduplication des appels concurrents sur la même session
// - Isolement des comptes et bascule A -> B -> A avec réponse tardive non avortée de A ignorée
// - Échec temporaire sans boucle automatique ni solde fictif, reprise explicite (forceRetry)
import { createPinia, setActivePinia } from 'pinia';
import test from 'node:test';
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';

const root = new URL('../src/modules/inazuma-tcg/', import.meta.url).pathname.replace(/^\/(.:)/, '$1');
const storeUrl = pathToFileURL(resolve(root, 'stores/inazumaProfileStore.ts')).href;
const asModule = (code) => 'data:text/javascript;charset=utf-8,' + encodeURIComponent(code);

const replacements = new Map([
  ['../services/userDataService', asModule(`
    export const initializeUserProfile = (signal) => globalThis.__profileInitMock(signal);
  `)],
]);

registerHooks({
  resolve(specifier, context, nextResolve) {
    if (replacements.has(specifier)) {
      return { url: replacements.get(specifier), shortCircuit: true };
    }
    return nextResolve(specifier, context);
  },
});

const { useInazumaProfileStore } = await import(storeUrl);

function deferred() {
  let resolveFn, rejectFn;
  const promise = new Promise((res, rej) => { resolveFn = res; rejectFn = rej; });
  return { promise, resolve: resolveFn, reject: rejectFn };
}

test('anonymous/null session triggers zero initialization requests', async () => {
  setActivePinia(createPinia());
  let calls = 0;
  globalThis.__profileInitMock = async () => { calls++; return {}; };
  const store = useInazumaProfileStore();

  const ok = await store.ensureInitialized(null);
  assert.equal(ok, false);
  assert.equal(calls, 0);
  assert.equal(store.status, 'idle');
  assert.equal(store.isReadyFor(null), false);
});

test('single initialization per account, deduplicates concurrent calls, no re-POST on repeated navigation', async () => {
  setActivePinia(createPinia());
  const gate = deferred();
  let calls = 0;
  globalThis.__profileInitMock = async () => {
    calls++;
    return gate.promise;
  };
  const store = useInazumaProfileStore();

  const p1 = store.ensureInitialized('acct-A');
  const p2 = store.ensureInitialized('acct-A');
  assert.equal(calls, 1, 'Concurrent calls for same account must deduplicate to 1 POST');
  assert.equal(store.status, 'loading');

  gate.resolve({
    userId: 'acct-A', gold: 2000, lockedGold: 0, availableGold: 2000, token: 0, badge: 0,
    createdAt: '2026-12-28T19:00:00Z', created: true,
  });

  assert.deepEqual(await Promise.all([p1, p2]), [true, true]);
  assert.equal(store.isReadyFor('acct-A'), true);
  assert.equal(store.profile.gold, 2000);

  // Subsequent internal navigation / tab switch must NOT re-POST
  const okAgain = await store.ensureInitialized('acct-A');
  assert.equal(okAgain, true);
  assert.equal(calls, 1);
});

test('failure stops without auto-retry loop or fake balance; explicit forceRetry recovers cleanly', async () => {
  setActivePinia(createPinia());
  let calls = 0;
  globalThis.__profileInitMock = async () => {
    calls++;
    if (calls === 1) throw new Error('Service temporairement indisponible');
    return {
      userId: 'acct-retry', gold: 2000, lockedGold: 0, availableGold: 2000, token: 0, badge: 0,
      createdAt: '2026-12-28T19:00:00Z', created: true,
    };
  };
  const store = useInazumaProfileStore();

  const ok1 = await store.ensureInitialized('acct-retry');
  assert.equal(ok1, false);
  assert.equal(store.status, 'error');
  assert.equal(store.profile, null, 'Must never invent a fake balance on failure');
  assert.equal(store.isReadyFor('acct-retry'), false);
  assert.equal(calls, 1);

  // Calling ensureInitialized without forceRetry does NOT loop
  const okNoLoop = await store.ensureInitialized('acct-retry');
  assert.equal(okNoLoop, false);
  assert.equal(calls, 1);

  // Explicit user retry recovers
  const okRetry = await store.ensureInitialized('acct-retry', { forceRetry: true });
  assert.equal(okRetry, true);
  assert.equal(calls, 2);
  assert.equal(store.status, 'ready');
  assert.equal(store.profile.gold, 2000);
});

test('account switch A -> B -> A ignores non-aborted late response from old session A', async () => {
  setActivePinia(createPinia());
  const gateA = deferred();
  const gateB = deferred();
  const calls = [];
  globalThis.__profileInitMock = async (signal) => {
    const idx = calls.length;
    calls.push({ idx, aborted: () => signal?.aborted });
    if (idx === 0) return gateA.promise; // deliberately ignores abort to simulate late resolution
    if (idx === 1) return gateB.promise;
    return {
      userId: 'acct-A', gold: 2000, lockedGold: 0, availableGold: 2000, token: 0, badge: 0,
      createdAt: '2026-12-28T19:00:00Z', created: false,
    };
  };
  const store = useInazumaProfileStore();

  const pA = store.ensureInitialized('acct-A');
  assert.equal(store.status, 'loading');

  // Switch to B while A is still in-flight
  const pB = store.ensureInitialized('acct-B');
  assert.equal(calls[0].aborted(), true, 'In-flight request for A must be aborted on switch to B');

  // Late response from A resolves BEFORE B finishes -> must be completely ignored!
  gateA.resolve({
    userId: 'acct-A', gold: 9999, lockedGold: 0, availableGold: 9999, token: 0, badge: 0,
    createdAt: '2026-12-28T19:00:00Z', created: true,
  });
  assert.equal(await pA, false);
  assert.equal(store.isReadyFor('acct-A'), false);
  assert.equal(store.isReadyFor('acct-B'), false);
  assert.equal(store.profile, null, 'Late response from A must NEVER contaminate B');

  // Now B resolves
  gateB.resolve({
    userId: 'acct-B', gold: 777, lockedGold: 0, availableGold: 777, token: 2, badge: 1,
    createdAt: '2026-05-01T09:00:00Z', created: false,
  });
  assert.equal(await pB, true);
  assert.equal(store.isReadyFor('acct-B'), true);
  assert.equal(store.profile.userId, 'acct-B');
  assert.equal(store.profile.gold, 777);

  // Switch back B -> A
  const okBackA = await store.ensureInitialized('acct-A');
  assert.equal(okBackA, true);
  assert.equal(store.isReadyFor('acct-A'), true);
  assert.equal(store.profile.userId, 'acct-A');
  assert.equal(store.profile.gold, 2000);
});

test('profile initialization rejects mismatched or absent account IDs and allows retry', async () => {
  const valid = {
    userId: 'acct-A', gold: 2000, lockedGold: 0, availableGold: 2000, token: 0, badge: 0,
    createdAt: '2026-12-28T19:00:00Z', created: true,
  };
  for (const wrongId of ['acct-B', undefined]) {
    setActivePinia(createPinia());
    const store = useInazumaProfileStore();
    globalThis.__profileInitMock = async () => ({ ...valid, userId: wrongId });
    assert.equal(await store.ensureInitialized('acct-A'), false);
    assert.equal(store.profile, null);
    assert.equal(store.status, 'error');
    assert.equal(store.isReadyFor('acct-A'), false);
    assert.equal(store.isReadyFor('acct-B'), false);
    assert.ok(store.error && !store.error.includes('acct-B'), 'Error message must never leak mismatched userId');
    globalThis.__profileInitMock = async () => valid;
    assert.equal(await store.ensureInitialized('acct-A', { forceRetry: true }), true);
    assert.equal(store.profile.userId, 'acct-A');
  }
});

test('unexpected AbortError for the current request permits retry, deliberate cancellation stays idle', async () => {
  setActivePinia(createPinia());
  const store = useInazumaProfileStore();
  let calls = 0;
  globalThis.__profileInitMock = async () => {
    calls++;
    throw new DOMException('interrupted', 'AbortError');
  };
  assert.equal(await store.ensureInitialized('acct-A'), false);
  assert.equal(store.status, 'error');
  assert.equal(store.profile, null);
  assert.equal(await store.ensureInitialized('acct-A'), false);
  assert.equal(calls, 1);
  const gate = deferred();
  globalThis.__profileInitMock = async () => gate.promise;
  const pending = store.ensureInitialized('acct-A', { forceRetry: true });
  store.abortInFlight();
  gate.reject(new DOMException('cancelled', 'AbortError'));
  assert.equal(await pending, false);
  assert.equal(store.status, 'idle');
  assert.equal(store.error, null);
  globalThis.__profileInitMock = async () => ({
    userId: 'acct-A', gold: 2000, lockedGold: 0, availableGold: 2000, token: 0, badge: 0,
    createdAt: '2026-12-28T19:00:00Z', created: true,
  });
  assert.equal(await store.ensureInitialized('acct-A'), true);
});
