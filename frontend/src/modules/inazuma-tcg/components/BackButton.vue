<script setup lang="ts">
import { useRouter } from 'vue-router';

const props = defineProps<{
  to?: string | object;
}>();

const router = useRouter();

const handleClick = () => {
  if (props.to) {
    router.push(props.to);
  } else {
    router.back();
  }
};
</script>

<template>
  <button
      @click="handleClick"
      class="fixed bottom-6 left-6 z-50 p-3 rounded-full shadow-lg shadow-black/50 transition-all duration-300 bg-gray-800 border-2 border-gray-600 text-yellow-50 hover:bg-gray-700 hover:scale-105 hover:border-yellow-500 hover:text-yellow-500"
  >
    <svg xmlns="http://www.w3.org/2000/svg" class="h-6 w-6" fill="none" viewBox="0 0 24 24" stroke="currentColor">
      <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M10 19l-7-7m0 0l7-7m-7 7h18"/>
    </svg>
  </button>
</template>