import test from 'node:test';
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';

const stub = 'data:text/javascript,' + encodeURIComponent(`
  export const useAuthStore = () => ({ accountVersion: 0 });
  export class ApiError extends Error { constructor(status){super();this.status=status} }
  export function apiCall(url){ return globalThis.send(url) }
`);
registerHooks({
  resolve(spec, ctx, next) {
    return ['@/lib/api/api', '../../auth/stores/authStore'].includes(spec) ? { shortCircuit: true, url: stub } : next(spec, ctx);
  },
});
const { ApiError } = await import(stub);
const { stockIntent } = await import('../src/modules/inazuma-tcg/services/stockIntent.ts');
const storage = new Map();
globalThis.sessionStorage = {
  getItem: key => storage.get(key),
  setItem: (key, value) => storage.set(key, value),
  removeItem: key => storage.delete(key),
};

test('Lost response after commit retries the original intent only once', async () => {
  const calls = [];
  globalThis.send = async url => {
    calls.push(url);
    if (calls.length === 1) throw new TypeError('lost');
    return 'receipt';
  };
  assert.equal(await stockIntent('a', '/learn', {}), 'receipt');
  assert.equal(calls[0], calls[1]);
  await stockIntent('a', '/learn', {});
  assert.notEqual(calls[1], calls[2]);
});

test('Unresolved credit survives retry, account isolation and definite conflict', async () => {
  const calls = [];
  globalThis.send = async url => { calls.push(url); throw new ApiError(calls.length === 1 ? 503 : 409); };
  for (const owner of ['a','b','a','a']) await assert.rejects(stockIntent(owner, '/open', {}), ApiError);
  assert.notEqual(calls[0], calls[1]);
  assert.equal(calls[0], calls[2]);
  assert.notEqual(calls[2], calls[3]);
  assert.equal(storage.size, 0);
});
