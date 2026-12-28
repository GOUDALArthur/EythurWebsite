<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { fetchInventoryByPlayerCardId } from '../services/userCardService';
import type { UserCard } from '../types/userCard';
import UserCardList from './UserCardList.vue';

const props = defineProps<{
  accountId: string;
  modelId: string;
  adId: string;
}>();

const open = ref(false);
const pinnedByClick = ref(false);
const pointerInside = ref(false);
const loading = ref(false);
const error = ref<string | null>(null);
const copies = ref<UserCard[]>([]);
const loadedKey = ref('');
const rootEl = ref<HTMLElement | null>(null);
const triggerEl = ref<HTMLButtonElement | null>(null);

let closeTimer: ReturnType<typeof setTimeout> | null = null;
let fetchGen = 0;
let suppressNextFocusOpen = false;

const scopeKey = computed(() => `${props.accountId}:${props.adId}:${props.modelId}`);

function cancelClose() {
  if (closeTimer !== null) {
    clearTimeout(closeTimer);
    closeTimer = null;
  }
}

function scheduleClose() {
  if (pinnedByClick.value) return;
  cancelClose();
  closeTimer = setTimeout(() => {
    open.value = false;
    closeTimer = null;
  }, 300);
}

function resetState() {
  cancelClose();
  fetchGen++;
  open.value = false;
  pinnedByClick.value = false;
  pointerInside.value = false;
  loading.value = false;
  error.value = null;
  copies.value = [];
  loadedKey.value = '';
}

watch(scopeKey, () => {
  resetState();
});

async function ensureLoaded(force = false) {
  const key = scopeKey.value;
  if (!props.accountId || !props.modelId) return;
  if (!force && (loadedKey.value === key || loading.value || error.value !== null)) return;

  const gen = ++fetchGen;
  loading.value = true;
  error.value = null;
  try {
    const data = await fetchInventoryByPlayerCardId(props.accountId, props.modelId);
    if (gen !== fetchGen || key !== scopeKey.value) return;
    copies.value = Array.isArray(data) ? data : [];
    loadedKey.value = key;
  } catch {
    if (gen !== fetchGen || key !== scopeKey.value) return;
    copies.value = [];
    error.value = 'Impossible de charger vos exemplaires.';
  } finally {
    if (gen === fetchGen && key === scopeKey.value) {
      loading.value = false;
    }
  }
}

function handleEnter() {
  pointerInside.value = true;
  cancelClose();
  open.value = true;
  void ensureLoaded();
}

function handleLeave() {
  pointerInside.value = false;
  scheduleClose();
}

function handleFocusIn() {
  if (suppressNextFocusOpen) {
    suppressNextFocusOpen = false;
    return;
  }
  cancelClose();
  open.value = true;
  void ensureLoaded();
}

function handleFocusOut(e: FocusEvent) {
  const next = e.relatedTarget as Node | null;
  if (pointerInside.value) return;
  if (next && rootEl.value?.contains(next)) return;
  if (typeof document !== 'undefined' && document.activeElement && rootEl.value?.contains(document.activeElement)) {
    return;
  }
  pinnedByClick.value = false;
  scheduleClose();
}

function handleClick() {
  cancelClose();
  const next = !pinnedByClick.value;
  pinnedByClick.value = next;
  open.value = next;
  if (next) void ensureLoaded();
}

function handleEscape() {
  cancelClose();
  pinnedByClick.value = false;
  open.value = false;
  suppressNextFocusOpen = true;
  triggerEl.value?.focus();
  setTimeout(() => {
    suppressNextFocusOpen = false;
  }, 0);
}

function onDocumentPointerDown(e: PointerEvent) {
  if (!open.value) return;
  if (rootEl.value && !rootEl.value.contains(e.target as Node)) {
    cancelClose();
    pinnedByClick.value = false;
    open.value = false;
  }
}

if (typeof document !== 'undefined') {
  document.addEventListener('pointerdown', onDocumentPointerDown);
}

onBeforeUnmount(() => {
  cancelClose();
  fetchGen++;
  if (typeof document !== 'undefined') {
    document.removeEventListener('pointerdown', onDocumentPointerDown);
  }
});
</script>

<template>
  <div
    ref="rootEl"
    class="inline-flex items-center"
    @pointerenter="handleEnter"
    @pointerleave="handleLeave"
    @focusin="handleFocusIn"
    @focusout="handleFocusOut"
    @keydown.escape.stop="handleEscape"
  >
    <button
      ref="triggerEl"
      type="button"
      data-testid="personal-copies-trigger"
      aria-label="Consulter mes exemplaires de ce modèle"
      aria-haspopup="true"
      :aria-expanded="open"
      class="inline-flex h-10 w-10 items-center justify-center rounded-full border border-white/20 bg-gray-900/80 text-gray-200 transition-colors hover:border-yellow-400 hover:text-yellow-300 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-400"
      @click.stop="handleClick"
    >
      <svg
        xmlns="http://www.w3.org/2000/svg"
        viewBox="0 0 16 16"
        fill="currentColor"
        class="h-5 w-5"
        aria-hidden="true"
      >
        <path d="M2 2a2 2 0 0 1 2-2h8a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2zm2-1a1 1 0 0 0-1 1v12a1 1 0 0 0 1 1h8a1 1 0 0 0 1-1V2a1 1 0 0 0-1-1z" />
        <path d="M5 4.5a.5.5 0 0 1 .5-.5h5a.5.5 0 0 1 0 1h-5a.5.5 0 0 1-.5-.5m0 3a.5.5 0 0 1 .5-.5h5a.5.5 0 0 1 0 1h-5a.5.5 0 0 1-.5-.5m0 3a.5.5 0 0 1 .5-.5h3a.5.5 0 0 1 0 1h-3a.5.5 0 0 1-.5-.5" />
      </svg>
    </button>

    <div
      v-if="open"
      role="region"
      tabindex="0"
      aria-label="Mes exemplaires possédés"
      data-testid="personal-copies-popover"
      data-market-popover-open="true"
      class="personal-copies-popover absolute left-1/2 top-full z-[230] w-[min(21rem,100%)] -translate-x-1/2 pt-2 focus-visible:outline-none"
      @pointerenter="handleEnter"
      @pointerleave="handleLeave"
      @click.stop
    >
      <div class="rounded-2xl border border-yellow-500/60 bg-gray-900/95 p-3 shadow-2xl backdrop-blur-md">
      <div
        v-if="loading"
        data-testid="personal-copies-loading"
        class="flex items-center justify-center gap-2 py-8 text-xs font-semibold text-gray-300"
      >
        <span class="h-4 w-4 animate-spin rounded-full border-2 border-yellow-400/30 border-t-yellow-400" />
        <span>Chargement de vos exemplaires…</span>
      </div>

      <div
        v-else-if="error"
        role="alert"
        data-testid="personal-copies-error"
        class="space-y-3 py-4 text-center"
      >
        <p class="text-xs font-semibold text-red-300">{{ error }}</p>
        <button
          type="button"
          data-testid="personal-copies-retry"
          class="rounded-full bg-yellow-500 px-3.5 py-1 text-xs font-bold text-gray-950 hover:bg-yellow-400"
          @click="ensureLoaded(true)"
        >
          Réessayer
        </button>
      </div>

      <UserCardList v-else :cards="copies" readonly />
      </div>
    </div>
  </div>
</template>
