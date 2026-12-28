<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useMarketStore } from '../stores/marketStore';
import type { AuctionDetailResponse } from '../types/market';
import {
  canStepBidAmount,
  evaluateBidInput,
  parsePendingBidAmount,
  resolveBidAnonymity,
  stepBidAmount,
  writeAccountAnonymousPref,
} from '../utils/auction';
import { formatExactAmount, formatMarketBalance } from '../utils/market';
import { useMarketMutation } from '../utils/marketMutation';

const props = withDefaults(
  defineProps<{
    detail: AuctionDetailResponse;
    countdownExpired?: boolean;
  }>(),
  { countdownExpired: false },
);

const store = useMarketStore();
const account = store.accountId ?? '';
const adId = props.detail.id;
const scope = `auctions/${adId}`;

const amountInput = ref('');
const anonymous = ref(false);
const statusNotice = ref('');

function syncDraftFromDetail(detail: AuctionDetailResponse) {
  const existing = store.getAuctionBidDraft(detail.id);
  if (existing && existing.custom) {
    amountInput.value = existing.value;
    return;
  }
  const nextVal = detail.minimum ?? '';
  amountInput.value = nextVal;
  store.setAuctionBidDraft(detail.id, nextVal, false);
}

function syncAnonymityFromDetail(detail: AuctionDetailResponse) {
  const resolved = resolveBidAnonymity(detail.myAnonymous, account);
  anonymous.value = resolved.checked;
}

syncDraftFromDetail(props.detail);
syncAnonymityFromDetail(props.detail);

watch(
  () => [props.detail.id, props.detail.minimum, props.detail.version],
  () => {
    syncDraftFromDetail(props.detail);
  },
);

watch(
  () => props.detail.myAnonymous,
  (val) => {
    if (typeof val === 'boolean') {
      // Lock to auction's recorded choice without altering global preference.
      anonymous.value = val;
    }
  },
);

const isAnonymousLocked = computed(() => typeof props.detail.myAnonymous === 'boolean');

function reloadAfterChange() {
  void store.syncMarket();
}

const { busy, pending, error, storageUnavailable, send, forget } = useMarketMutation(
  scope,
  async () => {
    statusNotice.value = '';
    await store.afterAuctionBidSuccess(adId);
  },
  reloadAfterChange,
  {
    onLateSuccess: () => {
      store.clearAuctionBidDraft(adId);
      statusNotice.value = 'Enchère enregistrée par le serveur.';
    },
  },
);

const formattedBalance = computed(() => {
  if (!store.balance) return null;
  return formatMarketBalance(store.balance.availableGold, store.balance.lockedGold);
});

const validation = computed(() =>
  evaluateBidInput({
    input: amountInput.value,
    detail: props.detail,
    availableGold: store.balance?.availableGold ?? null,
    balanceKnown: Boolean(store.balance) && !store.balanceMissingProfile && !store.balanceError,
    countdownExpired: props.countdownExpired,
    busy: busy.value,
    hasPending: Boolean(pending.value),
  }),
);

const controlsDisabled = computed(
  () =>
    busy.value ||
    Boolean(pending.value) ||
    props.detail.state !== 'ACTIVE' ||
    props.detail.isMine ||
    props.detail.isLeading ||
    props.detail.minimum === null ||
    props.countdownExpired,
);

const canDecrement = computed(
  () =>
    !controlsDisabled.value &&
    props.detail.canBid &&
    canStepBidAmount(amountInput.value, props.detail.minimum, -1),
);

const canIncrement = computed(
  () =>
    !controlsDisabled.value &&
    props.detail.canBid &&
    canStepBidAmount(amountInput.value, props.detail.minimum, 1),
);

const pendingBidAmount = computed(() => parsePendingBidAmount(pending.value));

const helperMessage = computed(() => {
  switch (validation.value.reason) {
    case 'phase_scheduled':
      return 'Enchère programmée : participation disponible à l’ouverture.';
    case 'phase_decision':
      return 'En attente de la décision du vendeur.';
    case 'boundary_expired':
      return 'Échéance atteinte · actualisation en cours…';
    case 'price_limit':
      return 'Montant maximal atteint pour cette enchère.';
    case 'balance_unknown':
      return store.balanceMissingProfile
        ? 'Profil de solde non initialisé.'
        : 'Solde disponible inconnu.';
    case 'ineligible':
      return 'Participation indisponible sur cette annonce.';
    case 'invalid_amount':
      return 'Indiquez un montant entier positif valide.';
    case 'below_minimum':
      return props.detail.minimum
        ? `Minimum requis : ${formatExactAmount(props.detail.minimum)} golds.`
        : 'Montant insuffisant.';
    case 'insufficient_gold':
      return 'Solde disponible insuffisant.';
    default:
      return '';
  }
});

function handleAmountInput(event: Event) {
  const value = (event.target as HTMLInputElement).value;
  amountInput.value = value;
  store.setAuctionBidDraft(adId, value, true);
  statusNotice.value = '';
}

function handleStep(direction: -1 | 1) {
  if (controlsDisabled.value || !props.detail.canBid) return;
  const next = stepBidAmount(amountInput.value, props.detail.minimum, props.detail.step, direction);
  if (next === null) return;
  amountInput.value = next;
  store.setAuctionBidDraft(adId, next, true);
  statusNotice.value = '';
}

function handleAnonymousChange(event: Event) {
  if (isAnonymousLocked.value) return;
  const checked = (event.target as HTMLInputElement).checked;
  anonymous.value = checked;
  writeAccountAnonymousPref(account, checked);
}

function handleSubmitBid() {
  if (!validation.value.canSubmit || !validation.value.amount) return;
  // Freeze exact intent parameters at click/Enter time.
  const frozenAdId = props.detail.id;
  const frozenVersion = props.detail.version;
  const frozenAmount = validation.value.amount;
  const frozenAnonymous =
    typeof props.detail.myAnonymous === 'boolean' ? props.detail.myAnonymous : anonymous.value;
  statusNotice.value = '';

  void send(`${scope}/bids`, () => {
    const current = props.detail;
    // Never silently adopt a newer version or changed state after click.
    if (
      current.id !== frozenAdId ||
      current.version !== frozenVersion ||
      current.state !== 'ACTIVE' ||
      !current.canBid ||
      props.countdownExpired
    ) {
      return null;
    }
    return {
      version: frozenVersion,
      amount: frozenAmount,
      anonymous: frozenAnonymous,
    };
  });
}

function handleEnterKey(event: KeyboardEvent) {
  if (event.repeat) return;
  event.preventDefault();
  handleSubmitBid();
}
</script>

<template>
  <div data-testid="auction-bid-panel" class="mt-4 space-y-3 border-t border-white/10 pt-4">
    <!-- Mutation or status alert -->
    <p
      v-if="error || statusNotice"
      role="alert"
      data-testid="bid-alert"
      class="rounded-xl border border-amber-400/40 bg-amber-950/40 px-3 py-2 text-sm text-amber-200"
    >
      {{ error || statusNotice }}
    </p>

    <!-- Unknown outcome recovery banner (A06 / U09): exact replay or enlightened abandon only -->
    <div
      v-if="pending && !busy"
      data-testid="bid-pending-replay"
      class="space-y-2.5 rounded-xl border border-amber-400/60 bg-amber-950/35 p-3.5"
    >
      <p class="text-sm font-semibold text-amber-100">
        <template v-if="pendingBidAmount">
          Enchère de {{ formatExactAmount(pendingBidAmount) }} golds · résultat inconnu.
        </template>
        <template v-else>
          Commande d’enchère au résultat inconnu.
        </template>
        Vérifiez l’état ou reprenez le même envoi.
      </p>
      <p v-if="storageUnavailable" data-testid="bid-storage-warning" class="text-xs text-amber-300">
        Stockage de session indisponible : cette reprise ne survivra pas à un rechargement complet.
      </p>
      <div class="flex flex-wrap gap-2">
        <button
          type="button"
          data-testid="bid-replay-btn"
          class="rounded-xl bg-amber-400 px-3.5 py-2 text-xs font-bold text-slate-950 hover:bg-amber-300"
          @click="send()"
        >
          Reprendre le même envoi
        </button>
        <button
          type="button"
          data-testid="bid-forget-btn"
          class="rounded-xl bg-slate-700 px-3.5 py-2 text-xs font-bold text-white hover:bg-slate-600"
          @click="forget"
        >
          Abandonner la reprise
        </button>
      </div>
    </div>

    <!-- Decision phase waiting notice for leading buyer -->
    <div
      v-else-if="detail.state === 'AWAITING_DECISION'"
      data-testid="buyer-decision-waiting"
      class="rounded-xl border border-yellow-400/35 bg-yellow-950/30 px-3.5 py-3 text-sm text-yellow-100"
    >
      En attente de la décision du vendeur. Votre offre reste engagée jusqu’à la réponse ou à la fin du délai.
    </div>

    <!-- Scheduled phase notice -->
    <div
      v-else-if="detail.state === 'SCHEDULED'"
      data-testid="buyer-scheduled-notice"
      class="rounded-xl border border-gray-700 bg-gray-800/60 px-3.5 py-2.5 text-sm text-gray-300"
    >
      Enchère programmée : participation disponible à l’ouverture.
    </div>

    <!-- Active bidding controls -->
    <template v-else>
      <div class="flex flex-wrap items-center justify-between gap-2 text-xs text-gray-300">
        <span>
          Solde disponible :
          <strong v-if="formattedBalance" data-testid="bid-panel-balance" class="font-mono text-yellow-200">
            {{ formattedBalance }}
          </strong>
          <strong v-else class="text-amber-300">
            {{ store.balanceMissingProfile ? 'Non initialisé' : 'Indisponible' }}
          </strong>
        </span>
        <span v-if="detail.minimum" data-testid="bid-minimum-hint" class="font-mono text-gray-400">
          Min. {{ formatExactAmount(detail.minimum) }} · pas {{ formatExactAmount(detail.step) }}
        </span>
      </div>

      <div class="flex min-w-0 flex-col gap-3 sm:flex-row sm:items-stretch">
        <div class="flex min-w-0 flex-1 items-stretch gap-1.5">
          <button
            type="button"
            data-testid="bid-step-minus"
            aria-label="Diminuer le montant"
            :disabled="!canDecrement"
            class="flex w-11 shrink-0 items-center justify-center rounded-xl border border-gray-600 bg-gray-800 text-lg font-extrabold text-white transition-colors hover:border-yellow-400 hover:text-yellow-300 disabled:cursor-not-allowed disabled:opacity-40"
            @click="handleStep(-1)"
          >
            −
          </button>

          <input
            type="text"
            size="1"
            inputmode="numeric"
            autocomplete="off"
            spellcheck="false"
            data-testid="bid-amount-input"
            aria-label="Montant de l’enchère en golds"
            :value="amountInput"
            :disabled="controlsDisabled || !detail.canBid"
            class="w-full min-w-0 flex-1 rounded-xl border border-gray-600 bg-slate-950 px-3 py-2.5 font-mono text-base font-bold text-white focus:border-yellow-400 focus:outline-none disabled:cursor-not-allowed disabled:opacity-50"
            @input="handleAmountInput"
            @keydown.enter="handleEnterKey"
          />

          <button
            type="button"
            data-testid="bid-step-plus"
            aria-label="Augmenter le montant"
            :disabled="!canIncrement"
            class="flex w-11 shrink-0 items-center justify-center rounded-xl border border-gray-600 bg-gray-800 text-lg font-extrabold text-white transition-colors hover:border-yellow-400 hover:text-yellow-300 disabled:cursor-not-allowed disabled:opacity-40"
            @click="handleStep(1)"
          >
            +
          </button>
        </div>

        <button
          type="button"
          data-testid="bid-submit-btn"
          :disabled="!validation.canSubmit"
          class="rounded-xl bg-yellow-400 px-6 py-2.5 text-sm font-extrabold uppercase tracking-wider text-slate-950 transition-colors hover:bg-yellow-300 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-300 disabled:cursor-not-allowed disabled:bg-gray-700 disabled:text-gray-400"
          @click="handleSubmitBid"
        >
          {{ busy ? 'Envoi…' : 'Enchérir' }}
        </button>
      </div>

      <div class="flex flex-wrap items-center justify-between gap-2">
        <label
          class="inline-flex items-center gap-2 text-sm text-gray-200"
          :class="isAnonymousLocked || controlsDisabled || !detail.canBid ? 'opacity-65 cursor-not-allowed' : 'cursor-pointer'"
        >
          <input
            type="checkbox"
            data-testid="bid-anonymous-checkbox"
            :checked="anonymous"
            :disabled="isAnonymousLocked || controlsDisabled || !detail.canBid"
            class="h-4 w-4 accent-yellow-400"
            @change="handleAnonymousChange"
          />
          <span>Publier anonymement</span>
        </label>

        <p
          v-if="helperMessage"
          data-testid="bid-helper"
          class="text-xs font-semibold text-amber-300"
        >
          {{ helperMessage }}
        </p>
      </div>
    </template>
  </div>
</template>
