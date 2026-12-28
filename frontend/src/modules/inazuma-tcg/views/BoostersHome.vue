<script setup lang="ts">
import { canSpend } from '../utils/exactInteger';
import { ref, onMounted, computed, watch } from 'vue';
import { fetchBoosters } from '../services/boosterService';
import { Booster } from '../types/booster';
import { BoosterOpeningResult } from '../types/boosterOpeningResult';
import { fetchUserData } from '../services/userDataService';
import { UserData } from '../types/userData';
import { openBooster } from '../services/boosterService';
import { loadStores } from "../utils/loadStores";
import { useAuthStore } from "@/modules/auth/stores/authStore";
import { useMarketSignalStore } from '../stores/marketSignalStore';
import { getImageUrl } from '../utils/imageHelper';
import BoostersGroup from '../components/BoostersGroup.vue';
import BackButton from "../components/BackButton.vue";
import BoosterOpeningAnimation from '../components/BoosterOpeningAnimation.vue';

const userData = ref<UserData>();
const boosters = ref<Booster[]>([]);
const isLoading = ref(false);
const isOpening = ref(false);
const error = ref<string | null>(null);
const authStore = useAuthStore();
const marketStore = useMarketSignalStore();
const pendingBalanceRefresh = ref(false);

const activeOpeningResult = ref<BoosterOpeningResult | null>(null);
const activeBooster = ref<Booster | null>(null);

// Gestion de la modale de détail des boosters
const selectedBooster = ref<Booster | null>(null);

const openModal = (booster: Booster) => {
  selectedBooster.value = booster;
};

const closeModal = () => {
  selectedBooster.value = null;
};
//--------------------------------------

const loadUserData = async () => {
  const userId = authStore.user?.id;
  if (!userId) {
    error.value = "Session utilisateur indisponible.";
    return;
  }

  try {
    userData.value = await fetchUserData(userId);
  } catch (e) {
    console.error(e);
    error.value = "Impossible de charger les données utilisateur.";
  }
}

const loadBoosters = async () => {
  try {
    boosters.value = await fetchBoosters();
  } catch (e) {
    console.error(e);
    error.value = "Impossible de charger la boutique.";
  }
};

const groupedBoosters = computed(() => {
  const groups: Record<number, { label: string, boosters: Booster[] }> = {};
  boosters.value.forEach(booster => {
    const groupId = booster.group.id;
    if (!groups[groupId]) {
      groups[groupId] = {
        label: booster.group.label,
        boosters: []
      };
    }
    groups[groupId].boosters.push(booster);
  });

  for (const key in groups) {
    groups[key].boosters.sort((a, b) => (a.groupOrder) - (b.groupOrder));
  }

  return groups;
});

const handleOpenBooster = async (booster: Booster) => {
  if (!booster || !userData.value || isOpening.value || !canSpend(userData.value.availableGold, booster.price)) return;

  isOpening.value = true;
  try {
    const result = await openBooster(booster.id);
    closeModal();
    activeBooster.value = booster;
    activeOpeningResult.value = result;
  } catch (err: any) {
    alert(err.message);
  } finally {
    isOpening.value = false;
  }
};

const onAnimationFinished = () => {
  if (userData.value && activeOpeningResult.value) {
    userData.value.availableGold = activeOpeningResult.value.availableGold;
    userData.value.token = activeOpeningResult.value.newTokenBalance;
    userData.value.gold = activeOpeningResult.value.newGoldBalance;
  }
  activeOpeningResult.value = null;
  activeBooster.value = null;
  if (pendingBalanceRefresh.value) {
    pendingBalanceRefresh.value = false;
    void loadUserData();
  }
}

watch(
  () => marketStore.balanceVersion,
  (next, prev) => {
    if (next === prev || next === 0 || !authStore.user?.id) return;
    if (isOpening.value || activeOpeningResult.value) {
      pendingBalanceRefresh.value = true;
      return;
    }
    void loadUserData();
  },
);

onMounted(async () => {
  loadStores();
  isLoading.value = true;
  error.value = null;
  await Promise.all([loadUserData(), loadBoosters()]).catch(e => {
    error.value = e.message;
  })
  isLoading.value = false;
});
</script>

<template>
  <div class="bg-gray-900 text-white flex-1 overflow-x-hidden pt-3">

    <BackButton :to="{ name: 'InazumaHome' }" />

    <div class="max-w-[1250px] mx-auto px-4">

      <div v-if="isLoading"></div>
      <div v-else-if="error || !userData" class="text-center text-red-500 bg-red-900/20 p-4 rounded border border-red-500/50">
        {{ error }}
      </div>

      <div v-else>

        <div class="flex flex-row gap-6 mb-6 pl-20">
          <div class="flex flex-row">
            🪙 <span class="ml-2 text-gray-100 font-bold text-lg">{{ userData.availableGold }}</span>
          </div>
          <div class="flex flex-row items-center">
            <img :src="getImageUrl('/images/inz-tcg/tokens/training-token.png')" alt="Token" class="w-10 h-10">
            <span class="ml-2 text-gray-100 font-bold text-lg">{{ userData.token }}</span>
          </div>
        </div>
        <BoostersGroup v-if="groupedBoosters[0]" :name="groupedBoosters[0].label" :boosters="groupedBoosters[0].boosters" :user-gold="userData.availableGold || 0" @open-modal="openModal" class="basis-3/5" @open-booster="handleOpenBooster" />
        <BoostersGroup v-if="groupedBoosters[1]" :name="groupedBoosters[1].label" :boosters="groupedBoosters[1].boosters" :user-gold="userData.availableGold || 0" @open-modal="openModal" class="mb-6" @open-booster="handleOpenBooster" />
        <div class="flex flex-row gap-6 ">
          <BoostersGroup v-if="groupedBoosters[2]" :name="groupedBoosters[2].label" :boosters="groupedBoosters[2].boosters" :user-gold="userData.availableGold || 0" @open-modal="openModal" @open-booster="handleOpenBooster" />
          <BoostersGroup v-if="groupedBoosters[3]" :name="groupedBoosters[3].label" :boosters="groupedBoosters[3].boosters" :user-gold="userData.availableGold || 0" @open-modal="openModal" class="basis-2/5" @open-booster="handleOpenBooster" />
        </div>
      </div>
    </div>


    <!-- Modal de détail des boosters -->
    <div
        v-if="selectedBooster"
        class="fixed inset-0 z-[100] flex items-center justify-center bg-black/70 backdrop-blur-sm p-4"
        @click="closeModal">
      <div class="w-[1200px] flex flex-row items-stretch justify-around relative select-none">
        <img
            :src="selectedBooster.family.imageUrl ? getImageUrl(selectedBooster.family.imageUrl) : getImageUrl('/images/boosters/booster_vierge.png')"
            :alt="selectedBooster.name"
            class="basis-1/4 object-contain drop-shadow-[0_15px_25px_rgba(0,0,0,0.6)] cursor-pointer transition-transform duration-300 hover:scale-105"
            @click.stop="(!isOpening && userData && canSpend(userData.availableGold, selectedBooster.price)) ? handleOpenBooster(selectedBooster) : null" />

        <div class="flex flex-col justify-between align-items-center basis-1/2 pt-4 pb-4">
          <h2 class="text-5xl font-bold text-yellow-500 mb-2 uppercase tracking-wider text-center">Booster {{ selectedBooster.name }}</h2>
          <p class="text-gray-100 text-left text-md whitespace-pre-wrap align-self-start">{{ selectedBooster.description }}</p>

          <div class="w-full bg-gray-900/50 rounded-xl p-4 border border-gray-700">
            <ul class="space-y-2 text-sm">
              <li class="flex justify-between">
                <span class="text-gray-200 text-lg">👤 Joueurs :</span>
                <span class="font-bold text-red-500 text-lg">x{{ selectedBooster.playerNumber }}</span>
              </li>
              <li class="flex justify-between">
                <span class="text-gray-200 text-lg">📜 Techniques :</span>
                <span class="font-bold text-blue-400 text-lg">x{{ selectedBooster.techniqueNumber }}</span>
              </li>
              <li class="flex justify-between">
                <div class="flex items-center">
                  <img :src="getImageUrl('/images/inz-tcg/tokens/training-token.png')" alt="Token" class="w-5 h-5 ml-1">
                  <span class="text-gray-200 text-lg">&nbsp;Jetons entraînement :</span>
                </div>
                <span class="font-bold text-green-600 text-lg">x{{ selectedBooster.tokenLowRange }} - x{{ selectedBooster.tokenHighRange }}</span>
              </li>
            </ul>
          </div>

          <button v-if="selectedBooster.price != 0"
                  @click.stop="handleOpenBooster(selectedBooster)"
                  :disabled="!userData || !canSpend(userData.availableGold, selectedBooster.price) || isOpening"
                  :class="[
                    'flex items-center justify-center w-full max-w-[180px] px-4 py-2 rounded-lg font-bold uppercase transition-transform shadow-lg',
                    userData && canSpend(userData.availableGold, selectedBooster.price) && !isOpening
                      ? 'bg-gradient-to-r from-yellow-600 to-yellow-500 hover:from-yellow-500 hover:to-yellow-400 text-black active:scale-95'
                      : 'bg-gray-700 text-gray-400 border border-gray-600 cursor-not-allowed'
                  ]">
            {{ selectedBooster.price }} 🪙
          </button>
          <button v-else
                  @click.stop="handleOpenBooster(selectedBooster)"
                  class="flex items-center justify-center w-full max-w-[140px] bg-gradient-to-r from-yellow-600 to-yellow-500 hover:from-yellow-500 hover:to-yellow-400 text-black px-4 py-2 rounded-lg font-bold uppercase transition-transform active:scale-95 shadow-lg">
            OUVRIR
          </button>
        </div>
      </div>
    </div>

    <BoosterOpeningAnimation
        v-if="activeOpeningResult && activeBooster"
        :initial-booster="activeBooster"
        :result="activeOpeningResult"
        @finish="onAnimationFinished"
    />
  </div>
</template>

<style scoped>
</style>