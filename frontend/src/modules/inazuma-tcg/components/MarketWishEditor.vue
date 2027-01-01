<script setup lang="ts">
import { computed, ref } from 'vue';
import { useMarketStore } from '../stores/marketStore';
import { formatExactAmount } from '../utils/market';
import { mergeWish } from '../utils/publication';
import { effects } from '../utils/fusion';
import type { MarketWish } from '../types/market';
import PlayerCardSelector from './PlayerCardSelector.vue';
import MarketCardThumb from './MarketCardThumb.vue';
import BadgeMax from './BadgeMax.vue';
import BadgeUpgrade from './BadgeUpgrade.vue';

const props = withDefaults(
  defineProps<{
    limit: number;
    hideHeader?: boolean;
  }>(),
  { hideHeader: false },
);
const rows = defineModel<MarketWish[]>({ required: true });
const market = useMarketStore();
const models = computed(() => market.availableModels.map((m) => market.toRenderedCard(m.id)!));
const selector = ref<InstanceType<typeof PlayerCardSelector>>();
const dialog = ref<HTMLDialogElement>();
const current = ref<MarketWish>();
const error = ref(false);
let index = -1;
function edit(modelId: string, i = -1) {
  index = i;
  current.value =
    i < 0
      ? {
          modelId,
          quantity: '1',
          isFoil: false,
          isFullArt: false,
          isPrismatic: false,
          isMaxed: false,
          isUpgraded: false,
        }
      : { ...rows.value[i] };
  error.value = false;
  dialog.value?.showModal();
}
function badge(key: 'isUpgraded' | 'isMaxed') {
  const w = current.value!;
  if (w[key]) w.isMaxed = w.isUpgraded = false;
  else w[key] = true;
}
function save() {
  const next = mergeWish(rows.value, index, current.value!, props.limit);
  if (!next) {
    error.value = true;
    return;
  }
  rows.value = next;
  dialog.value?.close();
}
</script>
<template>
  <div class="space-y-3">
    <h3 v-if="!hideHeader" class="font-bold">
      Souhaits facultatifs · {{ rows.length }}/{{ limit }}
    </h3>
    <div v-if="rows.length > 0" class="custom-scrollbar flex max-h-60 flex-wrap items-start gap-3 overflow-y-auto pr-1">
      <button
        v-for="(w, i) in rows"
        :key="i"
        type="button"
        class="flex flex-col items-center gap-1.5 rounded-xl bg-slate-800/60 p-2 hover:ring-2 hover:ring-violet-400 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
        @click="edit(w.modelId, i)"
      >
        <MarketCardThumb v-bind="w" is-wish mini />
        <span class="max-w-full break-all rounded-full border border-black bg-white px-2.5 py-0.5 font-mono text-xs font-bold text-gray-900 tabular-nums shadow-sm">
          ×{{ formatExactAmount(w.quantity) }}
        </span>
      </button>
    </div>
    <p v-else class="text-xs text-gray-400">
      Aucun joueur souhaité pour le moment.
    </p>
    <div class="flex flex-wrap items-center gap-3">
      <button
        type="button"
        :disabled="rows.length >= limit"
        aria-label="Ajouter un souhait"
        class="rounded-xl bg-violet-700 px-4 py-2.5 text-sm font-bold text-white transition-colors hover:bg-violet-600 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400 disabled:cursor-not-allowed disabled:opacity-45"
        @click="selector?.open()"
      >
        Ajouter un souhait
      </button>
      <span class="text-xs text-gray-400">Carte joueur (variantes et finitions configurables)</span>
    </div>
    <PlayerCardSelector ref="selector" external :cards="models" @select="edit(String($event.id))" />
    <dialog
      ref="dialog"
      aria-label="Critères du souhait"
      class="m-auto rounded-2xl bg-slate-900 p-5 text-white backdrop:bg-black/70 w-96"
    >
      <div v-if="current" class="flex flex-col items-center gap-4">
        <div class="w-32"><MarketCardThumb v-bind="current" is-wish disable-hover /></div>
        <div class="flex flex-wrap justify-center gap-2">
          <template v-for="(label, key) in effects" :key="key">
            <button
              v-if="key !== 'isFullArt' || market.modelsById.get(current.modelId)?.canBeFullArt"
              type="button"
              :aria-pressed="current[key]"
              @click="current[key] = !current[key]"
            >
              {{ label }}
            </button>
          </template>
          <button type="button" :aria-pressed="current.isUpgraded" @click="badge('isUpgraded')">
            <span class="icon"><BadgeUpgrade /></span> UP
          </button>
          <button type="button" :aria-pressed="current.isMaxed" @click="badge('isMaxed')">
            <span class="icon"><BadgeMax /></span> MAX
          </button>
        </div>
        <div class="flex gap-4 items-center">
          <button
            type="button"
            :disabled="current.quantity === '1'"
            @click="current.quantity = String(BigInt(current.quantity) - 1n)"
          >
            −
          </button>
          <span data-testid="wish-quantity" class="min-w-6 break-all text-center font-mono text-base font-bold tabular-nums">{{ formatExactAmount(current.quantity) }}</span>
          <button type="button" @click="current.quantity = String(BigInt(current.quantity) + 1n)">+</button>
        </div>
        <p v-if="error" role="alert" class="text-sm text-amber-200">Maximum de {{ limit }} souhaits distincts.</p>
        <div class="flex flex-wrap gap-2">
          <button type="button" @click="dialog?.close()">Retour</button>
          <button
            v-if="index >= 0"
            type="button"
            @click="
              rows = rows.filter((_, i) => i !== index);
              dialog?.close();
            "
          >
            Supprimer
          </button>
          <button type="button" class="!bg-violet-700" @click="save">Valider</button>
        </div>
      </div>
    </dialog>
  </div>
</template>
<style scoped>
.icon {
  display: block;
  width: 32px;
  height: 32px;
  margin: auto;
}
.icon > * {
  transform: scale(0.32);
  transform-origin: top left;
}
dialog button {
  padding: 0.6rem;
  border-radius: 0.6rem;
  background: #334155;
}
dialog button[aria-pressed='true'] {
  background: #6d28d9;
  outline: 2px solid #c4b5fd;
}
</style>
