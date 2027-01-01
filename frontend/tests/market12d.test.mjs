import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { registerHooks, stripTypeScriptTypes } from 'node:module';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';
import { ref, shallowRef, computed, watch, reactive, effectScope } from 'vue';
import { setImmediate as flush } from 'node:timers/promises';
import {
  describeQuantityError,
  maximumFor,
  validQuantity,
  wishMax,
  lotKey,
} from '../src/modules/inazuma-tcg/utils/marketLot.ts';
import { techniquePreviews, unitCount, sortMarketCards } from '../src/modules/inazuma-tcg/utils/market.ts';
import {
  LEARNING_ALL_RESERVED_MESSAGE,
  LEARNING_NONE_OWNED_MESSAGE,
  LEARNING_UNKNOWN_UNAVAILABLE_MESSAGE,
  resolveLearningEmptyState,
} from '../src/modules/inazuma-tcg/utils/techniqueLearning.ts';

const root = new URL('../src/modules/inazuma-tcg/', import.meta.url).pathname.replace(/^\/(.:)/, '$1');
const tradeUrl = pathToFileURL(resolve(root, 'utils/trade.ts')).href;
const mutationUrl = pathToFileURL(resolve(root, 'utils/marketMutation.ts')).href;
const asModule = (code) => 'data:text/javascript;charset=utf-8,' + encodeURIComponent(code);

registerHooks({
  resolve(specifier, context, next) {
    if (context.parentURL === tradeUrl && specifier === './marketMutation') {
      return { url: mutationUrl, shortCircuit: true };
    }
    if (context.parentURL === mutationUrl) {
      if (specifier === 'vue') {
        return { url: asModule('export const ref = v => ({ value: v }); export const onBeforeUnmount = () => {};'), shortCircuit: true };
      }
      if (specifier === '../stores/marketStore') {
        return { url: asModule('export const useMarketStore = () => ({})'), shortCircuit: true };
      }
      if (specifier === '../services/marketService') {
        return { url: asModule('export const issueMarketOperation = async () => ({}); export const submitMarket = async () => ({ ok: true });'), shortCircuit: true };
      }
    }
    return next(specifier, context);
  },
});

const {
  evaluateTradeOfferSubmit,
  formatTradeTechniqueBlockReason,
  hasBlockedTechniqueRow,
  normalizeUnavailableTechniques,
} = await import(tradeUrl);

const row = (id, quantity) => ({ techniqueCardId: String(id), quantity: String(quantity) });
const stock = [{ techniqueCardId: '1', isAvailable: true, quantityPublishable: 14, quantityTradable: 16 }];

test('D01 same numeric ID has independent ranks', () => {
  const [tech] = techniquePreviews([row(1, 14)]);
  const player = { modelId: '1', isFullArt: false, isFoil: false, isPrismatic: false };
  assert.deepEqual(sortMarketCards([player, tech], new Map([['1', 1], ['T:1', 2]])), [tech, player]);
});

test('D02 visible quantity is counted in full', () => {
  assert.equal(16 - unitCount(techniquePreviews([row(1, 14)])), 2);
  // 5-line lot of 16 where top 3 fan lines total 12+1+1=14 -> 2 hidden units (+2)
  const fiveLines = techniquePreviews([row(1, 12), row(2, 1), row(3, 1), row(4, 1), row(5, 1)]);
  const ranks = new Map([['T:1', 5], ['T:2', 4], ['T:3', 4], ['T:4', 3], ['T:5', 2]]);
  const fan = sortMarketCards(fiveLines, ranks).slice(0, 3);
  assert.equal(unitCount(fiveLines), 16);
  assert.equal(unitCount(fan), 14);
  assert.equal(unitCount(fiveLines) - unitCount(fan), 2);
});

test('D02 existing amount is replaceable and delayed units can be offered', () => {
  const rows = [row(1, 14), row(2, 1)];
  assert.equal(maximumFor('1', rows, stock, 16, 'publish'), 14n);
  assert.equal(maximumFor('1', rows, stock, 16, 'offer'), 15n);
  assert.equal(maximumFor('1', [], stock, 1, 'publish'), 1n);
  assert.equal(maximumFor('1', [], stock, 0, 'publish'), 0n);
  assert.equal(validQuantity('17', 16n), false);
  assert.equal(validQuantity('16', 16n), true);
});

test('D02 exact wishes and distinct key ceiling', () => {
  const rows = Array.from({ length: 16 }, (_, i) => row(i + 1, 34));
  assert.equal(maximumFor('1', rows, [], 16, 'wish'), wishMax);
  assert.equal(maximumFor('17', rows, [], 16, 'wish'), 0n);
  for (const n of ['0', '+1', '-1', '1.0', '01', '1e2', '9223372036854775808']) assert.equal(validQuantity(n, wishMax), false);
  for (const n of ['34', '9223372036854775807']) assert.equal(validQuantity(n, wishMax), true);
  assert.equal(lotKey(rows), lotKey([...rows].reverse()));
  assert.notEqual(lotKey([row(1, 1)]), lotKey([row(1, 2)]));
});

test('12D-reprise unavailableTechniques reasons stay accessible and never disclose seller stock', () => {
  const cap = formatTradeTechniqueBlockReason('CAPACITY');
  assert.equal(cap.blocked, true);
  assert.ok(cap.message.length > 0);
  assert.ok(!/\d|stock|cumul|obtenu|vendeur/i.test(cap.message), `Must not leak seller stock: ${cap.message}`);

  const ins = formatTradeTechniqueBlockReason('INSUFFICIENT');
  assert.equal(ins.blocked, true);
  assert.ok(ins.message.length > 0);

  const inc = formatTradeTechniqueBlockReason('INCOMPATIBLE');
  assert.equal(inc.blocked, true);
  assert.ok(inc.message.length > 0);

  assert.deepEqual(formatTradeTechniqueBlockReason(undefined), { blocked: false, message: '' });

  const normalized = normalizeUnavailableTechniques({
    '207': 'CAPACITY',
    '9007199254740993': 'INSUFFICIENT',
    'bad': 'CAPACITY',
    '208': 'UNKNOWN',
  });
  assert.deepEqual(normalized, { '207': 'CAPACITY', '9007199254740993': 'INSUFFICIENT' });
  assert.equal(hasBlockedTechniqueRow([row(207, 2)], normalized), true);
  assert.equal(hasBlockedTechniqueRow([row(207, 1)], {}), false);
});

test('12D-reprise evaluateTradeOfferSubmit blocks server unavailableTechniques and clears after correction', () => {
  const detail = {
    id: '1',
    version: '3',
    state: 'ACTIVE',
    isMine: false,
    canOffer: true,
    cards: [],
    techniques: [{ techniqueCardId: '201', quantity: '1' }],
    wishes: [],
    offers: [],
  };
  const editingOffer = {
    id: '9',
    version: '1',
    state: 'PENDING',
    isMine: true,
    canEdit: true,
    cards: [],
    techniques: [row(207, 1)],
  };

  // Create pure technique offer blocked by CAPACITY despite compatible=true and unavailable={}
  const keyX2 = lotKey([row(207, 2)]);
  const blockedCreate = evaluateTradeOfferSubmit({
    mode: 'create',
    detail,
    editingOffer: null,
    techniqueUnits: 2,
    techniqueKey: keyX2,
    initialTechniqueKey: '',
    selectedIds: [],
    initialIds: [],
    lotLimit: 16,
    hasBlockedSelectedCopy: false,
    hasInvalidTechniqueInput: false,
    hasServerBlockedTechnique: true,
    exactCheckStatus: 'done',
    exactCheckKey: keyX2,
    exactCheckVersion: '3',
    compatible: true,
    previouslyRejected: false,
    busy: false,
    hasPending: false,
    countdownExpired: false,
  });
  assert.equal(blockedCreate.canSubmit, false);
  assert.equal(blockedCreate.reason, 'technique_blocked');

  // After lowering x2 -> x1 and fresh exact check with empty unavailableTechniques -> allowed!
  const keyX1 = lotKey([row(207, 1)]);
  const allowedAfterFix = evaluateTradeOfferSubmit({
    mode: 'create',
    detail,
    editingOffer: null,
    techniqueUnits: 1,
    techniqueKey: keyX1,
    initialTechniqueKey: '',
    selectedIds: [],
    initialIds: [],
    lotLimit: 16,
    hasBlockedSelectedCopy: false,
    hasInvalidTechniqueInput: false,
    hasServerBlockedTechnique: false,
    exactCheckStatus: 'done',
    exactCheckKey: keyX1,
    exactCheckVersion: '3',
    compatible: true,
    previouslyRejected: false,
    busy: false,
    hasPending: false,
    countdownExpired: false,
  });
  assert.equal(allowedAfterFix.canSubmit, true);
  assert.equal(allowedAfterFix.reason, 'ok');

  // Edit mixed offer (player copy #207 + technique #207) blocked by CAPACITY on technique #207
  const mixedKey = '207' + keyX2;
  const blockedEditMixed = evaluateTradeOfferSubmit({
    mode: 'edit',
    detail,
    editingOffer,
    techniqueUnits: 2,
    techniqueKey: keyX2,
    initialTechniqueKey: lotKey([row(207, 1)]),
    selectedIds: ['207'],
    initialIds: [],
    lotLimit: 16,
    hasBlockedSelectedCopy: false,
    hasInvalidTechniqueInput: false,
    hasServerBlockedTechnique: true,
    exactCheckStatus: 'done',
    exactCheckKey: mixedKey,
    exactCheckVersion: '3',
    compatible: true,
    previouslyRejected: false,
    busy: false,
    hasPending: false,
    countdownExpired: false,
  });
  assert.equal(blockedEditMixed.canSubmit, false);
  assert.equal(blockedEditMixed.reason, 'technique_blocked');

  // Invalid raw draft input blocks submit (no silent revert)
  const invalidDraft = evaluateTradeOfferSubmit({
    mode: 'create',
    detail,
    editingOffer: null,
    techniqueUnits: 1,
    techniqueKey: keyX1,
    initialTechniqueKey: '',
    selectedIds: [],
    initialIds: [],
    lotLimit: 16,
    hasBlockedSelectedCopy: false,
    hasInvalidTechniqueInput: true,
    hasServerBlockedTechnique: false,
    exactCheckStatus: 'done',
    exactCheckKey: keyX1,
    exactCheckVersion: '3',
    compatible: true,
    previouslyRejected: false,
    busy: false,
    hasPending: false,
    countdownExpired: false,
  });
  assert.equal(invalidDraft.canSubmit, false);
  assert.equal(invalidDraft.reason, 'technique_invalid');
});

test('12D-reprise describeQuantityError handles zero maximum without impossible range', () => {
  const zeroOffer = describeQuantityError('1', 0n, { mode: 'offer' });
  assert.ok(!zeroOffer.includes('1 à 0'), `Impossible range message: ${zeroOffer}`);
  assert.ok(zeroOffer.toLowerCase().includes('retirez'));

  const zeroWish = describeQuantityError('1', 0n, { mode: 'wish' });
  assert.ok(!zeroWish.includes('1 à 0'), `Impossible range message: ${zeroWish}`);

  const excludedMsg = describeQuantityError('1', 0n, { excluded: true, mode: 'offer' });
  assert.ok(excludedMsg.toLowerCase().includes('lot adverse'));

  const overMax = describeQuantityError('9223372036854775808', wishMax, { mode: 'wish' });
  assert.ok(overMax.includes('9\u202F223\u202F372\u202F036\u202F854\u202F775\u202F807'));
});

test('12D-cloture D03 resolveLearningEmptyState distinguishes none owned, all reserved, other free edition, bound usable and unknown state', () => {
  // 1) Zero held (single or multiple editions, including previously obtained then sold/consumed H=0, O=2)
  assert.deepEqual(
    resolveLearningEmptyState(
      [
        { id: 208, techniqueId: 8, quantityObtained: 0, quantityHeld: 0, quantityReserved: 0, quantityLearnable: 0 },
        { id: 209, techniqueId: 8, quantityObtained: 2, quantityHeld: 0, quantityReserved: 0, quantityLearnable: 0 },
      ],
      8,
    ),
    { kind: 'none_owned', message: LEARNING_NONE_OWNED_MESSAGE },
  );
  assert.deepEqual(resolveLearningEmptyState([], 8), {
    kind: 'none_owned',
    message: LEARNING_NONE_OWNED_MESSAGE,
  });

  // 2) All held units reserved (single edition 208: H=2, R=2, L=0, or across multiple editions)
  assert.deepEqual(
    resolveLearningEmptyState(
      [
        { id: 208, techniqueId: 8, quantityObtained: 2, quantityHeld: 2, quantityReserved: 2, quantityBound: 0, quantityLearnable: 0 },
        { id: 209, techniqueId: 8, quantityObtained: 0, quantityHeld: 0, quantityReserved: 0, quantityBound: 0, quantityLearnable: 0 },
      ],
      8,
    ),
    { kind: 'all_reserved', message: LEARNING_ALL_RESERVED_MESSAGE },
  );
  assert.deepEqual(
    resolveLearningEmptyState(
      [
        { id: 208, techniqueId: 8, quantityObtained: 1, quantityHeld: 1, quantityReserved: 1, quantityLearnable: 0 },
        { id: 209, techniqueId: 8, quantityObtained: 1, quantityHeld: 1, quantityReserved: 1, quantityLearnable: 0 },
      ],
      8,
    ),
    { kind: 'all_reserved', message: LEARNING_ALL_RESERVED_MESSAGE },
  );

  // 3) Another edition of the same technique is free -> usable (not empty)
  assert.deepEqual(
    resolveLearningEmptyState(
      [
        { id: 208, techniqueId: 8, quantityObtained: 2, quantityHeld: 2, quantityReserved: 2, quantityLearnable: 0 },
        { id: 209, techniqueId: 8, quantityObtained: 1, quantityHeld: 1, quantityReserved: 0, quantityLearnable: 1 },
      ],
      8,
    ),
    { kind: 'available', message: null },
  );

  // 4) Bound non-reserved unit remains usable (H=2, R=1, B=1 -> L=1, never subtract reservations twice)
  assert.deepEqual(
    resolveLearningEmptyState(
      [
        { id: 208, techniqueId: 8, quantityObtained: 2, quantityHeld: 2, quantityReserved: 1, quantityBound: 1, quantityLearnable: 1 },
      ],
      8,
    ),
    { kind: 'available', message: null },
  );

  // 5) Unknown or inconsistent state never falsely claims non-ownership
  assert.deepEqual(resolveLearningEmptyState(null, 8), {
    kind: 'unknown',
    message: LEARNING_UNKNOWN_UNAVAILABLE_MESSAGE,
  });
  assert.deepEqual(
    resolveLearningEmptyState(
      [{ id: 208, techniqueId: 8, quantityHeld: 2, quantityReserved: undefined, quantityLearnable: undefined }],
      8,
    ),
    { kind: 'unknown', message: LEARNING_UNKNOWN_UNAVAILABLE_MESSAGE },
  );
  assert.deepEqual(
    resolveLearningEmptyState(
      [{ id: 208, techniqueId: 8, quantityHeld: 2, quantityReserved: 0, quantityLearnable: 0 }],
      8,
    ),
    { kind: 'unknown', message: LEARNING_UNKNOWN_UNAVAILABLE_MESSAGE },
  );
  assert.notEqual(
    resolveLearningEmptyState([{ id: 208, techniqueId: 8 }], 8).message,
    LEARNING_NONE_OWNED_MESSAGE,
  );

  // 6) Unrelated technique editions are ignored when techniqueId is specified
  assert.deepEqual(
    resolveLearningEmptyState(
      [
        { id: 208, techniqueId: 8, quantityHeld: 2, quantityReserved: 2, quantityLearnable: 0 },
        { id: 210, techniqueId: 9, quantityHeld: 3, quantityReserved: 0, quantityLearnable: 3 },
      ],
      8,
    ),
    { kind: 'all_reserved', message: LEARNING_ALL_RESERVED_MESSAGE },
  );
});

test('12D-cloture D03 PlayerCardDetail chooses empty message before filtering and never double-subtracts reservations', async (t) => {
  const scope = effectScope();
  t.after(() => scope.stop());

  const url = new URL('../src/modules/inazuma-tcg/components/PlayerCardDetail.vue', import.meta.url);
  const script = readFileSync(url, 'utf8').split('<script setup lang="ts">')[1].split('</script>')[0];
  const source = stripTypeScriptTypes(script.replace(/^import .*$/gm, ''));
  const auth = reactive({ user: { id: 'user-beta' } });
  const props = reactive({ card: { id: 202 } });
  let nextCards = [];
  const empty = () => ({});
  const bindings = {
    ref,
    shallowRef,
    computed,
    watch,
    onMounted: empty,
    defineEmits: empty,
    defineProps: () => props,
    withDefaults: (p) => p,
    useAuthStore: () => auth,
    usePlayerStore: empty,
    usePositionStore: empty,
    useTeamStore: empty,
    useElementStore: empty,
    useTechniqueStore: empty,
    useMarketSignalStore: () => reactive({ inventoryVersion: 0, bumpInventory: empty }),
    getImageUrl: String,
    fetchCardsByPlayerId: async () => [],
    fetchCardsByTechniqueId: async () => nextCards,
    fetchInventoryByPlayerCardId: async () => [{ id: 302, card: { id: 202 }, techniquesLearnt: [] }],
    fetchUserData: async () => ({ token: 10 }),
    learnTechnique: async () => ({}),
    setUserCardFavorite: async () => ({ isFavorite: false }),
    pendingStock: () => null,
    resolveLearningEmptyState,
  };
  const ui = scope.run(() =>
    Function(
      ...Object.keys(bindings),
      source +
        '\nreturn { userCardId, openLearningPanel, techniqueCardsForLearning, learningEmptyState, learningEmptyMessage, isLoadingTechniques, learningError }',
    )(...Object.values(bindings)),
  );
  await flush();
  ui.userCardId.value = 302;

  // All reserved (edition 208 H=2, R=2, L=0)
  nextCards = [{ id: 208, techniqueId: 8, quantityObtained: 2, quantityHeld: 2, quantityReserved: 2, quantityBound: 0, quantityLearnable: 0 }];
  await ui.openLearningPanel({ id: 8, name: 'Tir Glacial de la Tempête', learningTokenCost: 2 });
  assert.equal(ui.techniqueCardsForLearning.value.length, 0);
  assert.equal(ui.learningEmptyState.value.kind, 'all_reserved');
  assert.equal(ui.learningEmptyMessage.value, LEARNING_ALL_RESERVED_MESSAGE);

  // Zero held
  nextCards = [{ id: 208, techniqueId: 8, quantityObtained: 0, quantityHeld: 0, quantityReserved: 0, quantityBound: 0, quantityLearnable: 0 }];
  await ui.openLearningPanel({ id: 8, name: 'Tir Glacial de la Tempête', learningTokenCost: 2 });
  assert.equal(ui.techniqueCardsForLearning.value.length, 0);
  assert.equal(ui.learningEmptyState.value.kind, 'none_owned');
  assert.equal(ui.learningEmptyMessage.value, LEARNING_NONE_OWNED_MESSAGE);

  // Another edition free (#208 all reserved, #209 free)
  nextCards = [
    { id: 208, techniqueId: 8, quantityObtained: 2, quantityHeld: 2, quantityReserved: 2, quantityLearnable: 0 },
    { id: 209, techniqueId: 8, quantityObtained: 1, quantityHeld: 1, quantityReserved: 0, quantityLearnable: 1 },
  ];
  await ui.openLearningPanel({ id: 8, name: 'Tir Glacial de la Tempête', learningTokenCost: 2 });
  assert.deepEqual(ui.techniqueCardsForLearning.value.map((c) => [c.id, c.quantityLearnable]), [[209, 1]]);
  assert.equal(ui.learningEmptyState.value.kind, 'available');

  // Bound non-reserved unit usable (H=2, R=1, B=1 -> L=1, no double subtraction)
  nextCards = [{ id: 208, techniqueId: 8, quantityObtained: 2, quantityHeld: 2, quantityReserved: 1, quantityBound: 1, quantityLearnable: 1 }];
  await ui.openLearningPanel({ id: 8, name: 'Tir Glacial de la Tempête', learningTokenCost: 2 });
  assert.deepEqual(ui.techniqueCardsForLearning.value.map((c) => [c.id, c.quantityLearnable]), [[208, 1]]);
  assert.equal(ui.learningEmptyState.value.kind, 'available');

  // Unknown exact state never falsely concludes non-ownership
  nextCards = [{ id: 208, techniqueId: 8, quantityHeld: 2 }];
  await ui.openLearningPanel({ id: 8, name: 'Tir Glacial de la Tempête', learningTokenCost: 2 });
  assert.equal(ui.techniqueCardsForLearning.value.length, 0);
  assert.equal(ui.learningEmptyState.value.kind, 'unknown');
  assert.equal(ui.learningEmptyMessage.value, LEARNING_UNKNOWN_UNAVAILABLE_MESSAGE);
});
