import test from 'node:test';
import assert from 'node:assert/strict';
import { canSpend, exactId, parseInazuma } from '../src/modules/inazuma-tcg/utils/exactInteger.ts';

test('large ids survive response, route and request without rounding', () => {
  const data = parseInazuma('{"id":9007199254740993,"ids":[5,9223372036854775807],"name":"9007199254740992","gold":5000000000}');
  assert.equal(data.id, '9007199254740993');
  assert.equal(data.gold, 5000000000);
  assert.equal(data.name, '9007199254740992');
  assert.equal(exactId(data.id), data.id);
  assert.equal(exactId('5'), 5);
  assert.equal(JSON.stringify(data.ids), '[5,"9223372036854775807"]');
  assert.equal(canSpend('9007199254740992', data.id), false);
  assert.equal(canSpend(data.id, '9007199254740992'), true);
});
