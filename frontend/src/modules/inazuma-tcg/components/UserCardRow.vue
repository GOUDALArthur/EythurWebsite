<script setup lang="ts">
import { computed } from 'vue';
import { useTechniqueStore } from '../stores/techniqueStore';
import { compareTechniques } from '../utils/techniqueOrder';
import type { UserCard } from '../types/userCard';
import BadgeMax from './BadgeMax.vue';
import BadgeUpgrade from './BadgeUpgrade.vue';
import TechniqueLearntDisplay from './TechniqueLearntDisplay.vue';

export type UserCardRowData = Pick<
  UserCard,
  'id' | 'techniquesLearnt' | 'instanceNumber' | 'isFavorite' | 'isMaxed' | 'isUpgraded' | 'isFoil' | 'isPrismatic' | 'isFullArt'
>;

const props = withDefaults(
  defineProps<{
    item: UserCardRowData;
    selected?: boolean;
    donor?: boolean;
    silent?: boolean;
    reason?: string; disabled?: boolean;
    selectable?: boolean;
  }>(),
  { selectable: false },
);
const techniques = useTechniqueStore();
const sortedTechniques = computed(() => [...props.item.techniquesLearnt].sort((a, b) => {
  const first = techniques.getTechnique(a.id);
  const second = techniques.getTechnique(b.id);
  if (!first || !second) return Number(!first) - Number(!second);
  return compareTechniques(first, second);
}));
const emit = defineEmits<{ select: [] }>();
function activate() {
  if (props.selectable && !props.disabled) emit('select');
}
</script>

<template>
  <tr
    :tabindex="selectable && !disabled ? 0 : undefined"
    :aria-disabled="disabled"
    :aria-selected="donor || selected"
    :title="reason || (disabled && !silent ? 'Poste incompatible' : undefined)"
    :class="{
      'opacity-40 cursor-not-allowed': disabled,
      'hover:bg-yellow-500/20 cursor-pointer': selectable && !disabled,
      'bg-yellow-500/25': selected,
      'bg-emerald-500/20': donor,
    }"
    @keydown.enter.prevent="!$event.repeat && activate()"
    @click="activate()"
    class="border-b border-gray-700 transition-colors"
    :data-instance-id="item.id"
  >
    <td class="pl-2 py-2 text-center">
      <svg
        :class="item.isFavorite ? 'text-yellow-400' : 'text-gray-600'"
        class="w-4 h-4"
        xmlns="http://www.w3.org/2000/svg"
        viewBox="0 0 24 24"
        fill="currentColor"
      >
        <path
          fill-rule="evenodd"
          d="M10.788 3.21c.448-1.077 1.976-1.077 2.424 0l2.082 5.007 5.404.433c1.164.093 1.636 1.545.749 2.305l-4.117 3.527 1.257 5.273c.271 1.136-.964 2.033-1.96 1.425L12 18.354 7.373 21.18c-.996.608-2.231-.29-1.96-1.425l1.257-5.273-4.117-3.527c-.887-.76-.415-2.212.749-2.305l5.404-.433 2.082-5.006z"
          clip-rule="evenodd"
        />
      </svg>
    </td>
    <td class="pr-3 py-2 font-medium text-left text-yellow-500">#{{ item.instanceNumber }} <span v-if="reason" :title="reason" :aria-label="reason">{{ reason }}</span>
      <div class="flex text-xs gap-1">
        <span v-if="item.isFoil" role="img" aria-label="Foil" title="Foil" class="text-cyan-300">✦</span>
        <span v-if="item.isPrismatic" role="img" aria-label="Prismatique" title="Prismatique" class="text-fuchsia-300">◈</span>
        <span v-if="item.isFullArt" role="img" aria-label="Full Art" title="Full Art" class="text-amber-300">▣</span>
      </div>
    </td>
    <td v-for="tech in sortedTechniques" :key="tech.id" class="py-2">
      <TechniqueLearntDisplay :techniqueLearnt="tech" />
    </td>
    <td>
      <div class="flex items-center justify-center h-[36px] w-[20px]">
        <BadgeMax v-if="item.isMaxed" class="shrink-0" style="transform: scale(0.4)" />
        <BadgeUpgrade v-else-if="item.isUpgraded" class="shrink-0" style="transform: scale(0.35)" />
      </div>
    </td>
  </tr>
</template>
