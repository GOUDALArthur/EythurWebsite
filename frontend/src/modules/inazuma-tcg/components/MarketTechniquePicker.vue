<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type {
  MarketTechniqueInventoryItem,
  MarketTechniqueQty,
} from '../types/market';
import type { TradeTechniqueBlockReason } from '../services/marketService';
import { useMarketStore } from '../stores/marketStore';
import { describeQuantityError, maximumFor, validQuantity } from '../utils/marketLot';
import { formatExactAmount } from '../utils/market';
import { formatTradeTechniqueBlockReason } from '../utils/trade';
import TechniqueCard from './TechniqueCard.vue';

const props = withDefaults(
  defineProps<{
    mode: 'publish' | 'offer' | 'wish';
    places: number;
    stock?: MarketTechniqueInventoryItem[];
    excluded?: MarketTechniqueQty[];
    serverBlocks?: Readonly<Record<string, TradeTechniqueBlockReason>>;
    disabled?: boolean;
  }>(),
  {
    disabled: false,
  },
);

const emit = defineEmits<{
  'update:hasInvalid': [value: boolean];
}>();

const rows = defineModel<MarketTechniqueQty[]>({ required: true });
const store = useMarketStore();
const query = ref('');
const pickerOpen = ref(false);
const draftInputs = ref<Record<string, string>>({});

const expansionsById = computed(
  () => new Map((store.catalog?.expansions ?? []).map((e) => [e.id, e.name])),
);

const stockById = computed(
  () => new Map((props.stock ?? []).map((item) => [item.techniqueCardId, item])),
);

const duplicateNameEditionKeys = computed(() => {
  const counts = new Map<string, number>();
  for (const m of store.availableTechniqueModels) {
    const edition = m.expansionId ? expansionsById.value.get(m.expansionId) ?? '' : '';
    const key = `${m.name.trim().toLowerCase()}::${edition.trim().toLowerCase()}`;
    counts.set(key, (counts.get(key) ?? 0) + 1);
  }
  const dups = new Set<string>();
  for (const [key, count] of counts) {
    if (count > 1) dups.add(key);
  }
  return dups;
});

function modelMeta(id: string) {
  const item = store.techniqueModelsById.get(id);
  const name = item?.name ?? `Technique #${id}`;
  const edition = item?.expansionId ? expansionsById.value.get(item.expansionId) ?? '' : '';
  const dupKey = `${name.trim().toLowerCase()}::${edition.trim().toLowerCase()}`;
  const needsDisambiguation = !item || duplicateNameEditionKeys.value.has(dupKey);
  const rendered = item
    ? {
        ...item,
        id: Number(item.id),
        techniqueId: Number(item.techniqueId),
        rarityId: Number(item.rarityId),
        quantityHeld: 0,
        quantityObtained: 0,
      }
    : null;
  const editionText = [edition, needsDisambiguation ? `Édition #${id}` : ''].filter(Boolean).join(' · ');
  const accessibleName = [name, editionText || `Édition #${id}`].filter(Boolean).join(' — ');
  return { name, edition, editionText, accessibleName, rendered };
}

function isExcluded(id: string): boolean {
  return Boolean(props.excluded?.some((t) => t.techniqueCardId === id));
}

function maximum(id: string): bigint {
  if (isExcluded(id)) return 0n;
  return maximumFor(id, rows.value, props.stock ?? [], props.places, props.mode);
}

function rowError(row: MarketTechniqueQty): string {
  const id = row.techniqueCardId;
  const max = maximum(id);
  const excluded = isExcluded(id);
  const draft = draftInputs.value[id];
  if (draft !== undefined) {
    return describeQuantityError(draft, max, { excluded, mode: props.mode });
  }
  if (excluded) {
    return describeQuantityError(row.quantity, 0n, { excluded: true, mode: props.mode });
  }
  if (!validQuantity(row.quantity, max)) {
    return describeQuantityError(row.quantity, max, { excluded: false, mode: props.mode });
  }
  const serverInfo = formatTradeTechniqueBlockReason(props.serverBlocks?.[id]);
  if (serverInfo.blocked) return serverInfo.message;
  return '';
}

function displayedValue(row: MarketTechniqueQty): string {
  return draftInputs.value[row.techniqueCardId] ?? row.quantity;
}

function clearDraft(id: string) {
  if (id in draftInputs.value) {
    const next = { ...draftInputs.value };
    delete next[id];
    draftInputs.value = next;
  }
}

watch(
  rows,
  (list) => {
    const activeIds = new Set(list.map((r) => r.techniqueCardId));
    let changed = false;
    const next: Record<string, string> = {};
    for (const [id, val] of Object.entries(draftInputs.value)) {
      if (activeIds.has(id)) {
        next[id] = val;
      } else {
        changed = true;
      }
    }
    if (changed) draftInputs.value = next;
  },
  { deep: false },
);

const hasInvalidDraft = computed(() => Object.keys(draftInputs.value).length > 0);
watch(
  hasInvalidDraft,
  (val) => {
    emit('update:hasInvalid', val);
  },
  { immediate: true },
);

const options = computed(() => {
  const q = query.value.trim().toLowerCase();
  return store.availableTechniqueModels.filter((m) => {
    if (rows.value.some((t) => t.techniqueCardId === m.id)) return false;
    if (props.mode !== 'wish') {
      const inv = stockById.value.get(m.id);
      if (!inv || inv.quantityHeld <= 0) return false;
    }
    if (!q) return true;
    const meta = modelMeta(m.id);
    const haystack = `${meta.name} ${meta.edition} #${m.id} ${m.id}`.toLowerCase();
    return haystack.includes(q);
  });
});

function setCommittedQuantity(id: string, value: string) {
  clearDraft(id);
  rows.value = rows.value.map((t) =>
    t.techniqueCardId === id ? { ...t, quantity: value } : t,
  );
}

function stepQuantity(row: MarketTechniqueQty, delta: bigint) {
  const id = row.techniqueCardId;
  const max = maximum(id);
  const rawCurrent = (draftInputs.value[id] ?? row.quantity).trim();
  const parsed = /^[1-9][0-9]{0,18}$/.test(rawCurrent) ? BigInt(rawCurrent) : BigInt(row.quantity);
  const next = parsed + delta;
  if (next < 1n) return;
  if (delta > 0n && next > max) return;
  if (delta < 0n && max > 0n && next > max) {
    setCommittedQuantity(id, String(max));
    return;
  }
  if (validQuantity(String(next), max)) {
    setCommittedQuantity(id, String(next));
  }
}

function canDecrement(row: MarketTechniqueQty): boolean {
  if (props.disabled) return false;
  const max = maximum(row.techniqueCardId);
  if (max <= 0n) return false;
  const rawCurrent = (draftInputs.value[row.techniqueCardId] ?? row.quantity).trim();
  if (/^[1-9][0-9]{0,18}$/.test(rawCurrent)) {
    return BigInt(rawCurrent) > 1n;
  }
  return BigInt(row.quantity) > 1n;
}

function canIncrement(row: MarketTechniqueQty): boolean {
  if (props.disabled) return false;
  const max = maximum(row.techniqueCardId);
  if (max <= 0n) return false;
  const rawCurrent = (draftInputs.value[row.techniqueCardId] ?? row.quantity).trim();
  if (/^[1-9][0-9]{0,18}$/.test(rawCurrent)) {
    return BigInt(rawCurrent) < max;
  }
  return BigInt(row.quantity) < max;
}

function handleInput(id: string, event: Event) {
  const raw = (event.target as HTMLInputElement).value;
  const trimmed = raw.trim();
  const max = maximum(id);
  if (validQuantity(trimmed, max)) {
    setCommittedQuantity(id, trimmed);
  } else {
    // Never silently revert an invalid value before submit!
    draftInputs.value = { ...draftInputs.value, [id]: raw };
  }
}

function addTechnique(id: string) {
  if (props.disabled || maximum(id) === 0n) return;
  rows.value = [...rows.value, { techniqueCardId: id, quantity: '1' }];
}

function removeTechnique(id: string) {
  clearDraft(id);
  rows.value = rows.value.filter((t) => t.techniqueCardId !== id);
}

function actionableAvailability(id: string): { text: string; tone: 'ok' | 'warn' | 'blocked' } {
  if (isExcluded(id)) {
    return { text: 'Déjà dans le lot adverse', tone: 'blocked' };
  }
  if (props.mode === 'wish') {
    return maximum(id) === 0n
      ? { text: 'Plafond atteint', tone: 'warn' }
      : { text: 'Disponible en souhait', tone: 'ok' };
  }
  const inv = stockById.value.get(id);
  const max = maximum(id);
  const available = props.mode === 'publish' ? (inv?.quantityPublishable ?? 0) : (inv?.quantityTradable ?? 0);
  const label = props.mode === 'publish' ? 'Publiables' : 'Proposables';
  if (available <= 0) {
    return { text: `${label} : 0`, tone: 'blocked' };
  }
  if (max === 0n) {
    return { text: `${label} : ${available} · Lot complet`, tone: 'warn' };
  }
  if (BigInt(available) > max) {
    return { text: `${label} : ${available} · Max. ${max}`, tone: 'ok' };
  }
  return { text: `${label} : ${available}`, tone: 'ok' };
}

function formatDelayDate(iso: string | null | undefined): string {
  if (!iso) return '';
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleString('fr-FR');
}
</script>

<template>
  <div
    data-testid="market-technique-picker"
    :data-picker-mode="mode"
    class="space-y-3 rounded-xl border border-white/10 bg-slate-950/60 p-3 text-sm text-gray-100"
  >
    <!-- Selected technique rows (bounded scroll so 16 rows never hide primary actions) -->
    <div
      v-if="rows.length > 0"
      data-testid="technique-selected-list"
      class="custom-scrollbar max-h-60 space-y-2 overflow-y-auto pr-1"
    >
      <div
        v-for="row in rows"
        :key="row.techniqueCardId"
        :data-technique-row-id="row.techniqueCardId"
        class="rounded-xl border p-2.5 transition-colors"
        :class="
          rowError(row)
            ? 'border-rose-400/70 bg-rose-950/35'
            : 'border-white/10 bg-slate-900/85'
        "
      >
        <div class="flex flex-wrap items-center gap-2.5">
          <!-- Small visual TechniqueCard thumbnail -->
          <div class="tech-thumb-shell shrink-0" aria-hidden="true">
            <TechniqueCard
              v-if="modelMeta(row.techniqueCardId).rendered"
              :card="modelMeta(row.techniqueCardId).rendered!"
              disable-hover
              class="tech-thumb-inner"
            />
            <div
              v-else
              class="flex h-full w-full items-center justify-center rounded border border-gray-700 bg-gray-800 text-[10px] font-bold text-gray-300"
            >
              #{{ row.techniqueCardId }}
            </div>
          </div>

          <!-- Name + edition -->
          <div class="min-w-[8rem] flex-1">
            <p class="truncate text-sm font-bold text-gray-100" :title="modelMeta(row.techniqueCardId).name">
              {{ modelMeta(row.techniqueCardId).name }}
            </p>
            <p
              v-if="modelMeta(row.techniqueCardId).editionText"
              class="truncate text-xs text-gray-400"
              :title="modelMeta(row.techniqueCardId).editionText"
            >
              {{ modelMeta(row.techniqueCardId).editionText }}
            </p>
            <p v-if="mode !== 'wish' && !rowError(row)" class="mt-0.5 text-[11px] text-sky-300/90 tabular-nums">
              Max. {{ formatExactAmount(maximum(row.techniqueCardId)) }}
            </p>
          </div>

          <!-- Aligned controls: −, quantity, +, Retirer -->
          <div class="flex flex-wrap items-center gap-1.5">
            <button
              type="button"
              :data-testid="`tech-dec-${row.techniqueCardId}`"
              :aria-label="`Diminuer la quantité de ${modelMeta(row.techniqueCardId).accessibleName}`"
              :disabled="!canDecrement(row)"
              class="picker-ctrl-btn h-9 w-9"
              @click="stepQuantity(row, -1n)"
            >
              −
            </button>
            <input
              :data-testid="`tech-qty-${row.techniqueCardId}`"
              type="text"
              inputmode="numeric"
              :disabled="disabled"
              :aria-label="`Quantité pour ${modelMeta(row.techniqueCardId).accessibleName}`"
              :aria-invalid="rowError(row) ? 'true' : undefined"
              :aria-describedby="rowError(row) ? `tech-err-${mode}-${row.techniqueCardId}` : undefined"
              :value="displayedValue(row)"
              class="picker-qty-input h-9 rounded-lg border bg-gray-900 px-2 text-center font-mono text-sm font-bold text-white tabular-nums focus:border-yellow-400 focus:outline-none focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400 disabled:opacity-50"
              :class="[
                mode === 'wish' ? 'w-44 max-w-full' : 'w-16',
                rowError(row) ? 'border-rose-400 text-rose-100' : 'border-slate-600',
              ]"
              @input="handleInput(row.techniqueCardId, $event)"
              @keydown.arrow-up.prevent="stepQuantity(row, 1n)"
              @keydown.arrow-down.prevent="stepQuantity(row, -1n)"
            />
            <button
              type="button"
              :data-testid="`tech-inc-${row.techniqueCardId}`"
              :aria-label="`Augmenter la quantité de ${modelMeta(row.techniqueCardId).accessibleName}`"
              :disabled="!canIncrement(row)"
              class="picker-ctrl-btn h-9 w-9"
              @click="stepQuantity(row, 1n)"
            >
              +
            </button>
            <button
              type="button"
              :data-testid="`tech-remove-${row.techniqueCardId}`"
              :aria-label="`Retirer ${modelMeta(row.techniqueCardId).accessibleName}`"
              :disabled="disabled"
              class="picker-remove-btn h-9 px-2.5 text-xs font-bold"
              @click="removeTechnique(row.techniqueCardId)"
            >
              Retirer
            </button>
          </div>
        </div>

        <!-- Per-line accessible alert (local validation OR server CAPACITY/INSUFFICIENT/INCOMPATIBLE) -->
        <p
          v-if="rowError(row)"
          :id="`tech-err-${mode}-${row.techniqueCardId}`"
          role="alert"
          :data-testid="`tech-row-error-${row.techniqueCardId}`"
          class="mt-2 rounded-lg border border-rose-400/40 bg-rose-950/60 px-2.5 py-1.5 text-xs font-semibold text-rose-200"
        >
          {{ rowError(row) }}
        </p>
      </div>
    </div>

    <p v-else class="text-xs text-gray-400">
      {{ mode === 'wish' ? 'Aucune technique souhaitée pour le moment.' : 'Aucune technique sélectionnée pour le moment.' }}
    </p>

    <!-- Add technique collapsible panel -->
    <div class="border-t border-white/10 pt-2.5">
      <button
        type="button"
        :data-testid="`tech-picker-toggle-${mode}`"
        :aria-expanded="pickerOpen"
        class="inline-flex items-center gap-2 rounded-xl border border-yellow-400/50 bg-yellow-500/15 px-3.5 py-2 text-xs font-bold text-yellow-200 transition-colors hover:bg-yellow-500/25 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
        @click="pickerOpen = !pickerOpen"
      >
        <span aria-hidden="true">{{ pickerOpen ? '▾' : '＋' }}</span>
        <span>Ajouter une technique</span>
      </button>

      <div v-if="pickerOpen" class="mt-2.5 space-y-2">
        <input
          v-model="query"
          type="search"
          aria-label="Rechercher une technique"
          placeholder="Nom ou édition…"
          class="w-full rounded-lg border border-slate-600 bg-gray-900 px-3 py-2 text-sm text-white placeholder-gray-400 focus:border-yellow-400 focus:outline-none"
        />

        <div
          data-testid="technique-options-list"
          class="custom-scrollbar max-h-56 space-y-1.5 overflow-y-auto pr-1"
        >
          <div
            v-for="m in options"
            :key="m.id"
            :data-technique-option-id="m.id"
            class="rounded-xl border border-white/10 bg-slate-900/80 p-2 transition-colors hover:border-yellow-400/40"
          >
            <div class="flex items-center gap-2.5">
              <button
                type="button"
                :data-testid="`tech-add-${m.id}`"
                :disabled="disabled || maximum(m.id) === 0n"
                :aria-label="`Ajouter ${modelMeta(m.id).accessibleName}`"
                class="flex min-w-0 flex-1 items-center gap-2.5 rounded-lg p-1 text-left transition-colors hover:bg-white/5 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400 disabled:cursor-not-allowed disabled:opacity-50"
                @click="addTechnique(m.id)"
              >
                <div class="tech-thumb-shell shrink-0" aria-hidden="true">
                  <TechniqueCard
                    v-if="modelMeta(m.id).rendered"
                    :card="modelMeta(m.id).rendered!"
                    disable-hover
                    class="tech-thumb-inner"
                  />
                </div>
                <div class="min-w-0 flex-1">
                  <p class="truncate text-sm font-bold text-gray-100" :title="modelMeta(m.id).name">
                    {{ modelMeta(m.id).name }}
                  </p>
                  <p
                    v-if="modelMeta(m.id).editionText"
                    class="truncate text-xs text-gray-400"
                    :title="modelMeta(m.id).editionText"
                  >
                    {{ modelMeta(m.id).editionText }}
                  </p>
                  <span
                    class="mt-1 inline-block rounded-full px-2 py-0.5 text-[11px] font-semibold tabular-nums"
                    :class="
                      actionableAvailability(m.id).tone === 'blocked'
                        ? 'bg-rose-950/70 text-rose-200 border border-rose-400/40'
                        : actionableAvailability(m.id).tone === 'warn'
                          ? 'bg-amber-950/70 text-amber-200 border border-amber-400/40'
                          : 'bg-slate-800 text-sky-200 border border-slate-600'
                    "
                  >
                    {{ actionableAvailability(m.id).text }}
                  </span>
                </div>
              </button>

              <!-- Detailed counters relegated into an accessible collapsible disclosure -->
              <details
                v-if="mode !== 'wish' && stockById.has(m.id)"
                class="shrink-0 text-right"
                @click.stop
              >
                <summary
                  class="cursor-pointer list-none rounded-lg border border-slate-600 bg-slate-800/80 px-2 py-1 text-[11px] font-semibold text-gray-300 hover:border-yellow-400 hover:text-white focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
                  :aria-label="`Détails de stock pour ${modelMeta(m.id).accessibleName}`"
                >
                  Détails
                </summary>
                <div class="mt-1.5 rounded-lg border border-white/10 bg-gray-950/95 p-2 text-left text-[11px] leading-relaxed text-gray-300 tabular-nums">
                  <p>
                    Détenues {{ stockById.get(m.id)!.quantityHeld }} · Liées {{ stockById.get(m.id)!.quantityBound }} · Réservées {{ stockById.get(m.id)!.quantityReserved }}
                  </p>
                  <p>
                    Proposables {{ stockById.get(m.id)!.quantityTradable }} · Publiables {{ stockById.get(m.id)!.quantityPublishable }}
                  </p>
                  <p v-if="stockById.get(m.id)!.nextAvailableAt" class="text-amber-300">
                    Délai jusqu’au {{ formatDelayDate(stockById.get(m.id)!.nextAvailableAt) }}
                  </p>
                </div>
              </details>
            </div>
          </div>

          <p v-if="!options.length" class="py-2 text-center text-xs text-gray-400">
            Aucune autre édition disponible.
          </p>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.tech-thumb-shell {
  width: 44px;
  height: 58px;
  overflow: hidden;
  border-radius: 0.375rem;
  position: relative;
  pointer-events: none;
}

.tech-thumb-inner {
  width: 156px;
  height: 208px;
  transform-origin: top left;
  transform: scale(0.282) !important;
  transition: none !important;
  animation: none !important;
  pointer-events: none;
}

.picker-ctrl-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 0.5rem;
  border: 1px solid #475569;
  background: #1e293b;
  color: #f8fafc;
  font-weight: 700;
  font-size: 0.95rem;
  line-height: 1;
  transition: border-color 0.15s ease, background-color 0.15s ease;
}

.picker-ctrl-btn:hover:not(:disabled) {
  border-color: #facc15;
  background: #334155;
}

.picker-ctrl-btn:focus-visible,
.picker-remove-btn:focus-visible {
  outline: 2px solid #facc15;
  outline-offset: 2px;
}

.picker-ctrl-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.picker-remove-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 0.5rem;
  border: 1px solid rgba(244, 63, 94, 0.55);
  background: rgba(136, 19, 55, 0.45);
  color: #fecdd3;
  transition: background-color 0.15s ease, border-color 0.15s ease;
}

.picker-remove-btn:hover:not(:disabled) {
  border-color: rgba(251, 113, 133, 0.9);
  background: rgba(159, 18, 57, 0.75);
  color: #fff;
}

.picker-remove-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
</style>
