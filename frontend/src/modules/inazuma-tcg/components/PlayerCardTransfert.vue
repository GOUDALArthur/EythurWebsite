<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import type { PlayerCard } from '../types/playerCard';
import type { UserCard } from '../types/userCard';
import { usePlayerCardStore } from '../stores/playerCardStore';
import { fetchInventoryByPlayerCardId, transferTechniques } from '../services/userCardService';
import { useCardRarityStore } from '../stores/cardRarityStore';
import { usePlayerStore } from '../stores/playerStore';
import PlayerCardSelector from './PlayerCardSelector.vue';
import ConfirmationDialog from './ConfirmationDialog.vue';
import UserCardList from './UserCardList.vue';

import { renderCard, type Appearance } from '../utils/fusion';
type Side = 'source' | 'target';
type Selection = { model?: PlayerCard, instance?: UserCard };
const props = defineProps<{
  best: Map<number, Appearance>, ownedCards: number[], initialInventory: UserCard[],
  userId: string, initialSide: Side, initialCard: PlayerCard, initialInstance?: UserCard
}>();
const emit = defineEmits<{ close: [], updated: [cards: UserCard[]] }>();
const players = usePlayerStore();
const rarities = useCardRarityStore();
const dialog = ref<HTMLDialogElement>();
const sides: Side[] = ['source', 'target'];
const selections = reactive<Record<Side, Selection>>({ source: {}, target: {} });
selections[props.initialSide] = { model: props.initialCard, instance: props.initialInstance };
const cardStore = usePlayerCardStore();
const models = computed(() => {
  const owned = new Set(props.ownedCards);
  return Array.from(cardStore.getPlayerCards().values()).filter(card => card.isAvailable && owned.has(card.id)).map(card => renderCard(card, props.best.get(card.id)));
});
const inventory = reactive<Record<number, UserCard[]>>({
  [props.initialCard.id]: props.initialInventory
});
const loading = reactive(new Set<number>());
const failed = reactive(new Set<number>());
const busy = ref(false);
const confirming = ref(false);
const error = ref('');

const rank = (card: PlayerCard) => rarities.getCardRarity(card.rarityId)?.level ?? NaN;

function compatible(source: PlayerCard, target: PlayerCard) {
  const player = players.getPlayer(source.playerId)?.player.id;
  return player !== undefined && player === players.getPlayer(target.playerId)?.player.id &&
      rank(source) <= rank(target);
}

function instances(side: Side) {
  const model = selections[side].model;
  return model ? inventory[model.id] ?? [] : [];
}

function options(side: Side) {
  const other = selections[side === 'source' ? 'target' : 'source'].model;
  const cards = models.value;
  if (!other) return cards;
  return cards.filter(card => side === 'source' ? compatible(card, other) : compatible(other, card));
}

const canTransfer = computed(() => {
  const { source, target } = selections;
  const from = source.instance;
  const to = target.instance;
  if (!source.model || !target.model || !from || !to || from.id === to.id ||
      !compatible(source.model, target.model)) return false;
  if (source.model.id !== target.model.id && rank(source.model) === rank(target.model) && !to.isUpgraded) return false;
  return from.techniquesLearnt.some(t => t.masteryLevel > 0 &&
      to.techniquesLearnt.some(u => u.id === t.id && u.masteryLevel < 3));
});

onMounted(() => dialog.value?.showModal());

async function choose(side: Side, model: PlayerCard) {
  error.value = '';
  if (selections[side].model?.id !== model.id) selections[side] = { model };
  if (inventory[model.id] || loading.has(model.id)) return;
  loading.add(model.id);
  failed.delete(model.id);
  try {
    inventory[model.id] = await fetchInventoryByPlayerCardId(props.userId, model.id);
  } catch {
    failed.add(model.id);
  } finally {
    loading.delete(model.id);
  }
}

function reset() {
  error.value = '';
  for (const side of sides) selections[side] = {};
}

async function confirmTransfer() {
  confirming.value = false;
  const from = selections.source.instance;
  const to = selections.target.instance;
  if (busy.value || !canTransfer.value || !from || !to) return;
  busy.value = true;
  error.value = '';
  try {
    const cards = await transferTechniques(props.userId, from.id, to.id);
    for (const side of sides) {
      const selection = selections[side];
      selection.instance = undefined;
      if (selection.model) inventory[selection.model.id] = cards.filter(card => card.card.id === selection.model?.id);
    }
    emit('updated', cards);
  } catch {
    error.value = 'Transfert impossible. Vérifiez vos exemplaires et réessayez.';
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <dialog ref="dialog" aria-label="Transfert de techniques" @cancel.prevent="!busy && emit('close')"
          class="m-auto w-[95vw] max-w-5xl rounded-3xl border-[2px] border-solid border-orange-500 bg-gray-900 p-4 text-white backdrop:bg-black/75">
    <button class="absolute top-4 right-4" aria-label="Fermer" :disabled="busy" @click="emit('close')">✕</button>
    <fieldset :disabled="busy" :inert="busy" class="min-w-0 text-center">
      <button class="rounded-full border px-4 py-1 hover:text-yellow-400" @click="reset">Réinitialiser</button>
      <div class="relative grid grid-cols-2 gap-6 pb-3">
        <section v-for="side in sides" :key="side" class="min-w-0">
          <h3 class="my-2 font-bold text-orange-400">{{ side === 'source' ? 'Source' : 'Cible' }}</h3>
          <div class="h-[34vh] mb-4 rounded-xl bg-slate-950/60 p-2">
            <p v-if="loading.has(selections[side].model?.id ?? -1)" role="status">Chargement…</p>
            <p v-else-if="failed.has(selections[side].model?.id ?? -1)" role="alert">
              Impossible de charger les exemplaires.
              <button class="underline" @click="choose(side, selections[side].model!)">Réessayer</button>
            </p>
            <UserCardList v-else-if="selections[side].model" class="h-full"
                          :cards="instances(side)"
                          :selected-id="selections[side].instance?.id"
                          @select="selections[side].instance = $event; error = ''" />
          </div>
          <PlayerCardSelector :cards="options(side)" :selected="selections[side].model && renderCard(selections[side].model!, selections[side].instance ?? best.get(selections[side].model!.id))"
                              :active="!!selections[side].instance" @select="choose(side, $event)" />
        </section>
        <div aria-hidden="true" class="absolute inset-y-0 left-1/2 -translate-x-1/2 flex flex-col items-center pointer-events-none">
          <div class="w-px flex-1 bg-white"></div>
          <svg class="text-orange-400 w-10 sm:w-16 mb-12 sm:mb-[70px] md:mb-[92px]" viewBox="0 0 64 32" fill="currentColor">
            <path d="M0 13h46V1l18 15-18 15V19H0z"/>
          </svg>
        </div>
      </div>
      <button :disabled="!canTransfer || busy" class="rounded-full bg-orange-400 px-6 py-2 font-bold text-gray-950 disabled:bg-gray-500"
              @click="confirming = true">Confirmer</button>
    </fieldset>
    <p v-if="error" role="alert" class="text-center text-red-300 mt-2">
      {{ error }}
    </p>
  </dialog>

  <ConfirmationDialog v-if="confirming" :disabled="busy || !canTransfer"
                      @cancel="confirming = false" @confirm="confirmTransfer">
    <template #title>
      Confirmer le transfert de <strong class="text-orange-400">l'apprentissage des techniques</strong> vers la carte cible ?
    </template>
  </ConfirmationDialog>
</template>
