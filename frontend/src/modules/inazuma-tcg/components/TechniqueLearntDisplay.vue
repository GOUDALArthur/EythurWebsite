<script setup lang="ts">
import { computed } from 'vue'
import type { TechniqueLearnt } from '../types/techniqueLearnt'
import { useTechniqueStore } from '../stores/techniqueStore'
import { useTechniqueMasteryStore } from '../stores/techniqueMasteryStore'
import '../styles/style.css'

const props = defineProps<{
  techniqueLearnt: TechniqueLearnt
}>()

const techniqueStore = useTechniqueStore()
const masteryStore = useTechniqueMasteryStore()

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
</script>

<template>
  <div class="technique-mastery-display">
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

    <div v-if="technique" class="custom-tooltip">
      {{ technique.name }}
    </div>
  </div>
</template>

<style scoped>
.technique-mastery-display {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  position: relative;
}

.level-text {
  font-family: sans-serif;
  font-weight: bold;
  font-size: 0.9rem;
}

.progress-bars {
  display: flex;
  gap: 3px;
}

.progress-rect {
  width: 5px;
  height: 14px;
  background-color: rgba(210, 210, 210, 0.3);
  border: 1px solid rgba(180, 180, 180, 0.5);
  border-radius: 1px;
}

.progress-rect.filled {
  @apply border-yellow-400 bg-yellow-400;
}

.custom-tooltip {
  position: absolute;
  bottom: 130%;
  left: 50%;
  transform: translateX(-50%);
  background-color: rgba(30, 30, 30, 0.9);
  color: #ffffff;
  padding: 6px 10px;
  border-radius: 6px;
  font-size: 0.8rem;
  white-space: nowrap;
  pointer-events: none;
  z-index: 100;
  opacity: 0;
  visibility: hidden;
  transition: opacity 0.2s ease, visibility 0.2s ease, bottom 0.2s ease;
}

.custom-tooltip::after {
  content: '';
  position: absolute;
  top: 100%;
  left: 50%;
  margin-left: -5px;
  border-width: 5px;
  border-style: solid;
  border-color: rgba(30, 30, 30, 0.9) transparent transparent transparent;
}

.technique-mastery-display:hover .custom-tooltip {
  opacity: 1;
  visibility: visible;
  bottom: 140%;
}
</style>
