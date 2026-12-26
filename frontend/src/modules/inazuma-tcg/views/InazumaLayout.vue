<script setup lang="ts">
import { ref, watch } from 'vue';
import { useAuthStore } from '@/modules/auth/stores/authStore';
import DebugMenu from '../components/DebugMenu.vue';
import { useMarketStore } from '../stores/marketStore';

const auth = useAuthStore();
const marketStore = useMarketStore();
const pageVersion = ref(0);

watch(
  () => auth.user?.id ?? null,
  (userId) => {
    marketStore.ensureAccount(userId);
  },
  { immediate: true },
);
</script>

<template>
  <div class="relative flex flex-1 flex-col">
    <RouterView :key="pageVersion" />
    <DebugMenu v-if="auth.user && $route.name !== 'InazumaLineupEditor'" :key="auth.user.id" @changed="pageVersion++" />
  </div>
</template>
