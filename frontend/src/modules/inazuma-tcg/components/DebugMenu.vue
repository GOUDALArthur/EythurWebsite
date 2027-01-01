<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import DebugCollections from './DebugCollections.vue';
import type { DebugCard, DebugState, DebugTechnique } from '../types/debug';
import {
    addDebugPlayerCards, changeDebugCurrency, changeDebugManuscripts, fetchDebugAccess,
    fetchDebugState, fetchDebugTechniques, removeDebugPlayerCard, setDebugCurrency, setDebugManuscripts, setDebugMastery,
} from '../services/debugService';

const emit = defineEmits<{ changed: [] }>();
const allowed = ref(false);
const dialog = ref<HTMLDialogElement>();
const state = ref<DebugState>();
const showCollections = ref(false);
const savingCollection = ref(false);
const busy = ref(false);
const changed = ref(false);
const error = ref('');
const success = ref('');
const currency = ref<'gold' | 'token'>('gold');
const currencyQuantity = ref('100');
const validCurrency = computed(() => /^(0|[1-9]\d{0,18})$/.test(currencyQuantity.value)
  && BigInt(currencyQuantity.value) <= 9223372036854775807n);
const positiveCurrency = computed(() => validCurrency.value && currencyQuantity.value !== '0');
const playerSearch = ref('');
const playerCardId = ref<number>();
const playerQuantity = ref(1);
const manuscriptSearch = ref('');
const manuscriptId = ref<number>();
const manuscriptQuantity = ref(1);
const instanceId = ref<number>();
const techniqueId = ref<number>();
const techniques = ref<DebugTechnique[]>([]);
const masteryLevel = ref(0);
const masteryProgress = ref(0);

const cardLabels = computed(() => new Map(state.value?.playerCards.map(card => [card.id, card.label])));
const matchingPlayers = computed(() => searchCards(state.value?.playerCards, playerSearch.value, playerCardId.value));
const matchingManuscripts = computed(() => searchCards(state.value?.techniqueCards, manuscriptSearch.value, manuscriptId.value));
const technique = computed(() => techniques.value.find(item => item.id === techniqueId.value));
const maxProgress = computed(() => {
    if (masteryLevel.value === 1) return Math.max(0, (technique.value?.stepOne ?? 1) - 1);
    if (masteryLevel.value === 2) return Math.max(0, (technique.value?.stepTwo ?? 1) - 1);
    return 0;
});
const manuscriptStock = computed(() => state.value?.techniqueCards.find(card => card.id === manuscriptId.value)?.quantity ?? 0);
const targetValid = (quantity: number) => Number.isInteger(quantity) && quantity >= 0 && quantity <= 2147483647;
const quantityValid = (quantity: number, max = 2147483647) =>
    targetValid(quantity) && quantity > 0 && quantity <= max;

function searchCards(cards: DebugCard[] = [], search: string, selectedId?: number) {
    const query = search.trim().toLocaleLowerCase();
    return cards.filter(card => card.id === selectedId || card.label.toLocaleLowerCase().includes(query) ||
        String(card.id) === query);
}

watch(technique, item => {
    masteryLevel.value = item?.masteryLevel ?? 0;
    masteryProgress.value = item?.masteryProgress ?? 0;
}, { flush: 'sync' });

function changeLevel() {
    masteryProgress.value = Math.min(masteryProgress.value || 0, maxProgress.value);
}

onMounted(async () => {
    try {
        allowed.value = (await fetchDebugAccess()).allowed;
    } catch {
        allowed.value = false;
    }
});

async function reloadTechniques() {
    techniques.value = instanceId.value === undefined ? [] : await fetchDebugTechniques(instanceId.value);
}

async function reloadState() {
    state.value = await fetchDebugState();
    if (!state.value.userCards.some(card => card.id === instanceId.value)) {
        instanceId.value = undefined;
        techniqueId.value = undefined;
    }
    await reloadTechniques();
}

async function run(action: () => Promise<void>, message = '') {
    if (busy.value) return;
    busy.value = true;
    error.value = '';
    success.value = '';
    try {
        await action();
        success.value = message;
    } catch (cause) {
        error.value = cause instanceof Error ? cause.message : 'Une erreur est survenue';
    } finally {
        busy.value = false;
    }
}

function mutate(action: () => Promise<void>) {
    return run(async () => {
        await action();
        changed.value = true;
        try {
            await reloadState();
        } catch {
            state.value = undefined;
            throw new Error('Action enregistrée. Actualise le panneau pour retrouver les données.');
        }
    }, 'Action enregistrée.');
}

function open() {
    dialog.value?.showModal();
    void run(reloadState);
}

function close() {
    showCollections.value = false;
    if (changed.value) emit('changed');
    changed.value = false;
}

function removeInstance() {
    const id = instanceId.value;
    if (id === undefined || !window.confirm(`Retirer l’exemplaire #${id} et ses apprentissages ?`)) return;
    void mutate(() => removeDebugPlayerCard(id));
}

function selectInstance() {
    techniqueId.value = undefined;
    techniques.value = [];
    void run(reloadTechniques);
}
</script>

<template>
  <Teleport v-if="allowed" to="body">
  <div class="debug-menu-anchor">
    <button type="button" class="debug-menu-trigger" @click="open">Debug</button>
    <dialog ref="dialog" class="debug-menu" aria-labelledby="debug-menu-title"
            @close="close" @cancel="(busy || savingCollection) && $event.preventDefault()">
      <header>
        <h2 id="debug-menu-title">Debug Inazuma TCG</h2>
        <button type="button" :disabled="busy || savingCollection" @click="dialog?.close()">Fermer</button>
      </header>

      <div class="debug-menu-actions" v-if="state">
        <button type="button" :disabled="savingCollection" :aria-pressed="!showCollections" @click="showCollections = false">Inventaire</button>
        <button type="button" :aria-pressed="showCollections" :disabled="busy" @click="showCollections = true">Collections</button>
      </div>
      <DebugCollections v-if="state" v-show="showCollections" :active="showCollections" :state="state" @saving="savingCollection = $event" />
      <div v-show="!showCollections">
      <p v-if="busy" role="status">Chargement…</p>
      <p v-if="error" role="alert" class="debug-menu-error">{{ error }}</p>
      <p v-if="success" role="status">{{ success }}</p>
      <button v-if="error" type="button" :disabled="busy" @click="run(reloadState)">Actualiser les données</button>

      <template v-if="state">
        <fieldset :disabled="busy">
          <legend>Monnaies</legend>
          <p>{{ state.gold }} or · {{ state.token }} jetons d’entraînement</p>
          <label>Monnaie
            <select v-model="currency">
              <option value="gold">Or</option>
              <option value="token">Jetons d’entraînement</option>
            </select>
          </label>
          <label>Quantité <input v-model="currencyQuantity" inputmode="numeric" maxlength="19"></label>
          <div class="debug-menu-actions">
            <button :disabled="!positiveCurrency" @click="mutate(() => changeDebugCurrency(currency, currencyQuantity))">Ajouter</button>
            <button :disabled="!positiveCurrency || BigInt(currencyQuantity) > BigInt(state[currency])"
                    @click="mutate(() => changeDebugCurrency(currency, '-' + currencyQuantity))">Retirer</button>
            <button :disabled="!validCurrency"
                    @click="mutate(() => setDebugCurrency(currency, currencyQuantity))">Fixer</button>
            <button @click="mutate(() => setDebugCurrency(currency, 0))">Remettre à 0</button>
          </div>
        </fieldset>

        <fieldset :disabled="busy">
          <legend>Cartes joueurs</legend>
          <label>Rechercher une carte <input v-model="playerSearch" type="search"></label>
          <label>Carte du catalogue
            <select v-model="playerCardId">
              <option :value="undefined" disabled>Choisir une carte</option>
              <option v-for="card in matchingPlayers" :key="card.id" :value="card.id">{{ card.label }} (#{{ card.id }})</option>
            </select>
          </label>
          <label>Quantité <input v-model.number="playerQuantity" type="number" min="1" max="100"></label>
          <button :disabled="!playerCardId || !quantityValid(playerQuantity, 100)"
                  @click="mutate(() => addDebugPlayerCards(playerCardId!, playerQuantity))">Ajouter les exemplaires</button>
        </fieldset>

        <fieldset :disabled="busy">
          <legend>Manuscrits</legend>
          <label>Rechercher un manuscrit <input v-model="manuscriptSearch" type="search"></label>
          <label>Manuscrit du catalogue
            <select v-model="manuscriptId">
              <option :value="undefined" disabled>Choisir un manuscrit</option>
              <option v-for="card in matchingManuscripts" :key="card.id" :value="card.id">
                {{ card.label }} (#{{ card.id }}) · Stock {{ card.quantity ?? 0 }}
              </option>
            </select>
          </label>
          <label>Quantité <input v-model.number="manuscriptQuantity" type="number" min="0" max="2147483647"></label>
          <div class="debug-menu-actions">
            <button :disabled="!manuscriptId || !quantityValid(manuscriptQuantity)"
                    @click="mutate(() => changeDebugManuscripts(manuscriptId!, manuscriptQuantity))">Ajouter</button>
            <button :disabled="!manuscriptId || !quantityValid(manuscriptQuantity) || manuscriptQuantity > manuscriptStock"
                    @click="mutate(() => changeDebugManuscripts(manuscriptId!, -manuscriptQuantity))">Retirer</button>
            <button :disabled="!manuscriptId || !targetValid(manuscriptQuantity)"
                    @click="mutate(() => setDebugManuscripts(manuscriptId!, manuscriptQuantity))">Fixer</button>
            <button :disabled="!manuscriptId" @click="mutate(() => setDebugManuscripts(manuscriptId!, 0))">Remettre à 0</button>
          </div>
        </fieldset>

        <fieldset :disabled="busy">
          <legend>Exemplaires possédés et apprentissage</legend>
          <label>Exemplaire joueur
            <select v-model="instanceId" @change="selectInstance">
              <option :value="undefined" disabled>{{ state.userCards.length ? 'Choisir un exemplaire' : 'Aucun exemplaire' }}</option>
              <option v-for="card in state.userCards" :key="card.id" :value="card.id">
                {{ cardLabels.get(card.playerCardId) }} · Exemplaire #{{ card.id }}
              </option>
            </select>
          </label>
          <button :disabled="!instanceId" @click="removeInstance">Retirer cet exemplaire</button>

          <label v-if="instanceId">Technique
            <select v-model="techniqueId" :disabled="!techniques.length">
              <option :value="undefined" disabled>{{ techniques.length ? 'Choisir une technique' : 'Aucune technique disponible' }}</option>
              <option v-for="item in techniques" :key="item.id" :value="item.id">
                {{ item.name }} · Niveau {{ item.masteryLevel }}, progression {{ item.masteryProgress }}
              </option>
            </select>
          </label>

          <template v-if="technique">
            <label>Niveau de maîtrise
              <select v-model.number="masteryLevel" @change="changeLevel">
                <option :value="0">0 · Désapprise</option>
                <option :value="1">1</option>
                <option :value="2">2</option>
                <option :value="3">3 · Maximum</option>
              </select>
            </label>
            <label>Progression (0 à {{ maxProgress }})
              <input v-model.number="masteryProgress" type="number" min="0" :max="maxProgress" :disabled="maxProgress === 0">
            </label>
            <button :disabled="!Number.isInteger(masteryProgress) || masteryProgress < 0 || masteryProgress > maxProgress"
                    @click="mutate(() => setDebugMastery(instanceId!, techniqueId!, masteryLevel, masteryProgress))">Enregistrer la maîtrise</button>
          </template>
        </fieldset>
      </template>
      </div>
    </dialog>
  </div>
  </Teleport>
</template>

<style scoped>
.debug-menu-anchor {
  position: fixed;
  inset: 0;
  pointer-events: none;
  z-index: 40;
}

.debug-menu-trigger {
  position: absolute;
  right: 1rem;
  bottom: 1rem;
  pointer-events: auto;
  background: #182131;
  color: white;
}

.debug-menu {
  pointer-events: auto;
  width: min(38rem, calc(100vw - 2rem));
  max-height: calc(100dvh - 2rem);
  padding: 1rem;
  border-radius: .5rem;
  @apply bg-gray-900 text-gray-100;
  color-scheme: dark;
}

.debug-menu::backdrop { background: rgb(0 0 0 / 65%); }
header, .debug-menu-actions { display: flex; align-items: center; gap: .5rem; }
.debug-menu-actions { flex-wrap: wrap; }
header { justify-content: space-between; margin-bottom: .5rem; }
h2, legend { font-weight: 700; }
fieldset { border: 1px solid #94a3b8; padding: .75rem; margin-top: .75rem; min-width: 0; }
label { display: grid; gap: .25rem; margin: .5rem 0; }
select, input, button { border: 1px solid #64748b; border-radius: .25rem; padding: .35rem .6rem; }
.debug-menu select, .debug-menu input, .debug-menu button { @apply bg-gray-800; }
select { width: 100%; }
button[aria-pressed="true"] { border-color: #7dd3fc; color: #7dd3fc; }
button:disabled { opacity: .5; }
.debug-menu-error { @apply text-red-300; }
</style>
