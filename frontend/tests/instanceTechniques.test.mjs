import { test } from 'node:test';
import assert from 'node:assert/strict';
import { resolveInstanceTechniques } from '../src/modules/inazuma-tcg/utils/instanceTechniques.ts';

test('variant techniques display even when the model has no extra techniques', () => {
  const learnt = { id: 8, masteryLevel: 2, masteryProgress: 3 };
  assert.deepEqual(resolveInstanceTechniques([8, 9], [], [learnt]), [
    learnt,
    { id: 9, masteryLevel: 0, masteryProgress: 0 },
  ]);
});

test('variant and model techniques are deduplicated and retain instance progress', () => {
  const learnt = { id: 3, masteryLevel: 3, masteryProgress: 0 };
  assert.deepEqual(resolveInstanceTechniques([1, 2], [2, 3], [learnt]), [
    { id: 1, masteryLevel: 0, masteryProgress: 0 },
    { id: 2, masteryLevel: 0, masteryProgress: 0 },
    learnt,
  ]);
});
