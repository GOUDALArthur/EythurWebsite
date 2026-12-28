import test from 'node:test';
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';

const root = new URL('../src/modules/inazuma-tcg/', import.meta.url).pathname.replace(/^\/(.:)/, '$1');
const tradeUrl = pathToFileURL(resolve(root, 'utils/trade.ts')).href;
const mutationUrl = pathToFileURL(resolve(root, 'utils/marketMutation.ts')).href;
const asModule = (code) => 'data:text/javascript;charset=utf-8,' + encodeURIComponent(code);

const hooks = registerHooks({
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
  normalizeCardIdSet,
  sameCardIdSet,
  chunkCardIds,
  groupTradeOffers,
  resolveSectionExpandedState,
  formatTradeCopyBlockReason,
  evaluateTradeOfferSubmit,
  describePendingTradeOfferAction,
  INCOMPATIBLE_COPY_MESSAGE,
  PREVIOUSLY_REJECTED_MESSAGE,
} = await import(tradeUrl);
hooks.deregister();

function makeOffer(id, state, isMine = false, overrides = {}) {
  return {
    id: String(id),
    version: '1',
    state,
    createdAt: '2026-12-26T12:00:00Z',
    updatedAt: '2026-12-26T12:00:00Z',
    isMine,
    canEdit: isMine && state === 'PENDING',
    canWithdraw: isMine && state !== 'REJECTED',
    canValidate: !isMine && state === 'PENDING',
    canAccept: !isMine && state !== 'REJECTED',
    canReject: !isMine && state !== 'REJECTED',
    cards: [{ modelId: '101', matchesPlayed: '0', isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false, techniques: [] }],
    ...overrides,
  };
}

function makeTradeDetail(overrides = {}) {
  return {
    id: '42',
    version: '5',
    state: 'ACTIVE',
    serverTime: '2026-12-26T12:00:00Z',
    beginAt: '2026-12-26T11:30:00Z',
    endAt: '2026-12-26T12:30:00Z',
    isMine: false,
    isParticipating: false,
    favoriteCount: '0',
    isFavorite: false,
    canOffer: true,
    canCancel: false,
    canEditWishes: false,
    cards: [{ modelId: '101', matchesPlayed: '0', isFoil: false, isPrismatic: false, isFullArt: false, isUpgraded: false, isMaxed: false, techniques: [] }],
    wishes: [],
    offers: [],
    ...overrides,
  };
}

test('X02 · 3 grilles ordonnées (VALIDATED/REJECTED/PENDING), offres personnelles en tête, auto-ouverture et repli manuel conservé', () => {
  const offers = [
    makeOffer(1, 'PENDING', false),
    makeOffer(2, 'REJECTED', false),
    makeOffer(3, 'REJECTED', true),
    makeOffer(4, 'VALIDATED', false),
    makeOffer(5, 'REJECTED', true),
    makeOffer(6, 'ACCEPTED', false), // must NEVER produce an ACCEPTED section
    makeOffer(3, 'REJECTED', true),  // duplicate id must be deduplicated
  ];
  const sections = groupTradeOffers(offers);
  assert.deepEqual(
    sections.map((s) => s.state),
    ['VALIDATED', 'REJECTED', 'PENDING'],
    'Ordre strict VALIDATED -> REJECTED -> PENDING, sans ACCEPTED',
  );
  // Personal offers first even when multiple REJECTED belong to current user
  assert.deepEqual(sections[1].offers.map((o) => o.id), ['3', '5', '2']);
  assert.equal(sections[0].defaultOpen, true, 'VALIDATED dépliée par défaut');
  assert.equal(sections[1].defaultOpen, true, 'REJECTED ouverte automatiquement car offre personnelle présente');
  assert.equal(sections[2].defaultOpen, false, 'PENDING repliée par défaut sans offre personnelle');

  // Empty sections omitted
  const onlyPending = groupTradeOffers([makeOffer(10, 'PENDING', false)]);
  assert.deepEqual(onlyPending.map((s) => s.state), ['PENDING']);

  // Preserve manual collapse across simple re-read
  const initial = resolveSectionExpandedState(sections, {}, new Set());
  assert.deepEqual(initial, { VALIDATED: true, REJECTED: true, PENDING: false });
  const manual = new Set(['VALIDATED', 'REJECTED']);
  const afterCollapse = { ...initial, VALIDATED: false, REJECTED: false };
  const afterReread = resolveSectionExpandedState(sections, afterCollapse, manual);
  assert.equal(afterReread.VALIDATED, false, 'Repli manuel VALIDATED conservé');
  assert.equal(afterReread.REJECTED, false, 'Repli manuel REJECTED conservé');
});

test('X05/X06 · identifiants > 2^53 exacts, découpage par paquets <= 16, délai autorisé en offre et motifs d’indisponibilité', () => {
  const big1 = '9007199254740993';
  const big2 = '9007199254740995';
  assert.deepEqual(normalizeCardIdSet([big2, big1, big1, '0', '-5', 'abc']), [big1, big2]);
  assert.equal(sameCardIdSet([big2, big1], [big1, big2]), true);
  assert.equal(sameCardIdSet([big1], [big2]), false);

  // Batching > 16 copies into bounded chunks
  const thirtySeven = Array.from({ length: 37 }, (_, i) => String(1000 + i));
  const chunks = chunkCardIds(thirtySeven, 16);
  assert.deepEqual(chunks.map((c) => c.length), [16, 16, 5]);

  // Cooldown does NOT block a trade offer!
  const copyCooldown = { cardId: '50', modelId: '101', locked: false, availableAt: '2026-12-29T12:00:00Z', instanceNumber: 1, isFavorite: false };
  assert.deepEqual(formatTradeCopyBlockReason(copyCooldown, true, undefined), { blocked: false, icon: 'none', tooltip: '' });
  assert.deepEqual(formatTradeCopyBlockReason(copyCooldown, true, 'COOLDOWN'), { blocked: false, icon: 'none', tooltip: '' });

  // Locked copy -> lock icon
  const copyLocked = { ...copyCooldown, cardId: '51', locked: true };
  assert.equal(formatTradeCopyBlockReason(copyLocked, true, undefined).blocked, true);
  assert.equal(formatTradeCopyBlockReason(copyLocked, true, undefined).icon, 'lock');

  // Seller previously owned copy -> prohibition icon & exact generic wording
  const copyIncomp = formatTradeCopyBlockReason(copyCooldown, true, 'INCOMPATIBLE');
  assert.equal(copyIncomp.blocked, true);
  assert.equal(copyIncomp.icon, 'ban');
  assert.equal(copyIncomp.tooltip, INCOMPATIBLE_COPY_MESSAGE);
});

test('X07/X08 · édition exige un changement d’ensemble d’exemplaires, séparation vérification en cours vs refus antérieur', () => {
  const detail = makeTradeDetail();
  const editing = makeOffer(77, 'PENDING', true, { myAnonymous: false });

  // Permutation of identical set in edit mode -> unchanged (rejected even if anonymity changed!)
  const perm = evaluateTradeOfferSubmit({
    mode: 'edit',
    detail,
    editingOffer: editing,
    selectedIds: ['20', '10'],
    initialIds: ['10', '20'],
    lotLimit: 16,
    hasBlockedSelectedCopy: false,
    exactCheckStatus: 'done',
    exactCheckKey: '10,20',
    exactCheckVersion: '5',
    compatible: true,
    previouslyRejected: false,
    busy: false,
    hasPending: false,
    countdownExpired: false,
  });
  assert.equal(perm.canSubmit, false);
  assert.equal(perm.reason, 'unchanged');

  // Checking in progress is strictly separated from previously_rejected
  const checking = evaluateTradeOfferSubmit({
    mode: 'create',
    detail,
    editingOffer: null,
    selectedIds: ['10', '30'],
    initialIds: [],
    lotLimit: 16,
    hasBlockedSelectedCopy: false,
    exactCheckStatus: 'checking',
    exactCheckKey: '',
    exactCheckVersion: '',
    compatible: true,
    previouslyRejected: false,
    busy: false,
    hasPending: false,
    countdownExpired: false,
  });
  assert.equal(checking.canSubmit, false);
  assert.equal(checking.reason, 'checking');

  // Previously rejected exact set
  const rejected = evaluateTradeOfferSubmit({
    mode: 'create',
    detail,
    editingOffer: null,
    selectedIds: ['30', '10'],
    initialIds: [],
    lotLimit: 16,
    hasBlockedSelectedCopy: false,
    exactCheckStatus: 'done',
    exactCheckKey: '10,30',
    exactCheckVersion: '5',
    compatible: true,
    previouslyRejected: true,
    busy: false,
    hasPending: false,
    countdownExpired: false,
  });
  assert.equal(rejected.canSubmit, false);
  assert.equal(rejected.reason, 'previously_rejected');
  assert.equal(rejected.message, PREVIOUSLY_REJECTED_MESSAGE);

  // Stale version check blocks submission until re-verified
  const staleVer = evaluateTradeOfferSubmit({
    mode: 'create',
    detail: makeTradeDetail({ version: '6' }),
    editingOffer: null,
    selectedIds: ['10', '30'],
    initialIds: [],
    lotLimit: 16,
    hasBlockedSelectedCopy: false,
    exactCheckStatus: 'done',
    exactCheckKey: '10,30',
    exactCheckVersion: '5',
    compatible: true,
    previouslyRejected: false,
    busy: false,
    hasPending: false,
    countdownExpired: false,
  });
  assert.equal(staleVer.canSubmit, false);
  assert.equal(staleVer.reason, 'check_stale');

  // Valid new set
  const valid = evaluateTradeOfferSubmit({
    mode: 'edit',
    detail,
    editingOffer: editing,
    selectedIds: ['10', '30'],
    initialIds: ['10', '20'],
    lotLimit: 16,
    hasBlockedSelectedCopy: false,
    exactCheckStatus: 'done',
    exactCheckKey: '10,30',
    exactCheckVersion: '5',
    compatible: true,
    previouslyRejected: false,
    busy: false,
    hasPending: false,
    countdownExpired: false,
  });
  assert.equal(valid.canSubmit, true);
  assert.equal(valid.reason, 'ok');
});

test('X15 · description explicite de chaque action d’offre en attente sur le périmètre trades/{id}', () => {
  const scope = 'trades/42';
  const mk = (path) => ({ account: 'a', scope, operationId: 'op', path, body: '{}', expires: 0 });
  assert.match(describePendingTradeOfferAction(scope, mk('trades/42/offers')) ?? '', /proposition/);
  assert.match(describePendingTradeOfferAction(scope, mk('trades/42/offers/9/edit')) ?? '', /Modification.*#9/);
  assert.match(describePendingTradeOfferAction(scope, mk('trades/42/offers/9/withdraw')) ?? '', /Retrait.*#9/);
  assert.match(describePendingTradeOfferAction(scope, mk('trades/42/offers/9/validate')) ?? '', /Validation.*#9/);
  assert.match(describePendingTradeOfferAction(scope, mk('trades/42/offers/9/reject')) ?? '', /Refus.*#9/);
  assert.match(describePendingTradeOfferAction(scope, mk('trades/42/offers/9/accept')) ?? '', /Acceptation.*#9/);
  assert.equal(describePendingTradeOfferAction(scope, mk('trades/42/cancel')), null);
  assert.equal(describePendingTradeOfferAction(scope, mk('trades/42/wishes')), null);
});
