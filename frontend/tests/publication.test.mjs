import test from 'node:test';
import assert from 'node:assert/strict';
import {
  positive,
  mergeWish,
  validWish,
  localMinute,
  maximum,
  duration,
  minutes,
} from '../src/modules/inazuma-tcg/utils/publication.ts';

test('P04 prix décimaux positifs exacts', () => {
  for (const s of ['0', '-1', '', '1.5', '2e4', '9223372036854775808', 42]) assert.equal(positive(s), false);
  for (const s of ['1', '9007199254740993', '9223372036854775807']) assert.equal(positive(s), true);
});
const wish = {
  modelId: '101',
  quantity: '13',
  isFoil: true,
  isFullArt: false,
  isPrismatic: false,
  isUpgraded: true,
  isMaxed: true,
};
test('P05 P06 édition, fusion, plafond et égalité stricte', () => {
  const rows = [wish, { ...wish, isMaxed: false, quantity: '3' }];
  assert.deepEqual(mergeWish(rows, 1, { ...wish, quantity: '3' }, 16), [{ ...wish, quantity: '16' }]);
  assert.equal(mergeWish(rows, 1, { ...wish, quantity: '4' }, 16), null);
  for (const k of ['isMaxed', 'isUpgraded', 'isFoil', 'isPrismatic', 'isFullArt']) {
    assert.equal(mergeWish(rows, 1, { ...wish, quantity: '3', [k]: !wish[k] }, 16).length, 2);
  }
  assert.equal(validWish({ ...wish, quantity: 3 }), false);
  assert.equal(rows[1].quantity, '3');
});
test('P07 minuit, secondes et limites variables', () => {
  const t = Date.parse('2026-12-26T23:59:00');
  const rules = { startLimitMinutes: 720, endLimitMinutes: 1440 };
  const when = (n) => localMinute(t + n * 60000);
  assert.equal(maximum(t, '', rules), minutes('24:00'));
  assert.equal(maximum(t, when(720), rules), 720);
  assert.equal(maximum(t, when(721), rules), -1);
  assert.equal(maximum(t + 15000, when(720), rules), 720);
  assert.equal(maximum(t + 1, when(0), rules), -1);
  assert.equal(maximum(t, when(1), { startLimitMinutes: 2, endLimitMinutes: 42 }), 41);
  for (const n of [29, 30, 720, 1440]) assert.equal(minutes(duration(n)), n);
  assert.equal(minutes('00:60'), 0);
});
