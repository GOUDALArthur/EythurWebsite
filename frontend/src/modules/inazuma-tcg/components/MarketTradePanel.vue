<script setup lang="ts">
import { techniquePreviews } from '../utils/market';
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { useMarketStore } from '../stores/marketStore';
import type { TradeDetailResponse, TradeOfferDetail } from '../types/market';
import { classifyMutationPath, useMarketMutation } from '../utils/marketMutation';
import {
  describePendingTradeOfferAction,
  groupTradeOffers,
  isTradeOfferPending,
  resolveSectionExpandedState,
  type TradeOfferSectionState,
} from '../utils/trade';
import ConfirmationDialog from './ConfirmationDialog.vue';
import MarketTradeLotComparison from './MarketTradeLotComparison.vue';
import MarketTradeOfferCard from './MarketTradeOfferCard.vue';
import MarketTradeOfferEditor from './MarketTradeOfferEditor.vue';

const props = withDefaults(
  defineProps<{
    detail: TradeDetailResponse;
    countdownExpired?: boolean;
  }>(),
  { countdownExpired: false },
);

const store = useMarketStore();
const account = store.accountId ?? '';
const adId = props.detail.id;
const scope = `trades/${adId}`;

const editorRef = ref<InstanceType<typeof MarketTradeOfferEditor> | null>(null);
const editorMode = ref<'create' | 'edit' | null>(null);
const editingOfferId = ref<string | null>(null);
const statusNotice = ref('');

// Confirmation dialogs for Accept (two lots) and Withdraw
const confirmAccept = ref<{
  offer: TradeOfferDetail;
  adVersion: string;
  offerVersion: string;
} | null>(null);
const confirmWithdraw = ref<{
  offer: TradeOfferDetail;
  adVersion: string;
  offerVersion: string;
} | null>(null);

// Expanded state per section + manual toggle preservation across simple re-reads
const manualToggles = ref<Set<TradeOfferSectionState>>(new Set());
const expandedSections = ref<Record<TradeOfferSectionState, boolean>>({
  VALIDATED: true,
  REJECTED: false,
  PENDING: false,
});
const initializedSections = ref(false);

const sections = computed(() => groupTradeOffers(props.detail.offers));

watch(
  sections,
  (nextSections) => {
    if (!initializedSections.value) {
      expandedSections.value = resolveSectionExpandedState(nextSections, {}, new Set());
      initializedSections.value = true;
    } else {
      expandedSections.value = resolveSectionExpandedState(
        nextSections,
        expandedSections.value,
        manualToggles.value,
      );
    }
  },
  { immediate: true },
);

function toggleSection(state: TradeOfferSectionState) {
  const nextManual = new Set(manualToggles.value);
  nextManual.add(state);
  manualToggles.value = nextManual;
  expandedSections.value = {
    ...expandedSections.value,
    [state]: !expandedSections.value[state],
  };
}

const editingOffer = computed<TradeOfferDetail | null>(() => {
  if (editorMode.value !== 'edit' || !editingOfferId.value) return null;
  return props.detail.offers.find((o) => o.id === editingOfferId.value) ?? null;
});

const composing = computed(() => editorMode.value !== null);

function syncEditingContext() {
  if (editorMode.value === 'create') {
    store.setEditingTradeContext({ adId, mode: 'create' });
  } else if (editorMode.value === 'edit' && editingOfferId.value) {
    store.setEditingTradeContext({ adId, mode: 'edit', offerId: editingOfferId.value });
  } else {
    store.setEditingTradeContext(null);
  }
}

function openCreate() {
  if (!props.detail.canOffer || busy.value || Boolean(pending.value) || props.countdownExpired) return;
  statusNotice.value = '';
  editorMode.value = 'create';
  editingOfferId.value = null;
  syncEditingContext();
}

function openEdit(offer: TradeOfferDetail) {
  if (!offer.canEdit || busy.value || Boolean(pending.value) || props.countdownExpired) return;
  statusNotice.value = '';
  editorMode.value = 'edit';
  editingOfferId.value = offer.id;
  syncEditingContext();
}

function cancelCompose() {
  editorRef.value?.closeOpenDialogs();
  editorMode.value = null;
  editingOfferId.value = null;
  syncEditingContext();
}

function reloadAfterChange() {
  void store.syncMarket();
}

const { busy, pending, error, storageUnavailable, send, forget } = useMarketMutation(
  scope,
  async (_url, descriptor) => {
    statusNotice.value = '';
    if (
      descriptor.action === 'trade_offer_create' ||
      descriptor.action === 'trade_offer_edit'
    ) {
      cancelCompose();
    }
    confirmAccept.value = null;
    confirmWithdraw.value = null;
    if (
      descriptor.action === 'trade_cancel' ||
      descriptor.action === 'trade_wishes' ||
      descriptor.action === 'trade_offer_create' ||
      descriptor.action === 'trade_offer_edit' ||
      descriptor.action === 'trade_offer_withdraw' ||
      descriptor.action === 'trade_offer_validate' ||
      descriptor.action === 'trade_offer_reject' ||
      descriptor.action === 'trade_offer_accept'
    ) {
      await store.afterTradeMutationSuccess(descriptor.action, adId);
    } else {
      await store.syncMarket();
    }
  },
  reloadAfterChange,
  {
    onLateSuccess: (intent) => {
      const desc = classifyMutationPath(scope, intent.path);
      if (!desc || !desc.action.startsWith('trade_offer_')) return;
      cancelCompose();
      confirmAccept.value = null;
      confirmWithdraw.value = null;
      if (desc.action === 'trade_offer_create') {
        statusNotice.value = 'Proposition d’échange enregistrée par le serveur.';
      } else if (desc.action === 'trade_offer_edit') {
        statusNotice.value = 'Modification de votre offre enregistrée par le serveur.';
      } else if (desc.action === 'trade_offer_withdraw') {
        statusNotice.value = 'Retrait de votre offre confirmé par le serveur.';
      } else if (desc.action === 'trade_offer_validate') {
        statusNotice.value = 'Validation de l’offre confirmée par le serveur.';
      } else if (desc.action === 'trade_offer_reject') {
        statusNotice.value = 'Refus de l’offre confirmé par le serveur.';
      } else if (desc.action === 'trade_offer_accept') {
        statusNotice.value = 'Échange accepté et réglé par le serveur.';
      }
    },
  },
);

const showTradeOfferReplay = computed(() => isTradeOfferPending(scope, pending.value));
const pendingActionLabel = computed(
  () => describePendingTradeOfferAction(scope, pending.value) ?? 'Action sur offre d’échange',
);

const actionsDisabled = computed(
  () => busy.value || Boolean(pending.value) || props.countdownExpired,
);

// Concurrency watcher:
// 1) Editing / creating: detect loss of edit/offer rights -> close editor & confirm immediately + explanatory modal!
// 2) Confirming accept / withdraw: detect any version/state/right change -> close stale confirm immediately!
watch(
  () => props.detail,
  (detail) => {
    if (editorMode.value === 'edit' && editingOfferId.value) {
      const target = detail.offers.find((o) => o.id === editingOfferId.value);
      if (!target || !target.canEdit || detail.state !== 'ACTIVE') {
        let reason: string;
        if (detail.state !== 'ACTIVE') {
          reason = 'Votre offre n’est plus modifiable car la phase de cette annonce a changé.';
        } else if (!target) {
          reason = 'Votre offre n’est plus modifiable car elle a été retirée ou supprimée.';
        } else if (target.state === 'VALIDATED') {
          reason = 'Votre offre n’est plus modifiable car le vendeur vient de la valider.';
        } else if (target.state === 'REJECTED') {
          reason = 'Votre offre n’est plus modifiable car le vendeur vient de la refuser.';
        } else {
          reason = 'Votre offre n’est plus modifiable suite à une mise à jour de l’annonce.';
        }
        cancelCompose();
        store.setTradeConcurrencyNotice(reason);
      }
    } else if (editorMode.value === 'create') {
      if (!detail.canOffer || detail.state !== 'ACTIVE') {
        const reason =
          detail.state !== 'ACTIVE'
            ? 'Les propositions ne sont plus ouvertes car la phase de cette annonce a changé.'
            : 'Vous ne pouvez plus soumettre de nouvelle proposition sur cette annonce.';
        cancelCompose();
        store.setTradeConcurrencyNotice(reason);
      }
    }

    // Never accept a version different from the one examined!
    if (confirmAccept.value) {
      const snap = confirmAccept.value;
      const fresh = detail.offers.find((o) => o.id === snap.offer.id);
      if (
        !fresh ||
        !fresh.canAccept ||
        detail.version !== snap.adVersion ||
        fresh.version !== snap.offerVersion
      ) {
        confirmAccept.value = null;
        statusNotice.value = !fresh
          ? 'Cette offre a été retirée ou supprimée. L’acceptation a été annulée.'
          : 'Cette offre ou l’annonce a évolué depuis son ouverture. Vérifiez le nouvel état avant d’accepter.';
      }
    }

    if (confirmWithdraw.value) {
      const snap = confirmWithdraw.value;
      const fresh = detail.offers.find((o) => o.id === snap.offer.id);
      if (
        !fresh ||
        !fresh.canWithdraw ||
        detail.version !== snap.adVersion ||
        fresh.version !== snap.offerVersion
      ) {
        confirmWithdraw.value = null;
        statusNotice.value =
          'Votre offre ou l’annonce a évolué. Vérifiez son nouvel état avant de confirmer le retrait.';
      }
    }
  },
  { deep: false },
);

function handleEditorSubmit(payload: {
  mode: 'create' | 'edit';
  adId: string;
  version: string;
  offerId?: string;
  offerVersion?: string;
  cards: string[];
  techniques: import('../types/market').MarketTechniqueQty[];
  anonymous: boolean;
}) {
  if (actionsDisabled.value) return;
  statusNotice.value = '';
  if (payload.mode === 'create') {
    void send(`${scope}/offers`, () => {
      const current = props.detail;
      if (
        current.id !== payload.adId ||
        current.version !== payload.version ||
        current.state !== 'ACTIVE' ||
        !current.canOffer ||
        props.countdownExpired
      ) {
        return null;
      }
      return {
        version: payload.version,
        cards: payload.cards,
        ...(payload.techniques.length ? { techniques: payload.techniques } : {}),
        anonymous: payload.anonymous,
      };
    });
  } else if (payload.offerId && payload.offerVersion) {
    const offerId = payload.offerId;
    const offerVersion = payload.offerVersion;
    void send(`${scope}/offers/${offerId}/edit`, () => {
      const current = props.detail;
      const fresh = current.offers.find((o) => o.id === offerId);
      if (
        current.id !== payload.adId ||
        current.version !== payload.version ||
        !fresh ||
        !fresh.canEdit ||
        fresh.version !== offerVersion ||
        current.state !== 'ACTIVE' ||
        props.countdownExpired
      ) {
        return null;
      }
      return {
        version: payload.version,
        offerVersion,
        cards: payload.cards,
        ...(payload.techniques.length ? { techniques: payload.techniques } : {}),
        anonymous: payload.anonymous,
      };
    });
  }
}

function handleDirectDecision(offer: TradeOfferDetail, verb: 'validate' | 'reject') {
  if (actionsDisabled.value) return;
  const allowed = verb === 'validate' ? offer.canValidate : offer.canReject;
  if (!allowed) return;
  const frozenAdVersion = props.detail.version;
  const frozenOfferId = offer.id;
  const frozenOfferVersion = offer.version;
  statusNotice.value = '';

  void send(`${scope}/offers/${frozenOfferId}/${verb}`, () => {
    const current = props.detail;
    const fresh = current.offers.find((o) => o.id === frozenOfferId);
    const stillAllowed = verb === 'validate' ? fresh?.canValidate : fresh?.canReject;
    if (
      current.version !== frozenAdVersion ||
      !fresh ||
      !stillAllowed ||
      fresh.version !== frozenOfferVersion ||
      props.countdownExpired
    ) {
      return null;
    }
    return {
      version: frozenAdVersion,
      offerVersion: frozenOfferVersion,
    };
  });
}

function requestAccept(offer: TradeOfferDetail) {
  if (actionsDisabled.value || !offer.canAccept) return;
  statusNotice.value = '';
  confirmAccept.value = {
    offer,
    adVersion: props.detail.version,
    offerVersion: offer.version,
  };
}

function executeAccept() {
  const snap = confirmAccept.value;
  if (!snap) return;
  confirmAccept.value = null;
  statusNotice.value = '';

  void send(`${scope}/offers/${snap.offer.id}/accept`, () => {
    const current = props.detail;
    const fresh = current.offers.find((o) => o.id === snap.offer.id);
    if (
      current.version !== snap.adVersion ||
      !fresh ||
      !fresh.canAccept ||
      fresh.version !== snap.offerVersion ||
      props.countdownExpired
    ) {
      return null;
    }
    return {
      version: snap.adVersion,
      offerVersion: snap.offerVersion,
    };
  });
}

function requestWithdraw(offer: TradeOfferDetail) {
  if (actionsDisabled.value || !offer.canWithdraw) return;
  statusNotice.value = '';
  confirmWithdraw.value = {
    offer,
    adVersion: props.detail.version,
    offerVersion: offer.version,
  };
}

function executeWithdraw() {
  const snap = confirmWithdraw.value;
  if (!snap) return;
  confirmWithdraw.value = null;
  statusNotice.value = '';

  void send(`${scope}/offers/${snap.offer.id}/withdraw`, () => {
    const current = props.detail;
    const fresh = current.offers.find((o) => o.id === snap.offer.id);
    if (
      current.version !== snap.adVersion ||
      !fresh ||
      !fresh.canWithdraw ||
      fresh.version !== snap.offerVersion ||
      props.countdownExpired
    ) {
      return null;
    }
    return {
      version: snap.adVersion,
      offerVersion: snap.offerVersion,
    };
  });
}

function sectionToneClasses(state: TradeOfferSectionState): {
  shell: string;
  toggle: string;
  bar: string;
} {
  if (state === 'VALIDATED') {
    return {
      shell: 'border-emerald-500/40 bg-emerald-950/30',
      toggle: 'hover:bg-emerald-900/35 text-emerald-200',
      bar: 'bg-emerald-400/70',
    };
  }
  if (state === 'REJECTED') {
    return {
      shell: 'border-rose-500/35 bg-rose-950/25',
      toggle: 'hover:bg-rose-900/35 text-rose-200',
      bar: 'bg-rose-400/70',
    };
  }
  return {
    shell: 'border-gray-600/50 bg-gray-800/55',
    toggle: 'hover:bg-gray-700/45 text-gray-200',
    bar: 'bg-gray-400/70',
  };
}

onBeforeUnmount(() => {
  if (store.editingTradeContext?.adId === adId) {
    store.setEditingTradeContext(null);
  }
});

defineExpose({
  composing,
  busy,
  hasPending: computed(() => Boolean(pending.value)),
  openCreate,
  cancelCompose,
});
</script>

<template>
  <div data-testid="trade-right-panel" class="min-w-0 space-y-4">
    <!-- Mutation or conflict alert -->
    <p
      v-if="error || statusNotice"
      role="alert"
      data-testid="trade-panel-alert"
      class="rounded-xl border border-amber-400/45 bg-amber-950/45 px-3.5 py-2.5 text-sm text-amber-200"
    >
      {{ error || statusNotice }}
    </p>

    <!-- Single scoped replay banner (never repeated per offer) -->
    <div
      v-if="showTradeOfferReplay && !busy"
      data-testid="trade-pending-replay"
      class="space-y-2.5 rounded-xl border border-amber-400/60 bg-amber-950/35 p-3.5"
    >
      <p class="text-sm font-semibold text-amber-100">
        {{ pendingActionLabel }} · résultat inconnu. Vérifiez l’état ou reprenez le même envoi.
      </p>
      <p v-if="storageUnavailable" data-testid="trade-storage-warning" class="text-xs text-amber-300">
        Stockage de session indisponible : cette reprise ne survivra pas à un rechargement complet.
      </p>
      <div class="flex flex-wrap gap-2">
        <button
          type="button"
          data-testid="trade-replay-btn"
          class="rounded-xl bg-amber-400 px-3.5 py-2 text-xs font-bold text-slate-950 hover:bg-amber-300"
          @click="send()"
        >
          Reprendre le même envoi
        </button>
        <button
          type="button"
          data-testid="trade-forget-btn"
          class="rounded-xl bg-slate-700 px-3.5 py-2 text-xs font-bold text-white hover:bg-slate-600"
          @click="forget"
        >
          Abandonner la reprise
        </button>
      </div>
    </div>

    <!-- Busy indicator when submitting offer/decision -->
    <p v-if="busy" data-testid="trade-panel-busy" class="text-xs font-semibold text-yellow-200">
      Traitement en cours…
    </p>

    <!-- Right-side editor (replaces ONLY right side; no draft persistence) -->
    <MarketTradeOfferEditor
      v-if="editorMode"
      ref="editorRef"
      :key="`${account}:${adId}:${editorMode}:${editingOfferId ?? 'new'}`"
      :detail="detail"
      :mode="editorMode"
      :editing-offer="editingOffer"
      :busy="busy"
      :has-pending="Boolean(pending)"
      :countdown-expired="countdownExpired"
      @cancel="cancelCompose"
      @submit="handleEditorSubmit"
    />

    <!-- Right-side 3 stacked offer grids without visible headings (VALIDATED -> REJECTED -> PENDING) -->
    <div v-else data-testid="trade-offers-sections" class="space-y-3">
      <p
        v-if="sections.length === 0"
        data-testid="trade-offers-empty"
        class="rounded-2xl border border-white/10 bg-gray-900/75 p-5 text-sm text-gray-300 backdrop-blur-sm"
      >
        Aucune offre reçue pour le moment.
      </p>

      <section
        v-for="section in sections"
        :key="section.state"
        :data-testid="`trade-section-${section.state}`"
        class="overflow-visible rounded-2xl border backdrop-blur-sm transition-colors"
        :class="sectionToneClasses(section.state).shell"
      >
        <!-- Accessible collapse/expand control without visible text title -->
        <button
          type="button"
          :data-testid="`trade-section-toggle-${section.state}`"
          :aria-expanded="expandedSections[section.state]"
          :aria-controls="`trade-section-grid-${adId}-${section.state}`"
          :aria-label="expandedSections[section.state] ? section.ariaLabelCollapse : section.ariaLabelExpand"
          class="flex w-full items-center justify-between gap-3 rounded-2xl px-3.5 py-2.5 transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
          :class="sectionToneClasses(section.state).toggle"
          @click="toggleSection(section.state)"
        >
          <span class="flex items-center gap-2" aria-hidden="true">
            <span class="h-2.5 w-10 rounded-full" :class="sectionToneClasses(section.state).bar" />
            <span
              v-if="section.hasMine"
              class="h-2.5 w-2.5 rounded-full bg-yellow-400 shadow-[0_0_8px_rgba(250,204,21,0.85)]"
            />
          </span>
          <svg
            xmlns="http://www.w3.org/2000/svg"
            viewBox="0 0 16 16"
            fill="currentColor"
            class="h-4 w-4 shrink-0 transition-transform"
            :class="expandedSections[section.state] ? 'rotate-180' : ''"
            aria-hidden="true"
          >
            <path
              fill-rule="evenodd"
              d="M1.646 4.646a.5.5 0 0 1 .708 0L8 10.293l5.646-5.647a.5.5 0 0 1 .708.708l-6 6a.5.5 0 0 1-.708 0l-6-6a.5.5 0 0 1 0-.708"
            />
          </svg>
        </button>

        <div
          v-show="expandedSections[section.state]"
          :id="`trade-section-grid-${adId}-${section.state}`"
          :data-testid="`trade-section-grid-${section.state}`"
          class="grid grid-cols-2 gap-3 px-3.5 pb-3.5 pt-1 sm:grid-cols-3"
        >
          <MarketTradeOfferCard
            v-for="offer in section.offers"
            :key="offer.id"
            :offer="offer"
            :ad-id="adId"
            :account-id="account"
            :section-state="section.state"
            :disabled="actionsDisabled"
            @validate="handleDirectDecision($event, 'validate')"
            @reject="handleDirectDecision($event, 'reject')"
            @accept="requestAccept($event)"
            @edit="openEdit($event)"
            @withdraw="requestWithdraw($event)"
          />
        </div>
      </section>
    </div>

    <!-- Confirmation dialog for manual seller acceptance (side-by-side complete lots) -->
    <ConfirmationDialog
      v-if="confirmAccept"
      wide
      :disabled="actionsDisabled"
      @cancel="confirmAccept = null"
      @confirm="executeAccept"
    >
      <template #title>Accepter cet échange ?</template>
      <div class="space-y-3">
        <MarketTradeLotComparison
          :given-cards="[...detail.cards, ...techniquePreviews(detail.techniques)]"
          :received-cards="[...confirmAccept.offer.cards, ...techniquePreviews(confirmAccept.offer.techniques)]"
          given-title="Vous cédez"
          received-title="Vous recevez"
        />
        <p v-if="confirmAccept.offer.username" class="text-center text-xs text-gray-300">
          Offre de <strong class="text-yellow-200">{{ confirmAccept.offer.username }}</strong>
        </p>
      </div>
    </ConfirmationDialog>

    <!-- Confirmation dialog for author withdrawal -->
    <ConfirmationDialog
      v-if="confirmWithdraw"
      :disabled="actionsDisabled"
      @cancel="confirmWithdraw = null"
      @confirm="executeWithdraw"
    >
      <template #title>Retirer votre offre ?</template>
      <p class="text-sm text-gray-200">
        Cette offre sera définitivement supprimée et vos exemplaires éventuellement validés seront libérés.
      </p>
    </ConfirmationDialog>
  </div>
</template>
