<script setup lang="ts" generic="T extends Pick<UserCard, 'id' | 'techniquesLearnt' | 'instanceNumber' | 'isFavorite' | 'isMaxed' | 'isUpgraded' | 'isFoil' | 'isPrismatic' | 'isFullArt'>">
import { computed } from 'vue';
import type { UserCard } from '../types/userCard';
import UserCardRow from './UserCardRow.vue';

const props = defineProps<{ cards: T[], selectedId?: number, disabledIds?: Set<number>, donorIds?: Set<number>, targetId?: number, silent?: boolean, reasons?: Map<number,string>, readonly?: boolean }>();
const emit = defineEmits<{ select: [card: T | undefined] }>();

function toggleSelection(card: T) {
  if (props.readonly || props.disabledIds?.has(card.id)) return;
  emit('select', props.selectedId === card.id ? undefined : card);
}

const userInventoryList = computed(() => {
  const averageLevel = (card: T) => {
    const techniques = card.techniquesLearnt ?? [];
    return techniques.length
      ? techniques.reduce((sum, technique) => sum + technique.masteryLevel, 0) / techniques.length
      : 0;
  };

  const group = (id: number) => id === props.targetId ? 2 : !props.reasons && props.donorIds?.has(id) ? 1 : 0;
  return [...props.cards].sort((a, b) =>
    group(a.id) - group(b.id) ||
    Number(b.isFavorite) - Number(a.isFavorite) ||
    averageLevel(b) - averageLevel(a) ||
    a.instanceNumber - b.instanceNumber
  );
});
</script>

<template>
  <div class="flex flex-col min-w-0">
    <h3 class="font-bold text-white border-b border-gray-600 pb-2 text-center">
      Exemplaires possédés
    </h3>

    <div v-if="userInventoryList.length === 0" class="text-center py-10 text-gray-400">
      Aucun exemplaire possédé.
    </div>

    <div v-else class="overflow-auto min-h-0 max-h-[600px] custom-scrollbar pt-6">
      <table class="w-full text-left text-sm text-gray-300">
        <tbody>
        <UserCardRow
            v-for="item in userInventoryList"
            :key="item.id"
            :item="item" :reason="reasons?.get(item.id)"
            :selectable="!readonly"
            :donor="donorIds?.has(item.id)"
            :silent="silent"
            :selected="!readonly && selectedId === item.id"
            :disabled="disabledIds?.has(item.id)"
            @select="toggleSelection(item)" />
        </tbody>
      </table>
    </div>
  </div>
</template>
