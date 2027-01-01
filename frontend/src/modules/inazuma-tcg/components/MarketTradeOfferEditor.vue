<script setup lang="ts">
import MarketTechniquePicker from './MarketTechniquePicker.vue';
import type { MarketTechniqueQty, MarketTechniqueInventoryItem } from '../types/market';
import { lotKey, maximumFor, validQuantity } from '../utils/marketLot';
import { unitCount, techniquePreviews } from '../utils/market';
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import {
  checkTradeSelection,
  inventory,
  type MarketCopy,
  type TradeCardBlockReason,
  type TradeTechniqueBlockReason,
} from '../services/marketService';
import { useMarketStore } from '../stores/marketStore';
import type { MarketPreviewCard, TradeDetailResponse, TradeOfferDetail } from '../types/market';
import { readAccountAnonymousPref, writeAccountAnonymousPref } from '../utils/auction';
import {
  canonicalSelectionKey,
  chunkCardIds,
  evaluateTradeOfferSubmit,
  formatTradeCopyBlockReason,
  hasBlockedTechniqueRow,
  INCOMPATIBLE_COPY_MESSAGE,
  normalizeCardIdSet,
  normalizeUnavailableTechniques,
  PREVIOUSLY_REJECTED_MESSAGE,
} from '../utils/trade';
import ConfirmationDialog from './ConfirmationDialog.vue';
import MarketCardThumb from './MarketCardThumb.vue';
import MarketTradeLotComparison from './MarketTradeLotComparison.vue';
import PlayerCardSelector from './PlayerCardSelector.vue';
import UserCardList from './UserCardList.vue';

const props = withDefaults(
  defineProps<{
    detail: TradeDetailResponse;
    mode: 'create' | 'edit';
    editingOffer: TradeOfferDetail | null;
    busy: boolean;
    hasPending: boolean;
    countdownExpired?: boolean;
  }>(),
  { countdownExpired: false },
);

const emit = defineEmits<{
  cancel: [];
  submit: [payload: {
    mode: 'create' | 'edit';
    adId: string;
    version: string;
    offerId?: string;
    offerVersion?: string;
    cards: string[];
    techniques: MarketTechniqueQty[];
    anonymous: boolean;
  }];
}>();

const store = useMarketStore();
const account = store.accountId ?? '';
const adId = props.detail.id;

// Zero draft persistence: strictly local reactive state in memory only!
const initialIds = computed<string[]>(() =>
  props.mode === 'edit' && props.editingOffer
    ? normalizeCardIdSet(
        props.editingOffer.cards
          .map((c) => c.userCardId)
          .filter((id): id is string => typeof id === 'string'),
      )
    : [],
);

const initialTechniques = props.mode === 'edit' ? props.editingOffer?.techniques ?? [] : [];
const techRows = ref<MarketTechniqueQty[]>(initialTechniques.map(({ techniqueCardId, quantity }) => ({ techniqueCardId, quantity })));
import { useStockDeadline } from '../utils/useStockDeadline';
const scheduleStock = useStockDeadline(() => void loadInventory());
const techStock = ref<MarketTechniqueInventoryItem[]>([]);
const selectedIds = ref<string[]>([...initialIds.value]);
const used = computed(() => selectedIds.value.length + unitCount(techRows.value));
const techUnitTotal = computed(() => unitCount(techRows.value));
const activeFamily = ref<'PLAYER' | 'TECHNIQUE'>(
  initialIds.value.length === 0 && initialTechniques.length > 0 ? 'TECHNIQUE' : 'PLAYER',
);
const hasInvalidTechInput = ref(false);
const anonymous = ref<boolean>(
  props.mode === 'edit' && props.editingOffer
    ? Boolean(props.editingOffer.myAnonymous)
    : readAccountAnonymousPref(account),
);

const stock = ref<MarketCopy[]>([]);
const lotLimit = ref(16);
const loadingInventory = ref(false);
const inventoryError = ref('');

// Modal picker refs
const picker = ref<InstanceType<typeof PlayerCardSelector> | null>(null);
const copyDialog = ref<HTMLDialogElement | null>(null);
const selectedModelId = ref('');

// Per-version eligibility caches (invalidated automatically when account/adId/version changes)
const checkedCopyIds = ref<Set<string>>(new Set());
const serverBlocks = ref<Map<string, TradeCardBlockReason>>(new Map());
const compatible = ref<boolean | null>(null);
const checkingModelCopies = ref(false);
const modelCheckError = ref('');

// Exact selection check state (strictly separated from candidate-batch checks!)
const exactCheckStatus = ref<'idle' | 'checking' | 'done' | 'error'>('idle');
const exactCheckKey = ref('');
const exactCheckVersion = ref('');
const previouslyRejected = ref(false);
const serverTechBlocks = ref<Record<string, TradeTechniqueBlockReason>>({});

// Deduplication of in-flight/cached exact checks per (version, key)
const exactCheckCache = new Map<
  string,
  {
    compatible: boolean;
    previouslyRejected: boolean;
    unavailable: Record<string, TradeCardBlockReason>;
    unavailableTechniques: Record<string, TradeTechniqueBlockReason>;
  }
>();
const inFlightExact = new Map<string, Promise<void>>();
const inFlightBatch = new Map<string, Promise<void>>();

// Confirmation dialog state (freezes exact snapshot at confirm open)
const confirmSnapshot = ref<{
  adId: string;
  version: string;
  offerId?: string;
  offerVersion?: string;
  cards: string[];
    techniques: MarketTechniqueQty[];
  anonymous: boolean;
} | null>(null);
const versionNotice = ref('');

let invGen = 0;
let checkGen = 0;
let modelCheckGen = 0;
let exactAbort: AbortController | null = null;
let modelAbort: AbortController | null = null;
let alive = true;

function resetVersionCaches() {
  checkGen++;
  modelCheckGen++;
  exactAbort?.abort();
  modelAbort?.abort();
  exactAbort = null;
  modelAbort = null;
  checkedCopyIds.value = new Set();
  serverBlocks.value = new Map();
  compatible.value = null;
  checkingModelCopies.value = false;
  modelCheckError.value = '';
  exactCheckStatus.value = 'idle';
  exactCheckKey.value = '';
  exactCheckVersion.value = '';
  previouslyRejected.value = false;
  serverTechBlocks.value = {};
  exactCheckCache.clear();
  inFlightExact.clear();
  inFlightBatch.clear();
}

const copiesById = computed(() => new Map(stock.value.map((c) => [c.cardId, c])));

const ownedModels = computed(() =>
  Array.from(new Set(stock.value.map((c) => c.modelId))).flatMap((id) => store.toRenderedCard(id) ?? []),
);

function copyBlockInfo(copyId: string) {
  const copy = copiesById.value.get(copyId);
  const knownModel = Boolean(copy && store.modelsById.has(copy.modelId));
  return formatTradeCopyBlockReason(copy, knownModel, serverBlocks.value.get(copyId));
}

function copyReasonText(copyId: string): string {
  const info = copyBlockInfo(copyId);
  if (!info.blocked) return '';
  if (info.icon === 'lock') return `🔒 ${info.tooltip}`;
  if (info.icon === 'ban') return `⛔ ${info.tooltip}`;
  return info.tooltip;
}

const hasBlockedSelectedCopy = computed(() =>
  selectedIds.value.some((id) => copyBlockInfo(id).blocked),
);

const hasLocallyBlockedTechnique = computed(() =>
  techRows.value.some(
    (t) =>
      props.detail.techniques?.some((o) => o.techniqueCardId === t.techniqueCardId) ||
      !validQuantity(
        t.quantity,
        maximumFor(
          t.techniqueCardId,
          techRows.value,
          techStock.value,
          lotLimit.value - selectedIds.value.length,
          'offer',
        ),
      ),
  ),
);

const currentSelectionKey = computed(() => canonicalSelectionKey(selectedIds.value) + lotKey(techRows.value));

const activeServerTechBlocks = computed<Record<string, TradeTechniqueBlockReason>>(() => {
  if (
    exactCheckStatus.value !== 'done' ||
    exactCheckKey.value !== currentSelectionKey.value ||
    exactCheckVersion.value !== props.detail.version
  ) {
    return {};
  }
  return serverTechBlocks.value;
});

const hasServerBlockedTechnique = computed(() =>
  hasBlockedTechniqueRow(techRows.value, activeServerTechBlocks.value),
);

const hasAnyTechniqueProblem = computed(
  () => hasInvalidTechInput.value || hasLocallyBlockedTechnique.value || hasServerBlockedTechnique.value,
);

const validation = computed(() =>
  evaluateTradeOfferSubmit({
    mode: props.mode,
    detail: props.detail,
    editingOffer: props.editingOffer,
    techniqueUnits: unitCount(techRows.value),
    techniqueKey: lotKey(techRows.value),
    initialTechniqueKey: lotKey(initialTechniques),
    selectedIds: selectedIds.value,
    initialIds: initialIds.value,
    lotLimit: lotLimit.value,
    hasBlockedSelectedCopy: hasBlockedSelectedCopy.value || hasLocallyBlockedTechnique.value,
    hasInvalidTechniqueInput: hasInvalidTechInput.value,
    hasServerBlockedTechnique: hasServerBlockedTechnique.value,
    exactCheckStatus: exactCheckStatus.value,
    exactCheckKey: exactCheckKey.value,
    exactCheckVersion: exactCheckVersion.value,
    compatible: compatible.value,
    previouslyRejected: previouslyRejected.value,
    busy: props.busy || loadingInventory.value || Boolean(inventoryError.value),
    hasPending: props.hasPending,
    countdownExpired: props.countdownExpired,
  }),
);

const selectedPreviewCards = computed<MarketPreviewCard[]>(() =>
  selectedIds.value.map((id) => {
    const copy = copiesById.value.get(id);
    if (copy) {
      return {
        modelId: copy.modelId,
        isFoil: copy.isFoil,
        isPrismatic: copy.isPrismatic,
        isFullArt: copy.isFullArt,
        isUpgraded: copy.isUpgraded,
        isMaxed: copy.isMaxed,
      };
    }
    const fallback = props.editingOffer?.cards.find((c) => c.userCardId === id);
    return (
      fallback ?? {
        modelId: '0',
        isFoil: false,
        isPrismatic: false,
        isFullArt: false,
        isUpgraded: false,
        isMaxed: false,
      }
    );
  }),
);

// Rows for UserCardList inside model copy dialog
const modelRows = computed(() =>
  stock.value
    .filter((c) => c.modelId === selectedModelId.value)
    .map((c, idx) => ({ ...c, id: idx + 1, techniquesLearnt: [] })),
);

const modelRowReasons = computed(
  () =>
    new Map(
      modelRows.value.map((r) => {
        const text = copyReasonText(r.cardId);
        if (text) return [r.id, text] as const;
        if (checkingModelCopies.value && !r.locked && !checkedCopyIds.value.has(r.cardId)) {
          return [r.id, 'Vérification…'] as const;
        }
        return [r.id, ''] as const;
      }),
    ),
);

const modelRowDisabled = computed(
  () =>
    new Set(
      modelRows.value
        .filter((r) => {
          const isSelected = selectedIds.value.includes(r.cardId);
          if (isSelected) return false; // Always allow removing an already selected copy!
          if (used.value >= lotLimit.value) return true;
          if (copyBlockInfo(r.cardId).blocked) return true;
          if (checkingModelCopies.value && !r.locked && !checkedCopyIds.value.has(r.cardId)) return true;
          return false;
        })
        .map((r) => r.id),
    ),
);

const modelDonorIds = computed(
  () => new Set(modelRows.value.filter((r) => selectedIds.value.includes(r.cardId)).map((r) => r.id)),
);

function recordCandidateResult(
  batchIds: readonly string[],
  res: { compatible: boolean; unavailable: Record<string, TradeCardBlockReason> },
) {
  compatible.value = res.compatible;
  const nextChecked = new Set(checkedCopyIds.value);
  const nextBlocks = new Map(serverBlocks.value);
  for (const id of batchIds) {
    nextChecked.add(id);
    if (res.unavailable[id]) {
      nextBlocks.set(id, res.unavailable[id]);
    } else {
      nextBlocks.delete(id);
    }
  }
  checkedCopyIds.value = nextChecked;
  serverBlocks.value = nextBlocks;
}

/**
 * Checks a group of candidate copies (e.g. for a picked model) in bounded chunks <= lotLimit.
 * CRITICAL: NEVER uses batch `previouslyRejected` to qualify the final selection!
 */
async function checkCandidateCopies(candidateIds: readonly string[]): Promise<boolean> {
  const version = props.detail.version;
  const toCheck = normalizeCardIdSet(candidateIds).filter((id) => {
    const copy = copiesById.value.get(id);
    return copy && !copy.locked && !checkedCopyIds.value.has(id);
  });
  if (toCheck.length === 0) return true;

  const gen = ++modelCheckGen;
  modelAbort?.abort();
  modelAbort = new AbortController();
  const signal = modelAbort.signal;
  checkingModelCopies.value = true;
  modelCheckError.value = '';

  const batches = chunkCardIds(toCheck, lotLimit.value);
  try {
    for (const batch of batches) {
      const batchKey = `${account}:${adId}:${version}:${batch.join(',')}`;
      let pendingPromise = inFlightBatch.get(batchKey);
      if (!pendingPromise) {
        pendingPromise = (async () => {
          const res = await checkTradeSelection(adId, batch, signal);
          if (signal.aborted || !alive || store.accountId !== account || props.detail.id !== adId || props.detail.version !== version) {
            return;
          }
          // Intentionally ignore res.previouslyRejected for candidate batches!
          recordCandidateResult(batch, res);
        })();
        inFlightBatch.set(batchKey, pendingPromise);
      }
      try {
        await pendingPromise;
      } finally {
        if (inFlightBatch.get(batchKey) === pendingPromise) inFlightBatch.delete(batchKey);
      }
      if (!alive || gen !== modelCheckGen || store.accountId !== account || props.detail.version !== version) {
        return false;
      }
    }
    return true;
  } catch (e) {
    if (e instanceof DOMException && e.name === 'AbortError') return false;
    if (alive && gen === modelCheckGen) {
      modelCheckError.value = 'Impossible de vérifier l’éligibilité des exemplaires.';
    }
    return false;
  } finally {
    if (alive && gen === modelCheckGen) {
      checkingModelCopies.value = false;
    }
  }
}

/**
 * Checks the EXACT currently selected lot separately for `compatible`, `unavailable`,
 * and `previouslyRejected`. Never called for an empty lot!
 */
async function verifyExactSelection(force = false) {
  const cards = normalizeCardIdSet(selectedIds.value);
  const techniquesSnapshot = techRows.value.map((t) => ({ ...t }));
  if (used.value === 0) {
    exactAbort?.abort();
    exactCheckStatus.value = 'idle';
    exactCheckKey.value = '';
    exactCheckVersion.value = '';
    previouslyRejected.value = false;
    serverTechBlocks.value = {};
    return;
  }

  const version = props.detail.version;
  const key = currentSelectionKey.value;
  const cacheKey = `${account}:${adId}:${version}:${key}`;

  if (force) {
    exactCheckCache.delete(cacheKey);
    inFlightExact.delete(cacheKey);
  } else {
    const cached = exactCheckCache.get(cacheKey);
    if (cached) {
      exactAbort?.abort();
      ++checkGen;
      recordCandidateResult(cards, cached);
      serverTechBlocks.value = { ...cached.unavailableTechniques };
      previouslyRejected.value = cached.previouslyRejected;
      exactCheckKey.value = key;
      exactCheckVersion.value = version;
      exactCheckStatus.value = 'done';
      return;
    }
    const existingReq = inFlightExact.get(cacheKey);
    if (existingReq) {
      exactCheckStatus.value = 'checking';
      try {
        await existingReq;
      } catch (e) {
        if (e instanceof DOMException && e.name === 'AbortError') return;
      }
      return;
    }
  }

  const gen = ++checkGen;
  exactAbort?.abort();
  exactAbort = new AbortController();
  const signal = exactAbort.signal;
  exactCheckStatus.value = 'checking';
  previouslyRejected.value = false;
  serverTechBlocks.value = {};

  const req = (async () => {
    const res = await checkTradeSelection(adId, cards, signal, techniquesSnapshot);
    if (
      signal.aborted || !alive ||
      store.accountId !== account ||
      props.detail.id !== adId ||
      props.detail.version !== version
    ) {
      return;
    }
    const normalizedTechBlocks = normalizeUnavailableTechniques(res.unavailableTechniques);
    exactCheckCache.set(cacheKey, {
      compatible: res.compatible,
      previouslyRejected: res.previouslyRejected,
      unavailable: { ...res.unavailable },
      unavailableTechniques: normalizedTechBlocks,
    });
    recordCandidateResult(cards, res);
    if (currentSelectionKey.value === key && props.detail.version === version) {
      serverTechBlocks.value = normalizedTechBlocks;
      previouslyRejected.value = res.previouslyRejected;
      exactCheckKey.value = key;
      exactCheckVersion.value = version;
      exactCheckStatus.value = 'done';
    }
  })();
  inFlightExact.set(cacheKey, req);

  try {
    await req;
  } catch (e) {
    if (e instanceof DOMException && e.name === 'AbortError') return;
    if (alive && gen === checkGen && currentSelectionKey.value === key) {
      exactCheckStatus.value = 'error';
    }
  } finally {
    if (inFlightExact.get(cacheKey) === req) inFlightExact.delete(cacheKey);
  }
}

async function loadInventory() {
  const gen = ++invGen;
  loadingInventory.value = true;
  inventoryError.value = '';
  try {
    const inv = await inventory();
    if (!alive || gen !== invGen || store.accountId !== account) return;
    stock.value = inv.cards;
    techStock.value = inv.techniques ?? [];
    scheduleStock(techStock.value, inv.serverTime);
    lotLimit.value = inv.lot;
    if (copyDialog.value?.open) void checkCandidateCopies(modelRows.value.map(row => row.cardId));
    if (used.value > 0) {
      void verifyExactSelection();
    }
  } catch {
    if (!alive || gen !== invGen || store.accountId !== account) return;
    inventoryError.value = 'Impossible de charger vos exemplaires.';
  } finally {
    if (alive && gen === invGen) {
      loadingInventory.value = false;
    }
  }
}

void loadInventory();

function toggleCopy(cardId: string) {
  versionNotice.value = '';
  const idx = selectedIds.value.indexOf(cardId);
  if (idx !== -1) {
    selectedIds.value = selectedIds.value.filter((id) => id !== cardId);
    return;
  }
  if (used.value >= lotLimit.value) return;
  if (copyBlockInfo(cardId).blocked) return;
  selectedIds.value = [...selectedIds.value, cardId];
}

async function handleSelectModel(modelIdNum: number) {
  const mid = String(modelIdNum);
  selectedModelId.value = mid;
  const matching = stock.value.filter((c) => c.modelId === mid);
  if (matching.length === 0) return;

  if (matching.length === 1) {
    const only = matching[0];
    // If already selected, toggle removes it immediately
    if (selectedIds.value.includes(only.cardId)) {
      toggleCopy(only.cardId);
      return;
    }
    // Locked copy -> show modal with unavailability reason instead of silent no-op
    if (only.locked) {
      copyDialog.value?.showModal();
      return;
    }
    // NEVER auto-add before eligibility check!
    const ok = await checkCandidateCopies([only.cardId]);
    if (!ok || !alive) return;
    if (copyBlockInfo(only.cardId).blocked || compatible.value === false) {
      copyDialog.value?.showModal();
      return;
    }
    if (used.value < lotLimit.value) {
      selectedIds.value = [...selectedIds.value, only.cardId];
    } else {
      copyDialog.value?.showModal();
    }
    return;
  }

  // Multiple copies owned -> ALWAYS open UserCardList (even if only 1 is eligible!)
  copyDialog.value?.showModal();
  await checkCandidateCopies(matching.map((c) => c.cardId));
}

function handleAnonymousChange(event: Event) {
  const checked = (event.target as HTMLInputElement).checked;
  anonymous.value = checked;
  writeAccountAnonymousPref(account, checked);
}

// Re-verify exact selection whenever selected cards or technique quantities change
watch(currentSelectionKey, () => {
  if (confirmSnapshot.value) {
    confirmSnapshot.value = null;
  }
  serverTechBlocks.value = {};
  if (used.value === 0) {
    exactAbort?.abort();
    exactCheckStatus.value = 'idle';
    exactCheckKey.value = '';
    exactCheckVersion.value = '';
    previouslyRejected.value = false;
    return;
  }
  void verifyExactSelection();
});

// Simple version change WITHOUT loss of edit/offer right:
// invalidate cached checks & any open confirmation, re-verify selection cleanly!
watch(
  () => [props.detail.version, props.editingOffer?.version ?? ''],
  ([nextVer, nextOffVer], [prevVer, prevOffVer]) => {
    if (nextVer === prevVer && nextOffVer === prevOffVer) return;
    const hadConfirm = Boolean(confirmSnapshot.value);
    if (hadConfirm) {
      confirmSnapshot.value = null;
      versionNotice.value =
        'L’annonce ou votre offre a évolué. Vérifiez votre sélection puis confirmez de nouveau.';
    }
    resetVersionCaches();
    if (used.value > 0) {
      void verifyExactSelection(true);
    }
  },
);

// Inventory change WITHOUT target ad version change (Y07):
// neutralize open confirmation, reload stock and re-verify selection cleanly.
watch(
  () => store.inventoryVersion,
  (next, prev) => {
    if (next === prev || next === 0) return;
    if (confirmSnapshot.value) {
      confirmSnapshot.value = null;
      versionNotice.value =
        'Votre inventaire a été mis à jour. Vérifiez votre sélection puis confirmez de nouveau.';
    }
    resetVersionCaches();
    void loadInventory();
  },
);

function openConfirmation() {
  if (!validation.value.canSubmit) return;
  versionNotice.value = '';
  confirmSnapshot.value = {
    adId: props.detail.id,
    version: props.detail.version,
    offerId: props.mode === 'edit' ? props.editingOffer?.id : undefined,
    offerVersion: props.mode === 'edit' ? props.editingOffer?.version : undefined,
    cards: normalizeCardIdSet(selectedIds.value),
    techniques: techRows.value.map(t => ({ ...t })),
    anonymous: anonymous.value,
  };
}

function confirmSubmit() {
  const snap = confirmSnapshot.value;
  if (!snap) return;
  // Never submit if lot or version changed between preview and confirmation!
  if (
    snap.adId !== props.detail.id ||
    snap.version !== props.detail.version ||
    (props.mode === 'edit' &&
      (!props.editingOffer ||
        props.editingOffer.id !== snap.offerId ||
        props.editingOffer.version !== snap.offerVersion)) ||
    lotKey(techRows.value) !== lotKey(snap.techniques) ||
    canonicalSelectionKey(selectedIds.value) !== snap.cards.join(',') ||
    !validation.value.canSubmit
  ) {
    confirmSnapshot.value = null;
    versionNotice.value = 'Votre sélection ou l’annonce a changé. Confirmez de nouveau.';
    return;
  }
  confirmSnapshot.value = null;
  emit('submit', {
    mode: props.mode,
    adId: snap.adId,
    version: snap.version,
    offerId: snap.offerId,
    offerVersion: snap.offerVersion,
    cards: snap.cards,
    techniques: snap.techniques,
    anonymous: snap.anonymous,
  });
}

function closeOpenDialogs() {
  confirmSnapshot.value = null;
  if (copyDialog.value?.open) copyDialog.value.close();
}

defineExpose({
  closeOpenDialogs,
  hasOpenConfirmation: computed(() => Boolean(confirmSnapshot.value)),
});

onBeforeUnmount(() => {
  alive = false;
  exactAbort?.abort();
  modelAbort?.abort();
  closeOpenDialogs();
});
</script>

<template>
  <section
    data-testid="trade-offer-editor"
    class="min-w-0 space-y-4 rounded-2xl border border-purple-400/40 bg-gray-900/90 p-4 backdrop-blur-sm sm:p-5"
  >
    <div class="flex flex-wrap items-center justify-between gap-2 border-b border-white/10 pb-3">
      <h3 class="text-sm font-extrabold uppercase tracking-wider text-yellow-300">
        {{ mode === 'edit' ? 'Modifier votre offre' : 'Composer une offre' }}
      </h3>
      <span
        data-testid="offer-editor-counter"
        class="rounded-full bg-gray-800 px-3 py-1 font-mono text-xs font-bold text-gray-200"
      >
        {{ used }}/{{ lotLimit }}
      </span>
    </div>

    <p
      v-if="inventoryError || versionNotice || modelCheckError"
      role="alert"
      data-testid="offer-editor-alert"
      class="rounded-xl border border-amber-400/40 bg-amber-950/40 px-3 py-2 text-xs font-semibold text-amber-200"
    >
      {{ inventoryError || versionNotice || modelCheckError }}
    </p>

    <div v-if="loadingInventory && stock.length === 0" data-testid="offer-editor-loading" class="flex items-center gap-2 py-8 text-sm text-gray-300">
      <span class="h-4 w-4 animate-spin rounded-full border-2 border-yellow-400/30 border-t-yellow-400" />
      <span>Chargement de vos exemplaires…</span>
    </div>

    <div v-else-if="inventoryError" class="py-4">
      <button
        type="button"
        class="rounded-xl bg-yellow-500 px-4 py-2 text-xs font-bold text-gray-950 hover:bg-yellow-400"
        @click="loadInventory"
      >
        Réessayer
      </button>
    </div>

    <template v-else>
      <!-- Coherent family switcher reusing Collection pill tabs + combined selection summary -->
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div role="group" aria-label="Famille de cartes de l’offre" class="inline-flex flex-wrap gap-2">
          <button
            type="button"
            data-testid="offer-family-tab-PLAYER"
            :aria-pressed="activeFamily === 'PLAYER'"
            class="inline-flex items-center gap-1.5 rounded-full border-2 px-4 py-1.5 text-xs font-bold uppercase tracking-wider transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-400"
            :class="
              activeFamily === 'PLAYER'
                ? 'border-yellow-500 bg-yellow-500 text-gray-900 shadow-[0_0_12px_rgba(234,179,8,0.35)]'
                : 'border-gray-700 bg-gray-800 text-gray-300 hover:border-yellow-500/50 hover:text-yellow-100'
            "
            @click="activeFamily = 'PLAYER'"
          >
            <span>Joueurs</span>
            <span
              v-if="selectedIds.length > 0"
              class="rounded-full px-1.5 py-0.2 font-mono text-[11px]"
              :class="activeFamily === 'PLAYER' ? 'bg-gray-950/20 text-gray-950' : 'bg-gray-700 text-gray-100'"
            >
              {{ selectedIds.length }}
            </span>
            <span
              v-if="hasBlockedSelectedCopy"
              aria-label="Exemplaire joueur indisponible"
              class="h-2 w-2 rounded-full bg-rose-500"
            />
          </button>

          <button
            type="button"
            data-testid="offer-family-tab-TECHNIQUE"
            :aria-pressed="activeFamily === 'TECHNIQUE'"
            class="inline-flex items-center gap-1.5 rounded-full border-2 px-4 py-1.5 text-xs font-bold uppercase tracking-wider transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-400"
            :class="
              activeFamily === 'TECHNIQUE'
                ? 'border-yellow-500 bg-yellow-500 text-gray-900 shadow-[0_0_12px_rgba(234,179,8,0.35)]'
                : 'border-gray-700 bg-gray-800 text-gray-300 hover:border-yellow-500/50 hover:text-yellow-100'
            "
            @click="activeFamily = 'TECHNIQUE'"
          >
            <span>Techniques</span>
            <span
              v-if="techUnitTotal > 0"
              class="rounded-full px-1.5 py-0.2 font-mono text-[11px]"
              :class="activeFamily === 'TECHNIQUE' ? 'bg-gray-950/20 text-gray-950' : 'bg-gray-700 text-gray-100'"
            >
              {{ techUnitTotal }}
            </span>
            <span
              v-if="hasAnyTechniqueProblem"
              aria-label="Technique indisponible ou invalide"
              class="h-2 w-2 rounded-full bg-rose-500"
            />
          </button>
        </div>

        <p
          v-if="used > 0"
          data-testid="offer-selection-summary"
          class="text-xs font-semibold text-gray-300 tabular-nums"
        >
          {{ selectedIds.length }} {{ selectedIds.length > 1 ? 'joueurs' : 'joueur' }} ·
          {{ techUnitTotal }} {{ techUnitTotal > 1 ? 'techniques' : 'technique' }}
        </p>
      </div>

      <!-- Techniques panel -->
      <MarketTechniquePicker
        v-show="activeFamily === 'TECHNIQUE'"
        v-model="techRows"
        mode="offer"
        :places="lotLimit - selectedIds.length"
        :stock="techStock"
        :excluded="detail.techniques"
        :server-blocks="activeServerTechBlocks"
        :disabled="busy || hasPending || countdownExpired"
        @update:has-invalid="hasInvalidTechInput = $event"
      />

      <!-- Selected player copies grid (click a card to remove, + Carte button blocked at cap) -->
      <div
        v-show="activeFamily === 'PLAYER'"
        class="custom-scrollbar grid max-h-72 grid-cols-2 gap-3 overflow-y-auto pr-1 sm:grid-cols-3 md:grid-cols-4"
      >
        <button
          v-for="id in selectedIds"
          :key="id"
          type="button"
          :data-selected-offer-card-id="id"
          :aria-label="
            copyReasonText(id)
              ? `Retirer l’exemplaire (${copyReasonText(id)})`
              : `Retirer l’exemplaire #${copiesById.get(id)?.instanceNumber ?? id}`
          "
          class="flex flex-col items-center gap-1 rounded-xl border border-white/10 bg-gray-950/70 p-1.5 text-center transition-colors hover:border-yellow-400/70 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
          :class="copyBlockInfo(id).blocked ? 'ring-2 ring-rose-400 bg-rose-950/40' : ''"
          @click="toggleCopy(id)"
        >
          <MarketCardThumb
            v-if="copiesById.has(id)"
            :model-id="copiesById.get(id)!.modelId"
            :is-foil="copiesById.get(id)!.isFoil"
            :is-prismatic="copiesById.get(id)!.isPrismatic"
            :is-full-art="copiesById.get(id)!.isFullArt"
            :is-upgraded="copiesById.get(id)!.isUpgraded"
            :is-maxed="copiesById.get(id)!.isMaxed"
          />
          <div
            v-else
            class="flex aspect-[3/4] w-full items-center justify-center rounded-lg border border-amber-400/50 bg-gray-900 p-2 text-xs text-amber-200"
          >
            #{{ id }}
          </div>
          <small
            class="text-[11px] leading-tight"
            :class="copyBlockInfo(id).blocked ? 'font-semibold text-rose-200' : 'text-gray-300'"
          >
            {{ copyReasonText(id) || `Retirer #${copiesById.get(id)?.instanceNumber ?? ''}` }}
          </small>
        </button>

        <button
          type="button"
          data-testid="offer-add-card-btn"
          :disabled="used >= lotLimit || busy || hasPending || countdownExpired"
          class="flex min-h-[140px] items-center justify-center rounded-xl border border-dashed border-slate-400 bg-slate-800/60 px-3 py-4 text-sm font-bold text-gray-100 transition-colors hover:border-yellow-400 hover:text-yellow-300 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400 disabled:cursor-not-allowed disabled:opacity-45"
          @click="picker?.open()"
        >
          ＋ Carte
        </button>
      </div>

      <!-- Reusable PlayerCardSelector (all owned models, NEVER filtered/sorted by wishes) -->
      <PlayerCardSelector ref="picker" external :cards="ownedModels" @select="handleSelectModel($event.id)" />

      <!-- Multi-copy or unavailable-copy UserCardList dialog -->
      <dialog
        ref="copyDialog"
        data-testid="offer-copy-dialog"
        class="m-auto max-h-[90dvh] w-[min(26rem,calc(100%-1.5rem))] rounded-2xl border border-white/15 bg-slate-900 p-4 text-white backdrop:bg-black/75"
      >
        <p
          v-if="checkingModelCopies"
          data-testid="offer-copies-checking"
          class="mb-2 text-center text-xs font-semibold text-yellow-200"
        >
          Vérification de l’éligibilité…
        </p>
        <p
          v-if="compatible === false"
          role="alert"
          data-testid="offer-lot-incompatible-dialog"
          class="mb-2 rounded-lg border border-rose-400/50 bg-rose-950/50 px-3 py-1.5 text-xs text-rose-200"
        >
          {{ INCOMPATIBLE_COPY_MESSAGE }}
        </p>
        <div class="max-h-[64dvh] overflow-auto">
          <UserCardList
            :cards="modelRows"
            :disabled-ids="modelRowDisabled"
            :reasons="modelRowReasons"
            :donor-ids="modelDonorIds"
            silent
            @select="
              if ($event) {
                toggleCopy($event.cardId);
              }
            "
          />
        </div>
        <button
          type="button"
          data-testid="offer-copy-dialog-done"
          class="mt-3 w-full rounded-xl bg-slate-700 py-2.5 text-sm font-bold text-white hover:bg-slate-600 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
          @click="copyDialog?.close()"
        >
          Terminer · {{ used }}/{{ lotLimit }}
        </button>
      </dialog>

      <!-- Anonymity toggle -->
      <div class="flex flex-wrap items-center justify-between gap-3 border-t border-white/10 pt-3">
        <label class="inline-flex cursor-pointer items-center gap-2 text-sm text-gray-200">
          <input
            type="checkbox"
            data-testid="offer-anonymous-checkbox"
            :checked="anonymous"
            :disabled="busy || hasPending || countdownExpired"
            class="h-4 w-4 accent-yellow-400"
            @change="handleAnonymousChange"
          />
          <span>Publier anonymement</span>
        </label>

        <!-- Distinct status indicator: checking vs error vs rejection/incompatibility -->
        <span
          v-if="validation.reason === 'checking'"
          data-testid="offer-selection-checking"
          class="text-xs font-semibold text-sky-300"
        >
          Vérification en cours…
        </span>
        <button
          v-else-if="validation.reason === 'check_error'"
          type="button"
          data-testid="offer-selection-retry"
          class="rounded-lg bg-amber-500/20 px-2.5 py-1 text-xs font-bold text-amber-200 hover:bg-amber-500/30"
          @click="verifyExactSelection(true)"
        >
          Réessayer la vérification
        </button>
      </div>

      <!-- Helper text for non-ready states (excluding previously_rejected which also shows on focus/hover container) -->
      <p
        v-if="validation.message && validation.reason !== 'checking' && validation.reason !== 'previously_rejected'"
        data-testid="offer-editor-helper"
        class="text-xs font-semibold text-amber-300"
      >
        {{ validation.message }}
      </p>

      <!-- Submit button wrapped in focusable/hoverable container so previouslyRejected motif is always accessible -->
      <div class="flex flex-wrap items-center justify-end gap-3 pt-1">
        <div
          class="group relative inline-flex"
          :tabindex="validation.reason === 'previously_rejected' ? 0 : undefined"
          :title="validation.reason === 'previously_rejected' ? PREVIOUSLY_REJECTED_MESSAGE : undefined"
          :aria-label="validation.reason === 'previously_rejected' ? PREVIOUSLY_REJECTED_MESSAGE : undefined"
          data-testid="offer-submit-wrapper"
        >
          <button
            type="button"
            data-testid="offer-submit-btn"
            :disabled="!validation.canSubmit"
            class="rounded-xl bg-yellow-400 px-5 py-2.5 text-sm font-extrabold text-gray-950 transition-colors hover:bg-yellow-300 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-200 disabled:cursor-not-allowed disabled:bg-gray-700 disabled:text-gray-400"
            @click="openConfirmation"
          >
            {{
              busy
                ? 'Envoi…'
                : mode === 'edit'
                  ? 'Enregistrer la modification'
                  : 'Envoyer l’offre'
            }}
          </button>

          <!-- Hover/focus tooltip for previously rejected exact set -->
          <div
            v-if="validation.reason === 'previously_rejected'"
            role="tooltip"
            data-testid="offer-previously-rejected-tooltip"
            class="pointer-events-none absolute bottom-full right-0 z-[150] mb-2 hidden w-64 rounded-xl border border-rose-400/60 bg-gray-950/95 p-2.5 text-xs font-semibold text-rose-200 shadow-xl group-hover:block group-focus:block group-focus-within:block"
          >
            {{ PREVIOUSLY_REJECTED_MESSAGE }}
          </div>
        </div>
      </div>
    </template>

    <!-- Wide ConfirmationDialog displaying both complete lots side by side -->
    <ConfirmationDialog
      v-if="confirmSnapshot"
      wide
      :disabled="busy || !validation.canSubmit"
      @cancel="confirmSnapshot = null"
      @confirm="confirmSubmit"
    >
      <template #title>
        {{ mode === 'edit' ? 'Confirmer la modification de votre offre ?' : 'Confirmer votre proposition d’échange ?' }}
      </template>
      <div class="space-y-3">
        <MarketTradeLotComparison
          :given-cards="[...selectedPreviewCards, ...techniquePreviews(techRows)]"
          :received-cards="[...detail.cards, ...techniquePreviews(detail.techniques)]"
          given-title="Vous cédez"
          received-title="Vous recevez"
        />
        <p class="text-center text-xs text-gray-300">
          Visibilité :
          <strong class="text-yellow-200">{{ confirmSnapshot.anonymous ? 'Anonyme' : 'Identifiée' }}</strong>
        </p>
      </div>
    </ConfirmationDialog>
  </section>
</template>
