<script setup lang="ts">
import { ref } from 'vue';
import '../styles/style.css';
import type { RenderedCard as PlayerCard } from '../utils/fusion';
import PlayerCardBasic from './PlayerCardBasic.vue';
import PlayerCardFullArt from './PlayerCardFullArt.vue';

defineProps<{ cards: PlayerCard[], selected?: PlayerCard, active?: boolean, external?: boolean, represented?: Set<number> }>();
const emit = defineEmits<{ select: [card: PlayerCard], closed: [] }>();
const opened = ref(false);
const picker = ref<HTMLDialogElement>();
function openPicker() { opened.value = true; picker.value?.showModal(); }
defineExpose({ open: openPicker });
</script>

<template>
  <button v-if="!external" type="button" aria-label="Choisir un modèle" aria-haspopup="dialog"
          class="block mx-auto w-24 sm:w-32 md:w-40 aspect-[3/4] rounded-xl bg-slate-950 ring-1 ring-slate-500 hover:ring-orange-400"
          @click="openPicker">
    <component v-if="selected" :is="selected.isFullArt ? PlayerCardFullArt : PlayerCardBasic"
               :card="selected" :disable-hover="true" class="w-full" :class="{ active }" />
  </button>
  <dialog ref="picker" @close="opened = false; emit('closed')" aria-label="Choisir un modèle"
          class="m-auto w-96 max-h-[75vh] open:flex flex-col overflow-hidden rounded-2xl bg-gray-900 text-white border-[2px] border-solid border-yellow-500 backdrop:bg-black/70">
    <header class="shrink-0 p-3 flex justify-end">
      <button type="button" aria-label="Fermer le sélecteur" @click="picker?.close()">✕</button>
    </header>
    <p v-if="!cards.length" class="p-3">Aucun modèle compatible.</p>
    <div v-else-if="opened" class="custom-scrollbar grid grid-cols-2 gap-3 p-3 overflow-y-auto overscroll-contain mr-1 mb-2">
      <button v-for="card in cards" :key="card.id" type="button"
              class="relative isolate rounded-xl hover:ring-2 ring-yellow-500"
              @click="picker?.close(); emit('select', card)">
        <span v-if="represented?.has(card.id)" class="absolute z-[60] right-1 top-[18%] bg-yellow-400 text-gray-950 font-bold rounded px-1 text-xs">Déjà présent</span>
        <component :is="card.isFullArt ? PlayerCardFullArt : PlayerCardBasic"
                   :card="card" :disable-hover="true" class="w-full" />
      </button>
    </div>
  </dialog>
</template>

<style scoped>
@media (prefers-reduced-motion: no-preference) {
  .active[data-lit]:not([data-tracking]) { animation: sway 1.4s ease-in-out infinite alternate; }
}
@keyframes sway {
  from { rotate: -1deg; }
  to { rotate: 1deg; }
}
</style>
