<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { DebugCollection, DebugState } from '../types/debug';
import { fetchDebugCollections, saveDebugCollection } from '../services/debugService';

const props = defineProps<{ state: DebugState; active: boolean }>();
const emit = defineEmits<{ saving: [value: boolean] }>();
const sections = [
    { key: 'players', title: 'Joueurs requis', catalog: 'playerCards' },
    { key: 'techniques', title: 'Techniques requises', catalog: 'techniqueCards' },
    { key: 'playerRewards', title: 'Récompenses · Joueurs', catalog: 'playerCards' },
    { key: 'techniqueRewards', title: 'Récompenses · Techniques', catalog: 'techniqueCards' },
] as const;
type Section = typeof sections[number];
const collections = ref<DebugCollection[]>([]);
const draft = ref<DebugCollection>();
const search = ref<Record<string, string>>({});
const pending = ref(false);
const error = ref('');
const message = ref('');
const original = ref('');
const dirty = computed(() => JSON.stringify(draft.value) !== original.value);

function select(item?: DebugCollection) {
    draft.value = item ? JSON.parse(JSON.stringify(item)) : {
        name: '', players: [], techniques: [], playerRewards: [], techniqueRewards: [],
    };
    original.value = JSON.stringify(draft.value);
    search.value = {};
    error.value = message.value = '';
}

function canDiscard() {
    return !draft.value || !dirty.value || window.confirm('Abandonner les modifications en cours ?');
}

function switchCollection(event: Event) {
    const target = event.target as HTMLSelectElement;
    if (canDiscard()) select(collections.value.find(item => item.id === Number(target.value)));
    else target.value = String(draft.value?.id ?? '');
}

async function load() {
    if (pending.value || !canDiscard()) return;
    pending.value = true;
    error.value = message.value = '';
    try {
        collections.value = await fetchDebugCollections();
        select(collections.value.find(item => item.id === draft.value?.id));
    } catch (cause) {
        error.value = cause instanceof Error ? cause.message : 'Chargement impossible';
    } finally {
        pending.value = false;
    }
}

watch(() => props.active, active => {
    if (active && !draft.value) void load();
}, { immediate: true });

function choices(section: Section) {
    const query = search.value[section.key]?.trim().toLowerCase() || '';
    const used = new Set(draft.value?.[section.key].map(item => item.cardId));
    return props.state[section.catalog].filter(card => !used.has(card.id)
        && (card.label.toLowerCase().includes(query) || String(card.id) === query));
}

function add(section: Section, event: Event) {
    const target = event.target as HTMLSelectElement;
    if (target.value) draft.value?.[section.key].push({ cardId: Number(target.value), quantity: 1 });
    target.value = '';
    search.value[section.key] = '';
}

async function save() {
    if (pending.value || !draft.value?.name.trim()) return;
    pending.value = true;
    emit('saving', true);
    error.value = message.value = '';
    try {
        const saved = await saveDebugCollection(draft.value);
        collections.value = [...collections.value.filter(item => item.id !== saved.id), saved]
            .sort((a, b) => a.name.localeCompare(b.name));
        select(saved);
        message.value = 'Collection enregistrée.';
    } catch (cause) {
        error.value = cause instanceof Error ? cause.message : 'Enregistrement impossible';
    } finally {
        pending.value = false;
        emit('saving', false);
    }
}
</script>

<template>
  <form @submit.prevent="save">
    <fieldset :disabled="pending">
      <label>Collection à modifier
        <select :value="draft?.id ?? ''" @change="switchCollection">
          <option value="">Nouvelle collection</option>
          <option v-for="item in collections" :key="item.id" :value="item.id">{{ item.name }} #{{ item.id }}</option>
        </select>
      </label>
      <button type="button" @click="load">Actualiser la liste</button>
      <template v-if="draft">
        <label>Nom de la collection<input v-model="draft.name" required></label>
        <fieldset v-for="section in sections" :key="section.key">
          <legend>{{ section.title }} ({{ draft[section.key].length }})</legend>
          <input v-model="search[section.key]" type="search" placeholder="Rechercher par nom ou numéro"
                 :aria-label="'Rechercher · ' + section.title">
          <select :aria-label="'Ajouter · ' + section.title" @change="add(section, $event)">
            <option value="">Ajouter une carte…</option>
            <option v-for="card in choices(section)" :key="card.id" :value="card.id">{{ card.label }} #{{ card.id }}</option>
          </select>
          <div v-for="(item, index) in draft[section.key]" :key="item.cardId" class="entry">
            <strong>{{ state[section.catalog].find(card => card.id === item.cardId)?.label ?? 'Carte indisponible' }} #{{ item.cardId }}</strong>
            <label>Quantité<input v-model.number="item.quantity" type="number" required min="1" max="32767"></label>
            <label v-if="section.key === 'players'">Condition facultative
              <select :value="item.condition ?? ''" @change="item.condition = ($event.target as HTMLSelectElement).value || null">
                <option value="">Vide</option>
                <option value="UP">UP</option>
                <option value="MAX">MAX</option>
              </select>
            </label>
            <button type="button" @click="draft[section.key].splice(index, 1)">Retirer</button>
          </div>
        </fieldset>
        <button type="submit" :disabled="!draft.name.trim() || !dirty">
          {{ draft.id ? 'Enregistrer les modifications' : 'Créer la collection' }}
        </button>
      </template>
    </fieldset>
    <p v-if="pending || message" role="status">{{ pending ? 'Chargement…' : message }}</p>
    <p v-if="error" role="alert">{{ error }}</p>
  </form>
</template>

<style scoped>
fieldset { min-width: 0; margin: .75rem 0; }
fieldset fieldset { border: 1px solid #64748b; border-radius: .4rem; padding: .75rem; }
legend { font-weight: 700; }
label { display: grid; gap: .25rem; min-width: 0; }
input, select, button { @apply bg-gray-800; border: 1px solid #64748b; border-radius: .25rem; padding: .4rem; margin: .25rem 0; }
input, select { width: 100%; min-width: 0; }
.entry { display: flex; flex-wrap: wrap; align-items: end; gap: .5rem; border-top: 1px solid #475569; margin-top: .5rem; padding-top: .5rem; }
strong { width: 100%; overflow-wrap: anywhere; }
button[type="submit"] { @apply bg-sky-700; width: 100%; }
button:disabled { opacity: .5; }
[role="alert"] { color: #fca5a5; }
</style>
