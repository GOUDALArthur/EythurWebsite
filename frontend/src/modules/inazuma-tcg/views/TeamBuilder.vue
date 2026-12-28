<script setup lang="ts">
import { ref, onMounted, watch } from 'vue';
import { useRouter } from 'vue-router';
import FavoriteStar from '../components/FavoriteStar.vue';
import BackButton from '../components/BackButton.vue';
import * as api from '../services/lineupService';
import { useMarketSignalStore } from '../stores/marketSignalStore';
import type { Lineup } from '../types/lineup';
const router = useRouter();
const marketStore = useMarketSignalStore();
const teams = ref<Lineup[]>([]);
const busy = ref(false),
  error = ref('');
async function refresh(action?: () => Promise<unknown>) {
  if (busy.value) return;
  busy.value = true;
  error.value = '';
  try {
    await action?.();
    teams.value = await api.list();
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
function remove(team: Lineup) {
  if (confirm('Supprimer « ' + team.title + ' » ?')) refresh(() => api.remove(team.id));
}
function edit(id: number | string) {
  if (!busy.value) router.push({ name: 'InazumaLineupEditor', params: { id } });
}
onMounted(() => refresh());
watch(
  () => [marketStore.lineupsVersion, marketStore.inventoryVersion],
  ([lv, iv], [plv, piv]) => {
    if ((lv === plv && iv === piv) || (lv === 0 && iv === 0) || busy.value) return;
    void refresh();
  },
);
</script>
<template>
  <section class="teams flex-1 text-white py-16">
    <BackButton :to="{ name: 'InazumaHome' }" />
    <div class="mx-auto max-w-3xl px-6">
      <header class="flex items-center gap-4 mb-8">
        <div class="flex-1">
          <small class="uppercase tracking-widest font-bold text-yellow-400">Teambuilder</small>
          <h1 class="text-4xl font-black italic">Mes compositions</h1>
        </div>
        <span :class="teams.length >= 99 ? 'text-red-400' : 'text-slate-400'"
          >{{ String(teams.length).padStart(2, '0') }}/99</span
        >
        <button class="create" :disabled="busy || teams.length >= 99" @click="edit('new')">＋ Créer</button>
      </header>
      <p v-if="error" role="alert" class="text-red-300">
        {{ error }} <button @click="refresh()">Réessayer</button>
      </p>
      <p
        v-else-if="!teams.length"
        class="text-center rounded-2xl border border-dashed border-slate-600 py-16 text-slate-300"
      >
        {{ busy ? 'Chargement…' : 'Crée ta première composition pour placer tes joueurs.' }}
      </p>
      <article
        v-for="team in teams"
        :key="team.id"
        class="flex items-center rounded-xl bg-slate-800 mb-3 p-3 gap-3 hover:bg-slate-700 cursor-pointer"
        @click="edit(team.id)"
      >
        <button
          :disabled="busy"
          title="Favori"
          :aria-pressed="team.isFavorite"
          aria-label="Favori"
          @click.stop="refresh(() => api.favorite(team))"
        >
          <FavoriteStar :active="team.isFavorite" />
        </button>
        <button class="flex-1 text-left font-bold" @click.stop="edit(team.id)">
          {{ team.title }}
          <span v-if="!team.isValid" class="text-red-400" title="Composition invalide">⚠</span>
        </button>
        <button :disabled="busy || teams.length >= 99" @click.stop="refresh(() => api.duplicate(team.id))">
          Dupliquer
        </button>
        <button :disabled="busy" class="text-red-300" @click.stop="remove(team)">Supprimer</button>
      </article>
    </div>
  </section>
</template>
<style scoped>
.teams {
  background: radial-gradient(ellipse at top, #203657, #0b1222 72%);
}
button {
  padding: 0.5rem;
  transition: color 0.15s;
}
button:hover {
  color: #fbbf24;
}
.create,
.create:hover {
  background: #fbbf24;
  color: #111827;
  border-radius: 0.7rem;
  font-weight: 800;
  padding: 0.8rem 1.4rem;
}
button:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}
</style>
