import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  representative,
  representatives,
  renderCard,
  eligible,
  toggleSlot,
} from '../src/modules/inazuma-tcg/utils/fusion.ts';

const finishes = [7, 6, 5, 3, 4, 2, 1, 0].map((mask, id) => ({
  id,
  modelId: 1,
  isLocked: false,
  isFullArt: Boolean(mask & 4),
  isFoil: Boolean(mask & 2),
  isPrismatic: Boolean(mask & 1),
}));

test('Ordre total, égalités stables et absence de cumul artificiel', () => {
  for (const [i, best] of finishes.entries()) {
    for (const other of finishes.slice(i + 1)) {
      assert.equal(representative([other, best]), best);
      assert.equal(representative([best, other]), best);
    }
    assert.equal(representatives([best, { ...best, id: 99 }]).get(1), best);
  }
  const model = Object.freeze({ id: 1, canBeFullArt: true });
  assert.equal(renderCard(model).isFullArt, false);
  assert.equal(renderCard(model, finishes[3]).isFullArt, false);
  assert.equal(model.isFoil, undefined);
});

test('Éligibilité indépendante du stock, des favoris et de la progression', () => {
  for (const card of [{ canBeFullArt: true }, { canBeFullArt: false }]) {
    for (const c of finishes) {
      assert.equal(eligible({ ...c, card, isLocked: true }), false);
      assert.equal(
        eligible({ ...c, card, isFavorite: true, isMaxed: true }),
        !(c.isPrismatic && c.isFoil && (c.isFullArt || !card.canBeFullArt)),
      );
    }
  }
});

test('Le premier trou est comblé sans décaler les cartes suivantes', () => {
  const slots = [1, 2, 3];
  toggleSlot(slots, 4);
  assert.deepEqual(slots, [1, 2, 3]);
  toggleSlot(slots, 2);
  assert.deepEqual(slots, [1, null, 3]);
  toggleSlot(slots, 5);
  assert.deepEqual(slots, [1, 5, 3]);
});
