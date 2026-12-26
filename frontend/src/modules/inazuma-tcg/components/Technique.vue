<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useElementStore } from '../stores/elementStore';
import { useTechniqueTypeStore } from '../stores/techniqueTypeStore';
import type { Technique } from '../types/technique';

const NAME_MARQUEE_SPEED_PIXELS_PER_SECOND = 20;
const NAME_MARQUEE_START_PAUSE_MS = 500;
const NAME_MARQUEE_END_PAUSE_MS = 2000;
const NAME_MARQUEE_RESET_MS = 16;

const techniqueTypeStore = useTechniqueTypeStore();
const elementStore = useElementStore();

const props = withDefaults(defineProps<{
  technique: Technique,
  forcedLearnt?: boolean
}>(), {
  forcedLearnt: false
});

const type = techniqueTypeStore.getTechniqueType(props.technique.typeId);
const element = elementStore.getElement(props.technique.elementId);

const learnt = computed(() => props.forcedLearnt);

const nameViewport = ref<HTMLElement | null>(null);
const nameTrack = ref<HTMLElement | null>(null);
const isNameOverflowing = ref(false);
const prefersReducedMotion = ref(false);
const nameOverflowDistance = ref(0);
let nameResizeObserver: ResizeObserver | null = null;
let reducedMotionQuery: MediaQueryList | null = null;
let nameAnimation: Animation | null = null;

const stopNameAnimation = () => {
  nameAnimation?.cancel();
  nameAnimation = null;
};

const startNameAnimation = () => {
  stopNameAnimation();

  if (!nameTrack.value || !isNameOverflowing.value || prefersReducedMotion.value) return;

  const travelDuration = (nameOverflowDistance.value / NAME_MARQUEE_SPEED_PIXELS_PER_SECOND) * 1000;
  const totalDuration = NAME_MARQUEE_START_PAUSE_MS
      + travelDuration
      + NAME_MARQUEE_END_PAUSE_MS
      + NAME_MARQUEE_RESET_MS;
  const movementStart = NAME_MARQUEE_START_PAUSE_MS / totalDuration;
  const movementEnd = (NAME_MARQUEE_START_PAUSE_MS + travelDuration) / totalDuration;
  const resetStart = (NAME_MARQUEE_START_PAUSE_MS + travelDuration + NAME_MARQUEE_END_PAUSE_MS) / totalDuration;
  const endTransform = `translateX(-${nameOverflowDistance.value}px)`;

  nameAnimation = nameTrack.value.animate([
    { transform: 'translateX(0px)', offset: 0 },
    { transform: 'translateX(0px)', offset: movementStart },
    { transform: endTransform, offset: movementEnd },
    { transform: endTransform, offset: resetStart, easing: 'steps(1, end)' },
    { transform: 'translateX(0px)', offset: 1 }
  ], {
    duration: totalDuration,
    iterations: Infinity,
    easing: 'linear'
  });
};

const updateNameOverflow = () => {
  if (!nameViewport.value || !nameTrack.value) return;

  const overflowDistance = Math.max(0, nameTrack.value.scrollWidth - nameViewport.value.clientWidth);
  nameOverflowDistance.value = overflowDistance;
  isNameOverflowing.value = overflowDistance > 1;
  startNameAnimation();
};

watch(() => props.technique.name, updateNameOverflow, { flush: 'post' });

const updateReducedMotionPreference = (event: MediaQueryListEvent) => {
  prefersReducedMotion.value = event.matches;
  startNameAnimation();
};

onMounted(() => {
  reducedMotionQuery = window.matchMedia('(prefers-reduced-motion: reduce)');
  prefersReducedMotion.value = reducedMotionQuery.matches;
  reducedMotionQuery.addEventListener('change', updateReducedMotionPreference);

  updateNameOverflow();

  if (typeof ResizeObserver === 'undefined') return;

  nameResizeObserver = new ResizeObserver(updateNameOverflow);
  if (nameViewport.value) nameResizeObserver.observe(nameViewport.value);
  if (nameTrack.value) nameResizeObserver.observe(nameTrack.value);
});

onBeforeUnmount(() => {
  nameResizeObserver?.disconnect();
  reducedMotionQuery?.removeEventListener('change', updateReducedMotionPreference);
  stopNameAnimation();
});

defineEmits<{
  (e: 'click', technique: Technique): void
}>();
</script>

<template>
  <div class="technique-container cursor-pointer"
       :class="learnt ? 'is-learnt' : 'is-locked'"
       @click="$emit('click', technique)">

    <div class="flex min-w-0 flex-1 flex-row items-center gap-3">
      <img
          :src="type?.imageUrl"
          :alt="type?.label"
          class="technique-icon"
          :class="learnt ? '' : 'is-locked'" />
      <img
          :src="element?.imageUrl"
          :alt="element?.label"
          class="technique-icon"
          :class="learnt ? '' : 'is-locked'" />
      <span
          ref="nameViewport"
          class="technique-name"
          :class="learnt ? 'is-learnt' : 'is-locked'"
          :title="technique.name">
        <span
            ref="nameTrack"
            class="technique-name-track"
            :class="{ 'is-overflowing': isNameOverflowing && !prefersReducedMotion }">
          {{ technique.name }}
        </span>
      </span>
    </div>

    <span class="technique-power" :class="learnt ? 'is-learnt' : 'is-locked'">
      {{ technique.power }}
    </span>

  </div>
</template>

<style scoped>
/* --- Styles Communs (Structure) --- */
.technique-container {
  @apply flex min-w-0 flex-row items-center justify-between rounded-full gap-4 border-2 px-4 py-1 bg-gradient-to-b shadow-lg w-full transition-colors duration-300;
}

.technique-icon {
  @apply w-6 h-6 shrink-0 object-contain drop-shadow-md transition-all duration-300;
}

.technique-name {
  @apply min-w-0 flex-1 overflow-hidden text-left font-bold text-[20px] whitespace-nowrap transition-colors duration-300;
}

.technique-name-track {
  @apply inline-block whitespace-nowrap;
}

.technique-name-track.is-overflowing {
  will-change: transform;
}

.technique-power {
  @apply shrink-0 font-bold text-[20px] ml-4 transition-colors duration-300;
}


/* --- Styles Conditionnels --- */

/* Technique apprise */
.technique-container.is-learnt {
  @apply border-yellow-500/50 from-yellow-500/20 to-yellow-500/10;
}
.technique-name.is-learnt {
  @apply text-orange-400;
}
.technique-power.is-learnt {
  @apply text-orange-400;
}

/* Technique verrouillée */
.technique-container.is-locked {
  @apply border-gray-600/50 from-gray-600/20 to-gray-600/10;
}
.technique-icon.is-locked {
  @apply grayscale opacity-60;
}
.technique-name.is-locked {
  @apply text-gray-400;
}
.technique-power.is-locked {
  @apply text-gray-500;
}
</style>
