<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from 'vue';
import { useMarketStore } from '../stores/marketStore';
import { inventory, issueMarketOperation, type MarketCopy } from '../services/marketService';
import {
  duration,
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
const key = 'market.publish.v1.' + account;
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
try {
  const data = JSON.parse(sessionStorage.getItem(key) ?? 'null');
  if (data) {
    const sample = empty();
    const normalized = { startUtc: '', ...data };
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
      if (v.type) sessionStorage.setItem(key, JSON.stringify(v));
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
    d.value = {
      ...d.value,
      type,
      cards: [],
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
  return wait > 0 ? '🕒 Encore ' + Math.ceil(wait / 60000) + ' min' : '';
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
        .filter((c) => reason(c) || (d.value.cards.length >= cap.value && !d.value.cards.includes(c.cardId)))
        .map((c) => c.id),
    ),
);

function toggle(id: string) {
  const ids = d.value.cards;
  if (ids.includes(id)) ids.splice(ids.indexOf(id), 1);
  else if (ids.length < cap.value && !reason(copies.value.get(id))) ids.push(id);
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
  if (!v.cards.length || v.cards.length > cap.value || v.cards.some((id) => reason(copies.value.get(id))))
    return 'Vérifiez les exemplaires proposés.';
  if (auction.value) {
    if (!positive(v.startingPrice) || !positive(v.reservePrice))
      return 'Indiquez deux prix entiers positifs valides.';
    if (BigInt(v.reservePrice) < BigInt(v.startingPrice)) return 'Réserve inférieure au départ.';
  } else if (
    v.wishes.reduce((n, w) => n + Number(w.quantity), 0) > limit.value ||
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
      durationMinutes: minutes(time),
      anonymous,
      ...(scheduled ? { beginAt: currentSchedule.selected.iso } : {}),
      ...(auction.value ? { startingPrice, reservePrice, autoReject } : { wishes }),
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
          <h3 class="text-base font-bold text-gray-100">Cartes proposées · {{ d.cards.length }}/{{ cap }}</h3>
          <div class="grid grid-cols-2 gap-4 sm:grid-cols-4 md:grid-cols-5">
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
              :disabled="d.cards.length >= cap"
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
              Terminer · {{ d.cards.length }}/{{ cap }}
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
        <MarketWishEditor v-else class="panel" v-model="d.wishes" :limit="limit" />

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
