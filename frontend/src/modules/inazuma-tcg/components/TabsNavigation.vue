<script setup lang="ts">
export interface TabItem {
  id: string;
  label: string;
}

defineProps<{
  tabs: TabItem[];
  modelValue: string;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', value: string): void;
}>();
</script>

<template>
  <div class="flex justify-center space-x-4 mb-4 px-4">
    <button
        v-for="tab in tabs"
        :key="tab.id"
        @click="emit('update:modelValue', tab.id)"
        :class="[
        'px-8 py-2 rounded-full font-bold uppercase tracking-wider transition-all duration-300 border-2',
        modelValue === tab.id
          ? 'bg-yellow-500 text-gray-900 border-yellow-500 shadow-[0_0_15px_rgba(234,179,8,0.4)]'
          : 'bg-gray-800 text-gray-400 border-gray-700 hover:border-yellow-500/50 hover:text-yellow-100'
      ]"
    >
      {{ tab.label }}
    </button>
  </div>
</template>