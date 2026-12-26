<script setup lang="ts">
import { computed, ref } from 'vue';
import { useMarketStore } from '../stores/marketStore';
import { mergeWish } from '../utils/publication';
import { effects } from '../utils/fusion';
import type { MarketWish } from '../types/market';
import PlayerCardSelector from './PlayerCardSelector.vue';
import MarketCardThumb from './MarketCardThumb.vue';
import BadgeMax from './BadgeMax.vue';
import BadgeUpgrade from './BadgeUpgrade.vue';

const props = defineProps<{ limit: number }>();
const rows = defineModel<MarketWish[]>({ required: true });
const market = useMarketStore();
const models = computed(() => market.catalog?.models.map((m) => market.toRenderedCard(m.id)!) ?? []);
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
  <div class="space-y-4">
    <h3 class="font-bold">
      Souhaits facultatifs · {{ rows.reduce((n, w) => n + Number(w.quantity), 0) }}/{{ limit }}
    </h3>
    <div class="flex flex-wrap gap-3">
      <button v-for="(w, i) in rows" :key="i" class="relative w-24" @click="edit(w.modelId, i)">
        <MarketCardThumb v-bind="w" is-wish />
        <span class="absolute bottom-1 right-1 z-20 rounded bg-slate-950 px-2">×{{ w.quantity }}</span>
      </button>
    </div>
    <button class="rounded-xl bg-violet-700 px-4 py-3" @click="selector?.open()">Ajouter un souhait</button>
    <PlayerCardSelector ref="selector" external :cards="models" @select="edit(String($event.id))" />
    <dialog
      ref="dialog"
      aria-label="Critères du souhait"
      class="m-auto rounded-2xl bg-slate-900 p-5 text-white backdrop:bg-black/70 w-96"
    >
      <div v-if="current" class="flex flex-col items-center gap-4">
        <div class="w-32"><MarketCardThumb v-bind="current" is-wish /></div>
        <div class="flex flex-wrap justify-center gap-2">
          <template v-for="(label, key) in effects" :key="key">
            <button
              v-if="key !== 'isFullArt' || market.modelsById.get(current.modelId)?.canBeFullArt"
              :aria-pressed="current[key]"
              @click="current[key] = !current[key]"
            >
              {{ label }}
            </button>
          </template>
          <button :aria-pressed="current.isUpgraded" @click="badge('isUpgraded')">
            <span class="icon"><BadgeUpgrade /></span> UP
          </button>
          <button :aria-pressed="current.isMaxed" @click="badge('isMaxed')">
            <span class="icon"><BadgeMax /></span> MAX
          </button>
        </div>
        <div class="flex gap-4 items-center">
          <button
            :disabled="current.quantity === '1'"
            @click="current.quantity = String(+current.quantity - 1)"
          >
            −
          </button>
          {{ current.quantity }}
          <button @click="current.quantity = String(+current.quantity + 1)">+</button>
        </div>
        <p v-if="error" role="alert">Maximum de {{ limit }} cartes souhaitées.</p>
        <div class="flex flex-wrap gap-2">
          <button @click="dialog?.close()">Retour</button>
          <button
            v-if="index >= 0"
            @click="
              rows = rows.filter((_, i) => i !== index);
              dialog?.close();
            "
          >
            Supprimer
          </button>
          <button class="!bg-violet-700" @click="save">Valider</button>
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
