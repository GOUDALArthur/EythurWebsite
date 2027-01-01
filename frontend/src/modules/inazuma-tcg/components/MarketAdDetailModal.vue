<script setup lang="ts">
import { unitCount, techniquePreviews } from '../utils/market';
import MarketSeller from './MarketSeller.vue';
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useElementStore } from '../stores/elementStore';
import { useMarketStore } from '../stores/marketStore';
import { usePlayerStore } from '../stores/playerStore';
import { usePositionStore } from '../stores/positionStore';
import { useTechniqueStore } from '../stores/techniqueStore';
import type { AuctionDetailResponse, MarketDetailCard, TradeDetailResponse } from '../types/market';
import type { Technique as TechniqueType } from '../types/technique';
import type { TechniqueLearnt } from '../types/techniqueLearnt';
import { computeCountdown, formatExactAmount, sortMarketCards } from '../utils/market';
import { compareTechniques } from '../utils/techniqueOrder';
import FavoriteStar from './FavoriteStar.vue';
import MarketAuctionBidPanel from './MarketAuctionBidPanel.vue';
import MarketCardThumb from './MarketCardThumb.vue';
import MarketPersonalCopiesTooltip from './MarketPersonalCopiesTooltip.vue';
import MarketTradePanel from './MarketTradePanel.vue';
import MarketWishesTooltip from './MarketWishesTooltip.vue';
import Technique from './Technique.vue';
import TechniqueLearntDisplay from './TechniqueLearntDisplay.vue';

const emit = defineEmits<{ close: [] }>();

const marketStore = useMarketStore();
const playerStore = usePlayerStore();
const elementStore = useElementStore();
const positionStore = usePositionStore();
const techniqueStore = useTechniqueStore();

const closeBtn = ref<HTMLButtonElement | null>(null);
const tradePanelRef = ref<InstanceType<typeof MarketTradePanel> | null>(null);
const inspectedTradeCardIndex = ref<number | null>(null);

const detailState = computed(() => marketStore.openDetail);

const auctionData = computed<AuctionDetailResponse | null>(() =>
  detailState.value?.type === 'AUCTION' ? detailState.value.data : null,
);

const tradeData = computed<TradeDetailResponse | null>(() =>
  detailState.value?.type === 'TRADE' ? detailState.value.data : null,
);

const orderedTradeCards = computed(() => {
  if (!tradeData.value) return [];
  return sortMarketCards([...tradeData.value.cards, ...techniquePreviews(tradeData.value.techniques)], marketStore.rarityRankByModelId);
});

const tradeUnitCount = computed(() => unitCount(orderedTradeCards.value));

const inspectedTradeCard = computed<MarketDetailCard | null>(() => {
  if (inspectedTradeCardIndex.value === null) return null;
  const card = orderedTradeCards.value[inspectedTradeCardIndex.value];
  return card && 'matchesPlayed' in card ? card : null;
});

watch(
  () => [detailState.value?.adId, detailState.value?.type],
  () => {
    inspectedTradeCardIndex.value = null;
  },
);

// Mark participant alert keys read ONLY AFTER the detail payload has actually been rendered in DOM.
watch(
  () => [detailState.value?.adId, detailState.value?.type, detailState.value?.data?.version, detailState.value?.data?.state],
  () => {
    const st = detailState.value;
    if (st && !st.loading && !st.error && st.data) {
      marketStore.markDetailRenderedRead(st.data, st.type);
    }
  },
  { flush: 'post', immediate: true },
);

const activeAdForCountdown = computed(() => {
  const data = detailState.value?.data;
  if (!data) return null;
  return {
    state: data.state,
    beginAt: data.beginAt,
    endAt: data.endAt,
    decisionAt: data.decisionAt ?? null,
  };
});

const countdown = computed(() =>
  activeAdForCountdown.value ? computeCountdown(activeAdForCountdown.value, marketStore.serverNowMs) : null,
);

watch(
  () => countdown.value?.boundaryCrossed,
  (crossed) => {
    const st = detailState.value;
    if (crossed && st?.data) {
      marketStore.notifyBoundaryCrossed(st.adId, `detail:${st.data.state}:${st.data.endAt}:${st.data.decisionAt ?? ''}`);
    }
  },
);

const phaseLabel = computed(() => {
  const state = detailState.value?.data?.state;
  if (state === 'SCHEDULED') return 'Programmée';
  if (state === 'ACTIVE') return 'En cours';
  if (state === 'AWAITING_DECISION') return 'Décision en attente';
  return '';
});

function cardTechniques(card: MarketDetailCard): { technique: TechniqueType; learning: TechniqueLearnt }[] {
  const model = marketStore.modelsById.get(card.modelId);
  const variant = model ? playerStore.getPlayer(Number(model.playerId)) : undefined;
  const learntMap = new Map(
    card.techniques.map((t) => [
      Number(t.techniqueId),
      { id: Number(t.techniqueId), masteryLevel: t.masteryLevel, masteryProgress: t.masteryProgress },
    ]),
  );
  const allIds = new Set<number>([
    ...(variant?.techniquesIds ?? []),
    ...(model?.techniquesIds.map((id) => Number(id)) ?? []),
    ...learntMap.keys(),
  ]);
  const list = Array.from(allIds)
    .map((id) => techniqueStore.getTechnique(id))
    .filter((t): t is TechniqueType => Boolean(t))
    .sort(compareTechniques);

  return list.map((technique) => ({
    technique,
    learning: learntMap.get(technique.id) ?? { id: technique.id, masteryLevel: 0, masteryProgress: 0 },
  }));
}

function cardMeta(card: MarketDetailCard) {
  const model = marketStore.modelsById.get(card.modelId);
  const variant = model ? playerStore.getPlayer(Number(model.playerId)) : undefined;
  const element = variant ? elementStore.getElement(variant.player.elementId) : undefined;
  const pos1 = variant ? positionStore.getPosition(variant.positionId) : undefined;
  const pos2 = variant?.secondPositionId ? positionStore.getPosition(variant.secondPositionId) : undefined;
  return {
    title: model?.title || variant?.nickname || variant?.player.name || `Modèle #${card.modelId}`,
    playerName: variant?.player.name ?? '',
    elementLabel: element?.label ?? '',
    pos1Label: pos1?.label ?? '',
    pos2Label: pos2?.label ?? '',
  };
}

function formatBidTime(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit', second: '2-digit' });
}

function handleKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape') return;
  if (document.querySelector('dialog[open]')) return;
  if (document.querySelector('[data-market-popover-open="true"]')) return;
  if (inspectedTradeCardIndex.value !== null) {
    e.preventDefault();
    inspectedTradeCardIndex.value = null;
    return;
  }
  e.preventDefault();
  emit('close');
}

function handleToggleOfferEditor() {
  if (!tradePanelRef.value) return;
  if (tradePanelRef.value.composing) {
    tradePanelRef.value.cancelCompose();
  } else {
    tradePanelRef.value.openCreate();
  }
}

onMounted(() => {
  window.addEventListener('keydown', handleKeydown);
  closeBtn.value?.focus();
});

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleKeydown);
});

function handleFavorite() {
  const data = detailState.value?.data;
  if (!data || data.isMine) return;
  void marketStore.toggleFavorite(data.id, data.isFavorite);
}

function handleRetry() {
  if (!detailState.value) return;
  void marketStore.openAdDetail(detailState.value.adId, detailState.value.type);
}
</script>

<template>
  <!-- Blurred backdrop matching Collection.vue + PlayerCardDetail.vue, without a colored enclosing box -->
  <div
    v-if="detailState"
    role="dialog"
    aria-modal="true"
    :aria-label="detailState.type === 'AUCTION' ? 'Détail de l’enchère' : 'Détail de l’échange'"
    data-testid="market-detail-modal"
    class="fixed inset-0 z-[200] overflow-y-auto bg-black/80 p-4 backdrop-blur-sm md:p-8"
    @click.self="emit('close')"
  >
    <div class="mx-auto min-w-0 max-w-6xl text-left text-white" @click.stop>
      <!-- Top minimal bar directly over blur -->
      <div class="mb-6 flex flex-wrap items-center justify-between gap-4">
        <button
          ref="closeBtn"
          type="button"
          data-testid="close-detail"
          aria-label="Fermer le détail"
          class="inline-flex items-center gap-2 rounded-full border border-white/20 bg-gray-900/80 px-4 py-2 text-sm font-bold text-gray-200 transition-colors hover:border-yellow-400 hover:text-white focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
          @click="emit('close')"
        >
          <span aria-hidden="true">&#10094;</span>
          <span>Retour au marché</span>
        </button>

        <div v-if="detailState.data" class="flex flex-wrap items-center gap-3">
          <!-- Seller pseudonym in top bar ONLY for trades (for auctions it is positioned around the card without duplication) -->
          <span
            v-if="tradeData && detailState.data.sellerName"
            data-testid="detail-seller-name"
            class="rounded-full border border-white/15 bg-gray-900/80 px-3.5 py-1.5 text-sm font-semibold text-gray-100"
          >
            {{ detailState.data.sellerName }}
          </span>

          <span class="rounded-full border border-white/15 bg-gray-900/80 px-3.5 py-1.5 text-xs font-bold uppercase tracking-wider text-yellow-300">
            {{ phaseLabel }}
          </span>

          <span
            v-if="countdown"
            data-testid="detail-countdown"
            class="rounded-full border border-white/15 bg-gray-900/80 px-3.5 py-1.5 font-mono text-sm font-bold text-gray-100"
          >
            <span v-if="countdown.prefix" class="mr-1.5 font-sans text-xs text-gray-400">{{ countdown.prefix }}</span>
            {{ countdown.formatted }}
          </span>

          <!-- Favorite toggle + public aggregate counter in top bar ONLY for trades -->
          <div v-if="tradeData" class="inline-flex items-center gap-1.5 rounded-full border border-white/15 bg-gray-900/80 px-3 py-1">
            <button
              type="button"
              :disabled="detailState.data.isMine || marketStore.favoriteInFlight.has(detailState.data.id)"
              :aria-pressed="detailState.data.isFavorite"
              :aria-label="
                detailState.data.isMine
                  ? 'Favoris de votre annonce'
                  : detailState.data.isFavorite
                    ? 'Retirer des favoris'
                    : 'Ajouter aux favoris'
              "
              data-testid="detail-favorite-toggle"
              class="inline-flex items-center justify-center disabled:cursor-default disabled:opacity-60"
              @click="handleFavorite"
            >
              <FavoriteStar :active="detailState.data.isFavorite" class="!h-6 !w-6" />
            </button>
            <span data-testid="detail-favorite-count" class="font-mono text-sm font-bold text-gray-100">
              {{ formatExactAmount(detailState.data.favoriteCount) }}
            </span>
          </div>
        </div>
      </div>

      <!-- Loading state -->
      <div v-if="detailState.loading" class="flex min-h-[320px] flex-col items-center justify-center gap-3 text-gray-200">
        <div class="h-10 w-10 animate-spin rounded-full border-4 border-yellow-400/30 border-t-yellow-400" />
        <p class="text-sm font-semibold">Chargement de la fiche…</p>
      </div>

      <!-- Error state -->
      <div
        v-else-if="detailState.error"
        role="alert"
        class="mx-auto max-w-lg rounded-2xl border border-red-500/50 bg-gray-900/90 p-6 text-center"
      >
        <p class="mb-4 text-sm font-semibold text-red-300">{{ detailState.error }}</p>
        <button
          type="button"
          class="rounded-full bg-yellow-500 px-5 py-2 text-sm font-bold text-gray-950 hover:bg-yellow-400"
          @click="handleRetry"
        >
          Réessayer
        </button>
      </div>

      <!-- AUCTION INTERACTIVE DETAIL (Lot 07) -->
      <div v-else-if="auctionData" class="grid min-w-0 items-start gap-8 lg:grid-cols-12" data-testid="auction-detail-content">
        <!-- Left: Enlarged PlayerCardDetail-style centered card directly over blur, surrounded by seller/favorite/copies + direct technique progression -->
        <div class="flex min-w-0 flex-col items-center gap-5 lg:col-span-5">
          <!-- Surrounding controls directly over blur, card centered -->
          <div class="relative z-30 flex w-full flex-wrap items-center justify-center gap-3" data-testid="auction-card-surround">
            <!-- Public seller pseudonym ONLY if public (never render placeholder for anonymous!) -->
            <span
              v-if="auctionData.sellerName"
              data-testid="detail-seller-name"
              class="rounded-full border border-white/20 bg-gray-900/80 px-3.5 py-1.5 text-sm font-semibold text-gray-100"
            >
              {{ auctionData.sellerName }}
            </span>

            <!-- Favorite command + adjacent counter (no self-favoriting on own ad, counter preserved) -->
            <div class="inline-flex items-center gap-1.5 rounded-full border border-white/20 bg-gray-900/80 px-3 py-1.5">
              <button
                v-if="!auctionData.isMine"
                type="button"
                :disabled="marketStore.favoriteInFlight.has(auctionData.id)"
                :aria-pressed="auctionData.isFavorite"
                :aria-label="auctionData.isFavorite ? 'Retirer des favoris' : 'Ajouter aux favoris'"
                data-testid="detail-favorite-toggle"
                class="inline-flex items-center justify-center disabled:opacity-60"
                @click="handleFavorite"
              >
                <FavoriteStar :active="auctionData.isFavorite" class="!h-6 !w-6" />
              </button>
              <span
                v-else
                data-testid="detail-favorite-readonly"
                aria-label="Nombre de favoris de votre annonce"
                class="inline-flex items-center justify-center opacity-75"
              >
                <FavoriteStar :active="false" class="!h-6 !w-6" />
              </span>
              <span data-testid="detail-favorite-count" class="font-mono text-sm font-bold text-gray-100">
                {{ formatExactAmount(auctionData.favoriteCount) }}
              </span>
            </div>

            <!-- Personal copies consultative popover for this card model -->
            <MarketPersonalCopiesTooltip
              v-if="auctionData.card"
              :account-id="marketStore.accountId ?? ''"
              :model-id="auctionData.card.modelId"
              :ad-id="auctionData.id"
            />
          </div>

          <div v-if="auctionData.technique" class="w-[220px] sm:w-[256px] lg:w-[272px]">
            <MarketCardThumb :model-id="auctionData.technique.techniqueCardId" v-bind="auctionData.technique" />
          </div>
          <!-- Centered enlarged card directly over blurred backdrop -->
          <div v-if="auctionData.card" class="w-[220px] sm:w-[256px] lg:w-[272px]" data-testid="auction-card-stage">
            <MarketCardThumb
              :model-id="auctionData.card.modelId"
              :is-foil="auctionData.card.isFoil"
              :is-prismatic="auctionData.card.isPrismatic"
              :is-full-art="auctionData.card.isFullArt"
              :is-upgraded="auctionData.card.isUpgraded"
              :is-maxed="auctionData.card.isMaxed"
              :detailed="true"
              :disable-hover="true"
            />
          </div>

          <!-- Card identity & direct technique progression (no click needed, over subtle translucent backdrop) -->
          <div v-if="auctionData.card" class="w-full max-w-md space-y-3" data-testid="auction-techniques-panel">
            <div class="flex flex-wrap items-center justify-between gap-2 border-b border-white/15 pb-2">
              <div>
                <h2 class="text-lg font-extrabold text-yellow-200">{{ cardMeta(auctionData.card).title }}</h2>
                <p v-if="cardMeta(auctionData.card).playerName" class="text-xs text-gray-300">
                  {{ cardMeta(auctionData.card).playerName }}
                  <span v-if="cardMeta(auctionData.card).pos1Label"> · {{ cardMeta(auctionData.card).pos1Label }}</span>
                  <span v-if="cardMeta(auctionData.card).pos2Label"> / {{ cardMeta(auctionData.card).pos2Label }}</span>
                </p>
              </div>
              <span class="rounded-lg bg-gray-900/70 px-2.5 py-1 text-xs font-semibold text-gray-200">
                Matchs : {{ formatExactAmount(auctionData.card.matchesPlayed) }}
              </span>
            </div>

            <div class="space-y-2.5">
              <p v-if="cardTechniques(auctionData.card).length === 0" class="text-xs text-gray-400">
                Aucune technique associée.
              </p>
              <div
                v-for="{ technique, learning } in cardTechniques(auctionData.card)"
                :key="technique.id"
                class="flex min-w-0 flex-col gap-1.5 rounded-xl bg-gray-900/75 p-2.5 backdrop-blur-sm"
              >
                <Technique :technique="technique" :forced-learnt="learning.masteryLevel > 0" class="pointer-events-none" />
                <div class="flex min-w-0 flex-wrap items-center justify-between gap-2 px-2">
                  <span class="text-[11px] uppercase tracking-wider text-gray-400">Progression</span>
                  <div class="max-w-full overflow-x-auto pb-0.5">
                    <TechniqueLearntDisplay :technique-learnt="learning" />
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>

        <!-- Right: Main price, reserve status, interactive seller/buyer controls, bid bubbles -->
        <div class="min-w-0 space-y-5 lg:col-span-7">
          <div class="rounded-2xl border border-white/10 bg-gray-900/80 p-5 backdrop-blur-sm">
            <div class="flex flex-wrap items-baseline justify-between gap-4">
              <div>
                <p class="text-xs font-bold uppercase tracking-wider text-gray-400">
                  {{ auctionData.currentPrice ? 'Prix actuel' : 'Prix de départ' }}
                </p>
                <p
                  data-testid="detail-main-price"
                  class="mt-1 font-mono text-3xl font-black"
                  :class="auctionData.isLeading ? 'text-yellow-300' : 'text-white'"
                >
                  {{ formatExactAmount(auctionData.currentPrice ?? auctionData.startingPrice) }}
                  <span class="text-base font-bold text-yellow-400">golds</span>
                </p>
              </div>

              <div class="flex flex-col items-end gap-1.5">
                <span
                  data-testid="detail-reserve-status"
                  class="rounded-full px-3 py-1 text-xs font-bold"
                  :class="
                    auctionData.reserveReached
                      ? 'bg-emerald-500/20 text-emerald-300 border border-emerald-400/40'
                      : 'bg-gray-800 text-gray-300 border border-gray-600'
                  "
                >
                  {{ auctionData.reserveReached ? 'Prix de réserve atteint' : 'Prix de réserve non atteint' }}
                </span>
                <!-- Private seller settings ONLY when returned for seller -->
                <span
                  v-if="auctionData.isMine && auctionData.reservePrice"
                  data-testid="detail-seller-reserve"
                  class="font-mono text-xs text-yellow-300"
                >
                  Réserve : {{ formatExactAmount(auctionData.reservePrice) }} golds
                  · Refus auto : {{ auctionData.autoReject ? 'Oui' : 'Non' }}
                </span>
              </div>
            </div>

            <!-- Seller branch (cancel / under-reserve decision) vs Participant bidding branch -->
            <MarketSeller
              v-if="auctionData.isMine"
              :key="`${marketStore.accountId}:${auctionData.id}`"
              :detail="auctionData"
              :countdown-expired="Boolean(countdown?.boundaryCrossed)"
            />
            <slot v-else name="auction-actions" :detail="auctionData">
              <MarketAuctionBidPanel
                :key="`${marketStore.accountId}:${auctionData.id}`"
                :detail="auctionData"
                :countdown-expired="Boolean(countdown?.boundaryCrossed)"
              />
            </slot>
          </div>

          <!-- Bid history bubbles (newest first, personal right/yellow, others left/gray) -->
          <div class="rounded-2xl border border-white/10 bg-gray-900/80 p-5 backdrop-blur-sm" data-testid="auction-bids-list">
            <h3 class="mb-3 text-xs font-bold uppercase tracking-wider text-gray-400">Historique des enchères</h3>
            <p v-if="auctionData.bids.length === 0" class="text-sm text-gray-400">
              Aucune enchère enregistrée pour le moment.
            </p>
            <div v-else class="custom-scrollbar flex max-h-80 flex-col gap-2.5 overflow-y-auto pr-1">
              <div
                v-for="(bid, idx) in auctionData.bids"
                :key="`${bid.amount}-${bid.createdAt}-${idx}`"
                :data-testid="bid.isMine ? 'bid-bubble-mine' : 'bid-bubble-other'"
                class="flex"
                :class="bid.isMine ? 'justify-end' : 'justify-start'"
              >
                <div
                  class="max-w-[85%] rounded-2xl px-4 py-2.5"
                  :class="
                    bid.isMine
                      ? 'bg-yellow-500/25 border border-yellow-400/60 text-yellow-100'
                      : 'bg-gray-800 border border-gray-700 text-gray-100'
                  "
                >
                  <div class="flex flex-wrap items-baseline gap-x-3 gap-y-0.5">
                    <span class="font-mono text-base font-extrabold">{{ formatExactAmount(bid.amount) }} golds</span>
                    <span class="text-[11px] text-gray-400">{{ formatBidTime(bid.createdAt) }}</span>
                  </div>
                  <p v-if="bid.username" class="mt-0.5 text-xs font-semibold text-gray-300">
                    {{ bid.username }}
                  </p>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>

      <!-- TRADE INTERACTIVE DETAIL (Lot 08) -->
      <div v-else-if="tradeData" class="grid min-w-0 items-start gap-6 lg:grid-cols-12" data-testid="trade-detail-content">
        <!-- Left column: Full seller lot (1..16 with Collection zoom), wishes tooltip icon, seller actions or offer button -->
        <div class="min-w-0 space-y-5 lg:col-span-6" data-testid="trade-left-column">
          <div class="flex flex-wrap items-center justify-between gap-3">
            <div class="flex items-center gap-2.5">
              <h2 class="text-sm font-bold uppercase tracking-wider text-gray-200">
                Lot proposé ({{ tradeUnitCount }} {{ tradeUnitCount > 1 ? 'cartes' : 'carte' }})
              </h2>
              <MarketWishesTooltip
                v-if="tradeData.wishes.length > 0 || tradeData.techniqueWishes?.length"
                :wishes="tradeData.wishes" :technique-wishes="tradeData.techniqueWishes"
                placement="bottom"
              />
            </div>

            <!-- Left-side participant toggle button: "Faire une offre" <-> "Annuler l'offre" -->
            <button
              v-if="!tradeData.isMine && (tradePanelRef?.composing || tradeData.canOffer)"
              type="button"
              data-testid="trade-offer-toggle-btn"
              :disabled="!tradePanelRef?.composing && (Boolean(countdown?.boundaryCrossed) || Boolean(tradePanelRef?.busy) || Boolean(tradePanelRef?.hasPending))"
              class="rounded-full px-4 py-2 text-xs font-extrabold uppercase tracking-wider transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-300 disabled:cursor-not-allowed disabled:opacity-50"
              :class="
                tradePanelRef?.composing
                  ? 'border border-amber-400/70 bg-amber-950/70 text-amber-200 hover:bg-amber-900/80'
                  : 'bg-yellow-400 text-gray-950 hover:bg-yellow-300'
              "
              @click="handleToggleOfferEditor"
            >
              {{ tradePanelRef?.composing ? "Annuler l'offre" : 'Faire une offre' }}
            </button>
          </div>

          <!-- Status hint for non-sellers when proposing is unavailable -->
          <p
            v-if="!tradeData.isMine && !tradePanelRef?.composing && !tradeData.canOffer && !tradeData.isParticipating"
            data-testid="trade-offer-unavailable-hint"
            class="rounded-xl border border-white/10 bg-gray-900/70 px-3.5 py-2 text-xs text-gray-300"
          >
            {{
              tradeData.state === 'SCHEDULED'
                ? 'Échange programmé : propositions disponibles à l’ouverture.'
                : tradeData.state === 'AWAITING_DECISION'
                  ? 'Décision en cours : nouvelles propositions fermées.'
                  : 'Participation indisponible sur cet échange.'
            }}
          </p>

          <!-- Full seller lot grid (1..16 cards, sorted by rarity/Full Art/Foil/Prismatic, with Collection hover zoom) -->
          <div
            data-testid="trade-detail-lot-grid"
            class="grid grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-4"
          >
            <button
              v-for="(card, idx) in orderedTradeCards"
              :key="`lot-${idx}-${card.modelId}`"
              type="button"
              :data-testid="`trade-lot-card-${idx}`"
              class="relative rounded-xl p-1 text-left transition-transform focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
              :class="inspectedTradeCardIndex === idx ? 'ring-2 ring-yellow-400' : ''"
              @click="inspectedTradeCardIndex = inspectedTradeCardIndex === idx ? null : idx"
            >
              <MarketCardThumb
                :technique-card-id="card.techniqueCardId" :quantity="card.quantity" :model-id="card.modelId"
                :is-foil="card.isFoil"
                :is-prismatic="card.isPrismatic"
                :is-full-art="card.isFullArt"
                :is-upgraded="card.isUpgraded"
                :is-maxed="card.isMaxed"
              />
            </button>
          </div>

          <div v-if="inspectedTradeCardIndex !== null && !inspectedTradeCard && orderedTradeCards[inspectedTradeCardIndex]" class="mx-auto w-56">
            <MarketCardThumb v-bind="orderedTradeCards[inspectedTradeCardIndex]!" detailed />
          </div>
          <!-- Inspected copy panel (works for any card, including the 16th card) -->
          <div
            v-if="inspectedTradeCard"
            data-testid="inspected-trade-card"
            class="rounded-2xl border border-yellow-400/50 bg-gray-900/95 p-4"
          >
            <div class="mb-3 flex flex-wrap items-center justify-between gap-2 border-b border-gray-700 pb-2.5">
              <div>
                <h3 class="text-base font-extrabold text-yellow-200">{{ cardMeta(inspectedTradeCard).title }}</h3>
                <p class="text-xs text-gray-400">
                  {{ cardMeta(inspectedTradeCard).playerName }}
                  <span v-if="cardMeta(inspectedTradeCard).pos1Label"> · {{ cardMeta(inspectedTradeCard).pos1Label }}</span>
                  <span v-if="cardMeta(inspectedTradeCard).pos2Label"> / {{ cardMeta(inspectedTradeCard).pos2Label }}</span>
                  · Matchs : {{ formatExactAmount(inspectedTradeCard.matchesPlayed) }}
                </p>
              </div>
              <button
                type="button"
                class="rounded-lg border border-gray-600 px-3 py-1 text-xs font-semibold text-gray-300 hover:border-yellow-400 hover:text-white"
                @click="inspectedTradeCardIndex = null"
              >
                Fermer l'inspection
              </button>
            </div>

            <div class="space-y-2.5">
              <p v-if="cardTechniques(inspectedTradeCard).length === 0" class="text-xs text-gray-400">
                Aucune technique associée à ce modèle.
              </p>
              <div
                v-for="{ technique, learning } in cardTechniques(inspectedTradeCard)"
                :key="technique.id"
                class="flex min-w-0 flex-col gap-1.5 rounded-xl bg-gray-900/75 p-2.5 backdrop-blur-sm"
              >
                <Technique :technique="technique" :forced-learnt="learning.masteryLevel > 0" class="pointer-events-none" />
                <div class="flex min-w-0 flex-wrap items-center justify-between gap-2 px-2">
                  <span class="text-[11px] uppercase tracking-wider text-gray-400">Progression</span>
                  <div class="max-w-full overflow-x-auto pb-0.5">
                    <TechniqueLearntDisplay :technique-learnt="learning" />
                  </div>
                </div>
              </div>
            </div>
          </div>

          <!-- Seller actions from Lot 06 (edit wishes, confirmed cancel) -->
          <MarketSeller
            v-if="tradeData.isMine"
            :key="`${marketStore.accountId}:${tradeData.id}`"
            :detail="tradeData"
            :countdown-expired="Boolean(countdown?.boundaryCrossed)"
          />
        </div>

        <!-- Right column: 3 stacked offer grids OR right-side offer editor (slot trade-offers preserved) -->
        <div class="min-w-0 lg:col-span-6" data-testid="trade-right-column">
          <slot name="trade-offers" :detail="tradeData">
            <MarketTradePanel
              ref="tradePanelRef"
              :key="`${marketStore.accountId}:${tradeData.id}`"
              :detail="tradeData"
              :countdown-expired="Boolean(countdown?.boundaryCrossed)"
            />
          </slot>
        </div>
      </div>
    </div>
  </div>
</template>
