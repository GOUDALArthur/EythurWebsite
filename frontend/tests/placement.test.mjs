import { test } from 'node:test';
import assert from 'node:assert/strict';
import { neighbors, place, signature } from '../src/modules/inazuma-tcg/utils/placement.ts';

const cell = (id, x, y, label = 'Player', zone = 1) => ({
  id,
  x,
  y,
  type: { label },
  zone: { id: zone },
  isEditable: true,
});
const a = cell(1, 1, 1),
  b = cell(2, 1, 2),
  c = cell(3, 2, 2),
  bench = cell(4, 0, -1, 'Substitute');
const goal = cell(5, -1, 2, 'Goalkeeper'),
  edge = cell(6, 0, 1, 'Player', 2);
const near = neighbors([a, b, c, bench, goal, edge]);
const first = { id: 1, targets: [1, 2, 3, 4, 6] },
  second = { id: 2, targets: [4, 5] };
const initial = new Map([
  [1, first],
  [4, second],
]);

test('direct replacement removes the source and the displaced copy', () => {
  const next = place(initial, near, bench, first);
  assert.deepEqual(next, new Map([[4, first]]));
  assert.equal(place(initial, near, a, first), initial);
  assert.equal(place(initial, near, bench, { ...first, id: 3 }).size, 2);
});
test('swap only checks the dragged copy and can displace an incompatible keeper', () => {
  const next = place(initial, near, bench, first, true);
  assert.deepEqual(
    next,
    new Map([
      [1, second],
      [4, first],
    ]),
  );
  assert.equal(place(initial, near, a, second, true), undefined);
  assert.equal(place(initial, near, goal, first, true), undefined);
  const fromGoal = new Map([
    [5, second],
    [4, first],
  ]);
  assert.equal(place(fromGoal, near, bench, second, true).get(5), first);
  assert.equal(initial.get(1), first);
});
test('virtual removal, adjacency, cancellation and stable dirty state', () => {
  const before = signature('ABC', initial);
  const other = { ...first, id: 3 };
  assert.equal(place(initial, near, b, other), undefined);
  assert.equal(place(initial, near, { ...c, isEditable: false }, other), undefined);
  assert.equal(place(initial, near, c, other).size, 3);
  assert.equal(place(initial, near, edge, other).size, 3);
  const moved = place(initial, near, b, first, true);
  assert.notEqual(signature('ABC', moved), before);
  assert.equal(signature('ABC', place(moved, near, a, first, true)), before);
  assert.equal(signature('ABC', initial), before);
  assert.notEqual(signature('abc', initial), before);
});
