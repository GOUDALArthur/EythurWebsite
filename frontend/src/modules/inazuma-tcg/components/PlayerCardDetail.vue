<script setup lang="ts">
import type {PlayerCard} from '../types/playerCard';
import PlayerCardBasic from "./PlayerCardBasic.vue";
import PlayerCardFullArt from "./PlayerCardFullArt.vue";
import Technique from "./Technique.vue";

const props = defineProps<{
  card: PlayerCard
}>();

const player = props.card.player;


</script>

<template>
  <div class="flex flex-row justify-around items-start">
    <div class="flex flex-row">
      <div class="mr-[100px] mt-[200px] ml-[100px]">
        <PlayerCardBasic
            v-if="!card.isFullArt"
            :card="card"
            :disable-hover="true"
            class="detail-card w-32 md:w-40 aspect-[3/4]"/>
        <PlayerCardFullArt
            v-else
            :card="card"
            :disable-hover="true"
            class="detail-card w-32 md:w-40 aspect-[3/4]"/>
      </div>
      <div class="flex flex-col items-stretch gap-2 mt-[100px]">
        <Technique
            v-for="technique in player.techniques"
            :key="technique.id"
            :technique="technique"
            class="mb-1"/>
      </div>

    </div>
      <div class="w-[30%] h-1 bg-yellow-500 mt-[100px]">
      {{ player.description }}
    </div>
  </div>
</template>

<style scoped>
.detail-card {
  transform: scale(2);
}
</style>