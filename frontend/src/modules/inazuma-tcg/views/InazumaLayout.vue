<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { useAuthStore } from '@/modules/auth/stores/authStore';
import '../styles/style.css';
import DebugMenu from '../components/DebugMenu.vue';
import MarketToastHost from '../components/MarketToastHost.vue';
import { useInazumaProfileStore } from '../stores/inazumaProfileStore';
import { useMarketRealtimeStore } from '../stores/marketRealtimeStore';
import { useMarketStore } from '../stores/marketStore';

const auth = useAuthStore();
const profileStore = useInazumaProfileStore();
const marketStore = useMarketStore();
const realtimeStore = useMarketRealtimeStore();
const pageVersion = ref(0);
const hadAuthenticatedUser = ref(false);

const currentUserId = computed(() => auth.user?.id ?? null);
const isProfileReady = computed(() => profileStore.isReadyFor(currentUserId.value));

async function syncAccount(userId: string | null, forceRetry = false) {
  marketStore.ensureAccount(userId);
  if (!userId) {
    realtimeStore.disconnect();
    profileStore.reset();
    return;
  }
  hadAuthenticatedUser.value = true;
  if (!profileStore.isReadyFor(userId)) {
    realtimeStore.disconnect();
  }
  const ok = await profileStore.ensureInitialized(userId, { forceRetry });
  if (!ok || currentUserId.value !== userId) return;
  realtimeStore.connect(userId);
}

function handleRetryInitialize() {
  void syncAccount(currentUserId.value, true);
}

watch(
  currentUserId,
  (userId) => {
    void syncAccount(userId);
  },
  { immediate: true },
);

onBeforeUnmount(() => {
  realtimeStore.disconnect();
  profileStore.abortInFlight();
});
</script>

<template>
  <div class="inazuma-tcg relative flex flex-1 flex-col">
    <template v-if="isProfileReady">
      <RouterView :key="pageVersion" />
      <DebugMenu v-if="auth.user && $route.name !== 'InazumaLineupEditor'" :key="auth.user.id" @changed="pageVersion++" />
      <MarketToastHost v-if="auth.user" />
    </template>
    <RouterView v-else-if="!currentUserId && hadAuthenticatedUser && $route.name === 'InazumaMarket'" :key="pageVersion" />
    <div
      v-else-if="currentUserId && profileStore.status === 'error'"
      role="alert"
      data-testid="inazuma-profile-init-error"
      class="mx-auto my-12 flex max-w-lg flex-col items-center gap-4 rounded-2xl border border-red-500/40 bg-red-950/30 p-6 text-center text-white"
    >
      <p class="text-sm font-semibold text-red-200">
        {{ profileStore.error || "Impossible d'initialiser votre profil de jeu." }}
      </p>
      <button
        type="button"
        data-testid="inazuma-profile-init-retry"
        class="rounded-full border border-yellow-400/70 bg-yellow-500/20 px-4 py-2 text-xs font-bold uppercase tracking-wider text-yellow-200 transition-colors hover:bg-yellow-500/30"
        @click="handleRetryInitialize"
      >
        Réessayer
      </button>
    </div>
    <div
      v-else-if="currentUserId"
      role="status"
      data-testid="inazuma-profile-init-loading"
      class="mx-auto my-12 text-center text-sm text-gray-300"
    >
      Initialisation du profil Inazuma TCG…
    </div>
  </div>
</template>
