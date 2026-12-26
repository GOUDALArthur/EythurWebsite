<script setup lang="ts">
import { useRoute } from 'vue-router';
import MainHeader from "./components/MainHeader.vue";

const route = useRoute();

</script>

<template>
  <div class="min-h-screen flex flex-col">
    <MainHeader v-if="!route.meta.hideHeader" />
    <main class="flex-1 flex flex-col">
      <router-view></router-view>
    </main>
  </div>
</template>

<style scoped>

</style>
