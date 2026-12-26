<script setup lang="ts">
const props = defineProps<{
  score: number; // Score attendu entre 0 et 10
}>();

// Calcule la largeur de remplissage de l'étoile
const getStarWidth = (index: number) => {
  const rating = props.score / 2;

  if (rating >= index) return '100%';
  if (rating <= index - 1) return '0%';

  return `${(rating - (index - 1)) * 100}%`;
};
</script>

<template>
  <div class="flex flex-row items-center gap-1">
    <div v-for="i in 5" :key="i" class="relative w-4 h-4">
      <svg class="absolute top-0 left-0 text-gray-600 w-4 h-4" xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="currentColor">
        <path fill-rule="evenodd" d="M10.788 3.21c.448-1.077 1.976-1.077 2.424 0l2.082 5.007 5.404.433c1.164.093 1.636 1.545.749 2.305l-4.117 3.527 1.257 5.273c.271 1.136-.964 2.033-1.96 1.425L12 18.354 7.373 21.18c-.996.608-2.231-.29-1.96-1.425l1.257-5.273-4.117-3.527c-.887-.76-.415-2.212.749-2.305l5.404-.433 2.082-5.006z" clip-rule="evenodd" />
      </svg>

      <div class="absolute top-0 left-0 h-full overflow-hidden" :style="{ width: getStarWidth(i) }">
        <svg class="text-yellow-400 w-4 h-4 drop-shadow-md" xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="currentColor">
          <path fill-rule="evenodd" d="M10.788 3.21c.448-1.077 1.976-1.077 2.424 0l2.082 5.007 5.404.433c1.164.093 1.636 1.545.749 2.305l-4.117 3.527 1.257 5.273c.271 1.136-.964 2.033-1.96 1.425L12 18.354 7.373 21.18c-.996.608-2.231-.29-1.96-1.425l1.257-5.273-4.117-3.527c-.887-.76-.415-2.212.749-2.305l5.404-.433 2.082-5.006z" clip-rule="evenodd" />
        </svg>
      </div>
    </div>
  </div>
</template>