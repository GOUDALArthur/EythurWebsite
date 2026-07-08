<script setup lang="ts">
import { ref, onMounted, computed } from 'vue';
import * as PlayerCardService from '../services/playerCardService';
import * as TechniqueCardService from '../services/techniqueCardService';
import type { PlayerCard } from '../types/playerCard';
import { useAuthStore } from "@/modules/auth/stores/authStore";
import PlayerCardBasic from '../components/PlayerCardBasic.vue';
import PlayerCardFullArt from '../components/PlayerCardFullArt.vue';
import TechniqueCard from '../components/TechniqueCard.vue';
import TabsNavigation from '../components/TabsNavigation.vue';
import BackButton from '../components/BackButton.vue';
import PlayerCardDetail from '../components/PlayerCardDetail.vue';

const cards = ref<PlayerCard[]>([]);
const techniques = ref<any[]>([]);
const isLoading = ref(false);
const error = ref<string | null>(null);
const authStore = useAuthStore();

const showMissing = ref(true);

const tabs = [
  { id: 'joueurs', label: 'Joueurs' },
  { id: 'techniques', label: 'Techniques' }
];
const activeTab = ref('joueurs');

const selectedCard = ref<PlayerCard | null>(null);

const openCardDetail = (card: PlayerCard) => {
  if (card.isObtained) {
    selectedCard.value = card;
  }
};

const closeCardDetail = () => {
  selectedCard.value = null;
};

const loadCards = async () => {
  isLoading.value = true;
  try {
    cards.value = await PlayerCardService.fetchUserInventory(authStore.user.id);
    techniques.value = await TechniqueCardService.fetchUserInventory(authStore.user.id);
    console.log(cards.value);
  } catch (e) {
    console.error(e);
    error.value = "Impossible de charger la collection.";
  } finally {
    isLoading.value = false;
  }
};

const filteredCards = computed(() => {
  if (showMissing.value) {
    return cards.value;
  }
  return cards.value.filter((card: PlayerCard) => card.isObtained);
});

const computedCardsByTeam = computed(() => {
  const teams: Record<string, PlayerCard[]> = {};
  filteredCards.value.forEach((card: PlayerCard) => {
    card.teams.forEach(cardTeam => {
      const teamName = cardTeam.team.name;
      if (!teams[teamName]) {
        teams[teamName] = [];
      }
      teams[teamName].push(card);
    });
  });
  return teams;
});

onMounted(() => {
  loadCards();
});
</script>

<template>
  <div class="bg-gray-900 text-white min-h-screen overflow-x-hidden pb-20">

    <BackButton :to="{ name: 'InazumaHome' }" />

    <div class="max-w-[1600px] mx-auto pt-4">

      <div v-if="isLoading"></div>

      <div v-else-if="error" class="text-center text-red-500">
        {{ error }}
      </div>

      <div v-else>

        <TabsNavigation
            v-model="activeTab"
            :tabs="tabs"
        />

        <div v-if="activeTab === 'joueurs'">
          <div v-for="(teamCards, teamName) in computedCardsByTeam" :key="teamName" class="mb-12">
            <div class="sticky top-0 z-40 bg-gray-900/95 backdrop-blur py-3 mb-4 border-b border-yellow-500/30 flex items-center justify-between">
              <h3 class="text-2xl font-bold text-white uppercase tracking-wider pl-3 border-l-4 border-yellow-500">
                {{ teamName }}
              </h3>
            </div>

            <div class="grid grid-cols-2 sm:grid-cols-4 md:grid-cols-5 lg:grid-cols-7 xl:grid-cols-8 gap-4 px-4">
              <template v-for="card in teamCards" :key="card.id">
                <PlayerCardBasic
                    v-if="!card.isFullArt"
                    :card="card"
                    :calculate-is-owned="true"
                    @click="openCardDetail(card)"
                />

                <PlayerCardFullArt
                    v-else
                    :card="card"
                    :calculate-is-owned="true"
                    @click="openCardDetail(card)"
                />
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
              <TechniqueCard
                  :card="tech"
                  :calculate-is-owned="true"
              />
            </template>
          </div>
        </div>
+
      </div>
    </div>

    <div v-if="selectedCard"
         class="fixed inset-0 z-[200] bg-black/80 backdrop-blur-sm p-4 cursor-pointer"
         @click="closeCardDetail">
      <div class="relative cursor-default" @click.stop>
        <PlayerCardDetail :card="selectedCard" />
      </div>
    </div>

  </div>
</template>