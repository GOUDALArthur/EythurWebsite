import test from 'node:test';
import assert from 'node:assert/strict';
import {
  MAX_SIGNED_BIGINT,
  canStepBidAmount,
  computeNextMinimum,
  evaluateBidInput,
  parseNonNegativeBigInt,
  parseStrictPositiveBigInt,
  readAccountAnonymousPref,
  resolveBidAnonymity,
  stepBidAmount,
  writeAccountAnonymousPref,
} from '../src/modules/inazuma-tcg/utils/auction.ts';
import { formatMarketBalance } from '../src/modules/inazuma-tcg/utils/market.ts';

function makeStorage() {
  const map = new Map();
  return {
    getItem: (k) => (map.has(k) ? map.get(k) : null),
    setItem: (k, v) => map.set(k, String(v)),
    removeItem: (k) => map.delete(k),
    clear: () => map.clear(),
  };
}

function makeDetail(overrides = {}) {
  return {
    id: '42',
    version: '1',
    state: 'ACTIVE',
    serverTime: '2026-12-26T12:00:00Z',
    beginAt: '2026-12-26T11:30:00Z',
    endAt: '2026-12-26T12:30:00Z',
    card: {
      modelId: '101',
      matchesPlayed: '3',
      isFoil: false,
      isPrismatic: false,
      isFullArt: false,
      isUpgraded: false,
      isMaxed: false,
      techniques: [],
    },
    favoriteCount: '2',
    isFavorite: false,
    isMine: false,
    isLeading: false,
    startingPrice: '100',
    currentPrice: null,
    minimum: '100',
    step: '1',
    reserveReached: false,
    canBid: true,
    canCancel: false,
    canDecide: false,
    bids: [],
    ...overrides,
  };
}

test('U03 · prix de départ, 99 -> 104, 150 -> 158, pas configuré différent, > 2^53 et dépassement bigint', () => {
  // First bid: no currentPrice -> startingPrice
  assert.equal(computeNextMinimum(null, '99', '1'), '99');

  // Exact ceiling 5% checks: 99 -> 104, 150 -> 158
  assert.equal(computeNextMinimum('99', '50', '1'), '104');
  assert.equal(computeNextMinimum('150', '50', '1'), '158');

  // Small price uses step when step > ceil(5%)
  assert.equal(computeNextMinimum('10', '10', '1'), '11');
  assert.equal(computeNextMinimum('10', '10', '25'), '35');
  assert.equal(computeNextMinimum('150', '50', '50'), '200');

  // Beyond JS MAX_SAFE_INTEGER (2^53 - 1 = 9007199254740991)
  const huge = '9007199254740993';
  const expectedHugeInc = (BigInt(huge) * 5n + 99n) / 100n;
  assert.equal(
    computeNextMinimum(huge, '100', '1'),
    (BigInt(huge) + expectedHugeInc).toString(),
  );

  // Near Long.MAX_VALUE: unrepresentable minimum -> null
  assert.equal(computeNextMinimum(MAX_SIGNED_BIGINT.toString(), '1', '1'), null);
  assert.equal(computeNextMinimum('9223372036854775800', '1', '1'), null);
});

test('U04 · solde 100 000 (30 000 engagés -> 70 000), limites 70 000 / 70 001, entrées invalides et boutons −/+ aux bornes', () => {
  assert.equal(formatMarketBalance('70000', '30000'), '70\u202F000 (30\u202F000)');

  const detail = makeDetail({ startingPrice: '100', minimum: '100', step: '5' });

  // Exact available balance boundary: 70000 accepted, 70001 rejected
  const ok70k = evaluateBidInput({
    input: '70000',
    detail,
    availableGold: '70000',
    balanceKnown: true,
    countdownExpired: false,
    busy: false,
    hasPending: false,
  });
  assert.equal(ok70k.canSubmit, true);
  assert.equal(ok70k.amount, '70000');

  const over70k = evaluateBidInput({
    input: '70001',
    detail,
    availableGold: '70000',
    balanceKnown: true,
    countdownExpired: false,
    busy: false,
    hasPending: false,
  });
  assert.equal(over70k.canSubmit, false);
  assert.equal(over70k.reason, 'insufficient_gold');

  // Invalid inputs: zero, negative, empty, fraction, exponent, leading zero, bigint overflow
  for (const bad of ['0', '-100', '', '   ', '100.5', '100,5', '1e5', '1E5', '0100', '9223372036854775808', 'abc']) {
    assert.equal(parseStrictPositiveBigInt(bad), null, `Must reject "${bad}"`);
    const res = evaluateBidInput({
      input: bad,
      detail,
      availableGold: '70000',
      balanceKnown: true,
      countdownExpired: false,
      busy: false,
      hasPending: false,
    });
    assert.equal(res.canSubmit, false);
    assert.equal(res.reason, 'invalid_amount');
    assert.equal(canStepBidAmount(bad, '100', 1), false);
    assert.equal(canStepBidAmount(bad, '100', -1), false);
    assert.equal(stepBidAmount(bad, '100', '5', 1), null);
  }

  // Available balance of 0 is parseable as non-negative but rejects any positive bid
  assert.equal(parseNonNegativeBigInt('0'), 0n);

  // Step buttons respect floor (minimum), configured step, and MAX_SIGNED_BIGINT
  assert.equal(canStepBidAmount('100', '100', -1), false);
  assert.equal(stepBidAmount('100', '100', '5', -1), null);
  assert.equal(stepBidAmount('100', '100', '5', 1), '105');
  assert.equal(stepBidAmount('103', '100', '5', -1), '100'); // clamps cleanly to floor

  const nearMax = (MAX_SIGNED_BIGINT - 2n).toString();
  assert.equal(canStepBidAmount(nearMax, '100', 1), true);
  assert.equal(stepBidAmount(nearMax, '100', '5', 1), MAX_SIGNED_BIGINT.toString()); // clamps to MAX_SIGNED_BIGINT
  assert.equal(canStepBidAmount(MAX_SIGNED_BIGINT.toString(), '100', 1), false);
  assert.equal(stepBidAmount(MAX_SIGNED_BIGINT.toString(), '100', '5', 1), null);
  assert.equal(stepBidAmount(MAX_SIGNED_BIGINT.toString(), '100', '1', -1), (MAX_SIGNED_BIGINT - 1n).toString());

  // Large > 2^53 stepping stays exact
  assert.equal(stepBidAmount('9007199254740993', '9007199254740993', '1', 1), '9007199254740994');

  // Unavailability cases: seller, leading, scheduled, decision, boundary expired, unknown balance, minimum null, ineligible
  for (const [label, params, expectedReason] of [
    ['seller', { detail: makeDetail({ isMine: true, canBid: false }) }, 'seller'],
    ['leading', { detail: makeDetail({ isLeading: true, canBid: false }) }, 'leading'],
    ['scheduled', { detail: makeDetail({ state: 'SCHEDULED', canBid: false }) }, 'phase_scheduled'],
    ['decision', { detail: makeDetail({ state: 'AWAITING_DECISION', canBid: false }) }, 'phase_decision'],
    ['expired', { countdownExpired: true }, 'boundary_expired'],
    ['price_limit', { detail: makeDetail({ minimum: null, canBid: false }) }, 'price_limit'],
    ['balance_unknown', { balanceKnown: false, availableGold: null }, 'balance_unknown'],
    ['ineligible', { detail: makeDetail({ canBid: false }) }, 'ineligible'],
  ]) {
    const res = evaluateBidInput({
      input: '100',
      detail: makeDetail(),
      availableGold: '70000',
      balanceKnown: true,
      countdownExpired: false,
      busy: false,
      hasPending: false,
      ...params,
    });
    assert.equal(res.canSubmit, false, label);
    assert.equal(res.reason, expectedReason, label);
  }
});

test('U06 · préférence d’anonymat partagée par compte et verrouillage myAnonymous (y compris false) sans écraser la préférence globale', () => {
  const storage = makeStorage();

  // Default unchecked for new account
  assert.equal(readAccountAnonymousPref('acct-a', storage), false);
  assert.deepEqual(resolveBidAnonymity(undefined, 'acct-a', storage), { checked: false, locked: false });

  // First auction: user explicitly checks anonymous -> stored globally for acct-a (shared with Lot 06)
  writeAccountAnonymousPref('acct-a', true, storage);
  assert.equal(storage.getItem('market.anonymous.acct-a'), 'true');
  assert.equal(readAccountAnonymousPref('acct-b', storage), false, 'Compte B isolé');

  // Second auction: starts checked from pref, user unchecks -> global pref becomes false
  assert.deepEqual(resolveBidAnonymity(undefined, 'acct-a', storage), { checked: true, locked: false });
  writeAccountAnonymousPref('acct-a', false, storage);
  assert.equal(storage.getItem('market.anonymous.acct-a'), 'false');

  // Reopen first auction (myAnonymous: true): locked to true, global pref remains false!
  assert.deepEqual(resolveBidAnonymity(true, 'acct-a', storage), { checked: true, locked: true });
  assert.equal(readAccountAnonymousPref('acct-a', storage), false);

  // Reopen second auction (myAnonymous: false): locked to false!
  writeAccountAnonymousPref('acct-a', true, storage); // even if global pref changes later
  assert.deepEqual(resolveBidAnonymity(false, 'acct-a', storage), { checked: false, locked: true });
  assert.equal(readAccountAnonymousPref('acct-a', storage), true);
});
