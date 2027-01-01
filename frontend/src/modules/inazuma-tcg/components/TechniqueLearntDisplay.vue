<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import type { TechniqueLearnt } from '../types/techniqueLearnt'
import { useTechniqueStore } from '../stores/techniqueStore'
import { useTechniqueMasteryStore } from '../stores/techniqueMasteryStore'
import '../styles/style.css'

const props = withDefaults(defineProps<{
  techniqueLearnt: TechniqueLearnt
  wrap?: boolean
}>(), {
  wrap: false,
})

const techniqueStore = useTechniqueStore()
const masteryStore = useTechniqueMasteryStore()

const rootEl = ref<HTMLElement | null>(null)
const tooltipEl = ref<HTMLElement | null>(null)
const tooltipOpen = ref(false)
const tooltipBelow = ref(false)
const tooltipStyle = ref<{ left: string; top: string }>({ left: '0px', top: '0px' })
let lastPointerX: number | null = null

const technique = computed(() => {
  return techniqueStore.getTechnique(props.techniqueLearnt.id)
})

const mastery = computed(() => {
  if (!technique.value) return undefined
  return masteryStore.getTechniqueMastery(technique.value.masteryId)
})

const displayLevel = computed(() => {
  return props.techniqueLearnt.masteryLevel === 0
      ? '-'
      : props.techniqueLearnt.masteryLevel
})

const totalRectangles = computed(() => {
  if (!mastery.value) return 0
  if (props.techniqueLearnt.masteryLevel === 0 || props.techniqueLearnt.masteryLevel === 1) {
    return mastery.value.stepOne
  } else if (props.techniqueLearnt.masteryLevel === 2) {
    return mastery.value.stepTwo
  }
  return 0
})

const isFilled = (index: number) => {
  if (props.techniqueLearnt.masteryLevel === 0) {
    return false
  }
  return index <= props.techniqueLearnt.masteryProgress
}

function visibleAnchorRect(el: HTMLElement): { left: number; right: number; top: number; bottom: number } {
  const r = el.getBoundingClientRect()
  let left = r.left
  let right = r.right
  let top = r.top
  let bottom = r.bottom
  let cur = el.parentElement
  while (cur && cur !== document.documentElement) {
    const cs = getComputedStyle(cur)
    if (cs.overflowX !== 'visible' || cs.overflowY !== 'visible') {
      const cr = cur.getBoundingClientRect()
      if (cs.overflowX !== 'visible') {
        left = Math.max(left, cr.left)
        right = Math.min(right, cr.right)
      }
      if (cs.overflowY !== 'visible') {
        top = Math.max(top, cr.top)
        bottom = Math.min(bottom, cr.bottom)
      }
    }
    cur = cur.parentElement
  }
  if (right <= left) {
    left = r.left
    right = r.right
  }
  if (bottom <= top) {
    top = r.top
    bottom = r.bottom
  }
  return { left, right, top, bottom }
}

async function updateTooltipPosition() {
  await nextTick()
  if (!tooltipOpen.value || !rootEl.value || !tooltipEl.value) return
  const anchor = visibleAnchorRect(rootEl.value)
  const tip = tooltipEl.value.getBoundingClientRect()
  const vw = window.innerWidth
  const vh = window.innerHeight
  const margin = 8
  const gap = 8

  const centerX =
    lastPointerX !== null && lastPointerX >= anchor.left && lastPointerX <= anchor.right
      ? lastPointerX
      : (anchor.left + anchor.right) / 2
  const left = Math.max(margin, Math.min(vw - tip.width - margin, centerX - tip.width / 2))

  let top = anchor.top - tip.height - gap
  let below = false
  if (top < margin) {
    const belowTop = anchor.bottom + gap
    if (belowTop + tip.height <= vh - margin) {
      top = belowTop
      below = true
    } else {
      top = margin
    }
  }
  tooltipBelow.value = below
  tooltipStyle.value = {
    left: `${Math.round(left)}px`,
    top: `${Math.round(top)}px`,
  }
}

function showTooltip(e?: MouseEvent | PointerEvent) {
  if (!technique.value) return
  if (e && typeof e.clientX === 'number' && e.clientX > 0) {
    lastPointerX = e.clientX
  } else {
    lastPointerX = null
  }
  tooltipOpen.value = true
  void updateTooltipPosition()
}

function moveTooltip(e: MouseEvent | PointerEvent) {
  if (!tooltipOpen.value) return
  if (typeof e.clientX === 'number' && e.clientX > 0) {
    lastPointerX = e.clientX
    void updateTooltipPosition()
  }
}

function hideTooltip() {
  tooltipOpen.value = false
  lastPointerX = null
}

onBeforeUnmount(() => {
  tooltipOpen.value = false
})
</script>

<template>
  <div
    ref="rootEl"
    class="technique-mastery-display"
    :class="{ 'technique-mastery-display--wrap': wrap }"
    @pointerenter="showTooltip"
    @pointermove="moveTooltip"
    @pointerleave="hideTooltip"
    @focusin="showTooltip()"
    @focusout="hideTooltip"
  >
    <span class="level-text" :class="{
      'text-gray-400': techniqueLearnt.masteryLevel === 0,
      'level-one-tech': techniqueLearnt.masteryLevel === 1,
      'level-two-tech': techniqueLearnt.masteryLevel === 2,
      'level-three-tech': techniqueLearnt.masteryLevel === 3
    }">{{ displayLevel }}</span>

    <div class="progress-bars" v-if="totalRectangles > 0">
      <div
          v-for="i in totalRectangles"
          :key="i"
          class="progress-rect"
          :class="{ 'filled': isFilled(i) }"
      ></div>
    </div>

    <Teleport to="body">
      <div
        v-if="technique && tooltipOpen"
        ref="tooltipEl"
        role="tooltip"
        data-technique-tooltip="true"
        class="custom-tooltip custom-tooltip--visible"
        :class="{ 'custom-tooltip--below': tooltipBelow }"
        :style="tooltipStyle"
      >
        {{ technique.name }}
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.technique-mastery-display {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  position: relative;
}

.technique-mastery-display--wrap {
  align-items: flex-start;
  max-width: 100%;
  min-width: 0;
}

.level-text {
  font-family: sans-serif;
  font-weight: bold;
  font-size: 0.9rem;
}

.technique-mastery-display--wrap .level-text {
  line-height: 14px;
  flex-shrink: 0;
}

.progress-bars {
  display: flex;
  gap: 3px;
}

.technique-mastery-display--wrap .progress-bars {
  flex-wrap: wrap;
  align-items: center;
  min-width: 0;
  max-width: 100%;
}

.progress-rect {
  width: 5px;
  height: 14px;
  flex: 0 0 auto;
  background-color: rgba(210, 210, 210, 0.3);
  border: 1px solid rgba(180, 180, 180, 0.5);
  border-radius: 1px;
}

.progress-rect.filled {
  @apply border-yellow-400 bg-yellow-400;
}
</style>

<style>
.custom-tooltip[data-technique-tooltip='true'] {
  position: fixed;
  background-color: rgba(30, 30, 30, 0.92);
  color: #ffffff;
  padding: 6px 10px;
  border-radius: 6px;
  font-size: 0.8rem;
  line-height: 1.25;
  max-width: calc(100vw - 16px);
  white-space: normal;
  overflow-wrap: anywhere;
  pointer-events: none;
  z-index: 400;
  opacity: 1;
  visibility: visible;
  box-shadow: 0 4px 14px rgba(0, 0, 0, 0.45);
}

.custom-tooltip[data-technique-tooltip='true']::after {
  content: '';
  position: absolute;
  top: 100%;
  left: 50%;
  margin-left: -5px;
  border-width: 5px;
  border-style: solid;
  border-color: rgba(30, 30, 30, 0.92) transparent transparent transparent;
}

.custom-tooltip[data-technique-tooltip='true'].custom-tooltip--below::after {
  top: auto;
  bottom: 100%;
  border-color: transparent transparent rgba(30, 30, 30, 0.92) transparent;
}
</style>
