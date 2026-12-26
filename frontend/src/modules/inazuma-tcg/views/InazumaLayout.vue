<script setup lang="ts">
import { ref } from 'vue';
import { useAuthStore } from '@/modules/auth/stores/authStore';
import DebugMenu from '../components/DebugMenu.vue';

const auth = useAuthStore();
const pageVersion = ref(0);
</script>

<template>
  <div class="relative flex flex-1 flex-col">
    <RouterView :key="pageVersion" />
    <DebugMenu v-if="auth.user && $route.name !== 'InazumaLineupEditor'" :key="auth.user.id" @changed="pageVersion++" />
  </div>
</template>
