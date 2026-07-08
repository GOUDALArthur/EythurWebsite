<script setup lang="ts">
import { ref, computed } from 'vue';
import { Booster } from '../types/booster';
import { BoosterOpeningResult } from '../types/boosterOpeningResult';
import PlayerCardBasic from './PlayerCardBasic.vue';
import PlayerCardFullArt from './PlayerCardFullArt.vue';
import TechniqueCard from './TechniqueCard.vue';

const BACKEND_URL = import.meta.env.VITE_BACKEND_URL;

const props = defineProps<{
  initialBooster: Booster,
  result: BoosterOpeningResult
}>();

const emit = defineEmits(['finish']);

const clickCount = ref(0);
const currentRank = ref(props.initialBooster.level.rank);
const currentCardIndex = ref(0);
const isFlashing = ref(false);

type AnimationPhase = 'booster' | 'gold' | 'token' | 'cards' | 'summary';
const phase = ref<AnimationPhase>('booster');

// Variable calculée pour la carte en cours d'affichage
const currentCard = computed(() => props.result.cards[currentCardIndex.value]);

// Les clics avant ouverture du booster
const handleBoosterClick = () => {
  if (clickCount.value < 3) {
    // Si ce clic déclenche une évolution
    if (props.result.evolved[clickCount.value] === true) {
      currentRank.value += 1; // Recalcul la box-shadow derrière le booster
      // Animation de flash
      isFlashing.value = true;
      setTimeout(() => {
        isFlashing.value = false;
      }, 150);
    }
    clickCount.value++;
  } else {
    // Au clic n+1, ouverture du booster
    phase.value = 'gold';
  }
};

// Clic sur l'or
const handleGoldClick = () => {
  phase.value = 'token';
};

// Clic sur les tokens
const handleTokenClick = () => {
  if (props.result.cards && props.result.cards.length > 0) {
    phase.value = 'cards';
  } else {
    phase.value = 'summary';
  }
};

// Clic sur les cartes
const handleCardClick = () => {
  if (currentCardIndex.value < props.result.cards.length - 1) {
    // Passage à la carte suivante
    currentCardIndex.value++;
  } else {
    // Fin du composant
    phase.value = 'summary';
  }
};

// Affichage récapitulatif
const handleSummaryClick = () => {
  emit('finish');
};

const shadowClass = computed(() => {
  switch (currentRank.value) {
    case 1: return 'drop-shadow-[0_0_40px_rgba(156,163,175,0.8)]';
    case 2: return 'drop-shadow-[0_0_40px_rgba(59,130,246,0.8)]';
    case 3: return 'drop-shadow-[0_0_40px_rgba(234,179,8,0.8)]';
  }
});
</script>

<template>
  <div class="fixed inset-0 z-[200] flex items-center justify-center bg-black/70 backdrop-blur-md select-none">

    <div v-if="isFlashing" class="absolute inset-0 bg-white z-[250] transition-opacity duration-150"></div>

    <div
        v-if="phase === 'booster'"
        class="flex flex-col items-center justify-center cursor-pointer w-full h-full"
        @click="handleBoosterClick">

      <img
          :src="initialBooster.family.imageUrl ? `${BACKEND_URL}${initialBooster.family.imageUrl}` : `${BACKEND_URL}/images/boosters/booster_vierge.png`"
          :alt="initialBooster.name"
          class="w-64 md:w-80 object-contain transition-all duration-500 ease-out transform hover:scale-105 active:scale-95 active:rotate-1"
          :class="shadowClass" />

      <div class="mt-12 flex space-x-4">
        <div
            v-for="i in 3"
            :key="i"
            class="w-3 h-3 rounded-full transition-colors duration-300"
            :class="clickCount >= i ? 'bg-yellow-400 shadow-[0_0_10px_rgba(250,204,21,0.8)]' : 'bg-gray-700'"
        ></div>
      </div>
    </div>

    <div
        v-else-if="phase === 'gold'"
        class="flex flex-col items-center justify-center w-full h-full cursor-pointer perspective-1000"
        @click="handleGoldClick">

      <div class="relative flex flex-col items-center mt-36 mb-12">
        <div class="animate-card-reveal flex flex-col items-center justify-center">
          <span class="text-8xl mb-6 drop-shadow-[0_0_30px_rgba(234,179,8,0.8)]">🪙</span>
          <span class="text-6xl font-black text-yellow-400 drop-shadow-[0_4px_10px_rgba(0,0,0,0.8)]">
            +{{ result.earnedGold }}
          </span>
        </div>
      </div>
      <p class="mt-32 md:mt-[10rem] text-gray-400 text-sm animate-pulse z-50">Cliquez pour continuer</p>
    </div>

    <div
        v-else-if="phase === 'token'"
        class="flex flex-col items-center justify-center w-full h-full cursor-pointer perspective-1000"
        @click="handleTokenClick">

      <div class="relative flex flex-col items-center mt-36 mb-12">
        <div class="animate-card-reveal flex flex-col items-center justify-center">
          <img
              :src="`${BACKEND_URL}/images/inz-tcg/tokens/training-token.png`"
              class="w-24 h-24 mb-6 drop-shadow-[0_0_30px_rgba(34,197,94,0.8)]"
              alt="Jetons"
          />
          <span class="text-6xl font-black text-green-400 drop-shadow-[0_4px_10px_rgba(0,0,0,0.8)]">
            +{{ result.earnedToken }}
          </span>
        </div>
      </div>
      <p class="mt-32 md:mt-[10rem] text-gray-400 text-sm animate-pulse z-50">Cliquez pour continuer</p>
    </div>

    <div
        v-else-if="phase === 'cards'"
        class="flex flex-col items-center justify-center w-full h-full cursor-pointer perspective-1000"
        @click="handleCardClick">

      <div v-if="currentCard" class="relative flex flex-col items-center mt-36 mb-12" :key="currentCardIndex">
        <span class="absolute -top-28 md:-top-40 text-yellow-500 font-bold text-2xl tracking-widest drop-shadow-[0_2px_4px_rgba(0,0,0,0.8)] z-50">
          {{ currentCardIndex + 1 }} / {{ result.cards.length }}
        </span>
        <PlayerCardBasic
            v-if="currentCard.type === 'Player' && currentCard.player && currentCard.player.isFullArt === false"
            :card="currentCard.player"
            class="animate-card-reveal w-48 h-64" />

        <PlayerCardFullArt
            v-else-if="currentCard.type === 'Player' && currentCard.player && currentCard.player.isFullArt === true"
            :card="currentCard.player"
            class="animate-card-reveal w-48 h-64" />

        <TechniqueCard
            v-else-if="currentCard.type === 'Technique' && currentCard.technique"
            :card="currentCard.technique"
            class="animate-card-reveal w-48 h-64" />
      </div>
      <p class="mt-12 md:mt-20 text-gray-400 text-sm animate-pulse z-50">Cliquez pour continuer</p>
    </div>

    <div
        v-else-if="phase === 'summary'"
        class="flex flex-col items-center justify-center w-full h-full cursor-pointer overflow-y-auto py-12 px-4"
        @click="handleSummaryClick">

      <div class="flex space-x-6 md:space-x-12 mb-12">
        <div class="flex items-center space-x-3 bg-gray-900/80 px-4 py-2 md:px-6 md:py-3 rounded-full border border-yellow-500/50 shadow-[0_0_15px_rgba(234,179,8,0.3)]">
          <span class="text-2xl md:text-3xl drop-shadow">🪙</span>
          <span class="text-xl md:text-2xl font-bold text-yellow-400 drop-shadow">+{{ result.earnedGold }}</span>
        </div>
        <div class="flex items-center space-x-3 bg-gray-900/80 px-4 py-2 md:px-6 md:py-3 rounded-full border border-green-500/50 shadow-[0_0_15px_rgba(34,197,94,0.3)]">
          <img :src="`${BACKEND_URL}/images/inz-tcg/tokens/training-token.png`" class="w-6 h-6 md:w-8 md:h-8 drop-shadow" alt="Jetons" />
          <span class="text-xl md:text-2xl font-bold text-green-400 drop-shadow">+{{ result.earnedToken }}</span>
        </div>
      </div>

      <div class="flex flex-wrap justify-center gap-4 max-w-[1200px]">
        <div
            v-for="(openedCard, index) in result.cards"
            :key="index"
            class="animate-summary-reveal"
            :style="{ animationDelay: `${index * 100}ms` }">
          <PlayerCardBasic
              v-if="openedCard.type === 'Player' && openedCard.player && !openedCard.player.isFullArt"
              :card="openedCard.player"
              class="w-32 md:w-40 aspect-[3/4]" />
          <PlayerCardFullArt
              v-else-if="openedCard.type === 'Player' && openedCard.player && openedCard.player.isFullArt"
              :card="openedCard.player"
              class="w-32 md:w-40 aspect-[3/4]" />
          <TechniqueCard
              v-else-if="openedCard.type === 'Technique' && openedCard.technique"
              :card="openedCard.technique"
              class="w-32 md:w-40 aspect-[3/4]" />
        </div>
      </div>

      <p class="mt-16 text-gray-400 text-sm animate-pulse text-center">Cliquez n'importe où pour terminer</p>
    </div>

  </div>
</template>

<style scoped>
/* Animation d'apparition des cartes avec un effet de rebond */
@keyframes card-reveal {
  0% {
    transform: scale(0.75) translateY(50px) rotateX(20deg);
    opacity: 0;
  }
  100% {
    transform: scale(1.75) translateY(0) rotateX(0deg);
    opacity: 1;
  }
}

.animate-card-reveal {
  animation: card-reveal 0.5s cubic-bezier(0.175, 0.885, 0.32, 1.275) forwards;
}

.perspective-1000 {
  perspective: 1000px;
}
</style>