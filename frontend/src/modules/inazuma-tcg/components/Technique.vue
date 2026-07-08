<script setup lang="ts">
import type {Technique} from '../types/technique';

const props = defineProps<{
  technique: Technique
}>();
</script>

<template>
  <div class="flex flex-row items-center justify-between rounded-full gap-2 border-3 border-yellow-500/50 pl-2 pr-2 pt-1 pb-1 bg-gradient-to-b from-yellow-500/20 to-yellow-500/10 shadow-lg">
    <div class="flex flex-row items-center gap-2">
      <img
          :src="technique.type.imageUrl"
          :alt="technique.type.label"
          class="w-6 h-6 object-contain drop-shadow-md mx-auto"/>
      <span class="font-bold text-[20px] pl-2 text-center text-yellow-300">
      {{ technique.name }}
    </span>
    </div>
    <span class="font-bold text-[20px] pl-2 text-center text-orange-500">
      {{ technique.power }}
    </span>
  </div>
</template>

<style scoped>

</style>