<script setup lang="ts">
import { exactId } from '../utils/exactInteger';
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useAuthStore } from '@/modules/auth/stores/authStore';
import { useMarketSignalStore } from '../stores/marketSignalStore';
import { usePlayerStore } from '../stores/playerStore';
import { useCardRarityStore } from '../stores/cardRarityStore';
import { usePlayerCardStore } from '../stores/playerCardStore';
import { loadStores } from '../utils/loadStores';
import { appearances, fetchInventoryByPlayerCardId, fuse } from '../services/userCardService';
import { fetchCards } from '../services/playerCardService';
import type { UserCard } from '../types/userCard';
import type { PlayerCard } from '../types/playerCard';
import {
  effects,
  eligible,
  representatives,
  renderCard,
  toggleSlot,
  type Effect,
  type RenderedCard,
} from '../utils/fusion';
import BackButton from '../components/BackButton.vue';
import PlayerCardSelector from '../components/PlayerCardSelector.vue';
import UserCardList from '../components/UserCardList.vue';
import PlayerCardBasic from '../components/PlayerCardBasic.vue';
import PlayerCardFullArt from '../components/PlayerCardFullArt.vue';
import FusionSlots from '../components/FusionSlots.vue';
import ConfirmationDialog from '../components/ConfirmationDialog.vue';

const router = useRouter();
const route = useRoute();
const auth = useAuthStore();
const marketStore = useMarketSignalStore();
const players = usePlayerStore();
const rarities = useCardRarityStore();
const catalog = usePlayerCardStore();
const targetButton = ref<HTMLButtonElement>();
const picker = ref<InstanceType<typeof PlayerCardSelector>>();
const choices = ref<HTMLDialogElement>();
const options = ref<RenderedCard[]>([]);
const inventory = ref<UserCard[]>([]);
const candidates = ref<UserCard[]>([]);
const target = ref<UserCard>();
const slots = ref<(number | null)[]>([]);
const preview = ref<Effect>();
const confirming = ref(false);
const busy = ref(false);
const failed = ref(false);
const success = ref(false);
const message = ref('');
const selected = computed(() => new Set(slots.value.filter((id): id is number => id !== null)));
const full = computed(
  () => !!target.value && slots.value.length > 0 && selected.value.size === slots.value.length,
);
const favorites = computed(() =>
  inventory.value.filter((c) => selected.value.has(c.id) && c.isFavorite).map((c) => c.id),
);
const disabled = computed(
  () =>
    new Set(
      inventory.value
        .filter((c) => c.isLocked || c.id === target.value?.id || (full.value && !selected.value.has(c.id)))
        .map((c) => c.id),
    ),
);
const unavailable = computed(() => new Set(candidates.value.filter((c) => !eligible(c)).map((c) => c.id)));
const pieces = computed(() => {
  const byId = new Map(inventory.value.map((c) => [c.id, c]));
  return slots.value.map((id) => {
    const c = id && byId.get(id);
    return c ? renderCard(c.card, c) : undefined;
  });
});
const before = computed(() => target.value && renderCard(target.value.card, target.value));
const after = computed(() =>
  before.value && preview.value ? { ...before.value, [preview.value]: true } : before.value,
);
const name = computed(() => {
  const c = target.value?.card;
  const player = c && players.getPlayer(c.playerId);
  return c?.title || player?.nickname || player?.player.name;
});
const finishes = computed(() =>
  (Object.keys(effects) as Effect[]).filter((key) => key !== 'isFullArt' || target.value?.card.canBeFullArt),
);
const component = (card: RenderedCard) => (card.isFullArt ? PlayerCardFullArt : PlayerCardBasic);
let disposed = false;
onBeforeUnmount(() => {
  disposed = true;
});

function select(c?: UserCard) {
  if (!c || !eligible(c)) return;
  const cost = rarities.getCardRarity(c.card.rarityId)?.fusionCost;
  if (!cost) throw Error('Rareté indisponible');
  const same = inventory.value[0]?.card.id === c.card.id;
  inventory.value = candidates.value;
  const valid = new Set(
    inventory.value.filter((item) => !item.isLocked && item.id !== c.id).map((item) => item.id),
  );
  const previous = slots.value;
  slots.value = Array.from({ length: cost }, (_, i) => {
    const id = same && previous[i];
    return id && valid.has(id) ? id : null;
  });
  if (same) {
    for (const id of previous.slice(cost)) {
      if (id && valid.has(id)) toggleSlot(slots.value, id);
    }
  }
  target.value = c;
  preview.value = undefined;
  choices.value?.close();
}

async function choose(model: PlayerCard, instance?: number | string) {
  candidates.value = await fetchInventoryByPlayerCardId(auth.user!.id, model.id);
  if (disposed) return;
  const exact =
    instance === undefined
      ? candidates.value.length === 1
        ? candidates.value[0]
        : undefined
      : candidates.value.find((c) => c.id === instance);
  if (exact && eligible(exact)) return select(exact);
  if (instance !== undefined || !candidates.value.some(eligible)) {
    message.value = 'Cet exemplaire n’est plus disponible.';
    if (target.value?.card.id === model.id) target.value = undefined;
    if (!candidates.value.some(eligible)) {
      options.value = options.value.filter((c) => c.id !== model.id);
      return;
    }
  }
  choices.value?.showModal();
}

async function run(action: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  failed.value = false;
  message.value = '';
  try {
    await action();
  } catch {
    failed.value = true;
    message.value = 'Inventaire indisponible. Actualisez avant de continuer.';
  } finally {
    busy.value = false;
  }
}

async function refresh() {
  const user = auth.user!.id;
  const [copies] = await Promise.all([
    appearances(user),
    loadStores(),
    ...(rarities.isLoaded ? [rarities.fetchCardRarities(true)] : []),
    ...(catalog.isLoaded ? [catalog.fetchPlayerCards(true)] : []),
  ]);
  const models = new Map(catalog.getPlayerCards());
  if (copies.some((c) => !models.has(c.modelId))) {
    for (const card of await fetchCards()) models.set(card.id, card);
  }
  const available = new Set<number>();
  for (const c of copies) {
    const card = models.get(c.modelId);
    if (card && eligible({ ...c, card })) available.add(c.modelId);
  }
  const best = representatives(copies);
  options.value = [...models.values()]
    .filter((c) => available.has(c.id))
    .map((c) => renderCard(c, best.get(c.id)));
  return copies;
}

let pending: Parameters<typeof fuse>[1] | undefined;
async function sync() {
  const copies = await refresh();
  if (disposed) return;
  if (pending) {
    const request = pending;
    const ids = new Set(copies.map((c) => c.id));
    const updated = copies.find((c) => c.id === request.target);
    if (updated?.[request.effect] && request.donors.every((id) => !ids.has(id))) {
      if (target.value) target.value = { ...target.value, ...updated };
      inventory.value = inventory.value.filter((c) => ids.has(c.id));
      slots.value = [];
      success.value = true;
      if (!matchMedia('(prefers-reduced-motion: reduce)').matches)
        await new Promise((resolve) => setTimeout(resolve, 650));
      if (!disposed) await router.replace({ name: 'InazumaMyCollection', query: { instance: request.target } });
      return;
    }
    message.value = 'Inventaire actualisé. Vérifiez la sélection et confirmez à nouveau.';
    pending = undefined;
  }
  const modelId = target.value?.card.id ?? exactId(route.query.model);
  const instance =
    target.value?.id ?? (route.query.instance === undefined ? undefined : exactId(route.query.instance));
  const model = options.value.find((c) => c.id === modelId);
  if (model) await choose(model, instance);
  else if (modelId || instance !== undefined) {
    target.value = undefined;
    message.value = 'Cet exemplaire n’est plus disponible.';
  }
}
onMounted(() => run(sync));

watch(
  () => marketStore.inventoryVersion,
  async (next, prev) => {
    if (next === prev || next === 0 || busy.value || !auth.user?.id) return;
    try {
      const copies = await refresh();
      if (disposed) return;
      if (target.value) {
        const fresh = await fetchInventoryByPlayerCardId(auth.user.id, target.value.card.id);
        if (disposed) return;
        inventory.value = fresh;
        const freshTarget = fresh.find((c) => c.id === target.value?.id);
        const byId = new Map(fresh.map((c) => [c.id, c]));
        let invalidated = false;
        if (!freshTarget || !eligible(freshTarget)) {
          target.value = undefined;
          slots.value = [];
          invalidated = true;
        } else {
          target.value = freshTarget;
          slots.value = slots.value.map((id) => {
            if (id === null) return null;
            const c = byId.get(id);
            if (!c || c.isLocked || c.id === freshTarget.id) {
              invalidated = true;
              return null;
            }
            return id;
          });
        }
        if (invalidated && confirming.value) {
          confirming.value = false;
          preview.value = undefined;
          message.value = 'Inventaire mis à jour : vérifiez la sélection avant de confirmer.';
        }
      } else if (copies.length === 0) {
        options.value = [];
      }
    } catch {
      // Preserve current state on transient refresh failure
    }
  },
);

function toggle(id?: number) {
  if (!target.value || !id || busy.value || disabled.value.has(id)) return;
  toggleSlot(slots.value, id);
  if (!full.value) preview.value = undefined;
}
function activate(key: Effect) {
  if (!full.value || target.value?.[key]) return;
  if (preview.value === key) confirming.value = true;
  else preview.value = key;
}
let origin: [number, number] | undefined;
let moved = false;
function track(e: PointerEvent) {
  if (origin && Math.hypot(e.clientX - origin[0], e.clientY - origin[1]) > 7) moved = true;
}
function tap(e: MouseEvent) {
  if (moved && e.detail) return;
  if (preview.value) preview.value = undefined;
  else picker.value?.open();
}
function confirm() {
  if (!confirming.value || !target.value || !preview.value || !full.value || busy.value) return;
  const request = {
    model: target.value.card.id,
    target: target.value.id,
    donors: [...selected.value],
    favorites: favorites.value,
    effect: preview.value,
  };
  confirming.value = false;
  pending = request;
  preview.value = undefined;
  run(async () => {
    try {
      await fuse(auth.user!.id, request);
    } catch {
      // A lost response can follow a commit. Never replay before reading the inventory.
    }
    await sync();
  });
}
</script>

<template>
  <main class="fusion-page min-h-screen bg-gray-900 text-white px-4 pt-6 pb-24 text-center">
    <BackButton class="exit-fusion" :to="{ name: 'InazumaMyCollection' }" />
    <h1 class="font-bold uppercase tracking-widest text-yellow-400 text-xl mb-5">Fusion</h1>
    <p v-if="message" role="alert" class="text-orange-300">{{ message }}</p>
    <button v-if="failed" class="underline p-3" @click="run(sync)">Actualiser</button>
    <section :inert="busy || failed || success" class="fusion-layout player-sizing mx-auto max-w-[1600px]">
      <PlayerCardSelector ref="picker" external :cards="options" @select="(card) => run(() => choose(card))" />
      <div class="beneficiary">
        <div class="target-card">
          <button
            ref="targetButton"
            type="button"
            class="block mx-auto w-52 aspect-[3/4] rounded-xl bg-slate-950 ring-1 ring-gray-600"
            :class="{ complete: success }"
            :aria-label="preview ? 'Annuler l’aperçu' : 'Choisir le bénéficiaire'"
            @pointerdown="
              origin = [$event.clientX, $event.clientY];
              moved = false;
            "
            @pointermove="track"
            @pointerup="
              track($event);
              origin = undefined;
            "
            @pointercancel="
              origin = undefined;
              moved = true;
            "
            @click="tap"
          >
            <component v-if="after" :is="component(after)" :card="after" disable-hover detailed class="w-full" />
            <span v-else class="text-4xl text-slate-500">+</span>
          </button>
          <div class="target-caption mt-3 font-semibold">
            <template v-if="target">{{ name }} · #{{ target.instanceNumber }}</template>
          </div>
        </div>
        <div class="finishes flex flex-wrap justify-center gap-3 mt-4">
          <button
            v-for="key in finishes"
            :key="key"
            :aria-pressed="preview === key"
            :disabled="!full || target?.[key]"
            @click="activate(key)"
            class="fusion-action finish rounded-xl border border-slate-500 bg-slate-800 px-4 py-2 font-semibold disabled:opacity-40"
          >
            {{ effects[key] }}
          </button>
        </div>
      </div>
      <div v-if="target && !success" class="consumption">
        <FusionSlots :target="targetButton" :cards="pieces" @remove="toggle(slots[$event] ?? undefined)" />
        <UserCardList
          class="inventory mx-auto max-w-3xl"
          :cards="inventory"
          :disabled-ids="disabled"
          silent
          :donor-ids="selected"
          :target-id="target.id"
          @select="toggle($event?.id)"
        />
      </div>
    </section>
    <dialog
      ref="choices"
      aria-label="Choisir le bénéficiaire"
      class="m-auto rounded-xl max-h-[85vh] w-full max-w-2xl bg-gray-900 text-white p-4 border border-yellow-500 backdrop:bg-black/70"
    >
      <button class="float-right p-2" aria-label="Fermer" @click="choices?.close()">✕</button>
      <UserCardList :cards="candidates" :disabled-ids="unavailable" silent @select="select" />
    </dialog>
    <ConfirmationDialog
      v-if="confirming && target && preview && before && after"
      @cancel="confirming = false"
      @confirm="confirm"
    >
      <template #title>{{ name }} · #{{ target.instanceNumber }} · {{ effects[preview] }}</template>
      <div class="flex flex-wrap justify-center gap-4 mb-4 text-center">
        <div v-for="(card, i) in [before, after]" :key="i" class="w-40">
          {{ i ? 'Après' : 'Avant' }}
          <component :is="component(card)" :card="card" detailed disable-hover class="mt-2" />
        </div>
      </div>
      <p>Cette fusion est irréversible. Doublons consommés&thinsp;: {{ slots.length }}.</p>
      <p v-if="favorites.length" class="text-orange-300 font-bold">Dont {{ favorites.length }} en favoris.</p>
    </ConfirmationDialog>
  </main>
</template>

<style scoped>
@media (max-width: 640px) {
  .exit-fusion {
    position: absolute;
    top: 1rem;
    left: 1rem;
    bottom: auto;
    padding: 0.5rem !important;
  }
  .finish {
    padding: 0.55rem 0.68rem !important;
    font-size: 0.88rem;
  }
}
@media (min-width: 1024px) {
  .fusion-page {
    display: flex;
    flex-direction: column;
    flex: none;
    height: 100dvh;
    min-height: 0;
    padding: 1.5rem 0 1rem !important;
  }
  .fusion-layout {
    flex: 1;
    width: 100%;
    padding-inline: 1.5rem;
    min-height: 0;
    display: grid;
    grid-template-rows: minmax(0, 1fr);
    grid-template-columns: max-content minmax(0, 1fr);
    gap: var(--player-gap);
    container-type: inline-size;
  }
  .beneficiary {
    align-self: center;
    display: flex;
    align-items: center;
    gap: var(--player-gap);
  }
  .target-card {
    width: calc((100cqw + var(--player-gap)) / var(--player-columns) - var(--player-gap));
  }
  .target-card button {
    width: 100%;
  }
  .target-caption {
    /* Réserver deux lignes même avant le choix du modèle. */
    min-height: 3em;
    overflow-wrap: anywhere;
  }
  .finishes {
    order: -1;
    flex-direction: column;
    margin-top: 0 !important;
  }
  .consumption {
    display: flex;
    flex-direction: column;
    gap: var(--player-gap);
    min-height: 0;
    min-width: 0;
  }
  .inventory {
    width: 100%;
    flex: 1;
    min-height: 0;
  }
  .inventory :deep(.custom-scrollbar) {
    max-height: none;
    flex: 1;
  }
}
@media (max-width: 1023px) {
  .target-caption:empty {
    display: none;
  }
}
@media (prefers-reduced-motion: no-preference) {
  .complete {
    animation: celebrate 0.65s ease-out;
  }
  @keyframes celebrate {
    45% {
      scale: 1.07;
      box-shadow: 0 0 64px #8dfaff;
      filter: brightness(1.4);
    }
  }
}
</style>
