<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, useId } from 'vue';

withDefaults(
  defineProps<{
    disabled?: boolean;
    wide?: boolean;
    hideCancel?: boolean;
    confirmLabel?: string;
    cancelLabel?: string;
  }>(),
  {
    disabled: false,
    wide: false,
    hideCancel: false,
    confirmLabel: 'Confirmer',
    cancelLabel: 'Annuler',
  },
);

const emit = defineEmits<{ confirm: []; cancel: [] }>();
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
      class="m-auto max-h-[92dvh] w-[calc(100%-1.5rem)] overflow-y-auto rounded-3xl border-[1px] border-solid border-yellow-500/70 bg-gray-900 p-0 text-white shadow-2xl"
      :class="wide ? 'max-w-4xl' : 'max-w-md'"
      @cancel.prevent="emit('cancel')"
    >
      <form
        class="border-t-4 border-yellow-500 bg-gradient-to-b from-yellow-500/10 to-transparent p-5 sm:p-6"
        @submit.prevent="!disabled && emit('confirm')"
      >
        <h2 :id="titleId" class="mt-1 mb-4 text-center text-lg font-bold text-gray-200 sm:text-xl">
          <slot name="title" />
        </h2>
        <div v-if="$slots.default" :id="descriptionId">
          <slot />
        </div>

        <div class="flex flex-wrap justify-end gap-3 pt-4">
          <button
            v-if="!hideCancel"
            type="button"
            autofocus
            data-testid="confirm-dialog-cancel"
            class="rounded-lg border-[1px] border-solid border-gray-600 px-4 py-2 font-semibold text-gray-200 transition-colors hover:bg-gray-800 focus-visible:ring-2 focus-visible:ring-yellow-400"
            @click="emit('cancel')"
          >
            {{ cancelLabel }}
          </button>
          <button
            type="submit"
            :autofocus="hideCancel || undefined"
            :disabled="disabled"
            data-testid="confirm-dialog-confirm"
            class="rounded-lg bg-yellow-500 px-4 py-2 font-bold text-gray-950 transition-colors hover:bg-yellow-400 focus-visible:ring-2 focus-visible:ring-yellow-200 disabled:cursor-not-allowed disabled:bg-gray-600 disabled:text-gray-300"
          >
            {{ confirmLabel }}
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
