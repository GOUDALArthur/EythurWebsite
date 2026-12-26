<script setup lang="ts">
import { ref } from 'vue';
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
function refresh() {
  void store.syncMarket();
}
const { busy, pending, error, send, forget } = useMarketMutation(
  path,
  (url) => {
    action.value = '';
    if (url.endsWith('/cancel')) store.purgeInaccessibleAd(id, { notifyIfOpen: false });
    refresh();
  },
  refresh,
);
async function edit() {
  if (!('wishes' in props.detail)) return;
  version.value = props.detail.version;
  rows.value = props.detail.wishes.map((w) => ({ ...w }));
  try {
    limit.value = (await inventory()).lot;
    action.value = 'wishes';
  } catch {
    error.value = 'Impossible de charger les limites.';
  }
}
function confirm() {
  const target = action.value;
  if (target === 'cancel') action.value = '';
  void send(path + '/' + target, () => {
    const detail = props.detail;
    if (
      detail.version !== version.value ||
      !(target === 'cancel' ? detail.canCancel : 'canEditWishes' in detail && detail.canEditWishes)
    )
      return null;
    return { version: version.value, ...(target === 'wishes' ? { wishes: rows.value } : {}) };
  });
}
</script>
<template>
  <div class="seller flex flex-wrap items-center gap-3 py-3">
    <p v-if="error" role="alert">{{ error }}</p>
    <template v-if="pending && !busy">
      <button @click="send()">Reprendre le même envoi</button
      ><button @click="forget">Abandonner la reprise</button>
    </template>
    <template v-else-if="!busy">
      <template v-if="action === 'wishes'">
        <MarketWishEditor v-model="rows" :limit="limit" class="w-full" />
        <button @click="action = ''">Retour</button>
        <button @click="confirm">Enregistrer les souhaits</button>
      </template>
      <template v-else>
        <button v-if="'canEditWishes' in detail && detail.canEditWishes" @click="edit">
          Modifier les souhaits
        </button>
        <button
          v-if="detail.canCancel"
          @click="
            version = detail.version;
            action = 'cancel';
          "
        >
          Annuler l’annonce
        </button>
      </template>
    </template>
    <ConfirmationDialog v-if="action === 'cancel'" @cancel="action = ''" @confirm="confirm">
      <template #title>Annuler cette annonce ?</template>
      Les cartes seront libérées. Un délai de remise en vente peut s’appliquer.
    </ConfirmationDialog>
  </div>
</template>
<style scoped>
.seller > button {
  padding: 0.75rem;
  border-radius: 0.75rem;
  background: #334155;
  color: white;
}
</style>
