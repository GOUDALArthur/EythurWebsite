<script setup lang="ts">
import { ref, shallowRef, onMounted, computed, watch } from 'vue';
import { useAuthStore } from "@/modules/auth/stores/authStore";
import { useElementStore } from '../stores/elementStore';
import { usePlayerStore } from '../stores/playerStore';
import { usePositionStore } from '../stores/positionStore';
import { useTeamStore } from '../stores/teamStore';
import { useTechniqueStore } from '../stores/techniqueStore';
import type { PlayerCard } from '../types/playerCard';
import type { Technique as TechniqueType } from '../types/technique';
import type { TechniqueCard as TechniqueCardType } from '../types/techniqueCard';
import type { UserCard } from '../types/userCard';
import { getImageUrl } from '../utils/imageHelper';
import ConfirmationDialog from './ConfirmationDialog.vue';
import FavoriteStar from './FavoriteStar.vue';
import { compareTechniques } from '../utils/techniqueOrder';
import UserCardList from './UserCardList.vue';
import PlayerCardTransfert from './PlayerCardTransfert.vue';
import PlayerCardBasic from "./PlayerCardBasic.vue";
import PlayerCardFullArt from "./PlayerCardFullArt.vue";
import StarRating from "./StarRating.vue";
import Technique from "./Technique.vue";
import TechniqueCard from "./TechniqueCard.vue";
import TechniqueLearntDisplay from "./TechniqueLearntDisplay.vue";
import { fetchCardsByPlayerId } from '../services/playerCardService';
import { fetchCardsByTechniqueId } from '../services/techniqueCardService';
import { pendingStock } from '../services/stockIntent';
import { fetchInventoryByPlayerCardId, learnTechnique, setUserCardFavorite } from '../services/userCardService';
import { fetchUserData } from '../services/userDataService';
import { resolveLearningEmptyState } from '../utils/techniqueLearning';

const authStore = useAuthStore();
const elementStore = useElementStore();
const playerStore = usePlayerStore();
const positionStore = usePositionStore();
const teamStore = useTeamStore();
const techniqueStore = useTechniqueStore();
const isLoading = ref(false);
const error = ref<string | null>(null);

import { renderCard, representative, type Appearance, type RenderedCard } from '../utils/fusion';
const props = withDefaults(defineProps<{
  card: PlayerCard,
  initialId?: number,
  best: Map<number, Appearance>,
  ownedCards?: number[]
}>(), {
  ownedCards: () => []
});
const emit = defineEmits<{ close: [] }>();

const currentCard = ref(props.card);
const player = computed(() => playerStore.getPlayer(currentCard.value.playerId));
const playerElement = computed(() => {
  if (!player.value) return null;
  return elementStore.getElement(player.value.player.elementId);
});
const playerPosition = computed(() => {
  if (!player.value) return null;
  return positionStore.getPosition(player.value.positionId);
});
const playerSecondPosition = computed(() => {
  if (!player.value || !player.value.secondPositionId) return null;
  return positionStore.getPosition(player.value.secondPositionId);
});
const samePlayerCards = ref<RenderedCard[]>([]);

const transferSide = ref<'source' | 'target' | null>(null);
const userCardId = ref<number | null>(null);
const userInventory = ref<Record<number, UserCard>>({});
const currentInstance = computed(() => userCardId.value === null ? undefined : userInventory.value[userCardId.value]);
const displayed = computed(() => renderCard(currentCard.value, currentInstance.value ?? representative(Object.values(userInventory.value))));
let initialId = props.initialId;
function updateInventory(cards: UserCard[]) {
  for (const card of cards) {
    if (card.card.id === currentCard.value.id) userInventory.value[card.id] = card;
  }
}

const pendingFavoriteUpdate = shallowRef<ReturnType<typeof setUserCardFavorite> | null>(null);
const favoriteError = ref<string | null>(null);

watch(userCardId, () => { favoriteError.value = null; });

const selectedTechnique = ref<TechniqueType | null>(null);
const techniqueName = ref<HTMLSpanElement | null>(null);

watch([techniqueName, () => selectedTechnique.value?.name], ([element], _, onCleanup) => {
  if (!element) return;

  const fitTechniqueName = () => {
    element.style.fontSize = '';
    element.style.whiteSpace = '';
    element.style.overflowWrap = '';
    const availableWidth = element.clientWidth;
    const textWidth = element.firstElementChild?.getBoundingClientRect().width ?? 0;
    if (availableWidth > 0 && textWidth > availableWidth) {
      const fontSize = parseFloat(getComputedStyle(element).fontSize);
      const scaled = fontSize * availableWidth / textWidth;
      if (scaled >= 12) {
        element.style.fontSize = `${scaled}px`;
      } else {
        element.style.fontSize = '0.8125rem';
        element.style.whiteSpace = 'normal';
        element.style.overflowWrap = 'anywhere';
      }
    }
  };

  const observer = new ResizeObserver(fitTechniqueName);
  observer.observe(element);
  fitTechniqueName();
  let active = true;
  document.fonts.ready.then(() => { if (active) fitTechniqueName(); });
  onCleanup(() => {
    active = false;
    observer.disconnect();
  });
}, { flush: 'post' });

const fetchedTechniqueCardsForLearning = ref<TechniqueCardType[] | null>(null);
const techniqueCardsForLearning = ref<TechniqueCardType[]>([]);
const learningEmptyState = computed(() =>
  resolveLearningEmptyState(fetchedTechniqueCardsForLearning.value, selectedTechnique.value?.id)
);
const learningEmptyMessage = computed(() =>
  learningEmptyState.value.message ?? 'Aucun manuscrit utilisable pour le moment.'
);
const isLoadingTechniques = ref(false);
const isLearningTechnique = ref(false);
const pendingTechniqueCard = ref<TechniqueCardType | null>(null);
const learningError = ref<string | null>(null);
const trainingTokenImageUrl = getImageUrl('/images/inz-tcg/tokens/training-token.png');
const trainingTokenBalance = ref<number | string | null>(null);
const canAffordTechniqueLearning = computed(() =>
  selectedTechnique.value !== null && trainingTokenBalance.value !== null &&
  BigInt(trainingTokenBalance.value) >= BigInt(selectedTechnique.value.learningTokenCost)
);
const currentTechniqueLearnings = computed(() =>
  new Map(currentInstance.value?.techniquesLearnt?.map(technique => [technique.id, technique]))
);
const selectedTechniqueLearning = computed(() =>
  selectedTechnique.value ? currentTechniqueLearnings.value.get(selectedTechnique.value.id) : undefined
);
const isSelectedTechniqueMaxed = computed(() => (selectedTechniqueLearning.value?.masteryLevel ?? 0) >= 3);
let learningPanelRequest = 0;

const mergedTechniques = computed(() => {
  if (!player.value) return [];

  const techniqueIds = new Set([...player.value.techniquesIds, ...currentCard.value.techniquesIds]);
  const mergedTechs = Array.from(techniqueIds, techniqueId => techniqueStore.getTechnique(techniqueId)).filter(
      (tech): tech is TechniqueType => tech !== undefined && tech !== null
  );

  return mergedTechs.sort(compareTechniques);
});

const techniquesWithLearning = computed(() => mergedTechniques.value.map(technique => ({
  technique,
  learning: currentTechniqueLearnings.value.get(technique.id)
})));

const cardTeams = computed(() => {
  return currentCard.value.teams
      .map(cardTeam => teamStore.getTeam(cardTeam.teamId))
      .filter((team): team is NonNullable<typeof team> => team !== undefined && team !== null);
});

watch(() => props.card, (newCard) => {
  currentCard.value = newCard;
}, { flush: 'sync' });

const goToDetail = (newCard: PlayerCard) => {
  closeLearningPanel();
  currentCard.value = newCard;
};

import { useMarketSignalStore } from '../stores/marketSignalStore';
const marketSignals = useMarketSignalStore();
watch(() => marketSignals.inventoryVersion, () => {
  if (selectedTechnique.value && !isLearningTechnique.value) void openLearningPanel(selectedTechnique.value);
});

const openLearningPanel = async (technique: TechniqueType) => {
  const userId = authStore.user?.id;
  if (!userId || !currentInstance.value || isLearningTechnique.value) return;

  const request = ++learningPanelRequest;
  fetchedTechniqueCardsForLearning.value = null;
  techniqueCardsForLearning.value = [];
  trainingTokenBalance.value = null;
  learningError.value = null;
  selectedTechnique.value = technique;
  isLoadingTechniques.value = true;
  try {
    const [fetchedCards, userData] = await Promise.all([
      fetchCardsByTechniqueId(technique.id, userId),
      fetchUserData(userId)
    ]);
    if (request === learningPanelRequest) {
      fetchedTechniqueCardsForLearning.value = Array.isArray(fetchedCards) ? fetchedCards : null;
      techniqueCardsForLearning.value = (Array.isArray(fetchedCards) ? fetchedCards : [])
        .filter(card => (card.quantityLearnable ?? 0) > 0 || unresolvedLearning(card));
      trainingTokenBalance.value = userData.token;
    }
  } catch (e) {
    if (request === learningPanelRequest) {
      learningError.value = "Impossible de charger les données d’apprentissage.";
    }
  } finally {
    if (request === learningPanelRequest) isLoadingTechniques.value = false;
  }
};

const closeLearningConfirmation = () => {
  pendingTechniqueCard.value = null;
};

const openLearningConfirmation = (techniqueCard: TechniqueCardType) => {
  if (pendingTechniqueCard.value || isLearningTechnique.value || isSelectedTechniqueMaxed.value) return;
  pendingTechniqueCard.value = techniqueCard;
};

const closeLearningPanel = () => {
  closeLearningConfirmation();
  learningPanelRequest++;
  isLearningTechnique.value = false;
  selectedTechnique.value = null;
  fetchedTechniqueCardsForLearning.value = null;
  techniqueCardsForLearning.value = [];
  trainingTokenBalance.value = null;
  learningError.value = null;
  isLoadingTechniques.value = false;
};

function unresolvedLearning(card: TechniqueCardType) {
  const id = authStore.user?.id;
  const instance = currentInstance.value;
  return id && instance && pendingStock(id, `/inazuma/users/${id}/cards/players/${instance.id}/technique-learnings/${card.id}`);
}

const confirmTechniqueLearning = async (resume?: TechniqueCardType) => {
  const techniqueCard = resume ?? pendingTechniqueCard.value;
  closeLearningConfirmation();
  const userId = authStore.user?.id;
  const instance = currentInstance.value;
  const technique = selectedTechnique.value;
  if (!techniqueCard || !userId || !instance || !technique || isLearningTechnique.value ||
      techniqueCard.techniqueId !== technique.id) return;
  if (resume ? !unresolvedLearning(resume) : isSelectedTechniqueMaxed.value ||
      !canAffordTechniqueLearning.value || (techniqueCard.quantityLearnable ?? 0) < 1) return;


  const request = learningPanelRequest;
  learningError.value = null;
  isLearningTechnique.value = true;
  try {
    await learnTechnique(userId, instance.id, techniqueCard.id);
    if (authStore.user?.id === userId) marketSignals.bumpInventory();
    if (request !== learningPanelRequest) return;
    // A replayed receipt may predate another learning on this instance.
    const cards = await fetchInventoryByPlayerCardId(userId, currentCard.value.id);
    if (request === learningPanelRequest) {
      userInventory.value = Object.fromEntries(cards.map(card => [card.id, card]));
    }
  } catch (e) {
    if (request === learningPanelRequest) {
      learningError.value = e instanceof Error ? e.message : "Impossible d’utiliser le manuscrit.";
    }
  } finally {
    if (request !== learningPanelRequest) return;
    isLearningTechnique.value = false;
    if (request === learningPanelRequest && authStore.user?.id === userId) {
      const error = learningError.value;
      await openLearningPanel(technique);
      if (request + 1 === learningPanelRequest && error && selectedTechnique.value?.id === technique.id) learningError.value = error;
    }
  }
};

const unselectCard = () => {
  userCardId.value = null;
  closeLearningPanel();
};

watch(userCardId, closeLearningPanel, { flush: 'sync' });
let viewVersion = 0;
const toggleFavorite = async () => {
  const instance = currentInstance.value;
  const userId = authStore.user?.id;
  if (!instance || !userId || pendingFavoriteUpdate.value) return;

  favoriteError.value = null;
  const version = viewVersion;
  const update = setUserCardFavorite(userId, instance.id, !instance.isFavorite);
  pendingFavoriteUpdate.value = update;
  try {
    const { isFavorite } = await update;
    const savedInstance = userInventory.value[instance.id];
    if (version === viewVersion && authStore.user?.id === userId && savedInstance) {
      savedInstance.isFavorite = isFavorite;
    }
  } catch {
    if (version === viewVersion && authStore.user?.id === userId && userCardId.value === instance.id) {
      favoriteError.value = "Impossible d’enregistrer le favori.";
    }
  } finally {
    if (pendingFavoriteUpdate.value === update) pendingFavoriteUpdate.value = null;
  }
};

onMounted(async () => {
  if (!player.value || !authStore.user?.id) return;
  const version = viewVersion;
  try {
    const cards = (await fetchCardsByPlayerId(player.value.player.id)).filter(card => card.isAvailable).map(card => renderCard(card, props.best.get(card.id)));
    if (version === viewVersion) samePlayerCards.value = cards;
  } catch {
    if (version === viewVersion) error.value = "Impossible de charger les cartes du joueur.";
  }
});

watch([() => currentCard.value.id, () => authStore.user?.id], async ([cardId, userId], previous, onCleanup) => {
  let active = true;
  if (previous?.[1] !== userId) {
    pendingFavoriteUpdate.value = null;
    samePlayerCards.value = [];
    transferSide.value = null;
    favoriteError.value = null;
  }
  viewVersion++;
  onCleanup(() => { active = false; viewVersion++; learningPanelRequest++; });

  unselectCard();
  userInventory.value = {};
  error.value = null;
  isLoading.value = !!userId;
  if (!userId) return;
  try {
    if (pendingFavoriteUpdate.value) {
      await pendingFavoriteUpdate.value.catch(() => undefined);
      if (!active) return;
    }
    const inventoryData = await fetchInventoryByPlayerCardId(userId, cardId);
    if (active) {
      userInventory.value = Object.fromEntries(inventoryData.map(card => [card.id, card]));
      if (initialId && userInventory.value[initialId]) userCardId.value = initialId;
      initialId = undefined;
    }
  } catch {
    if (active) error.value = "Impossible de charger les exemplaires possédés.";
  } finally {
    if (active) isLoading.value = false;
  }
}, { immediate: true, flush: 'sync' });
</script>

<template>
  <div v-if="isLoading"></div>
  <div v-else-if="error || !player || !playerElement || !playerPosition" class="text-center text-red-500 bg-red-900/20 p-4 rounded border border-red-500/50">
    {{ error }}
  </div>

  <div v-else class="detail-layout flex lg:flex-row justify-center items-start relative w-full">
    <PlayerCardTransfert
        v-if="transferSide && currentCard.isAvailable && authStore.user"
        :initial-side="transferSide"
        :best="best" :initial-card="currentCard"
        :initial-instance="currentInstance"
        :initial-inventory="Object.values(userInventory)"
        :owned-cards="ownedCards"
        :user-id="authStore.user.id"
        @updated="updateInventory"
        @close="transferSide = null" />

    <!-- Gauche : Carte -->
    <div class="relative flex flex-row">
      <div class="detail-actions absolute -left-5 top-20">
        <div class="flex flex-col items-center gap-2 pt-1 w-10">
          <button
              type="button"
              :aria-label="currentInstance ? 'Retour aux exemplaires' : 'Fermer la fiche'"
              @click="currentInstance ? unselectCard() : emit('close')"
              class="h-9 text-gray-400 hover:text-white text-4xl font-bold transition-colors">
            &#10094;
          </button>
          <button
              type="button"
              :class="{ 'cursor-wait': pendingFavoriteUpdate }"
              aria-label="Favori"
              :aria-pressed="currentInstance?.isFavorite"
              :disabled="!currentInstance || pendingFavoriteUpdate !== null"
              @click="toggleFavorite">
            <FavoriteStar :active="currentInstance?.isFavorite" />
          </button>
          <button
              v-if="currentCard.isAvailable"
              type="button"
              :disabled="isLearningTechnique || !!pendingFavoriteUpdate"
              @click="closeLearningPanel(); transferSide = 'target'"
              aria-label="Importer">
            <svg
                class="bi bi-download h-7 text-gray-400 hover:text-white "
                xmlns="http://www.w3.org/2000/svg" fill="currentColor" viewBox="0 0 16 16">
              <path d="M.5 9.9a.5.5 0 0 1 .5.5v2.5a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-2.5a.5.5 0 0 1 1 0v2.5a2 2 0 0 1-2 2H2a2 2 0 0 1-2-2v-2.5a.5.5 0 0 1 .5-.5"/>
              <path d="M7.646 11.854a.5.5 0 0 0 .708 0l3-3a.5.5 0 0 0-.708-.708L8.5 10.293V1.5a.5.5 0 0 0-1 0v8.793L5.354 8.146a.5.5 0 1 0-.708.708z"/>
            </svg>
          </button>
          <button
              v-if="currentCard.isAvailable"
              type="button"
              :disabled="isLearningTechnique || !!pendingFavoriteUpdate"
              @click="closeLearningPanel(); transferSide = 'source'"
              aria-label="Exporter">
            <svg
                class="bi bi-upload h-7 text-gray-400 hover:text-white"
                xmlns="http://www.w3.org/2000/svg" fill="currentColor" viewBox="0 0 16 16">
              <path d="M.5 9.9a.5.5 0 0 1 .5.5v2.5a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-2.5a.5.5 0 0 1 1 0v2.5a2 2 0 0 1-2 2H2a2 2 0 0 1-2-2v-2.5a.5.5 0 0 1 .5-.5"/>
              <path d="M7.646 1.146a.5.5 0 0 1 .708 0l3 3a.5.5 0 0 1-.708.708L8.5 2.707V11.5a.5.5 0 0 1-1 0V2.707L5.354 4.854a.5.5 0 1 1-.708-.708z"/>
            </svg>
          </button>
          <button
              v-if="currentCard.isAvailable"
              type="button"
              :disabled="isLearningTechnique || !!pendingFavoriteUpdate"
              @click="$router.push({name: 'InazumaFusion', query: {model: currentCard.id, instance: currentInstance?.id}})"
              aria-label="Fusionner">
            <svg
                class="bi bi-diagram-3-fill h-7 text-gray-400 hover:text-white"
                xmlns="http://www.w3.org/2000/svg" fill="currentColor" viewBox="0 0 16 16">
              <path fill-rule="evenodd" d="M6 3.5A1.5 1.5 0 0 1 7.5 2h1A1.5 1.5 0 0 1 10 3.5v1A1.5 1.5 0 0 1 8.5 6v1H14a.5.5 0 0 1 .5.5v1a.5.5 0 0 1-1 0V8h-5v.5a.5.5 0 0 1-1 0V8h-5v.5a.5.5 0 0 1-1 0v-1A.5.5 0 0 1 2 7h5.5V6A1.5 1.5 0 0 1 6 4.5zm-6 8A1.5 1.5 0 0 1 1.5 10h1A1.5 1.5 0 0 1 4 11.5v1A1.5 1.5 0 0 1 2.5 14h-1A1.5 1.5 0 0 1 0 12.5zm6 0A1.5 1.5 0 0 1 7.5 10h1a1.5 1.5 0 0 1 1.5 1.5v1A1.5 1.5 0 0 1 8.5 14h-1A1.5 1.5 0 0 1 6 12.5zm6 0a1.5 1.5 0 0 1 1.5-1.5h1a1.5 1.5 0 0 1 1.5 1.5v1a1.5 1.5 0 0 1-1.5 1.5h-1a1.5 1.5 0 0 1-1.5-1.5z"/>
            </svg>
          </button>
        </div>
      </div>

      <div class="detail-stage mr-[100px] mt-[192px] ml-[100px]">
        <PlayerCardBasic
            v-if="!displayed.isFullArt"
            :card="displayed" detailed
            :disable-hover="true"
            class="detail-card w-32 md:w-40 aspect-[3/4]"/>
        <PlayerCardFullArt
            v-else
            :card="displayed" detailed
            :disable-hover="true"
            class="detail-card w-32 md:w-40 aspect-[3/4]"/>
      </div>
    </div>

    <!-- Centre : Liste des instances de cartes de l'utilisateur -->
    <div
        v-if="userCardId == null"
        class="w-[33.3%] min-w-0 bg-gray-900 border border-yellow-500 p-3 mt-[85px] mr-5 rounded-3xl">
      <UserCardList :cards="Object.values(userInventory)" @select="userCardId = $event?.id ?? null" />
    </div>

    <!-- Centre : Encart d'apprentissage -->
    <div
        v-else
        class="learning-area w-[33.3%] min-w-0 mr-5">
      <p v-if="favoriteError" role="alert" class="mt-4 text-red-400">{{ favoriteError }}</p>
      <div class="learning-area-grid w-full min-w-0">
        <div class="technique-list relative flex min-w-0 flex-col items-stretch gap-2 mt-[100px]">
          <Technique
              v-for="{ technique, learning } in techniquesWithLearning"
              :key="technique.id"
              :technique="technique"
              :forced-learnt="(learning?.masteryLevel ?? 0) > 0"
              class="mb-1"
              @click="openLearningPanel(technique)"/>
        </div>

        <div class="learning-panel min-w-0 mt-[100px]">
          <div
              v-if="selectedTechnique && !isLoadingTechniques"
              class="w-full min-w-0 bg-gray-900 p-3 rounded-3xl flex flex-col border border-gray-600 animate-fade-in relative">

            <h3 class="min-w-0 font-bold text-center mb-2 border-b border-gray-600 pb-2">
              <span
                  ref="techniqueName"
                  class="block max-w-full whitespace-nowrap text-lg text-orange-400">
                <span class="inline-block">{{ selectedTechnique.name }}</span>
              </span>
            </h3>

            <div v-if="selectedTechniqueLearning" data-testid="learning-panel-progress" class="mb-2 w-full min-w-0">
              <TechniqueLearntDisplay :technique-learnt="selectedTechniqueLearning" wrap />
            </div>
            <p v-if="learningError" role="alert" class="mb-3 text-red-400">{{ learningError }}</p>
            <button v-for="card in techniqueCardsForLearning.filter(unresolvedLearning)" :key="card.id"
                    class="p-3 text-yellow-300" :disabled="isLearningTechnique"
                    @click="confirmTechniqueLearning(card)">
              Reprendre l’apprentissage en attente
            </button>
            <div v-if="isSelectedTechniqueMaxed" class="text-center py-10 text-gray-400">
              Maîtrise maximale atteinte.
            </div>
            <div
                v-else-if="techniqueCardsForLearning.length === 0 && !learningError"
                data-testid="learning-empty-message"
                :data-learning-empty-kind="learningEmptyState.kind"
                class="text-center py-10 text-gray-400">
              {{ learningEmptyMessage }}
            </div>

            <div v-else class="flex flex-col items-center gap-6 overflow-y-auto max-h-[600px] custom-scrollbar">
              <div
                  v-for="tCard in techniqueCardsForLearning"
                  :key="tCard.id"
                  class="flex flex-col items-center gap-2">
                <button
                    type="button"
                    :disabled="isLearningTechnique || !tCard.quantityLearnable"
                    :aria-label="`Utiliser un manuscrit : ${selectedTechnique.name}`"
                    class="w-32 md:w-40 aspect-[3/4] cursor-pointer disabled:cursor-wait"
                    @click="openLearningConfirmation(tCard)">
                  <TechniqueCard
                      :card="tCard"
                      :calculate-is-owned="true"
                      :disable-hover="true"
                      class="w-full h-full"/>
                </button>
                <div class="bg-white px-3 py-0.5 rounded-full border border-black shadow-sm">
                  <span class="text-gray-900 font-bold text-md">x{{ tCard.quantityLearnable ?? 0 }}</span>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- Droite : Détails du joueur -->
    <div class="w-[30%] bg-gray-900 p-3 mt-[85px] rounded-3xl">

      <div v-if="player.nickname != null">
        <p class="font-bold text-4xl">{{ player.nickname }}</p>
        <p class="font-bold text-lg">{{ player.player.name }}</p>
      </div>
      <p v-else class="font-bold text-4xl">{{ player.player.name }}</p>

      <div class="h-px bg-gray-600 my-3 w-[90%] mx-auto"></div>

      <div class="flex flex-row item-stretch gap-2">
        <div>
          <p class="text-justify pl-2 pt-2 pb-2">{{ player.description }}</p>

          <div class="h-px bg-gray-600 my-3 w-[90%] mx-auto"></div>

          <div class="flex flex-row items-center justify-center">
            <img
                :src="getImageUrl(playerElement.imageUrl)"
                :alt="playerElement.label"
                class="w-[1.5rem] h-[1.5rem] object-contain drop-shadow-md mr-5"/>
            <span class="attribute-label ml-5 mr-5" :class="playerPosition.label">{{ playerPosition.label }}</span>
            <span v-if="playerSecondPosition" class="attribute-label ml-5"
                  :class="playerSecondPosition.label">{{ playerSecondPosition.label }}</span>
          </div>

          <div class="h-px bg-gray-600 my-3 w-[90%] mx-auto"></div>

          <div class="flex flex-row items-center justify-center gap-8">
            <div class="flex flex-col items-center">
              <span class="text-xs uppercase font-bold text-gray-400">Endu.</span>
              <span class="attribute-label endurance">{{ player.endurance }}</span>
            </div>

            <div class="flex flex-col items-center">
              <span class="text-xs uppercase font-bold text-gray-400">Énergie</span>
              <span class="attribute-label energy">{{ player.energy }}</span>
            </div>

            <div class="flex flex-col items-center">
              <span class="text-xs uppercase font-bold text-gray-400">Récup.</span>
              <span class="attribute-label recovery">{{ player.recovery }}</span>
            </div>
          </div>

          <div class="flex flex-row items-center justify-center gap-8 mt-2">
            <div class="flex flex-col items-center">
              <span class="text-xs uppercase font-bold text-gray-400 mb-1">Hargne</span>
              <StarRating :score="player.fight"/>
            </div>

            <div class="flex flex-col items-center">
              <span class="text-xs uppercase font-bold text-gray-400 mb-1">Combativité</span>
              <StarRating :score="player.combativeness"/>
            </div>

            <div class="flex flex-col items-center">
              <span class="text-xs uppercase font-bold text-gray-400 mb-1">Ardeur</span>
              <StarRating :score="player.ardor"/>
            </div>
          </div>
          <div v-if="samePlayerCards.length > 1">
            <div class="h-px bg-gray-600 my-3 w-[90%] mx-auto"></div>

            <div class="grid grid-cols-2 justify-items-center">
              <template v-for="spc in samePlayerCards" :key="spc.id">
                <div v-show="spc.id !== currentCard.id">
                  <PlayerCardBasic
                    v-if="!spc.isFullArt"
                    :card="spc"
                    :is-owned="ownedCards.includes(spc.id)"
                    :disable-hover="true"
                    :class="{ 'cursor-pointer': ownedCards.includes(spc.id) }"
                    @click="ownedCards.includes(spc.id) ? goToDetail(spc) : undefined"
                    class="w-32 md:w-40 aspect-[3/4]"/>
                  <PlayerCardFullArt
                    v-else
                    :card="spc"
                    :is-owned="ownedCards.includes(spc.id)"
                    :disable-hover="true"
                    :class="{ 'cursor-pointer': ownedCards.includes(spc.id) }"
                    @click="ownedCards.includes(spc.id) ? goToDetail(spc) : undefined"
                    class="w-32 md:w-40 aspect-[3/4]"/>
                </div>
              </template>
            </div>
          </div>
        </div>

        <div class="w-px bg-gray-600 my-2 ml-2 mr-2"></div>

        <div>
          <img
              v-for="team in cardTeams"
              :key="team.id"
              :src="getImageUrl(team.logo)"
              :alt="team.name"
              class="w-32 h-16 object-contain"/>
        </div>
      </div>
    </div>

  </div>
  <ConfirmationDialog
      v-if="pendingTechniqueCard && selectedTechnique && currentInstance"
      :disabled="!canAffordTechniqueLearning || isLearningTechnique"
      @cancel="closeLearningConfirmation"
      @confirm="confirmTechniqueLearning()">
    <template #title>
      Consommer un manuscrit <strong class="text-orange-400">{{ selectedTechnique.name }}</strong> ?
    </template>
    <div class="my-4 flex flex-col items-center gap-1 text-sm text-gray-300">
      <p class="flex items-center gap-2">
        <img :src="trainingTokenImageUrl" alt="" class="h-6 w-6">
        <strong class="text-yellow-300">{{ selectedTechnique.learningTokenCost }} jetons d’entraînement</strong>
      </p>
      <p>Solde disponible : {{ trainingTokenBalance }}</p>
      <p v-if="!canAffordTechniqueLearning" class="text-red-400">Jetons d’entraînement insuffisants.</p>
    </div>
  </ConfirmationDialog>
</template>

<style scoped>
.detail-card {
  --card-zoom: scale(2);
}

.learning-area-grid {
  display: grid;
  grid-template-columns: minmax(0, 2fr) minmax(186px, 1fr);
  gap: 1.25rem;
}

@media (max-width: 1023px) {
  .detail-layout { flex-direction: column !important; align-items: center; gap: 1rem; }
  .detail-layout > div { width: 100%; margin: 0; min-width: 0; }
  .detail-actions { left: 0; top: 1rem; z-index: 51; }
  .detail-stage { margin: 1rem auto 1rem; padding-left: 32px; }
  .detail-card { --card-zoom: scale(1); width: min(60vw, 240px); }
  .learning-area-grid { grid-template-columns: minmax(0, 1fr); gap: 0; }
  .learning-area-grid > div { margin-top: 1rem; }
  .detail-layout > div:last-child > .flex { flex-wrap: wrap; }
  .detail-layout > div:last-child .grid { grid-template-columns: repeat(auto-fit,minmax(128px,1fr)); gap: .75rem; }
  .detail-layout > div:last-child .gap-8 { flex-wrap: wrap; gap: .5rem; }
}
</style>
