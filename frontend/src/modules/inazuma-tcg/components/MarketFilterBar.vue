<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useCardRarityStore } from '../stores/cardRarityStore';
import { useElementStore } from '../stores/elementStore';
import { useMarketStore } from '../stores/marketStore';
import { usePlayerStore } from '../stores/playerStore';
import { usePositionStore } from '../stores/positionStore';
import { useTeamStore } from '../stores/teamStore';
import type { MarketAdType, MarketOwnershipFilter, MarketSort, MarketTab } from '../types/market';
import { hasActivePublicFilters, validatePriceBounds } from '../utils/market';

const props = defineProps<{
  tab: MarketTab;
}>();

const marketStore = useMarketStore();
const playerStore = usePlayerStore();
const elementStore = useElementStore();
const positionStore = usePositionStore();
const rarityStore = useCardRarityStore();
const teamStore = useTeamStore();

const filtersOpen = ref(false);
const searchQuery = ref('');
const searchFocused = ref(false);
const searchBoxEl = ref<HTMLElement | null>(null);
const minPriceInput = ref(marketStore.filters.minPrice);
const maxPriceInput = ref(marketStore.filters.maxPrice);

watch(
  () => [marketStore.filters.minPrice, marketStore.filters.maxPrice],
  ([min, max]) => {
    minPriceInput.value = min;
    maxPriceInput.value = max;
  },
);

const isPublicTab = computed(() => props.tab === 'MARKET');
const priceDisabled = computed(() => marketStore.filters.type === 'TRADE');
const priceValidationError = computed(() =>
  priceDisabled.value ? null : validatePriceBounds(minPriceInput.value, maxPriceInput.value),
);

const sortOptions: { value: MarketSort; label: string }[] = [
  { value: 'TIME_ASC', label: 'Temps restant (croissant)' },
  { value: 'TIME_DESC', label: 'Temps restant (décroissant)' },
  { value: 'PRICE_ASC', label: 'Prix (croissant)' },
  { value: 'PRICE_DESC', label: 'Prix (décroissant)' },
  { value: 'LOT_ASC', label: 'Nombre de cartes (croissant)' },
  { value: 'LOT_DESC', label: 'Nombre de cartes (décroissant)' },
];

const catalogEntries = computed(() => {
  const models = marketStore.filters.family === 'TECHNIQUE' ? [] : marketStore.availableModels;
  const expansionsById = new Map((marketStore.catalog?.expansions ?? []).map((e) => [e.id, e.name]));
  const players = models.map((m) => {
    const variant = playerStore.getPlayer(Number(m.playerId));
    const elem = variant ? elementStore.getElement(variant.player.elementId) : null;
    const pos = variant ? positionStore.getPosition(variant.positionId) : null;
    const rarity = m.rarityId != null ? rarityStore.getCardRarity(Number(m.rarityId)) : null;
    const displayName = m.title || variant?.nickname || variant?.player.name || `Modèle #${m.id}`;
    const playerName = variant?.player.name ?? '';
    const nickname = variant?.nickname ?? '';
    const expansionName = expansionsById.get(m.expansionId) ?? '';
    const subtitle = [
      playerName,
      nickname && nickname !== displayName ? nickname : '',
      pos?.label ?? '',
      elem?.label ?? '',
      rarity ? rarity.label : 'Sans rareté',
      expansionName,
      `#${m.id}`,
    ]
      .filter(Boolean)
      .join(' · ');
    const haystack = `${displayName} ${playerName} ${nickname} ${pos?.label ?? ''} ${elem?.label ?? ''} ${rarity?.label ?? 'sans rarete'} ${expansionName} ${m.id}`.toLowerCase();
    return { key: 'P:' + m.id, model: m, displayName, subtitle, haystack };
  });
  const techniques = (marketStore.filters.family === 'PLAYER' ? [] : marketStore.availableTechniqueModels).map(m => {
    const subtitle = ['Technique', expansionsById.get(m.expansionId ?? ''), '#' + m.id].filter(Boolean).join(' · ');
    return { key: 'T:' + m.id, model: m, displayName: m.name, subtitle, haystack: (m.name + ' ' + subtitle).toLowerCase() };
  });
  return [...players, ...techniques];
});

const matchingModels = computed(() => {
  const q = searchQuery.value.trim().toLowerCase();
  const list = q ? catalogEntries.value.filter((e) => e.haystack.includes(q)) : catalogEntries.value;
  return list.slice(0, 40);
});

const selectedModelEntry = computed(() => {
  const { modelId, techniqueCardId } = marketStore.filters;
  const id = techniqueCardId ? 'T:' + techniqueCardId : modelId ? 'P:' + modelId : null;
  if (!id) return null;
  return catalogEntries.value.find((e) => e.key === id) ?? null;
});

const elements = computed(() =>
  Array.from(elementStore.getElements().values()).sort((a, b) => a.label.localeCompare(b.label, 'fr')),
);

const positions = computed(() =>
  Array.from(positionStore.getPositions().values()).sort((a, b) => a.id - b.id),
);

const rarities = computed(() =>
  Array.from(rarityStore.getCardRarities().values()).sort((a, b) => b.level - a.level),
);

const teams = computed(() =>
  Array.from(teamStore.getTeams().values()).sort((a, b) => a.name.localeCompare(b.name, 'fr')),
);

const expansions = computed(() => marketStore.catalog?.expansions ?? []);

const activeFilterCount = computed(() => {
  const f = marketStore.filters;
  let c = 0;
  if (f.type) c++;
  if (f.minPrice.trim()) c++;
  if (f.maxPrice.trim()) c++;
  if (f.modelId || f.techniqueCardId) c++;
  if (f.family) c++;
  c += f.techniqueTypeIds?.length ?? 0;
  c += f.teamIds.length + f.positionIds.length + f.elementIds.length + f.rarityIds.length + f.expansionIds.length;
  if (f.isFoil) c++;
  if (f.isPrismatic) c++;
  if (f.isFullArt) c++;
  if (f.isUpgraded) c++;
  if (f.isMaxed) c++;
  if (f.ownership) c++;
  return c;
});

const hasFilters = computed(() => hasActivePublicFilters(marketStore.filters));

import { useTechniqueTypeStore } from '../stores/techniqueTypeStore';
const typeStore = useTechniqueTypeStore();
const techniqueTypes = computed(() => Array.from(new Set(marketStore.availableTechniqueModels.map(m => m.typeId)))
  .filter((id): id is string => !!id).map(id => ({ id, label: typeStore.getTechniqueType(Number(id))?.label ?? '#' + id })));
function toggleTechniqueType(id: string) {
  const ids = marketStore.filters.techniqueTypeIds ?? [];
  void marketStore.updateFilters({ techniqueTypeIds: ids.includes(id) ? ids.filter(i => i !== id) : [...ids, id] });
}
const onlyTechniques = computed(() => marketStore.filters.family === 'TECHNIQUE' || !!marketStore.filters.techniqueCardId);
const clearPlayer = { teamIds: [], positionIds: [], isFoil: false, isPrismatic: false, isFullArt: false, isMaxed: false, isUpgraded: false };

function changeFamily(event: Event) {
  const family = (event.target as HTMLSelectElement).value as 'PLAYER' | 'TECHNIQUE' | '';
  void marketStore.updateFilters({ family: family || null, modelId: null, techniqueCardId: null,
    techniqueId: null, techniqueTypeIds: [], ...(family === 'TECHNIQUE' ? clearPlayer : {}) });
}

function selectModel(key: string) {
  searchQuery.value = '';
  searchFocused.value = false;
  void marketStore.updateFilters(key.startsWith('T:')
    ? { ...clearPlayer, modelId: null, techniqueCardId: key.slice(2) }
    : { modelId: key.slice(2), techniqueCardId: null, techniqueId: null, techniqueTypeIds: [] });
}

function clearModel() {
  void marketStore.updateFilters({ modelId: null, techniqueCardId: null,
    ...(marketStore.filters.family === 'TECHNIQUE' ? {} : { techniqueTypeIds: [] }) });
}

function setType(type: MarketAdType | null) {
  if (type === 'TRADE') {
    minPriceInput.value = '';
    maxPriceInput.value = '';
  }
  void marketStore.updateFilters({ type });
}

function applyPriceBounds() {
  if (priceDisabled.value || priceValidationError.value) return;
  void marketStore.updateFilters({
    minPrice: minPriceInput.value.trim(),
    maxPrice: maxPriceInput.value.trim(),
  });
}

function toggleArrayFilter(
  key: 'teamIds' | 'positionIds' | 'elementIds' | 'rarityIds' | 'expansionIds',
  id: string,
) {
  const current = marketStore.filters[key];
  const next = current.includes(id) ? current.filter((v) => v !== id) : [...current, id];
  void marketStore.updateFilters({ [key]: next });
}

function toggleBoolFilter(key: 'isFoil' | 'isPrismatic' | 'isFullArt' | 'isUpgraded' | 'isMaxed') {
  void marketStore.updateFilters({ [key]: !marketStore.filters[key] });
}

function setOwnership(ownership: MarketOwnershipFilter | null) {
  void marketStore.updateFilters({ ownership });
}

function handleSortChange(e: Event) {
  const value = (e.target as HTMLSelectElement).value as MarketSort;
  void marketStore.setSort(value, props.tab);
}

function handleSearchFocusOut(e: FocusEvent) {
  const next = e.relatedTarget as Node | null;
  if (next && searchBoxEl.value?.contains(next)) return;
  searchFocused.value = false;
}
</script>

<template>
  <section class="mb-6 rounded-2xl border border-gray-700/80 bg-gray-800/70 p-4 shadow-lg" aria-label="Recherche, filtres et tri">
    <div class="flex flex-wrap items-center justify-between gap-3">
      <!-- Public tab ONLY: Model search combobox + Filters toggle + Reset -->
      <div v-if="isPublicTab" class="flex min-w-[260px] flex-1 flex-wrap items-center gap-3">
        <select aria-label="Famille de cartes" class="rounded-lg bg-gray-800 p-2 text-white" :value="marketStore.filters.family ?? ''" @change="changeFamily">
          <option value="">Toutes les cartes</option>
          <option value="PLAYER">Joueurs</option>
          <option value="TECHNIQUE">Techniques</option>
        </select>
        <div
          ref="searchBoxEl"
          class="relative min-w-[240px] flex-1 max-w-md"
          @focusout="handleSearchFocusOut"
        >
          <label for="market-model-search" class="sr-only">Rechercher un modèle de carte</label>
          <input
            id="market-model-search"
            v-model="searchQuery"
            type="search"
            autocomplete="off"
            placeholder="Nom ou édition…"
            aria-label="Rechercher un modèle de carte"
            aria-autocomplete="list"
            :aria-expanded="searchFocused"
            class="w-full rounded-xl border border-gray-600 bg-gray-900 px-3.5 py-2 text-sm text-white placeholder-gray-400 focus:border-yellow-400 focus:outline-none"
            @focus="searchFocused = true"
            @click="searchFocused = true"
            @input="searchFocused = true"
            @keydown.escape="searchFocused = false"
          />

          <ul
            v-if="searchFocused"
            role="listbox"
            aria-label="Modèles correspondants"
            class="custom-scrollbar absolute left-0 right-0 top-full z-[90] mt-1 max-h-72 overflow-y-auto rounded-xl border border-yellow-500/70 bg-gray-950 p-1 shadow-2xl"
          >
            <li v-if="matchingModels.length === 0" class="px-3 py-2 text-xs text-gray-400">
              Aucun modèle trouvé dans le catalogue.
            </li>
            <li v-for="entry in matchingModels" :key="entry.key" role="option" :aria-selected="selectedModelEntry?.key === entry.key">
              <button
                type="button"
                class="flex w-full flex-col items-start rounded-lg px-3 py-2 text-left transition-colors hover:bg-yellow-500/15 focus:bg-yellow-500/20 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
                @mousedown.prevent
                @click="selectModel(entry.key)"
                @keydown.escape.stop="searchFocused = false"
              >
                <span class="text-sm font-bold text-yellow-200">{{ entry.displayName }}</span>
                <span class="text-[11px] text-gray-400">{{ entry.subtitle }}</span>
              </button>
            </li>
          </ul>
        </div>

        <!-- Selected model chip -->
        <div
          v-if="selectedModelEntry"
          data-testid="selected-model-chip"
          class="inline-flex items-center gap-2 rounded-full border border-yellow-400/70 bg-yellow-500/20 px-3 py-1 text-xs font-bold text-yellow-200"
        >
          <span>{{ selectedModelEntry.displayName }} (#{{ selectedModelEntry.model.id }})</span>
          <button
            type="button"
            aria-label="Retirer le modèle sélectionné"
            class="rounded-full px-1 text-yellow-100 hover:bg-yellow-500/30"
            @click="clearModel"
          >
            ✕
          </button>
        </div>

        <button
          type="button"
          data-testid="toggle-filters"
          :aria-expanded="filtersOpen"
          class="inline-flex items-center gap-2 rounded-xl border px-3.5 py-2 text-sm font-bold transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
          :class="
            filtersOpen || activeFilterCount > 0
              ? 'border-yellow-400 bg-yellow-500/20 text-yellow-200'
              : 'border-gray-600 bg-gray-900 text-gray-200 hover:border-yellow-500/50'
          "
          @click="filtersOpen = !filtersOpen"
        >
          <span>Filtres</span>
          <span
            v-if="activeFilterCount > 0"
            class="rounded-full bg-yellow-400 px-1.5 py-0.5 text-[11px] font-black text-gray-950"
          >
            {{ activeFilterCount }}
          </span>
        </button>

        <button
          v-if="hasFilters"
          type="button"
          data-testid="reset-filters"
          class="rounded-xl border border-gray-600 bg-gray-900 px-3 py-2 text-xs font-semibold text-gray-300 hover:border-red-400/60 hover:text-red-200"
          @click="marketStore.resetFilters()"
        >
          Réinitialiser
        </button>
      </div>

      <!-- Sort control (present on ALL 4 consultation tabs) -->
      <div class="ml-auto flex items-center gap-2">
        <select
          :id="`market-sort-${tab}`"
          :value="marketStore.currentSort"
          data-testid="market-sort"
          class="rounded-xl border border-gray-600 bg-gray-900 px-3 py-2 text-sm font-semibold text-white focus:border-yellow-400 focus:outline-none"
          @change="handleSortChange"
        >
          <option v-for="opt in sortOptions" :key="opt.value" :value="opt.value">
            {{ opt.label }}
          </option>
        </select>
      </div>
    </div>

    <!-- Collapsible Public Filter Drawer (MARKET tab ONLY) -->
    <div v-if="isPublicTab && filtersOpen" data-testid="filters-panel" class="mt-4 space-y-5 border-t border-gray-700 pt-4 text-left">
      <!-- Level 1: Ad criteria -->
      <div class="grid gap-4 md:grid-cols-2">
        <div>
          <p class="mb-2 text-xs font-bold uppercase tracking-wider text-yellow-400">Type d'annonce</p>
          <div class="flex flex-wrap gap-2">
            <button
              type="button"
              class="filter-pill"
              :aria-pressed="marketStore.filters.type === null"
              @click="setType(null)"
            >
              Tous
            </button>
            <button
              type="button"
              class="filter-pill"
              :aria-pressed="marketStore.filters.type === 'AUCTION'"
              @click="setType('AUCTION')"
            >
              Enchères
            </button>
            <button
              type="button"
              class="filter-pill"
              :aria-pressed="marketStore.filters.type === 'TRADE'"
              @click="setType('TRADE')"
            >
              Échanges
            </button>
          </div>
        </div>

        <div>
          <p class="mb-2 text-xs font-bold uppercase tracking-wider text-yellow-400">Prix affiché (enchères)</p>
          <div class="flex flex-wrap items-center gap-2">
            <input
              v-model="minPriceInput"
              type="text"
              inputmode="numeric"
              placeholder="Min"
              aria-label="Prix minimum"
              :disabled="priceDisabled"
              data-testid="filter-min-price"
              class="w-36 rounded-lg border border-gray-600 bg-gray-900 px-2.5 py-1.5 font-mono text-sm text-white placeholder-gray-500 disabled:cursor-not-allowed disabled:opacity-40"
              @keydown.enter.prevent="applyPriceBounds"
            />
            <span class="text-gray-400">—</span>
            <input
              v-model="maxPriceInput"
              type="text"
              inputmode="numeric"
              placeholder="Max"
              aria-label="Prix maximum"
              :disabled="priceDisabled"
              data-testid="filter-max-price"
              class="w-36 rounded-lg border border-gray-600 bg-gray-900 px-2.5 py-1.5 font-mono text-sm text-white placeholder-gray-500 disabled:cursor-not-allowed disabled:opacity-40"
              @keydown.enter.prevent="applyPriceBounds"
            />
            <button
              type="button"
              :disabled="priceDisabled || !!priceValidationError"
              data-testid="apply-price-bounds"
              class="rounded-lg bg-yellow-500 px-3 py-1.5 text-xs font-bold text-gray-950 transition-colors hover:bg-yellow-400 disabled:cursor-not-allowed disabled:opacity-40"
              @click="applyPriceBounds"
            >
              Appliquer
            </button>
          </div>
          <p v-if="priceDisabled" class="mt-1 text-xs text-gray-400">
            Bornes de prix désactivées en mode Échanges uniquement.
          </p>
          <p v-else-if="priceValidationError" role="alert" data-testid="price-error" class="mt-1 text-xs font-semibold text-red-400">
            {{ priceValidationError }}
          </p>
        </div>
      </div>

      <!-- Level 2: Same announced copy criteria -->
      <div class="space-y-4 border-t border-gray-700/70 pt-4">
        <p class="text-xs font-semibold text-gray-300">
          Critères cumulés sur <strong class="text-yellow-300">un même exemplaire annoncé</strong> :
        </p>

        <div class="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
          <!-- Ownership -->
          <div>
            <p class="mb-1.5 text-xs font-bold uppercase tracking-wider text-gray-400">Collection actuelle</p>
            <div class="flex flex-wrap gap-1.5">
              <button type="button" class="filter-pill" :aria-pressed="marketStore.filters.ownership === null" @click="setOwnership(null)">Toutes</button>
              <button type="button" class="filter-pill" :aria-pressed="marketStore.filters.ownership === 'OWNED'" @click="setOwnership('OWNED')">Possédées</button>
              <button type="button" class="filter-pill" :aria-pressed="marketStore.filters.ownership === 'MISSING'" @click="setOwnership('MISSING')">Absentes</button>
            </div>
          </div>

          <div v-if="onlyTechniques && techniqueTypes.length">
            <p class="mb-1.5 text-xs font-bold uppercase text-gray-400">Type de technique</p>
            <div class="flex flex-wrap gap-2">
              <button v-for="t in techniqueTypes" :key="t.id" type="button" class="filter-pill"
                :aria-pressed="marketStore.filters.techniqueTypeIds?.includes(t.id) ?? false"
                @click="toggleTechniqueType(t.id)">{{ t.label }}</button>
            </div>
          </div>
          <!-- Cosmetics & UP/MAX -->
          <div v-if="!onlyTechniques" class="md:col-span-2">
            <p class="mb-1.5 text-xs font-bold uppercase tracking-wider text-gray-400">Finitions et statuts</p>
            <div class="flex flex-wrap gap-1.5">
              <button type="button" class="filter-pill" :aria-pressed="marketStore.filters.isFoil" @click="toggleBoolFilter('isFoil')">Foil</button>
              <button type="button" class="filter-pill" :aria-pressed="marketStore.filters.isPrismatic" @click="toggleBoolFilter('isPrismatic')">Prismatique</button>
              <button type="button" class="filter-pill" :aria-pressed="marketStore.filters.isFullArt" @click="toggleBoolFilter('isFullArt')">Full Art</button>
              <button type="button" class="filter-pill" :aria-pressed="marketStore.filters.isUpgraded" @click="toggleBoolFilter('isUpgraded')">UP</button>
              <button type="button" class="filter-pill" :aria-pressed="marketStore.filters.isMaxed" @click="toggleBoolFilter('isMaxed')">MAX</button>
            </div>
          </div>

          <!-- Element -->
          <div>
            <p class="mb-1.5 text-xs font-bold uppercase tracking-wider text-gray-400">Élément</p>
            <div class="flex flex-wrap gap-1.5">
              <button
                v-for="el in elements"
                :key="el.id"
                type="button"
                class="filter-pill"
                :aria-pressed="marketStore.filters.elementIds.includes(String(el.id))"
                @click="toggleArrayFilter('elementIds', String(el.id))"
              >
                {{ el.label }}
              </button>
            </div>
          </div>

          <!-- Position -->
          <div v-if="!onlyTechniques">
            <p class="mb-1.5 text-xs font-bold uppercase tracking-wider text-gray-400">Poste (principal ou secondaire)</p>
            <div class="flex flex-wrap gap-1.5">
              <button
                v-for="pos in positions"
                :key="pos.id"
                type="button"
                class="filter-pill"
                :aria-pressed="marketStore.filters.positionIds.includes(String(pos.id))"
                @click="toggleArrayFilter('positionIds', String(pos.id))"
              >
                {{ pos.label }}
              </button>
            </div>
          </div>

          <!-- Rarity -->
          <div>
            <p class="mb-1.5 text-xs font-bold uppercase tracking-wider text-gray-400">Rareté</p>
            <div class="flex flex-wrap gap-1.5">
              <button
                v-for="r in rarities"
                :key="r.id"
                type="button"
                class="filter-pill"
                :aria-pressed="marketStore.filters.rarityIds.includes(String(r.id))"
                @click="toggleArrayFilter('rarityIds', String(r.id))"
              >
                {{ r.label }}
              </button>
            </div>
          </div>

          <!-- Expansion -->
          <div v-if="expansions.length">
            <p class="mb-1.5 text-xs font-bold uppercase tracking-wider text-gray-400">Extension</p>
            <div class="flex flex-wrap gap-1.5">
              <button
                v-for="exp in expansions"
                :key="exp.id"
                type="button"
                class="filter-pill"
                :aria-pressed="marketStore.filters.expansionIds.includes(exp.id)"
                @click="toggleArrayFilter('expansionIds', exp.id)"
              >
                {{ exp.name }}
              </button>
            </div>
          </div>

          <!-- Teams -->
          <div v-if="!onlyTechniques && teams.length">
            <p class="mb-1.5 text-xs font-bold uppercase tracking-wider text-gray-400">Équipe</p>
            <div class="custom-scrollbar flex max-h-28 flex-wrap gap-1.5 overflow-y-auto pr-1">
              <button
                v-for="team in teams"
                :key="team.id"
                type="button"
                class="filter-pill"
                :aria-pressed="marketStore.filters.teamIds.includes(String(team.id))"
                @click="toggleArrayFilter('teamIds', String(team.id))"
              >
                {{ team.name }}
              </button>
            </div>
          </div>

        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.filter-pill {
  @apply rounded-full border border-gray-600 bg-gray-900 px-3 py-1 text-xs font-semibold text-gray-200 transition-colors hover:border-yellow-500/60 hover:text-white;
}

.filter-pill[aria-pressed='true'] {
  @apply border-yellow-400 bg-yellow-500 text-gray-950 font-bold;
}
</style>
