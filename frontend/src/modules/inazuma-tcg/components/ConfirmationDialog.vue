<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, useId } from 'vue';

defineProps<{ disabled?: boolean }>();
const emit = defineEmits<{ confirm: [], cancel: [] }>();
const dialog = ref<HTMLDialogElement>();
const titleId = useId();
const descriptionId = useId();

onMounted(() => dialog.value?.showModal());
onBeforeUnmount(() => dialog.value?.close());
</script>

<template>
  <Teleport to="body">
    <dialog
        ref="dialog"
        :aria-labelledby="titleId"
        :aria-describedby="$slots.default ? descriptionId : undefined"
        class="m-auto w-[calc(100%-2rem)] max-w-md overflow-auto rounded-3xl border-[1px] border-solid border-yellow-500/70 bg-gray-900 p-0 text-white shadow-2xl"
        @cancel.prevent="emit('cancel')">
      <form class="border-t-4 border-yellow-500 bg-gradient-to-b from-yellow-500/10 to-transparent p-6"
            @submit.prevent="!disabled && emit('confirm')">
        <h2 :id="titleId" class="mt-2 mb-4 text-center text-xl font-bold text-gray-300">
          <slot name="title" />
        </h2>
        <div v-if="$slots.default" :id="descriptionId">
          <slot />
        </div>

        <div class="flex flex-wrap justify-end gap-3 pt-2">
          <button
              type="button"
              autofocus
              class="rounded-lg border-[1px] border-solid border-gray-600 px-4 py-2 font-semibold text-gray-200 transition-colors hover:bg-gray-800 focus-visible:ring-2 focus-visible:ring-yellow-400"
              @click="emit('cancel')">
            Annuler
          </button>
          <button
              type="submit"
              :disabled="disabled"
              class="rounded-lg bg-yellow-500 px-4 py-2 font-bold text-gray-950 transition-colors hover:bg-yellow-400 focus-visible:ring-2 focus-visible:ring-yellow-200 disabled:cursor-not-allowed disabled:bg-gray-600 disabled:text-gray-300">
            Confirmer
          </button>
        </div>
      </form>
    </dialog>
  </Teleport>
</template>

<style scoped>
dialog::backdrop {
  background: rgb(3 7 18 / 80%);
  backdrop-filter: blur(4px);
}
</style>
