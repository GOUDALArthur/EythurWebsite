<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from 'vue';
import { useMarketStore } from '../stores/marketStore';
import { inventory, issueMarketOperation, type MarketCopy } from '../services/marketService';
import { duration, minutes, maximum, positive, validWish, localMinute } from '../utils/publication';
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
    time: rules.value ? duration(rules.value.minimumMinutes) : '',
  };
}
const d = ref(empty());
try {
  const data = JSON.parse(sessionStorage.getItem(key) ?? 'null');
  if (data) {
    const sample = empty();
    if (
      !['auctions', 'trades'].includes(data.type) ||
      Object.keys(sample).some((k) => typeof data[k] !== typeof sample[k as keyof typeof sample]) ||
      !Array.isArray(data.cards) ||
      !data.cards.every(positive) ||
      new Set(data.cards).size !== data.cards.length ||
      !Array.isArray(data.wishes) ||
      !data.wishes.every(validWish)
    )
      throw Error();
    d.value = Object.fromEntries(Object.keys(sample).map((k) => [k, data[k]])) as typeof sample;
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
function remember() {
  try {
    localStorage.setItem(pref, String(d.value.anonymous));
  } catch {}
}
let generation = 0;
onBeforeUnmount(() => generation++);
async function load() {
  const n = ++generation;
  failed.value = false;
  try {
    const [inv, op] = await Promise.all([inventory(), issueMarketOperation()]);
    if (n !== generation || account !== store.accountId) return;
    store.updateClock(op.serverTime);
    rules.value = op;
    stock.value = inv.cards;
    limit.value = inv.lot;
    if (!d.value.time) d.value.time = duration(op.minimumMinutes);
  } catch {
    failed.value = true;
  }
}
void load();
const { busy, pending, error, send, forget } = useMarketMutation(
  'publish',
  () => {
    d.value = empty();
    void store.loadBalance();
    void store.loadAlerts();
    void store.loadCatalog(true);
    emit('published');
  },
  () => {
    void load();
    void store.syncMarket();
  },
);
const auction = computed(() => d.value.type === 'auctions');
const cap = computed(() => (auction.value ? 1 : limit.value));
function choose(type: string) {
  if (type !== d.value.type)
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
const max = computed(() =>
  rules.value ? maximum(now.value, d.value.scheduled ? d.value.start : '', rules.value) : -1,
);
function clamp() {
  if (max.value > 0 && minutes(d.value.time) > max.value) d.value.time = duration(max.value);
}
watch(max, clamp);
const invalid = computed(() => {
  const v = d.value;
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
  )
    return 'Corrigez vos souhaits.';
  if ((v.scheduled && !v.start) || max.value < 0) return 'Choisissez un début dans la plage autorisée.';
  if (minutes(v.time) < rules.value.minimumMinutes || minutes(v.time) > max.value)
    return 'Durée autorisée de ' + duration(rules.value.minimumMinutes) + ' à ' + duration(max.value);
  return '';
});
const start = computed(() => (d.value.scheduled ? Date.parse(d.value.start) : now.value));
function confirm() {
  const snapshot = review.value;
  review.value = '';
  void send(d.value.type, () => {
    if (invalid.value || snapshot !== JSON.stringify(d.value)) return null;
    const { cards, time, anonymous, scheduled, startingPrice, reservePrice, autoReject, wishes } = d.value;
    return {
      cards,
      durationMinutes: minutes(time),
      anonymous,
      ...(scheduled ? { beginAt: new Date(start.value).toISOString() } : {}),
      ...(auction.value ? { startingPrice, reservePrice, autoReject } : { wishes }),
    };
  });
}
</script>
<template>
  <section class="publish mx-auto max-w-4xl text-white">
    <p v-if="notice || error" role="alert" class="p-3 text-amber-200">{{ error || notice }}</p>
    <button v-if="failed" @click="load">Réessayer la lecture</button>
    <div v-if="pending && !busy" class="space-y-3">
      <p>Envoi à vérifier dans Mes annonces</p>
      <button @click="send()">Reprendre le même envoi</button
      ><button @click="forget">Abandonner la reprise</button>
    </div>
    <fieldset :disabled="busy || !!pending" class="min-w-0 space-y-5">
      <div class="grid grid-cols-2 gap-3">
        <button class="!bg-blue-700 !py-6 text-lg" :aria-pressed="auction" @click="choose('auctions')">
          Enchère
        </button>
        <button
          class="!bg-violet-700 !py-6 text-lg"
          :aria-pressed="d.type === 'trades'"
          @click="choose('trades')"
        >
          Échange
        </button>
      </div>
      <template v-if="d.type && rules">
        <div class="panel">
          <h3>Cartes proposées · {{ d.cards.length }}/{{ cap }}</h3>
          <div class="grid grid-cols-2 gap-3 sm:grid-cols-4 md:grid-cols-6">
            <button
              v-for="id in d.cards"
              :key="id"
              class="!p-0"
              aria-label="Retirer cet exemplaire"
              @click="toggle(id)"
            >
              <MarketCardThumb v-if="copies.has(id)" v-bind="copies.get(id)!" />
              <small>{{ reason(copies.get(id)) || 'Retirer #' + copies.get(id)?.instanceNumber }}</small>
            </button>
            <button
              class="border border-dashed border-slate-400 min-h-28"
              :disabled="d.cards.length >= cap"
              @click="picker?.open()"
            >
              ＋ Carte
            </button>
          </div>
          <PlayerCardSelector external ref="picker" :cards="owned" @select="select($event.id)" />
          <dialog
            ref="modal"
            class="m-auto max-h-[90dvh] w-96 rounded-2xl bg-slate-900 p-4 text-white backdrop:bg-black/70"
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
            <button @click="modal?.close()">Terminer · {{ d.cards.length }}/{{ cap }}</button>
          </dialog>
        </div>
        <div v-if="auction" class="panel">
          <div class="grid gap-4 sm:grid-cols-2">
            <label>Prix de départ<input inputmode="numeric" v-model="d.startingPrice" /></label>
            <label>Prix de réserve<input inputmode="numeric" v-model="d.reservePrice" /></label>
          </div>
          <label
            ><input type="checkbox" v-model="d.autoReject" /> Refuser automatiquement la vente si le prix de
            réserve n'est pas atteint</label
          >
        </div>
        <MarketWishEditor v-else class="panel" v-model="d.wishes" :limit="limit" />
        <div class="panel">
          <label>Durée (HH:MM)<input v-model="d.time" @blur="clamp" /></label>
          <label><input type="checkbox" v-model="d.scheduled" /> Programmer le début</label>
          <input
            v-if="d.scheduled"
            type="datetime-local"
            aria-label="Début"
            :min="localMinute(now)"
            :max="localMinute(now + rules.startLimitMinutes * 60000)"
            v-model="d.start"
          />
          <label
            ><input type="checkbox" v-model="d.anonymous" @change="remember" /> Publier anonymement</label
          >
        </div>
        <p v-if="invalid" class="text-amber-200">{{ invalid }}</p>
        <div class="flex flex-wrap justify-between gap-3">
          <button
            @click="
              d = empty();
              notice = error = '';
            "
          >
            Réinitialiser
          </button>
          <button
            class="!bg-amber-400 text-slate-950"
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
      <p v-if="!d.scheduled">Horaires estimés</p>
      <p>Début · {{ new Date(start).toLocaleString() }}</p>
      <p>Fin · {{ new Date(start + minutes(d.time) * 60000).toLocaleString() }}</p>
      {{ invalid }}
    </ConfirmationDialog>
  </section>
</template>
<style scoped>
.panel {
  display: grid;
  gap: 1rem;
  background: #111c30;
  border-radius: 1rem;
  padding: 1.2rem;
  grid-template-columns: minmax(0, 1fr);
}
.publish button {
  background: #334155;
  border-radius: 0.8rem;
  padding: 0.8rem;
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
