<script setup lang="ts">
import { exactId } from '../utils/exactInteger';
import { ref, onMounted, computed, watch } from 'vue';
import { useRoute } from 'vue-router';
import { fetchCards } from '../services/playerCardService';
import { appearances } from '../services/userCardService';
import { representatives, renderCard, type Appearance, type RenderedCard } from '../utils/fusion';
import * as TechniqueCardService from '../services/techniqueCardService';
import type { PlayerCard } from '../types/playerCard';
import { loadStores } from '../utils/loadStores';
import { usePlayerCardStore } from '../stores/playerCardStore';
import { useTeamStore } from '../stores/teamStore';
import { useMarketSignalStore } from '../stores/marketSignalStore';
import { useAuthStore } from "@/modules/auth/stores/authStore";
import PlayerCardBasic from '../components/PlayerCardBasic.vue';
import PlayerCardFullArt from '../components/PlayerCardFullArt.vue';
import TechniqueCard from '../components/TechniqueCard.vue';
import TabsNavigation from '../components/TabsNavigation.vue';
import BackButton from '../components/BackButton.vue';
import PlayerCardDetail from '../components/PlayerCardDetail.vue';
import "../styles/style.css";

const authStore = useAuthStore();
const playerCardStore = usePlayerCardStore();
const teamStore = useTeamStore();
const marketStore = useMarketSignalStore();

const route = useRoute();
const initialId = ref<number>();
const copies = ref<Appearance[]>([]);
const best = computed(() => representatives(copies.value));
const ownedCards = computed(() => Array.from(best.value.keys()));
import type { TechniqueCard as StockCard } from '../types/techniqueCard';
import { useStockDeadline } from '../utils/useStockDeadline';
import { inventory } from '../services/marketService';

const techniques = ref<StockCard[]>([]);
const scheduleStock = useStockDeadline(() => marketStore.bumpInventory());
let stockGeneration = 0;
async function refreshStock(userId: string) {
  const gen = ++stockGeneration;
  const [cards, snapshot] = await Promise.all([TechniqueCardService.fetchCards(true, userId), inventory()]);
  if (gen !== stockGeneration || authStore.user?.id !== userId) return;
  const byId = new Map(snapshot.techniques?.map(t => [t.techniqueCardId, t]));
  techniques.value = cards.map(card => {
    const stock = byId.get(String(card.id));
    if (!stock) return card;
    const { quantityHeld, quantityObtained, quantityBound, quantityReserved, quantityTradable,
      quantityPublishable, quantityLearnable, nextAvailableAt } = stock;
    return { ...card, quantityHeld, quantityObtained, quantityBound, quantityReserved, quantityTradable,
      quantityPublishable, quantityLearnable, nextAvailableAt };
  });
  scheduleStock(techniques.value, snapshot.serverTime);
}

watch(() => authStore.user?.id, id => {
  stockGeneration++;
  techniques.value = [];
  if (id) void loadCards();
});
const isLoading = ref(false);
const error = ref<string | null>(null);

const tabs = [
  { id: 'joueurs', label: 'Joueurs' },
  { id: 'techniques', label: 'Techniques' }
];
const activeTab = ref('joueurs');

const selectedCard = ref<PlayerCard | null>(null);

const openCardDetail = (card: PlayerCard) => {
  if (ownedCards.value.includes(card.id)) {
    selectedCard.value = card;
  }
};

const closeCardDetail = () => {
  initialId.value = undefined;
  selectedCard.value = null;
};

let inventoryRead = 0;
const loadCards = async () => {
  isLoading.value = true;
  const userId = authStore.user?.id;
  if (!userId) {
    error.value = "Session utilisateur indisponible.";
    isLoading.value = false;
    return;
  }

  try {
    const read = ++inventoryRead;
    const [initial] = await Promise.all([appearances(userId), loadStores()]);
    if (userId !== authStore.user?.id) return;
    if (read === inventoryRead) copies.value = initial;
    const target = initial.find(c => c.id === exactId(route.query.instance));
    if (target) {
      initialId.value = target.id;
      selectedCard.value = playerCardStore.getPlayerCard(target.modelId)
        ?? (await fetchCards()).find(card => card.id === target.modelId) ?? null;
    }
    await refreshStock(userId);
  } catch (e) {
    console.error(e);
    error.value = "Impossible de charger la collection.";
  } finally {
    isLoading.value = false;
  }
};

const computedCardsByTeam = computed(() => {
  const teams: Record<string, RenderedCard[]> = {};
  const cardsMap = playerCardStore.getPlayerCards();

  cardsMap.forEach((card: PlayerCard) => {
    if (!card) return;
    card.teams.forEach(cardTeam => {
      const teamName = teamStore.getTeam(cardTeam.teamId)?.name || 'UNDEFINED';
      if (!teams[teamName]) {
        teams[teamName] = [];
      }
      teams[teamName].push(renderCard(card, best.value.get(card.id)));
    });
  });

  return teams;
});

onMounted(async () => {
  await loadCards();
});

watch(
  () => marketStore.inventoryVersion,
  async (next, prev) => {
    if (next === prev || next === 0 || !authStore.user?.id) return;
    try {
      const read = ++inventoryRead;
      const userId = authStore.user.id;
      const [fresh] = await Promise.all([appearances(userId), refreshStock(userId)]);
      if (read !== inventoryRead || userId !== authStore.user?.id) return;
      copies.value = fresh;
      if (selectedCard.value && !ownedCards.value.includes(selectedCard.value.id)) {
        closeCardDetail();
      }
    } catch {
      // Preserve current view on transient refresh error
    }
  },
);
</script>

<template>
  <div class="bg-gray-900 text-white min-h-screen overflow-x-hidden pb-20">

    <BackButton :to="{ name: 'InazumaHome' }" />

    <div class="max-w-[1600px] mx-auto pt-4">

      <div v-if="isLoading"></div>

      <div v-else-if="error" class="text-center text-red-500 bg-red-900/20 p-4 rounded border border-red-500/50">
        {{ error }}
      </div>

      <div v-else>

        <div class="collection-toolbar relative mb-4">
          <TabsNavigation
              v-model="activeTab"
              :tabs="tabs"
              class="mb-0" />

          <button
              v-if="activeTab === 'joueurs'"
              @click="$router.push({name: 'InazumaFusion'})"
              type="button"
              class="fusion-action fusion-link px-4 py-2 rounded-full font-bold uppercase tracking-wider transition-all duration-300 border-2 border-transparent disabled:opacity-40">
            Fusion
          </button>
        </div>

        <div v-if="activeTab === 'joueurs'">
          <div v-for="(teamCards, teamName) in computedCardsByTeam" :key="teamName" class="mb-12">
            <div class="sticky top-0 z-40 bg-gray-900/95 backdrop-blur py-3 mb-4 border-b border-yellow-500/30 flex items-center justify-between">
              <h3 class="text-2xl font-bold text-white uppercase tracking-wider pl-3 border-l-4 border-yellow-500">
                {{ teamName }}
              </h3>
            </div>

            <div class="player-sizing player-grid px-4">
              <template v-for="card in teamCards" :key="card.id">
                <PlayerCardBasic
                    v-if="!card.isFullArt"
                    :card="card"
                    lazy-background
                    image-size="medium"
                    :is-owned="ownedCards.includes(card.id)"
                    @click="openCardDetail(card)" />

                <PlayerCardFullArt
                    v-else
                    :card="card"
                    lazy-background
                    image-size="large"
                    :is-owned="ownedCards.includes(card.id)"
                    @click="openCardDetail(card)" />
              </template>
            </div>
          </div>
        </div>

        <div v-else-if="activeTab === 'techniques'" class="mb-12">
          <div class="sticky top-0 z-40 bg-gray-900/95 backdrop-blur py-3 mb-4 border-b border-yellow-500/30 flex items-center justify-between">
            <h3 class="text-2xl font-bold text-white uppercase tracking-wider pl-3 border-l-4 border-yellow-500">
              Techniques
            </h3>
          </div>

          <div class="grid grid-cols-2 sm:grid-cols-4 md:grid-cols-5 lg:grid-cols-7 xl:grid-cols-8 gap-4 px-4">
            <template v-for="tech in techniques" :key="tech.id">
              <div class="min-w-0">
              <TechniqueCard
                  :card="tech"
                  lazy-background
                  image-size="medium"
                  :calculate-is-owned="true" />
              </div>
            </template>
          </div>
        </div>
      </div>
    </div>

    <div v-if="selectedCard"
         class="fixed inset-0 overflow-auto z-[200] bg-black/80 backdrop-blur-sm p-4 cursor-pointer"
         @click="closeCardDetail">
      <div class="relative cursor-default" @click.stop>
        <PlayerCardDetail :initial-id="initialId" :best="best" :card="selectedCard" :owned-cards="ownedCards" @close="closeCardDetail" />
      </div>
    </div>

  </div>
</template>
