<script setup lang="ts">
import { Booster } from '../types/booster';
import BoosterPack from './BoosterPack.vue';

defineProps<{
  name: string,
  boosters: Booster[],
  userGold: number | string
}>();

const emit = defineEmits<{
  // Relai de l'événement de BoosterPack
  (e: 'openModal', booster: Booster): void,
  (e: 'openBooster', booster: Booster): void
}>();
</script>

<template>
  <div class="container booster-group">
    <h2 class="text-left text-2xl font-bold uppercase tracking-wider ml-6">{{ name }}</h2>
    <div class="flex flex-wrap justify-center gap-16 mt-3 justify-items-center w-full">
      <BoosterPack
          v-for="booster in boosters"
          :key="booster.id"
          :booster="booster"
          :user-gold="userGold"
          @open-modal="(b) => emit('openModal', b)"
          @open-booster="(b) => emit('openBooster', b)"
      />
    </div>
  </div>
</template>

<style scoped>
.booster-group {
  border: #03080c 2px solid;
  border-radius: 32px;
  background: #07101c;
  padding: 2vh;
}
</style>