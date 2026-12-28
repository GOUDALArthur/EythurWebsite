<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue';
import { useAuthStore } from '@/modules/auth/stores/authStore';
import DebugMenu from '../components/DebugMenu.vue';
import MarketToastHost from '../components/MarketToastHost.vue';
import { useMarketRealtimeStore } from '../stores/marketRealtimeStore';
import { useMarketStore } from '../stores/marketStore';

const auth = useAuthStore();
const marketStore = useMarketStore();
const realtimeStore = useMarketRealtimeStore();
const pageVersion = ref(0);

watch(
  () => auth.user?.id ?? null,
  (userId) => {
    marketStore.ensureAccount(userId);
    realtimeStore.connect(userId);
  },
  { immediate: true },
);

onBeforeUnmount(() => {
  realtimeStore.disconnect();
});
</script>

<template>
  <div class="relative flex flex-1 flex-col">
    <RouterView :key="pageVersion" />
    <DebugMenu v-if="auth.user && $route.name !== 'InazumaLineupEditor'" :key="auth.user.id" @changed="pageVersion++" />
    <MarketToastHost v-if="auth.user" />
  </div>
</template>
