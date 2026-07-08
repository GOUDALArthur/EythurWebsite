<script setup lang="ts">
import { onMounted } from 'vue';
import { useRoute } from 'vue-router';
import { useAuthStore } from '@/modules/auth/stores/authStore';
import MainHeader from "./components/MainHeader.vue";

const authStore = useAuthStore();
const route = useRoute();

onMounted(async () => {
  await authStore.initializeAuth();
});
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
