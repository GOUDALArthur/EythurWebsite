<script setup lang="ts">
import { canSpend } from '../utils/exactInteger';
import { computed } from "vue";
import type { Booster } from '../types/booster';
import { getImageUrl } from '../utils/imageHelper';

const props = defineProps<{
  booster: Booster,
  userGold: number | string
}>();

const canBuy = computed(() => canSpend(props.userGold, props.booster.price));

const imageUrl = props.booster.family.imageUrl;

const imgSrc = computed(() => {
  return imageUrl
      ? getImageUrl(imageUrl)
      : getImageUrl('/images/boosters/booster_vierge.png');
});

// Variable calculée pour injecter l'URL propre dans le CSS
const maskUrl = computed(() => `url(${imgSrc.value})`);

const emit = defineEmits<{
  (e: 'openModal', booster: Booster): void,
  (e: 'openBooster', booster: Booster): void
}>();

const hoverShadowClass = computed(() => {
  switch (props.booster.level.rank) {
    case 1:
      return 'group-hover:drop-shadow-[0_20px_25px_rgba(156,163,175,0.4)]';
    case 2:
      return 'group-hover:drop-shadow-[0_20px_25px_rgba(59,130,246,0.4)]';
    case 3:
      return 'group-hover:drop-shadow-[0_20px_25px_rgba(234,179,8,0.4)]';
    default:
      return '';
  }
});
</script>

<template>
  <div class="flex flex-col items-center justify-end group p-2 pb-0">
    <div
        @click="emit('openModal', booster)"
        class="relative cursor-pointer transition-transform duration-300 ease-out group-hover:-translate-y-3 group-hover:scale-105 mb-3"
    >
      <img
          :src="imgSrc"
          :alt="booster.name"
          class="w-36 object-contain drop-shadow-[0_10px_15px_rgba(0,0,0,0.5)] transition-all duration-300"
          :class="hoverShadowClass"
      />

      <div class="metallic-mask absolute inset-0 pointer-events-none">
        <div
            class="absolute top-0 -left-[150%] w-[75%] h-full bg-gradient-to-r from-transparent via-white/70 to-transparent transform -skew-x-[30deg] transition-all duration-700 ease-in-out group-hover:left-[150%]"
        ></div>
      </div>
    </div>

    <div class="flex flex-col items-center w-full">
      <button v-if="booster.price != 0"
              @click.stop="emit('openBooster', booster)"
              :disabled="!canBuy"
              :class="[
                'flex items-center justify-center w-full max-w-[140px] px-4 py-2 rounded-lg font-bold uppercase transition-transform shadow-lg',
                canBuy
                  ? 'bg-gradient-to-r from-yellow-600 to-yellow-500 hover:from-yellow-500 hover:to-yellow-400 text-black active:scale-95'
                  : 'bg-gray-700 text-gray-400 border border-gray-600 cursor-not-allowed'
              ]"
      >
        {{ booster.price }} 🪙
      </button>

      <button v-else
              @click.stop="emit('openBooster', booster)"
              class="flex items-center justify-center w-full max-w-[140px] bg-gradient-to-r from-yellow-600 to-yellow-500 hover:from-yellow-500 hover:to-yellow-400 text-black px-4 py-2 rounded-lg font-bold uppercase transition-transform active:scale-95 shadow-lg"
      >
        OUVRIR
      </button>
    </div>
  </div>
</template>

<style scoped>
.metallic-mask {
  -webkit-mask-image: v-bind(maskUrl);
  mask-image: v-bind(maskUrl);
  -webkit-mask-size: contain;
  mask-size: contain;
  -webkit-mask-repeat: no-repeat;
  mask-repeat: no-repeat;
  -webkit-mask-position: center;
  mask-position: center;
}
</style>