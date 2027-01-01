<script setup lang="ts">
import MarketTechniquePicker from './MarketTechniquePicker.vue';
import type { MarketTechniqueQty, MarketTechniqueInventoryItem } from '../types/market';
import { maximumFor, validQuantity } from '../utils/marketLot';
import { formatExactAmount, unitCount } from '../utils/market';
import { computed, ref, watch, onBeforeUnmount } from 'vue';
import { useMarketStore } from '../stores/marketStore';
import { inventory, issueMarketOperation, type MarketCopy } from '../services/marketService';
import {
  duration,
  formatResaleDelay,
  minutes,
  positive,
  validWish,
  resolveSchedule,
  scheduleInputBounds,
} from '../utils/publication';
import { useMarketMutation } from '../utils/marketMutation';
import type { MarketWish } from '../types/market';
import MarketWishEditor from './MarketWishEditor.vue';
import PlayerCardSelector from './PlayerCardSelector.vue';
import UserCardList from './UserCardList.vue';
import MarketCardThumb from './MarketCardThumb.vue';
import ConfirmationDialog from './ConfirmationDialog.vue';

const emit = defineEmits<{ published: [] }>();
const store = useMarketStore();
const account = store.accountId;
const pref = 'market.anonymous.' + account;
const rules = ref<Awaited<ReturnType<typeof issueMarketOperation>>>();
const stock = ref<MarketCopy[]>([]);
const limit = ref(0);
const loading = ref(false);
const notice = ref('');
const failed = ref(false);
const modal = ref<HTMLDialogElement>();
const picker = ref<InstanceType<typeof PlayerCardSelector>>();
const model = ref('');
const review = ref('');

function empty() {
  let anonymous = false;
  try {
    anonymous = localStorage.getItem(pref) === 'true';
  } catch {}
  return {
    type: '',
    anonymous,
    cards: [] as string[],
    techniques: [] as MarketTechniqueQty[],
    techniqueWishes: [] as MarketTechniqueQty[],
    wishes: [] as MarketWish[],
    startingPrice: '',
    reservePrice: '',
    autoReject: true,
    scheduled: false,
    start: '',
    startUtc: '',
    time: rules.value ? duration(rules.value.minimumMinutes) : '',
  };
}

const d = ref(empty());
import { useStockDeadline } from '../utils/useStockDeadline';
const scheduleStock = useStockDeadline(() => void load(true));
const techStock = ref<MarketTechniqueInventoryItem[]>([]);
const used = computed(() => d.value.cards.length + unitCount(d.value.techniques));
const techLotUnits = computed(() => unitCount(d.value.techniques));
const totalWishes = computed(() => d.value.wishes.length + d.value.techniqueWishes.length);
const lotFamily = ref<'PLAYER' | 'TECHNIQUE'>('PLAYER');
const wishFamily = ref<'PLAYER' | 'TECHNIQUE'>('PLAYER');
const hasInvalidTechLot = ref(false);
const hasInvalidTechWishes = ref(false);

const expansionsById = computed(
  () => new Map((store.catalog?.expansions ?? []).map((e) => [e.id, e.name])),
);

function techniqueSummaryLabel(id: string): string {
  const m = store.techniqueModelsById.get(id);
  const exp = m?.expansionId ? expansionsById.value.get(m.expansionId) : undefined;
  return [m?.name ?? `Technique #${id}`, exp].filter(Boolean).join(' · ');
}

// Preserve the existing player-only session. Quantified lots and offers stay in memory.
const key = 'market.publish.v1.' + account;
try {
  const data = JSON.parse(sessionStorage.getItem(key) ?? 'null');
  if (data) {
    const sample = empty();
    const normalized = { startUtc: '', ...data, techniques: [], techniqueWishes: [] };
    if (
      !['auctions', 'trades'].includes(normalized.type) ||
      Object.keys(sample).some((k) => typeof normalized[k] !== typeof sample[k as keyof typeof sample]) ||
      !Array.isArray(normalized.cards) ||
      !normalized.cards.every(positive) ||
      new Set(normalized.cards).size !== normalized.cards.length ||
      !Array.isArray(normalized.wishes) ||
      !normalized.wishes.every(validWish)
    ) {
      throw Error();
    }
    d.value = Object.fromEntries(Object.keys(sample).map((k) => [k, normalized[k]])) as typeof sample;
  }
} catch {
  notice.value = 'Brouillon illisible. Recommencez votre sélection.';
}

watch(
  d,
  (v) => {
    try {
      if (v.type && !v.techniques.length && !v.techniqueWishes.length) sessionStorage.setItem(key, JSON.stringify(v));
      else sessionStorage.removeItem(key);
    } catch {
      notice.value = 'Brouillon indisponible sur cet appareil.';
    }
  },
  { deep: true, flush: 'sync' },
);

watch(
  () => d.value.start,
  (next, prev) => {
    if (next !== prev) d.value.startUtc = '';
  },
);

watch(
  () => d.value.scheduled,
  (scheduled) => {
    if (!scheduled) d.value.startUtc = '';
  },
);

function remember() {
  try {
    localStorage.setItem(pref, String(d.value.anonymous));
  } catch {}
}

let generation = 0;
onBeforeUnmount(() => generation++);

async function load(reuseRules = false) {
  const n = ++generation;
  loading.value = true;
  failed.value = false;
  try {
    const [inv, op] = await Promise.all([inventory(), reuseRules && rules.value ? rules.value : issueMarketOperation()]);
    if (n !== generation || account !== store.accountId) return;
    if (op !== rules.value) store.updateClock(op.serverTime);
    rules.value = op;
    stock.value = inv.cards;
    techStock.value = inv.techniques ?? [];
    scheduleStock(techStock.value, inv.serverTime);
    limit.value = inv.lot;
    if (!d.value.time) d.value.time = duration(op.minimumMinutes);
    if (review.value && invalid.value) {
      review.value = '';
      notice.value = 'La confirmation précédente a été annulée suite à l’actualisation.';
    }
  } catch {
    if (n !== generation || account !== store.accountId) return;
    failed.value = true;
    if (review.value) review.value = '';
  } finally {
    if (n === generation) loading.value = false;
  }
}
void load();

watch(
  () => store.inventoryVersion,
  (next, prev) => {
    if (next === prev || next === 0) return;
    void load(true);
  },
);

const { busy, pending, error, send, forget } = useMarketMutation(
  'publish',
  () => {
    d.value = empty();
    notice.value = '';
    void store.loadBalance();
    void store.loadAlerts();
    void store.loadCatalog(true);
    emit('published');
  },
  () => {
    void load();
  },
  {
    draftSignature: () => JSON.stringify(d.value),
    onLateSuccess: (intent) => {
      if (intent.draftSignature === JSON.stringify(d.value)) {
        d.value = empty();
      }
      review.value = '';
      notice.value = 'Publication précédente confirmée par le serveur.';
    },
  },
);

const auction = computed(() => d.value.type === 'auctions');
const cap = computed(() => (auction.value ? 1 : limit.value));

function choose(type: string) {
  if (type !== d.value.type) {
    hasInvalidTechLot.value = false;
    hasInvalidTechWishes.value = false;
    d.value = {
      ...d.value,
      type,
      cards: [],
      techniques: [],
      techniqueWishes: [],
      wishes: [],
      startingPrice: '',
      reservePrice: '',
      autoReject: true,
    };
  }
}

const owned = computed(() =>
  Array.from(new Set(stock.value.map((c) => c.modelId))).flatMap((id) => store.toRenderedCard(id) ?? []),
);
const copies = computed(() => new Map(stock.value.map((c) => [c.cardId, c])));

function reason(c?: MarketCopy) {
  if (!c || !store.modelsById.has(c.modelId)) return 'Indisponible';
  if (c.locked) return '🔒 Verrouillé';
  const wait = Date.parse(c.availableAt ?? '') - store.serverNowMs;
  return wait > 0 ? '🕒 Encore ' + formatResaleDelay(wait) : '';
}

const rows = computed(() =>
  stock.value
    .filter((c) => c.modelId === model.value)
    .map((c, i) => ({ ...c, id: i + 1, techniquesLearnt: [] })),
);
const reasons = computed(() => new Map(rows.value.map((c) => [c.id, reason(c)])));
const disabled = computed(
  () =>
    new Set(
      rows.value
        .filter((c) => reason(c) || (used.value >= cap.value && !d.value.cards.includes(c.cardId)))
        .map((c) => c.id),
    ),
);

function toggle(id: string) {
  const ids = d.value.cards;
  if (ids.includes(id)) ids.splice(ids.indexOf(id), 1);
  else if (used.value < cap.value && !reason(copies.value.get(id))) ids.push(id);
}

function select(id: number) {
  model.value = String(id);
  const [first] = rows.value;
  if (rows.value.length === 1 && !reason(first)) toggle(first.cardId);
  else modal.value?.showModal();
}

const now = computed(() => store.serverNowMs);

const schedule = computed(() =>
  rules.value
    ? resolveSchedule(
        now.value,
        d.value.scheduled ? d.value.start : '',
        rules.value,
        d.value.scheduled ? d.value.startUtc || undefined : undefined,
      )
    : null,
);

const max = computed(() => (schedule.value?.selected ? schedule.value.selected.maxMinutes : -1));

const inputBounds = computed(() =>
  rules.value ? scheduleInputBounds(now.value, rules.value.startLimitMinutes) : { min: '', max: '' },
);

function clamp() {
  if (max.value > 0 && minutes(d.value.time) > max.value) d.value.time = duration(max.value);
}
watch(max, clamp);

const invalid = computed(() => {
  const v = d.value;
  if (loading.value) return "Vérification des exemplaires en cours";
  if (!rules.value || failed.value) return 'Données indisponibles';
  if (hasInvalidTechLot.value) return 'Corrigez les quantités de techniques proposées.';
  if (!used.value || used.value > cap.value ||
      v.techniques.some(t => !validQuantity(t.quantity, maximumFor(t.techniqueCardId, v.techniques, techStock.value, cap.value - v.cards.length, 'publish'))) || v.cards.some((id) => reason(copies.value.get(id))))
    return 'Vérifiez les exemplaires proposés.';
  if (auction.value) {
    if (!positive(v.startingPrice) || !positive(v.reservePrice))
      return 'Indiquez deux prix entiers positifs valides.';
    if (BigInt(v.reservePrice) < BigInt(v.startingPrice)) return 'Réserve inférieure au départ.';
  } else if (
    hasInvalidTechWishes.value ||
    v.wishes.length + v.techniqueWishes.length > limit.value ||
    v.wishes.some(
      (w) =>
        !store.modelsById.has(w.modelId) || (w.isFullArt && !store.modelsById.get(w.modelId)?.canBeFullArt),
    )
  ) {
    return 'Corrigez vos souhaits.';
  }
  if (v.scheduled && !v.start) return 'Choisissez un début dans la plage autorisée.';
  if (schedule.value?.status === 'nonexistent') {
    return 'Cette heure locale n’existe pas lors du changement d’heure.';
  }
  if (schedule.value?.status === 'ambiguous') {
    return 'Choisissez l’occurrence souhaitée pour cette heure répétée.';
  }
  if (!schedule.value?.selected || max.value < 0) return 'Choisissez un début dans la plage autorisée.';
  if (minutes(v.time) < rules.value.minimumMinutes || minutes(v.time) > max.value)
    return 'Durée autorisée de ' + duration(rules.value.minimumMinutes) + ' à ' + duration(max.value);
  return '';
});

const startMs = computed(() => schedule.value?.selected?.ms ?? NaN);
const startOffsetLabel = computed(() =>
  schedule.value && schedule.value.candidates.length > 1 && schedule.value.selected
    ? ` (${schedule.value.selected.offsetLabel})`
    : '',
);

watch(
  [invalid, () => JSON.stringify(d.value)],
  ([err, snap]) => {
    if (review.value && (err || review.value !== snap)) {
      review.value = '';
    }
  },
);

function confirm() {
  const snapshot = review.value;
  const selectedIso = schedule.value?.selected?.iso ?? '';
  review.value = '';
  void send(d.value.type, () => {
    const currentSchedule = rules.value
      ? resolveSchedule(
          now.value,
          d.value.scheduled ? d.value.start : '',
          rules.value,
          d.value.scheduled ? d.value.startUtc || undefined : undefined,
        )
      : null;
    if (
      invalid.value ||
      snapshot !== JSON.stringify(d.value) ||
      !currentSchedule?.selected ||
      (d.value.scheduled && currentSchedule.selected.iso !== selectedIso)
    ) {
      return null;
    }
    const { cards, time, anonymous, scheduled, startingPrice, reservePrice, autoReject, wishes } = d.value;
    return {
      cards,
      ...(d.value.techniques.length ? { techniques: d.value.techniques } : {}),
      durationMinutes: minutes(time),
      anonymous,
      ...(scheduled ? { beginAt: currentSchedule.selected.iso } : {}),
      ...(auction.value ? { startingPrice, reservePrice, autoReject } : { wishes, ...(d.value.techniqueWishes.length ? { techniqueWishes: d.value.techniqueWishes } : {}) }),
    };
  });
}

defineExpose({
  refresh: load,
  loading,
});
</script>

<template>
  <section class="publish mx-auto max-w-4xl space-y-5 text-white">
    <p
      v-if="notice || error"
      role="alert"
      data-testid="publish-alert"
      class="rounded-xl border border-amber-400/40 bg-amber-950/40 p-3 text-sm text-amber-200"
    >
      {{ error || notice }}
    </p>
    <button v-if="failed" type="button" data-testid="publish-retry-read" @click="load()">
      Réessayer la lecture
    </button>
    <div
      v-if="pending && !busy"
      data-testid="publish-pending-replay"
      class="space-y-3 rounded-xl border border-amber-400/50 bg-amber-950/30 p-4"
    >
      <p class="text-sm font-semibold text-amber-100">
        Envoi de publication ({{ pending.path === 'auctions' ? 'Enchère' : 'Échange' }}) au résultat inconnu · à
        vérifier dans Mes annonces
      </p>
      <div class="flex flex-wrap gap-3">
        <button type="button" @click="send()">Reprendre le même envoi</button>
        <button type="button" @click="forget">Abandonner la reprise</button>
      </div>
    </div>

    <fieldset :disabled="busy || !!pending" class="min-w-0 space-y-5">
      <div class="grid grid-cols-2 gap-3">
        <button
          type="button"
          class="!bg-blue-700 !py-6 text-lg focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-400"
          :aria-pressed="auction"
          @click="choose('auctions')"
        >
          Enchère
        </button>
        <button
          type="button"
          class="!bg-violet-700 !py-6 text-lg focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-400"
          :aria-pressed="d.type === 'trades'"
          @click="choose('trades')"
        >
          Échange
        </button>
      </div>

      <template v-if="d.type && rules">
        <div class="panel">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <h3 class="text-base font-bold text-gray-100">Cartes proposées · {{ used }}/{{ cap }}</h3>
            <p v-if="used > 0" data-testid="publish-lot-summary" class="text-xs font-semibold text-gray-300 tabular-nums">
              {{ d.cards.length }} {{ d.cards.length > 1 ? 'joueurs' : 'joueur' }} ·
              {{ techLotUnits }} {{ techLotUnits > 1 ? 'techniques' : 'technique' }}
            </p>
          </div>

          <div role="group" aria-label="Famille de cartes du lot" class="flex flex-wrap gap-2">
            <button
              type="button"
              data-testid="publish-lot-tab-PLAYER"
              :aria-pressed="lotFamily === 'PLAYER'"
              class="family-tab"
              :class="lotFamily === 'PLAYER' ? 'family-tab--active' : 'family-tab--inactive'"
              @click="lotFamily = 'PLAYER'"
            >
              <span>Joueurs</span>
              <span v-if="d.cards.length > 0" class="family-tab-badge">{{ d.cards.length }}</span>
            </button>
            <button
              type="button"
              data-testid="publish-lot-tab-TECHNIQUE"
              :aria-pressed="lotFamily === 'TECHNIQUE'"
              class="family-tab"
              :class="lotFamily === 'TECHNIQUE' ? 'family-tab--active' : 'family-tab--inactive'"
              @click="lotFamily = 'TECHNIQUE'"
            >
              <span>Techniques</span>
              <span v-if="techLotUnits > 0" class="family-tab-badge">{{ techLotUnits }}</span>
            </button>
          </div>

          <MarketTechniquePicker
            v-show="lotFamily === 'TECHNIQUE'"
            v-model="d.techniques"
            mode="publish"
            :places="cap - d.cards.length"
            :stock="techStock"
            @update:has-invalid="hasInvalidTechLot = $event"
          />

          <div
            v-show="lotFamily === 'PLAYER'"
            class="custom-scrollbar grid max-h-80 grid-cols-2 gap-4 overflow-y-auto pr-1 sm:grid-cols-4 md:grid-cols-5"
          >
            <button
              v-for="id in d.cards"
              :key="id"
              type="button"
              class="flex flex-col items-center gap-1.5 !p-1.5 text-center focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
              :class="reason(copies.get(id)) ? 'ring-2 ring-amber-400 !bg-amber-950/50 opacity-85' : ''"
              :data-selected-card-id="id"
              :aria-label="
                reason(copies.get(id))
                  ? `Retirer cet exemplaire (${reason(copies.get(id))})`
                  : 'Retirer cet exemplaire'
              "
              @click="toggle(id)"
            >
              <MarketCardThumb v-if="copies.has(id)" v-bind="copies.get(id)!" />
              <div
                v-else
                class="flex aspect-[3/4] w-full items-center justify-center rounded-lg border border-amber-400/60 bg-slate-950/80 p-2 text-xs text-amber-200"
              >
                Exemplaire #{{ id }} indisponible
              </div>
              <small
                class="text-xs leading-tight"
                :class="reason(copies.get(id)) ? 'text-amber-200 font-semibold' : 'text-gray-300'"
              >
                {{ reason(copies.get(id)) || 'Retirer #' + copies.get(id)?.instanceNumber }}
              </small>
            </button>
            <button
              type="button"
              class="min-h-32 border border-dashed border-slate-400 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
              :disabled="used >= cap"
              @click="picker?.open()"
            >
              ＋ Carte
            </button>
          </div>
          <PlayerCardSelector external ref="picker" :cards="owned" @select="select($event.id)" />
          <dialog
            ref="modal"
            class="m-auto max-h-[90dvh] w-[min(24rem,calc(100%-1.5rem))] rounded-2xl bg-slate-900 p-4 text-white backdrop:bg-black/70"
          >
            <div class="max-h-[64dvh] overflow-auto">
              <UserCardList
                :cards="rows"
                :disabled-ids="disabled"
                :reasons="reasons"
                silent
                :donor-ids="new Set(rows.filter((c) => d.cards.includes(c.cardId)).map((c) => c.id))"
                @select="
                  if ($event) {
                    toggle($event.cardId);
                    if (auction) modal?.close();
                  }
                "
              />
            </div>
            <button type="button" class="mt-3 w-full" @click="modal?.close()">
              Terminer · {{ used }}/{{ cap }}
            </button>
          </dialog>
        </div>

        <div v-if="auction" class="panel">
          <div class="grid gap-4 sm:grid-cols-2">
            <label>Prix de départ<input inputmode="numeric" v-model="d.startingPrice" /></label>
            <label>Prix de réserve<input inputmode="numeric" v-model="d.reservePrice" /></label>
          </div>
          <label class="flex items-center gap-2.5 text-sm">
            <input type="checkbox" v-model="d.autoReject" />
            <span>Refuser automatiquement la vente si le prix de réserve n'est pas atteint</span>
          </label>
        </div>
        <div v-else class="panel" data-testid="publish-wishes-section">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <h3 data-testid="wishes-global-counter" class="text-base font-bold text-gray-100">
              Souhaits indicatifs · {{ totalWishes }}/{{ limit }}
            </h3>
            <p v-if="totalWishes > 0" class="text-xs font-semibold text-gray-300 tabular-nums">
              {{ d.wishes.length }} {{ d.wishes.length > 1 ? 'joueurs' : 'joueur' }} ·
              {{ d.techniqueWishes.length }} {{ d.techniqueWishes.length > 1 ? 'techniques' : 'technique' }}
            </p>
          </div>

          <div role="group" aria-label="Famille de souhaits" class="flex flex-wrap gap-2">
            <button
              type="button"
              data-testid="publish-wish-tab-PLAYER"
              :aria-pressed="wishFamily === 'PLAYER'"
              class="family-tab"
              :class="wishFamily === 'PLAYER' ? 'family-tab--active' : 'family-tab--inactive'"
              @click="wishFamily = 'PLAYER'"
            >
              <span>Joueurs</span>
              <span v-if="d.wishes.length > 0" class="family-tab-badge">{{ d.wishes.length }}</span>
            </button>
            <button
              type="button"
              data-testid="publish-wish-tab-TECHNIQUE"
              :aria-pressed="wishFamily === 'TECHNIQUE'"
              class="family-tab"
              :class="wishFamily === 'TECHNIQUE' ? 'family-tab--active' : 'family-tab--inactive'"
              @click="wishFamily = 'TECHNIQUE'"
            >
              <span>Techniques</span>
              <span v-if="d.techniqueWishes.length > 0" class="family-tab-badge">{{ d.techniqueWishes.length }}</span>
            </button>
          </div>

          <MarketWishEditor
            v-show="wishFamily === 'PLAYER'"
            v-model="d.wishes"
            :limit="limit - d.techniqueWishes.length"
            hide-header
          />
          <MarketTechniquePicker
            v-show="wishFamily === 'TECHNIQUE'"
            v-model="d.techniqueWishes"
            mode="wish"
            :places="limit - d.wishes.length"
            @update:has-invalid="hasInvalidTechWishes = $event"
          />
        </div>

        <div class="panel">
          <label>Durée (HH:MM)<input v-model="d.time" @blur="clamp" /></label>
          <label class="flex items-center gap-2.5 text-sm">
            <input type="checkbox" v-model="d.scheduled" />
            <span>Programmer le début</span>
          </label>
          <input
            v-if="d.scheduled"
            type="datetime-local"
            aria-label="Début"
            :min="inputBounds.min"
            :max="inputBounds.max"
            v-model="d.start"
          />
          <div
            v-if="d.scheduled && schedule && schedule.candidates.length > 1"
            data-testid="schedule-occurrence-picker"
            role="radiogroup"
            aria-label="Occurrence du changement d’heure"
            class="space-y-2 rounded-xl border border-amber-400/50 bg-amber-950/30 p-3"
          >
            <p class="text-xs font-semibold text-amber-200">
              Heure répétée lors du changement d’heure · choisissez l’occurrence :
            </p>
            <div class="flex flex-wrap gap-2">
              <button
                v-for="cand in schedule.candidates"
                :key="cand.iso"
                type="button"
                role="radio"
                :aria-checked="d.startUtc === cand.iso"
                :aria-pressed="d.startUtc === cand.iso"
                :data-utc="cand.iso"
                @click="d.startUtc = cand.iso"
              >
                {{ d.start.slice(11) }} ({{ cand.offsetLabel }})
              </button>
            </div>
          </div>
          <label class="flex items-center gap-2.5 text-sm">
            <input type="checkbox" v-model="d.anonymous" @change="remember" />
            <span>Publier anonymement</span>
          </label>
        </div>

        <p v-if="invalid" data-testid="publish-invalid" class="text-sm font-semibold text-amber-200">
          {{ invalid }}
        </p>
        <div class="flex flex-wrap items-center justify-between gap-3 pt-1">
          <button
            type="button"
            class="px-5 py-3 text-sm focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
            @click="
              d = empty();
              notice = error = '';
            "
          >
            Réinitialiser
          </button>
          <button
            type="button"
            class="!bg-amber-400 px-6 py-3 text-sm text-slate-950 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-200"
            :disabled="!!invalid"
            @click="review = JSON.stringify(d)"
          >
            Publier
          </button>
        </div>
      </template>
    </fieldset>

    <ConfirmationDialog v-if="review" :disabled="busy || !!invalid" @cancel="review = ''" @confirm="confirm">
      <template #title>Publier cette annonce ?</template>
      <div class="space-y-1.5 pb-2 text-sm text-gray-200">
        <p>{{ used }} exemplaire(s)</p>
        <p v-for="t in d.techniques" :key="t.techniqueCardId">
          {{ techniqueSummaryLabel(t.techniqueCardId) }} ×{{ formatExactAmount(t.quantity) }}
        </p>
        <p v-for="t in d.techniqueWishes" :key="'wish-' + t.techniqueCardId" class="break-all">
          Souhait · {{ techniqueSummaryLabel(t.techniqueCardId) }} ×{{ formatExactAmount(t.quantity) }}
        </p>
        <p v-if="!d.scheduled" class="text-xs text-gray-400">Horaires estimés</p>
        <p data-testid="confirm-start">
          Début · {{ Number.isFinite(startMs) ? new Date(startMs).toLocaleString() : '' }}{{ startOffsetLabel }}
        </p>
        <p data-testid="confirm-end">
          Fin · {{ Number.isFinite(startMs) ? new Date(startMs + minutes(d.time) * 60000).toLocaleString() : '' }}
        </p>
        <p v-if="invalid" class="text-amber-300">{{ invalid }}</p>
      </div>
    </ConfirmationDialog>
  </section>
</template>

<style scoped>
.panel {
  display: grid;
  gap: 1rem;
  background: #111c30;
  border-radius: 1rem;
  padding: 1.25rem;
  grid-template-columns: minmax(0, 1fr);
}
.publish button {
  background: #334155;
  border-radius: 0.8rem;
  padding: 0.8rem 1rem;
  font-weight: bold;
}
.publish button[aria-pressed='true'] {
  outline: 3px solid #facc15;
}
.publish button:disabled {
  opacity: 0.5;
}
.publish .family-tab {
  display: inline-flex;
  align-items: center;
  gap: 0.45rem;
  border-radius: 9999px;
  border: 2px solid transparent;
  padding: 0.4rem 1rem;
  font-size: 0.75rem;
  font-weight: 700;
  text-transform: uppercase;
  letter-spacing: 0.05em;
  transition: border-color 0.15s ease, background-color 0.15s ease, color 0.15s ease;
}
.publish .family-tab--active {
  background: #eab308;
  color: #111827;
  border-color: #eab308;
  box-shadow: 0 0 12px rgba(234, 179, 8, 0.35);
}
.publish .family-tab--inactive {
  background: #1f2937;
  color: #d1d5db;
  border-color: #374151;
}
.publish .family-tab--inactive:hover {
  border-color: rgba(234, 179, 8, 0.5);
  color: #fef9c3;
}
.publish .family-tab-badge {
  border-radius: 9999px;
  padding: 0.05rem 0.45rem;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 0.7rem;
  background: rgba(15, 23, 42, 0.28);
}
label {
  text-align: left;
}
input:not([type='checkbox']) {
  background: #020617;
  color-scheme: dark;
  display: block;
  padding: 0.7rem;
  border-radius: 0.6rem;
  width: 100%;
  max-width: 22rem;
  margin-top: 0.4rem;
}
input[type='checkbox'] {
  accent-color: #facc15;
}
</style>
