<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue';
import type { MarketWish } from '../types/market';
import { formatExactAmount } from '../utils/market';
import MarketCardThumb from './MarketCardThumb.vue';

const props = defineProps<{
  wishes: MarketWish[];
  techniqueWishes?: import('../types/market').MarketTechniqueQty[];
  placement?: 'top' | 'bottom';
}>();

const open = ref(false);
const pinnedByClick = ref(false);
const rootEl = ref<HTMLElement | null>(null);
const popover = ref<HTMLElement | null>(null);

function positionPopover() {
  if (!rootEl.value || !popover.value) return;
  const anchor = rootEl.value.getBoundingClientRect();
  const panel = popover.value;
  const above = anchor.top - 20;
  const below = window.innerHeight - anchor.bottom - 20;
  const preferBelow = props.placement === 'bottom';
  const fits = panel.scrollHeight + 2 <= (preferBelow ? below : above);
  const bottom = fits ? preferBelow : below > above;
  const left = Math.max(12, Math.min(anchor.left, document.documentElement.clientWidth - panel.offsetWidth - 12));
  panel.style.left = (left - anchor.left) + 'px';
  panel.style.top = bottom ? 'calc(100% + 8px)' : 'auto';
  panel.style.bottom = bottom ? 'auto' : 'calc(100% + 8px)';
  panel.style.maxHeight = Math.max(0, bottom ? below : above) + 'px';
}

watch(open, (visible, _, onCleanup) => {
  if (!visible) return;
  positionPopover();
  window.addEventListener('resize', positionPopover);
  window.addEventListener('scroll', positionPopover, true);
  onCleanup(() => {
    window.removeEventListener('resize', positionPopover);
    window.removeEventListener('scroll', positionPopover, true);
  });
}, { flush: 'post' });

let closeTimer: ReturnType<typeof setTimeout> | null = null;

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

function handleEnter() {
  cancelClose();
  open.value = true;
}

function handleFocusIn() {
  cancelClose();
  open.value = true;
}

function handleFocusOut(e: FocusEvent) {
  const next = e.relatedTarget as Node | null;
  if (next && rootEl.value?.contains(next)) return;
  pinnedByClick.value = false;
  scheduleClose();
}

function handleClick() {
  cancelClose();
  pinnedByClick.value = !pinnedByClick.value;
  open.value = pinnedByClick.value;
}

function handleEscape() {
  cancelClose();
  pinnedByClick.value = false;
  open.value = false;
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
  if (typeof document !== 'undefined') {
    document.removeEventListener('pointerdown', onDocumentPointerDown);
  }
});

function showQuantity(qty: string): boolean {
  try {
    return BigInt(qty) > 1n;
  } catch {
    return Number(qty) > 1;
  }
}
</script>

<template>
  <div
    ref="rootEl"
    class="relative inline-flex items-center"
    @pointerenter="handleEnter"
    @pointerleave="scheduleClose"
    @focusin="handleFocusIn"
    @focusout="handleFocusOut"
    @keydown.escape.stop="handleEscape"
    @click.stop
  >
    <button
      type="button"
      class="inline-flex h-8 w-8 items-center justify-center rounded-full border border-purple-400/50 bg-purple-950/70 text-purple-200 transition-colors hover:border-purple-300 hover:bg-purple-900/80 hover:text-white focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-400"
      aria-label="Voir les souhaits d'échange"
      aria-haspopup="true"
      :aria-expanded="open"
      @click.stop="handleClick"
    >
      <!-- Discreet wishlist stars / list SVG icon -->
      <svg
        xmlns="http://www.w3.org/2000/svg"
        viewBox="0 0 16 16"
        fill="currentColor"
        class="h-4 w-4"
        aria-hidden="true"
      >
        <path d="M5 10.5a.5.5 0 0 1 .5-.5h2a.5.5 0 0 1 0 1h-2a.5.5 0 0 1-.5-.5m0-2a.5.5 0 0 1 .5-.5h5a.5.5 0 0 1 0 1h-5a.5.5 0 0 1-.5-.5m0-2a.5.5 0 0 1 .5-.5h5a.5.5 0 0 1 0 1h-5a.5.5 0 0 1-.5-.5" />
        <path d="M3 0h10a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2v-1h1v1a1 1 0 0 0 1 1h10a1 1 0 0 0 1-1V2a1 1 0 0 0-1-1H3a1 1 0 0 0-1 1v1H1V2a2 2 0 0 1 2-2" />
        <path d="M1 5v-.5a.5.5 0 0 1 1 0V5h.5a.5.5 0 0 1 0 1h-2a.5.5 0 0 1 0-1zm0 3v-.5a.5.5 0 0 1 1 0V8h.5a.5.5 0 0 1 0 1h-2a.5.5 0 0 1 0-1zm0 3v-.5a.5.5 0 0 1 1 0v.5h.5a.5.5 0 0 1 0 1h-2a.5.5 0 0 1 0-1z" />
      </svg>
    </button>

    <div
      v-if="open"
      ref="popover"
      role="region"
      aria-label="Souhaits d'échange"
      data-market-popover-open="true"
      class="wishes-popover absolute z-[120] w-max max-w-[min(560px,calc(100vw-24px))] overflow-y-auto rounded-2xl border border-purple-400/60 bg-gray-900/95 p-4 shadow-2xl backdrop-blur-md"
      @pointerenter="handleEnter"
      @pointerleave="scheduleClose"
      @click.stop
    >
      <div class="flex flex-wrap justify-center gap-4">
        <div
          v-for="t in techniqueWishes"
          :key="'T:' + t.techniqueCardId"
          class="flex w-[min(160px,calc(50vw-42px))] flex-col items-center gap-2"
        >
          <MarketCardThumb
            :model-id="t.techniqueCardId"
            :technique-card-id="t.techniqueCardId"
            disable-hover
          />
          <div
            v-if="showQuantity(t.quantity)"
            class="max-w-full rounded-full border border-black bg-white px-2.5 py-0.5 shadow-sm"
          >
            <span class="block break-all text-center font-mono text-xs font-bold text-gray-900 tabular-nums">x{{ formatExactAmount(t.quantity) }}</span>
          </div>
        </div>
        <div
          v-for="(wish, idx) in wishes"
          :key="`${wish.modelId}-${idx}`"
          class="flex w-[min(160px,calc(50vw-42px))] flex-col items-center gap-2"
        >
          <MarketCardThumb
            :model-id="wish.modelId"
            :is-foil="wish.isFoil"
            :is-prismatic="wish.isPrismatic"
            :is-full-art="wish.isFullArt"
            :is-upgraded="wish.isUpgraded"
            :is-maxed="wish.isMaxed"
            :is-wish="true"
            disable-hover
          />
          <div
            v-if="showQuantity(wish.quantity)"
            class="max-w-full rounded-full border border-black bg-white px-2.5 py-0.5 shadow-sm"
          >
            <span class="block break-all text-center font-mono text-xs font-bold text-gray-900 tabular-nums">x{{ formatExactAmount(wish.quantity) }}</span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
