<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watchEffect } from 'vue';
import type { RenderedCard } from '../utils/fusion';
import PlayerCardBasic from './PlayerCardBasic.vue';
import PlayerCardFullArt from './PlayerCardFullArt.vue';

const props = defineProps<{ cards: (RenderedCard | undefined)[]; target?: HTMLElement }>();
const slotsElement = ref<HTMLElement>();
const bounds = ref({ width: 0, height: 0, target: 0 });
watchEffect((cleanup) => {
  const parent = slotsElement.value?.parentElement;
  const target = props.target;
  if (!parent || !target) return;
  const observer = new ResizeObserver(() => {
    bounds.value = {
      width: parent.clientWidth,
      height: parent.clientHeight,
      target: parseFloat(getComputedStyle(target).width),
    };
  });
  observer.observe(parent);
  observer.observe(target);
  cleanup(() => observer.disconnect());
});

const layout = computed(() => {
  const { width, height, target } = bounds.value;
  const count = props.cards.length;
  const gap = 12;
  // Maximise la taille commune tout en réservant la partie basse à la liste.
  let size = 0;
  let rows = 1;
  for (let n = 1; n <= count; n++) {
    const columns = Math.ceil(count / n);
    const candidate = Math.min(target, (width + gap) / columns - gap, ((height * 0.56 + gap) / n - gap) * 0.75);
    if (candidate > size) {
      size = candidate;
      rows = n;
    }
  }
  const lines = Array.from({ length: rows }, (_, i) => Math.floor(count / rows) + Number(i < count % rows));
  return { lines, size: Math.floor(size), target, gap };
});

const positions = computed(() =>
  layout.value.lines.flatMap((length, row) =>
    Array.from({ length }, (_, col) => ({
      '--slot-x': (col - (length - 1) / 2) * (layout.value.size + layout.value.gap) + 'px',
      '--slot-y': row * ((layout.value.size * 4) / 3 + layout.value.gap) + 'px',
    })),
  ),
);
const emit = defineEmits<{ remove: [index: number] }>();
const trash = ref<HTMLElement>();
const drag = ref<{ index: number; x: number; y: number }>();
let timer: number | undefined;
let pending: { index: number; x: number; y: number; id: number } | undefined;

function cancel() {
  clearTimeout(timer);
  pending = undefined;
  drag.value = undefined;
}
function start(event: TouchEvent, index: number) {
  cancel();
  if (event.touches.length !== 1) return;
  const { clientX: x, clientY: y, identifier: id } = event.touches[0];
  pending = { index, x, y, id };
  timer = window.setTimeout(() => {
    drag.value = { index, x, y };
  }, 420);
}
function move(event: TouchEvent) {
  if (!pending) return;
  const touch = event.touches[0];
  if (!event.cancelable || event.touches.length !== 1 || touch.identifier !== pending.id) return cancel();
  const { clientX: x, clientY: y } = touch;
  if (drag.value) {
    event.preventDefault();
    drag.value = { index: pending.index, x, y };
  } else if (Math.hypot(x - pending.x, y - pending.y) > 8) cancel();
}
function end(event: TouchEvent) {
  const box = trash.value?.getBoundingClientRect();
  const touch = event.changedTouches[0];
  if (
    box &&
    drag.value &&
    pending?.id === touch.identifier &&
    !event.touches.length &&
    touch.clientX >= box.left &&
    touch.clientX <= box.right &&
    touch.clientY >= box.top &&
    touch.clientY <= box.bottom
  )
    emit('remove', drag.value.index);
  cancel();
}
onMounted(() => window.addEventListener('blur', cancel));
onBeforeUnmount(() => {
  cancel();
  window.removeEventListener('blur', cancel);
});
</script>

<template>
  <div
    ref="slotsElement"
    class="slots"
    :style="{
      '--slot-size': layout.size + 'px',
      '--slot-height': layout.lines.length * ((layout.size * 4) / 3 + layout.gap) - layout.gap + 'px',
      '--slot-scale': layout.size / (layout.target || 1),
      '--columns': cards.length === 10 ? 5 : Math.min(10, cards.length),
    }"
  >
    <div
      v-for="(card, i) in cards"
      :key="i"
      :style="positions[i]"
      class="aspect-[3/4] rounded-lg bg-slate-950 ring-1 ring-slate-600"
    >
      <div
        v-if="card"
        class="piece"
        :class="{ 'opacity-30': drag?.index === i }"
        @contextmenu.prevent="!pending && !drag && $event.button === 2 && emit('remove', i)"
        @touchstart="start($event, i)"
        @touchmove="move"
        @touchend="end"
        @touchcancel="cancel"
      >
        <component :is="card.isFullArt ? PlayerCardFullArt : PlayerCardBasic" :card="card" disable-hover />
      </div>
    </div>
  </div>
  <Teleport to="body">
    <template v-if="drag && cards[drag.index]">
      <div
        ref="trash"
        class="fixed z-[500] left-1/2 -translate-x-1/2 bg-red-600 rounded-full p-5 text-white"
        style="bottom: calc(16px + env(safe-area-inset-bottom))"
        role="img"
        aria-label="Retirer de la sélection"
      >
        <svg width="36" height="36" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <path d="M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7m4-7v7" />
        </svg>
      </div>
      <component
        :is="cards[drag.index]!.isFullArt ? PlayerCardFullArt : PlayerCardBasic"
        :card="cards[drag.index]!"
        disable-hover
        class="pointer-events-none w-32"
        style="position: fixed; z-index: 501; translate: -50% -105%"
        :style="{ left: drag.x + 'px', top: drag.y + 'px' }"
      />
    </template>
  </Teleport>
</template>

<style scoped>
.slots {
  display: grid;
  gap: 12px;
  max-width: calc(var(--columns) * 140px);
  margin: 24px auto;
  grid-template-columns: repeat(auto-fit, minmax(min(120px, 100%), 1fr));
}
.piece {
  user-select: none;
  -webkit-touch-callout: none;
}
.piece :deep(img) {
  pointer-events: none;
}
@media (min-width: 1024px) {
  .slots {
    position: relative;
    display: block;
    flex: none;
    height: var(--slot-height);
    margin: 0;
    max-width: none;
  }
  .slots > div {
    position: absolute;
    top: var(--slot-y);
    left: calc(50% + var(--slot-x) - var(--slot-size) / 2);
    width: var(--slot-size);
  }
  .piece {
    position: absolute;
    inset: 0;
    zoom: var(--slot-scale);
  }
  .piece :deep(.card-frame) {
    height: 100%;
  }
}
</style>
