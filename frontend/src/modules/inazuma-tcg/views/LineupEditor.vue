<script setup lang="ts">
import { exactId } from '../utils/exactInteger';
import { computed, ref, shallowRef, onMounted, onUnmounted, nextTick, watch } from 'vue';
import { useRoute, useRouter, onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router';
import * as api from '../services/lineupService';
import type { PitchCoordinates as Cell } from '../types/pitchCoordinates';
import type { RenderedCard as PlayerCard } from '../utils/fusion';
import { usePlayerStore } from '../stores/playerStore';
import { useMarketSignalStore } from '../stores/marketSignalStore';
import { neighbors, place, signature, type Board } from '../utils/placement';
import PlayerCardSelector from '../components/PlayerCardSelector.vue';
import UserCardList from '../components/UserCardList.vue';
import UserCardRow from '../components/UserCardRow.vue';
import PlayerCardBasic from '../components/PlayerCardBasic.vue';
import PlayerCardFullArt from '../components/PlayerCardFullArt.vue';
import '../styles/style.css';

const players = usePlayerStore();
const marketStore = useMarketSignalStore();
function label(c: api.Instance) {
  const player = players.getPlayer(c.card.playerId);
  return c.card.title || player?.nickname || player?.player.name;
}
const route = useRoute(),
  router = useRouter();
const data = shallowRef<api.Collection>(),
  saved = shallowRef<api.Editor>();
const board = shallowRef<Board>(new Map()),
  title = ref(''),
  base = ref(''),
  error = ref(''),
  busy = ref(false);
const near = computed(() => neighbors(data.value?.cells ?? []));
const dirty = computed(() => !!saved.value && signature(title.value, board.value) !== base.value);
const represented = computed(() => {
  const players = new Set([...board.value.values()].map((c) => c.eligibility.player));
  return new Set(
    [...(data.value?.groups.values() ?? [])]
      .filter((g) => players.has(g[0].eligibility.player))
      .map((g) => g[0].modelId),
  );
});
function adopt(result: api.Editor) {
  const next: Board = new Map();
  for (const s of result.draft.slots) {
    const copy = data.value!.copies.get(s.cardId);
    if (!copy) throw Error('Inventaire modifié. Recharge la composition.');
    next.set(s.coordinatesId, copy);
  }
  saved.value = result;
  board.value = next;
  title.value = result.draft.title;
  base.value = signature(title.value, next);
}
async function load(id: string) {
  busy.value = true;
  error.value = '';
  try {
    const [collection, result] = await Promise.all([api.inventory(), api.open(id)]);
    data.value = collection;
    adopt(result);
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
async function save() {
  if (busy.value || !dirty.value) return;
  const name = title.value.trim();
  if ([...name].length < 3 || [...name].length > 25) {
    error.value = 'Le nom doit contenir entre 3 et 25 caractères.';
    return;
  }
  busy.value = true;
  error.value = '';
  try {
    const submittedCount = board.value.size;
    const first = !saved.value?.team;
    const result = await api.save(
      { title: name, slots: [...board.value].map(([coordinatesId, c]) => ({ coordinatesId, cardId: c.id })) },
      saved.value?.team?.id,
    );
    adopt(result);
    if (first) await router.replace({ name: 'InazumaLineupEditor', params: { id: result.team!.id } });
    if (result.draft.slots.length < submittedCount) {
      data.value = await api.inventory();
      adopt(result);
    }
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}

function leave() {
  return !dirty.value || (!busy.value && confirm('Abandonner les modifications ?'));
}
onBeforeRouteLeave(leave);
onBeforeRouteUpdate((to) => {
  if (String(to.params.id) === String(saved.value?.team?.id)) return;
  if (!leave()) return false;
  saved.value = undefined;
  void load(String(to.params.id));
});
function unload(e: BeforeUnloadEvent) {
  if (dirty.value) {
    e.preventDefault();
    e.returnValue = true;
  }
}
const picker = ref<InstanceType<typeof PlayerCardSelector>>(),
  popup = ref<HTMLDialogElement>();
const target = shallowRef<Cell>(),
  choices = shallowRef<api.Instance[]>();
const hover = shallowRef<api.Instance>(),
  anchor = ref({ left: '0px', top: '0px' });
const drag = shallowRef<{ model: PlayerCard; source?: Cell }>();
const point = ref({ x: 0, y: 0 }),
  over = ref<number | string>();
const copies = (model: PlayerCard) => data.value!.groups.get(model.id)!;
const can = (cell: Cell, c: api.Instance) => !!place(board.value, near.value, cell, c);
const selecting = ref(false);
const options = computed(() =>
  selecting.value && target.value
    ? data.value!.models.filter((m) => copies(m).some((c) => can(target.value!, c)))
    : [],
);
const disabled = computed(
  () => new Set(choices.value?.filter((c) => !can(target.value!, c)).map((c) => c.id)),
);
const allowed = computed(() => {
  const d = drag.value;
  return new Set(
    data.value?.cells
      .filter((cell) => {
        if (!cell.isEditable) return false;
        if (d?.source) return cell !== d.source && can(cell, board.value.get(d.source.id)!);
        if (d) return copies(d.model).some((c) => can(cell, c));
        return board.value.has(cell.id) || !near.value.get(cell.id)?.some((id) => board.value.has(id));
      })
      .map((c) => c.id),
  );
});
const previewElement = ref<HTMLDivElement>();
function locate(cell: Cell, height = innerHeight * 0.68) {
  const r = document.querySelector('[data-cell="' + cell.id + '"]')!.getBoundingClientRect();
  anchor.value = {
    left: Math.max(8, Math.min(innerWidth - 500, r.right + 10)) + 'px',
    top: Math.max(8, Math.min(innerHeight - height - 8, r.top)) + 'px',
  };
}
let previewCloseTimer: number | undefined;
function keepPreview() {
  window.clearTimeout(previewCloseTimer);
}
function closePreview() {
  keepPreview();
  previewCloseTimer = window.setTimeout(() => { hover.value = undefined; }, 300);
}
async function preview(cell: Cell) {
  if (drag.value || !board.value.has(cell.id)) return;
  keepPreview();
  locate(cell);
  hover.value = board.value.get(cell.id);
  await nextTick();
  if (hover.value === board.value.get(cell.id) && previewElement.value) {
    locate(cell, previewElement.value.getBoundingClientRect().height);
  }
}
function select(copy?: api.Instance) {
  if (!copy) return;
  const next = place(board.value, near.value, target.value!, copy);
  if (next) {
    board.value = next;
    popup.value?.close();
    error.value = '';
  } else error.value = 'Poste ou case incompatible.';
}
function resolve(model: PlayerCard) {
  const group = copies(model);
  if (group.length === 1) {
    popup.value?.close();
    return select(group[0]);
  }
  choices.value = group;
  nextTick(() => {
    if (!popup.value?.open) popup.value?.showModal();
  });
}
function choose() {
  popup.value?.close();
  selecting.value = true;
  picker.value?.open();
}
function clickCell(cell: Cell) {
  if (!allowed.value.has(cell.id) || busy.value) return;
  hover.value = undefined;
  target.value = cell;
  locate(cell);
  choices.value = undefined;
  if (board.value.has(cell.id)) popup.value?.showModal();
  else choose();
}
function remove(cell: Cell) {
  if (busy.value || !board.value.has(cell.id)) return;
  hover.value = undefined;
  const next = new Map(board.value);
  next.delete(cell.id);
  board.value = next;
}
let emptyPress: Cell | undefined;
function pressCell(e: PointerEvent, cell: Cell) {
  const c = board.value.get(cell.id);
  if (c) press(e, c.card, cell);
  else emptyPress = cell;
}
let timer = 0;
let pending: { model: PlayerCard; source?: Cell; x: number; y: number } | undefined;
function start() {
  if (!pending) return;
  hover.value = undefined;
  drag.value = pending;
}
function press(e: PointerEvent, model: PlayerCard, source?: Cell) {
  if (busy.value || e.button !== 0) return;
  emptyPress = undefined;
  e.preventDefault();
  pending = { model, source, x: e.clientX, y: e.clientY };
  point.value = { x: e.clientX, y: e.clientY };
  timer = window.setTimeout(start, 230);
}
function hit(e: PointerEvent) {
  return document.elementFromPoint(e.clientX, e.clientY);
}
function move(e: PointerEvent) {
  if (!pending) return;
  if (!drag.value && Math.hypot(e.clientX - pending.x, e.clientY - pending.y) > 5) start();
  if (!drag.value) return;
  point.value = { x: e.clientX, y: e.clientY };
  over.value = exactId(hit(e)?.closest<HTMLElement>('[data-cell]')?.dataset.cell);
}
function cancel() {
  emptyPress = undefined;
  clearTimeout(timer);
  pending = undefined;
  drag.value = undefined;
  over.value = undefined;
}
function release(e: PointerEvent) {
  if (e.button !== 0) return;
  if (emptyPress) {
    const cell = emptyPress;
    emptyPress = undefined;
    if (exactId(hit(e)?.closest<HTMLElement>('[data-cell]')?.dataset.cell) === cell.id) clickCell(cell);
    return;
  }
  if (!pending) return;
  const { source, model } = pending;
  const dest = data.value!.cells.find(
    (c) => c.id === exactId(hit(e)?.closest<HTMLElement>('[data-cell]')?.dataset.cell),
  );
  const moving = !!drag.value;
  const valid = dest && allowed.value.has(dest.id);
  cancel();
  if (!moving) {
    if (source && dest === source) clickCell(source);
    return;
  }
  if (source && hit(e)?.closest('[data-collection]')) return remove(source);
  if (!dest || !valid || dest === source) return;
  if (source) board.value = place(board.value, near.value, dest, board.value.get(source.id)!, true)!;
  else {
    target.value = dest;
    locate(dest);
    resolve(model);
  }
}
function escape(e: KeyboardEvent) {
  if (e.key === 'Escape') cancel();
}
watch(dirty, (changed) => {
  if (changed) window.addEventListener('beforeunload', unload);
  else window.removeEventListener('beforeunload', unload);
});
onMounted(() => {
  load(String(route.params.id));

  window.addEventListener('pointermove', move);
  window.addEventListener('pointerup', release);
  window.addEventListener('pointercancel', cancel);
  window.addEventListener('blur', cancel);
  window.addEventListener('keydown', escape);
});

// React to external inventory/lineup changes WITHOUT ever discarding unsaved edits.
let refreshPending = false;
let inventoryGeneration = 0;
watch(
  () => [marketStore.lineupsVersion, marketStore.inventoryVersion, busy.value] as const,
  async ([lv, iv, loading], [plv, piv]) => {
    if (lv !== plv || iv !== piv) refreshPending = true;
    if (!refreshPending || loading || !saved.value) return;
    refreshPending = false;
    const generation = ++inventoryGeneration;
    const draft = saved.value;
    if (!dirty.value) {
      await load(String(saved.value.team?.id ?? route.params.id));
      return;
    }
    try {
      const fresh = await api.inventory();
      if (generation !== inventoryGeneration || draft !== saved.value || busy.value) return;
      data.value = fresh;
      const missingPlaced = [...board.value.values()].some((c) => !fresh.copies.has(c.id));
      if (missingPlaced) {
        error.value =
          'Votre inventaire a évolué : un exemplaire placé n’est plus disponible. Vos modifications en cours restent conservées.';
      }
    } catch {
      // Keep user edits intact on transient network failure
    }
  },
);
onUnmounted(() => {
  keepPreview();
  cancel();
  window.removeEventListener('beforeunload', unload);
  window.removeEventListener('pointermove', move);
  window.removeEventListener('pointerup', release);
  window.removeEventListener('pointercancel', cancel);
  window.removeEventListener('blur', cancel);
  window.removeEventListener('keydown', escape);
});
const component = (card: PlayerCard) => (card.isFullArt ? PlayerCardFullArt : PlayerCardBasic);
function position(c: Cell) {
  return c.type.label === 'Substitute'
    ? { gridColumn: 1, gridRow: 2 + c.x }
    : { gridColumn: 3 + c.y, gridRow: 9 - c.x };
}
</script>
<template>
  <section class="editor" :class="{ moving: drag }">
    <header>
      <div><small>TEAMBUILDER</small><strong>Composition</strong></div>
      <input
        v-if="saved"
        v-model="title"
        aria-label="Nom de la composition"
        :disabled="busy"
        @input="error = ''"
      />
      <div class="actions">
        <div v-if="saved?.reasons.length" tabindex="0" class="warning">
          ⚠ Composition invalide
          <ul>
            <li v-for="reason in saved.reasons" :key="reason">{{ reason }}</li>
          </ul>
        </div>
        <button class="gold" :disabled="!dirty || busy" @click="save()">Sauvegarder</button>
        <button :disabled="busy" @click="router.push({ name: 'InazumaTeamBuilder' })">
          {{ dirty ? 'Annuler' : 'Quitter' }}
        </button>
      </div>
    </header>
    <div role="status" class="message">{{ error || (busy ? 'Chargement…' : '') }}</div>
    <main v-if="data && saved" :inert="busy">
      <div class="pitch" v-memo="[data, board, allowed, over, drag]">
        <small class="bench">BANC</small>
        <button
          v-for="cell in data.cells"
          :key="cell.id"
          :data-cell="cell.id"
          :aria-label="cell.zone.label + ' ' + cell.x + ' ' + cell.y"
          :style="position(cell)"
          :class="[
            'slot',
            cell.type.label,
            cell.zone.label,
            {
              blocked: !allowed.has(cell.id),
              corner: !cell.isEditable,
              focus: over === cell.id,
              source: drag?.source === cell,
            },
          ]"
          @pointerenter="preview(cell)"
          @pointerleave="closePreview"
          @contextmenu.prevent="remove(cell)"
          @pointerdown.left="pressCell($event, cell)"
          @click="!$event.detail && clickCell(cell)"
        >
          <component
            v-if="board.has(cell.id)"
            :is="component(board.get(cell.id)!.card)"
            :card="board.get(cell.id)!.card"
            disable-hover
            class="mini"
          />
          <span v-if="board.has(cell.id)" class="caption">{{ label(board.get(cell.id)!) }}</span>
          <span v-else-if="cell.isEditable">{{
            allowed.has(cell.id) ? (cell.type.label === 'Goalkeeper' ? 'GAR ＋' : '＋') : '×'
          }}</span>
        </button>
      </div>
      <aside data-collection>
        <h2>
          {{ drag?.source ? 'Déposer ici pour retirer' : 'Vestiaire' }}
          <small>{{ data.models.length }}</small>
        </h2>
        <div class="gallery custom-scrollbar" v-memo="[data, represented]">
          <div v-for="model in data.models" :key="model.id" class="model" @pointerdown="press($event, model)">
            <component :is="component(model)" :card="model" disable-hover class="w-full" />
            <span v-if="represented.has(model.id)">Déjà présent</span>
          </div>
        </div>
        <p>Glisse une carte sur le terrain ou clique sur une case. Clic droit pour retirer.</p>
      </aside>
      <PlayerCardSelector
        external
        ref="picker"
        @closed="selecting = false"
        :cards="options"
        :represented="represented"
        @select="resolve"
      />
      <dialog ref="popup" :style="anchor" @click.self="popup?.close()">
        <div v-if="choices">
          <button class="float-right" @click="popup?.close()">✕</button>
          <UserCardList :cards="choices" :disabled-ids="disabled" @select="select" />
        </div>
        <div v-else-if="target && board.has(target.id)" class="flex flex-col gap-2">
          <button @click="choose">Changer de modèle</button>
          <button @click="resolve(board.get(target.id)!.card)">Changer d’exemplaire</button>
          <button @click="popup?.close()">Fermer</button>
        </div>
      </dialog>
      <div v-if="hover && !drag" ref="previewElement" class="preview" :style="anchor" @pointerenter="keepPreview" @pointerleave="closePreview">
        <component :is="component(hover.card)" :card="hover.card" detailed disable-hover class="mx-auto w-44" />
        <table class="w-full text-left text-sm text-gray-300 mt-3">
          <tbody><UserCardRow :item="hover" /></tbody>
        </table>
      </div>
      <div v-if="drag" class="ghost" :style="{ left: point.x + 'px', top: point.y + 'px' }">
        <component :is="component(drag.model)" :card="drag.model" disable-hover class="w-full" />
      </div>
    </main>
  </section>
</template>
<style scoped src="../styles/lineup.css"></style>
