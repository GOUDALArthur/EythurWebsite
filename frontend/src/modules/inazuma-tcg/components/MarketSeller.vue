<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { AuctionDetailResponse, TradeDetailResponse, MarketWish } from '../types/market';
import { useMarketStore } from '../stores/marketStore';
import { inventory } from '../services/marketService';
import { useMarketMutation } from '../utils/marketMutation';
import ConfirmationDialog from './ConfirmationDialog.vue';
import MarketWishEditor from './MarketWishEditor.vue';

const props = defineProps<{ detail: AuctionDetailResponse | TradeDetailResponse }>();
const store = useMarketStore();
const trade = 'wishes' in props.detail;
const id = props.detail.id;
const path = (trade ? 'trades/' : 'auctions/') + id;
const action = ref('');
const version = ref('');
const limit = ref(0);
const rows = ref<MarketWish[]>([]);
const statusNotice = ref('');

function refresh() {
  void store.syncMarket();
}

const { busy, pending, error, send, forget } = useMarketMutation(
  path,
  (url) => {
    action.value = '';
    statusNotice.value = '';
    if (url.endsWith('/cancel')) store.purgeInaccessibleAd(id, { notifyIfOpen: false });
    refresh();
  },
  refresh,
  {
    onLateSuccess: (intent) => {
      action.value = '';
      if (intent.path.endsWith('/cancel')) {
        statusNotice.value = 'Annulation confirmée par le serveur.';
      } else {
        statusNotice.value = 'Souhaits mis à jour par le serveur.';
      }
    },
  },
);

const pendingActionLabel = computed(() => {
  if (!pending.value) return '';
  return pending.value.path.endsWith('/cancel')
    ? 'Annulation de l’annonce'
    : 'Modification des souhaits';
});

const cancelCooldownMessage = computed(() => {
  const hours = props.detail.resaleCooldownHours;
  if (typeof hours === 'number' && Number.isFinite(hours) && hours > 0) {
    return `Les cartes seront libérées. Un délai de remise en vente de ${hours} h s’appliquera aux exemplaires de l’annonce.`;
  }
  return 'Les cartes seront libérées. Le délai de remise en vente configuré s’appliquera aux exemplaires de l’annonce.';
});

watch(
  () => [
    props.detail.canCancel,
    'canEditWishes' in props.detail ? props.detail.canEditWishes : false,
    props.detail.version,
  ],
  ([canCancel, canEditWishes, currentVersion]) => {
    if (action.value === 'cancel') {
      if (!canCancel) {
        action.value = '';
        statusNotice.value = 'Cette annonce ne peut plus être annulée.';
      } else if (version.value && currentVersion !== version.value) {
        action.value = '';
        statusNotice.value = 'L’annonce a évolué. Vérifiez son nouvel état avant de confirmer.';
      }
    } else if (action.value === 'wishes' && !canEditWishes) {
      action.value = '';
      statusNotice.value = 'La modification des souhaits n’est plus autorisée.';
    }
  },
);

async function edit() {
  if (!('wishes' in props.detail) || !props.detail.canEditWishes) return;
  statusNotice.value = '';
  version.value = props.detail.version;
  rows.value = props.detail.wishes.map((w) => ({ ...w }));
  try {
    limit.value = (await inventory()).lot;
    if ('canEditWishes' in props.detail && props.detail.canEditWishes) {
      action.value = 'wishes';
    }
  } catch {
    error.value = 'Impossible de charger les limites.';
  }
}

function confirm() {
  const target = action.value;
  if (target === 'cancel') action.value = '';
  statusNotice.value = '';
  void send(path + '/' + target, () => {
    const detail = props.detail;
    if (
      detail.version !== version.value ||
      !(target === 'cancel' ? detail.canCancel : 'canEditWishes' in detail && detail.canEditWishes)
    ) {
      return null;
    }
    return { version: version.value, ...(target === 'wishes' ? { wishes: rows.value } : {}) };
  });
}
</script>

<template>
  <div class="seller flex flex-wrap items-center gap-3 py-3">
    <p
      v-if="error || statusNotice"
      role="alert"
      data-testid="seller-alert"
      class="w-full rounded-xl border border-amber-400/40 bg-amber-950/40 px-3 py-2 text-sm text-amber-200"
    >
      {{ error || statusNotice }}
    </p>
    <template v-if="pending && !busy">
      <div
        data-testid="seller-pending-replay"
        class="w-full space-y-2 rounded-xl border border-amber-400/50 bg-amber-950/30 p-3"
      >
        <p class="text-sm font-semibold text-amber-100">
          {{ pendingActionLabel }} · résultat inconnu. Vérifiez l’annonce ou reprenez le même envoi.
        </p>
        <div class="flex flex-wrap gap-2">
          <button
            type="button"
            class="rounded-xl bg-slate-700 px-3 py-2 text-sm font-bold text-white"
            :aria-label="`Reprendre le même envoi (${pendingActionLabel})`"
            @click="send()"
          >
            Reprendre le même envoi
          </button>
          <button
            type="button"
            class="rounded-xl bg-slate-700 px-3 py-2 text-sm font-bold text-white"
            @click="forget"
          >
            Abandonner la reprise
          </button>
        </div>
      </div>
    </template>
    <template v-else-if="!busy">
      <template v-if="action === 'wishes'">
        <MarketWishEditor v-model="rows" :limit="limit" class="w-full" />
        <button type="button" @click="action = ''">Retour</button>
        <button type="button" @click="confirm">Enregistrer les souhaits</button>
      </template>
      <template v-else>
        <button v-if="'canEditWishes' in detail && detail.canEditWishes" type="button" @click="edit">
          Modifier les souhaits
        </button>
        <button
          v-if="detail.canCancel"
          type="button"
          @click="
            statusNotice = '';
            version = detail.version;
            action = 'cancel';
          "
        >
          Annuler l’annonce
        </button>
      </template>
    </template>
    <ConfirmationDialog v-if="action === 'cancel'" :disabled="busy || !detail.canCancel" @cancel="action = ''" @confirm="confirm">
      <template #title>Annuler cette annonce ?</template>
      <p class="text-sm text-gray-200">{{ cancelCooldownMessage }}</p>
    </ConfirmationDialog>
  </div>
</template>

<style scoped>
.seller > button {
  padding: 0.75rem 1rem;
  border-radius: 0.75rem;
  background: #334155;
  color: white;
  font-weight: 600;
}
</style>
