<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { AuctionDetailResponse, TradeDetailResponse, MarketWish } from '../types/market';
import { useMarketStore } from '../stores/marketStore';
import { inventory } from '../services/marketService';
import { formatExactAmount } from '../utils/market';
import { classifyMutationPath, useMarketMutation } from '../utils/marketMutation';
import ConfirmationDialog from './ConfirmationDialog.vue';
import MarketWishEditor from './MarketWishEditor.vue';

const props = withDefaults(
  defineProps<{
    detail: AuctionDetailResponse | TradeDetailResponse;
    countdownExpired?: boolean;
  }>(),
  { countdownExpired: false },
);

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

const SELLER_AD_ACTIONS = new Set([
  'auction_accept',
  'auction_reject',
  'auction_cancel',
  'trade_cancel',
  'trade_wishes',
]);

const { busy, pending, error, storageUnavailable, send, forget } = useMarketMutation(
  path,
  (_url, descriptor) => {
    action.value = '';
    statusNotice.value = '';
    if (descriptor.closesAdForActor) {
      store.purgeInaccessibleAd(id, { notifyIfOpen: false });
    }
    refresh();
  },
  refresh,
  {
    onLateSuccess: (intent) => {
      const desc = classifyMutationPath(path, intent.path);
      if (!desc || !SELLER_AD_ACTIONS.has(desc.action)) return;
      action.value = '';
      if (desc.action === 'auction_cancel' || desc.action === 'trade_cancel') {
        statusNotice.value = 'Annulation confirmée par le serveur.';
      } else if (desc.action === 'auction_accept') {
        statusNotice.value = 'Vente acceptée et réglée par le serveur.';
      } else if (desc.action === 'auction_reject') {
        statusNotice.value = 'Vente refusée par le serveur.';
      } else if (desc.action === 'trade_wishes') {
        statusNotice.value = 'Souhaits mis à jour par le serveur.';
      }
    },
  },
);

const pendingDescriptor = computed(() =>
  pending.value ? classifyMutationPath(path, pending.value.path) : null,
);
const isSellerOwnPending = computed(
  () => Boolean(pendingDescriptor.value && SELLER_AD_ACTIONS.has(pendingDescriptor.value.action)),
);

const canDecideAuction = computed(() => !trade && 'canDecide' in props.detail && props.detail.canDecide);
const bestAuctionPrice = computed(() =>
  !trade && 'currentPrice' in props.detail ? props.detail.currentPrice : null,
);

const pendingActionLabel = computed(() => {
  const desc = pendingDescriptor.value;
  if (!desc) return '';
  if (desc.action === 'auction_accept') {
    return bestAuctionPrice.value
      ? `Acceptation de la vente (${formatExactAmount(bestAuctionPrice.value)} golds)`
      : 'Acceptation de la vente';
  }
  if (desc.action === 'auction_reject') return 'Refus de la vente';
  if (desc.action === 'auction_cancel' || desc.action === 'trade_cancel') {
    return 'Annulation de l’annonce';
  }
  if (desc.action === 'trade_wishes') return 'Modification des souhaits';
  return '';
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
    'canDecide' in props.detail ? props.detail.canDecide : false,
    props.detail.version,
  ],
  ([canCancel, canEditWishes, _canDecide, currentVersion]) => {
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

function decideAuction(decision: 'accept' | 'reject') {
  if (!canDecideAuction.value || busy.value || pending.value || props.countdownExpired) return;
  const frozenVersion = props.detail.version;
  statusNotice.value = '';
  void send(`${path}/${decision}`, () => {
    const detail = props.detail;
    if (
      'wishes' in detail ||
      !detail.canDecide ||
      detail.version !== frozenVersion ||
      props.countdownExpired
    ) {
      return null;
    }
    return { version: frozenVersion };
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
    <template v-if="pending && isSellerOwnPending && !busy">
      <div
        data-testid="seller-pending-replay"
        class="w-full space-y-2 rounded-xl border border-amber-400/50 bg-amber-950/30 p-3"
      >
        <p class="text-sm font-semibold text-amber-100">
          {{ pendingActionLabel }} · résultat inconnu. Vérifiez l’annonce ou reprenez le même envoi.
        </p>
        <p v-if="storageUnavailable" class="text-xs text-amber-300">
          Stockage de session indisponible : cette reprise ne survivra pas à un rechargement complet.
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
    <template v-else-if="!busy && !pending">
      <!-- Seller decision under reserve for auction -->
      <div
        v-if="canDecideAuction"
        data-testid="seller-decision-panel"
        class="w-full space-y-3 rounded-xl border border-yellow-400/40 bg-yellow-950/25 p-3.5"
      >
        <p class="text-sm text-yellow-100">
          Réserve non atteinte · meilleure offre à
          <strong class="font-mono text-yellow-300">{{ formatExactAmount(bestAuctionPrice ?? '0') }} golds</strong>.
        </p>
        <div class="flex flex-wrap gap-3">
          <button
            type="button"
            data-testid="seller-accept-btn"
            :disabled="busy || !!pending || countdownExpired"
            class="rounded-xl bg-emerald-600 px-4 py-2.5 text-sm font-bold text-white transition-colors hover:bg-emerald-500 disabled:cursor-not-allowed disabled:opacity-50"
            @click="decideAuction('accept')"
          >
            Accepter la vente
          </button>
          <button
            type="button"
            data-testid="seller-reject-btn"
            :disabled="busy || !!pending || countdownExpired"
            class="rounded-xl bg-rose-700 px-4 py-2.5 text-sm font-bold text-white transition-colors hover:bg-rose-600 disabled:cursor-not-allowed disabled:opacity-50"
            @click="decideAuction('reject')"
          >
            Refuser la vente
          </button>
        </div>
      </div>

      <template v-else-if="action === 'wishes'">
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
    <p v-else class="text-xs font-semibold text-gray-300">Traitement en cours…</p>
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
