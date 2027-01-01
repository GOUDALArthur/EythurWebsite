<script lang="ts">
import { ref as sharedRef } from 'vue';
const activeOfferTooltipKey = sharedRef<string | null>(null);
</script>

<script setup lang="ts">
import { unitCount, techniquePreviews } from '../utils/market';
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import { useMarketStore } from '../stores/marketStore';
import type { TradeOfferDetail } from '../types/market';
import { sortMarketCards } from '../utils/market';
import MarketCardThumb from './MarketCardThumb.vue';

const props = withDefaults(
  defineProps<{
    offer: TradeOfferDetail;
    adId: string;
    accountId: string;
    sectionState: 'VALIDATED' | 'REJECTED' | 'PENDING';
    disabled?: boolean;
  }>(),
  { disabled: false },
);

const emit = defineEmits<{
  validate: [offer: TradeOfferDetail];
  reject: [offer: TradeOfferDetail];
  accept: [offer: TradeOfferDetail];
  edit: [offer: TradeOfferDetail];
  withdraw: [offer: TradeOfferDetail];
}>();

const store = useMarketStore();

const orderedCards = computed(() =>
  sortMarketCards([...props.offer.cards, ...techniquePreviews(props.offer.techniques).map(t => ({ ...t, userCardId: null }))], store.rarityRankByModelId),
);
const fanCards = computed(() => orderedCards.value.slice(0, 3));
const hiddenCount = computed(() => Math.max(0, unitCount(orderedCards.value) - unitCount(fanCards.value)));

const hasSellerActions = computed(
  () => props.offer.canValidate || props.offer.canAccept || props.offer.canReject,
);
const hasAuthorActions = computed(() => props.offer.canEdit || props.offer.canWithdraw);
const hasAnyActions = computed(() => hasSellerActions.value || hasAuthorActions.value);

const open = ref(false);
const tooltipInstanceKey = computed(() => `${props.accountId}:${props.adId}:${props.offer.id}`);
const pinnedByTap = ref(false);
const pointerInside = ref(false);
const cardEl = ref<HTMLElement | null>(null);
const popoverEl = ref<HTMLElement | null>(null);
const popoverStyle = ref<{ top: string; left: string }>({ top: '12px', left: '12px' });

let closeTimer: ReturnType<typeof setTimeout> | null = null;
let suppressNextFocusOpen = false;

function cancelClose() {
  if (closeTimer !== null) {
    clearTimeout(closeTimer);
    closeTimer = null;
  }
}

function closeImmediate(restoreFocus = false) {
  cancelClose();
  open.value = false;
  pinnedByTap.value = false;
  pointerInside.value = false;
  if (restoreFocus) {
    suppressNextFocusOpen = true;
    cardEl.value?.focus();
    setTimeout(() => {
      suppressNextFocusOpen = false;
    }, 0);
  }
}

function scheduleClose() {
  if (pinnedByTap.value) return;
  cancelClose();
  closeTimer = setTimeout(() => {
    open.value = false;
    closeTimer = null;
  }, 300);
}

async function updatePosition() {
  await nextTick();
  if (!open.value || !cardEl.value || !popoverEl.value) return;
  const triggerRect = cardEl.value.getBoundingClientRect();
  const popRect = popoverEl.value.getBoundingClientRect();
  const vw = window.innerWidth;
  const vh = window.innerHeight;
  const margin = 10;

  // Prefer below the card; flip above if insufficient room below; clamp inside viewport.
  let top = triggerRect.bottom + 8;
  if (top + popRect.height > vh - margin) {
    const above = triggerRect.top - popRect.height - 8;
    if (above >= margin) {
      top = above;
    } else {
      top = Math.max(margin, vh - popRect.height - margin);
    }
  }

  // Prefer centered horizontally over the card, strictly clamped within viewport bounds.
  let left = triggerRect.left + triggerRect.width / 2 - popRect.width / 2;
  if (left + popRect.width > vw - margin) {
    left = vw - popRect.width - margin;
  }
  if (left < margin) {
    left = margin;
  }

  popoverStyle.value = {
    top: `${Math.round(top)}px`,
    left: `${Math.round(left)}px`,
  };
}

function handleEnter() {
  pointerInside.value = true;
  cancelClose();
  if (!open.value) {
    open.value = true;
    void updatePosition();
  }
}

function handleLeave() {
  pointerInside.value = false;
  scheduleClose();
}

function handleFocusIn() {
  if (suppressNextFocusOpen) {
    suppressNextFocusOpen = false;
    return;
  }
  cancelClose();
  if (!open.value) {
    open.value = true;
    void updatePosition();
  }
}

function handleFocusOut(e: FocusEvent) {
  const next = e.relatedTarget as Node | null;
  if (pointerInside.value) return;
  if (next && (cardEl.value?.contains(next) || popoverEl.value?.contains(next))) return;
  // Delay check slightly for Teleport focus transitions between trigger and popover
  setTimeout(() => {
    if (pointerInside.value) return;
    const active = typeof document !== 'undefined' ? document.activeElement : null;
    if (active && (cardEl.value?.contains(active) || popoverEl.value?.contains(active))) return;
    pinnedByTap.value = false;
    scheduleClose();
  }, 0);
}

function handleTouchToggle() {
  cancelClose();
  if (open.value && pinnedByTap.value) {
    closeImmediate(false);
  } else {
    pinnedByTap.value = true;
    open.value = true;
    void updatePosition();
  }
}

function popoverFocusables(): HTMLElement[] {
  if (!popoverEl.value) return [];
  return Array.from(
    popoverEl.value.querySelectorAll<HTMLElement>(
      'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])',
    ),
  );
}

function handleKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape' && open.value) {
    e.preventDefault();
    e.stopPropagation();
    closeImmediate(true);
    return;
  }
  if (e.key === 'Tab' && open.value && popoverEl.value) {
    const target = e.target as HTMLElement | null;
    const toggleBtn = cardEl.value?.querySelector<HTMLElement>(`[data-testid="offer-touch-toggle-${props.offer.id}"]`);
    const focusables = popoverFocusables();
    if (!e.shiftKey && target === toggleBtn && focusables.length > 0) {
      e.preventDefault();
      focusables[0].focus();
      return;
    }
    if (e.shiftKey && focusables.length > 0 && target === focusables[0] && toggleBtn) {
      e.preventDefault();
      toggleBtn.focus();
      return;
    }
  }
}

function onDocumentPointerDown(e: PointerEvent) {
  if (!open.value) return;
  const target = e.target as Node | null;
  if (target && (cardEl.value?.contains(target) || popoverEl.value?.contains(target))) return;
  closeImmediate(false);
}

function onViewportChange() {
  if (open.value) void updatePosition();
}

function onWindowKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape' && open.value && !document.querySelector('dialog[open]')) {
    e.preventDefault();
    e.stopImmediatePropagation();
    closeImmediate(true);
  }
}

watch(open, (isOpen) => {
  if (isOpen) {
    activeOfferTooltipKey.value = tooltipInstanceKey.value;
  } else if (activeOfferTooltipKey.value === tooltipInstanceKey.value) {
    activeOfferTooltipKey.value = null;
  }
  if (typeof window === 'undefined') return;
  if (isOpen) {
    document.addEventListener('pointerdown', onDocumentPointerDown);
    window.addEventListener('resize', onViewportChange);
    window.addEventListener('scroll', onViewportChange, true);
    window.addEventListener('keydown', onWindowKeydown, true);
    void updatePosition();
  } else {
    document.removeEventListener('pointerdown', onDocumentPointerDown);
    window.removeEventListener('resize', onViewportChange);
    window.removeEventListener('scroll', onViewportChange, true);
    window.removeEventListener('keydown', onWindowKeydown, true);
  }
});

watch(activeOfferTooltipKey, (current) => {
  if (open.value && current !== tooltipInstanceKey.value) {
    closeImmediate(false);
  }
});

// Clean up timers & close popover on account, ad, or offer identity change
watch(
  () => [props.accountId, props.adId, props.offer.id],
  () => {
    closeImmediate(false);
  },
);

onBeforeUnmount(() => {
  cancelClose();
  if (typeof window !== 'undefined') {
    document.removeEventListener('pointerdown', onDocumentPointerDown);
    window.removeEventListener('resize', onViewportChange);
    window.removeEventListener('scroll', onViewportChange, true);
    window.removeEventListener('keydown', onWindowKeydown, true);
  }
});

function fanCardClass(index: number, total: number): string {
  if (total === 2) return index === 0 ? 'offer-fan-2-a' : 'offer-fan-2-b';
  if (total >= 3) {
    if (index === 0) return 'offer-fan-3-a';
    if (index === 1) return 'offer-fan-3-b';
    return 'offer-fan-3-c';
  }
  return '';
}

const previewAccentClass = computed(() => {
  if (props.offer.isMine) {
    if (props.sectionState === 'VALIDATED') {
      return 'border-yellow-400 bg-yellow-500/20 ring-1 ring-emerald-400/50 shadow-[0_0_14px_rgba(250,204,21,0.28)]';
    }
    if (props.sectionState === 'REJECTED') {
      return 'border-yellow-400 bg-yellow-500/20 ring-1 ring-rose-400/50 shadow-[0_0_14px_rgba(250,204,21,0.24)]';
    }
    return 'border-yellow-400 bg-yellow-500/20 ring-1 ring-gray-400/40 shadow-[0_0_14px_rgba(250,204,21,0.24)]';
  }
  if (props.sectionState === 'VALIDATED') {
    return 'border-emerald-500/45 bg-emerald-950/35';
  }
  if (props.sectionState === 'REJECTED') {
    return 'border-rose-500/40 bg-rose-950/30';
  }
  return 'border-gray-600/60 bg-gray-900/70';
});

const accessibleSummary = computed(() => {
  const parts: string[] = [];
  parts.push(props.offer.isMine ? 'Votre offre' : 'Offre');
  if (props.offer.username) parts.push(`de ${props.offer.username}`);
  const stateTxt =
    props.sectionState === 'VALIDATED'
      ? 'validée'
      : props.sectionState === 'REJECTED'
        ? 'refusée'
        : 'en attente';
  parts.push(stateTxt);
  parts.push(`${unitCount(orderedCards.value)} ${unitCount(orderedCards.value) > 1 ? 'cartes' : 'carte'}`);
  return parts.join(', ');
});

function triggerAction(action: 'validate' | 'reject' | 'accept' | 'edit' | 'withdraw') {
  if (props.disabled) return;
  closeImmediate(false);
  if (action === 'validate') emit('validate', props.offer);
  else if (action === 'reject') emit('reject', props.offer);
  else if (action === 'accept') emit('accept', props.offer);
  else if (action === 'edit') emit('edit', props.offer);
  else if (action === 'withdraw') emit('withdraw', props.offer);
}
</script>

<template>
  <!-- Non-clickable preview card (no click opens a modal/detail!); hover/focus opens interactive tooltip -->
  <div
    ref="cardEl"
    tabindex="0"
    :aria-label="accessibleSummary"
    :aria-expanded="open"
    :data-testid="`trade-offer-preview-${offer.id}`"
    :data-offer-mine="offer.isMine ? 'true' : 'false'"
    :data-offer-state="offer.state"
    class="trade-offer-preview relative flex h-[142px] flex-col items-center justify-center rounded-xl border-2 p-2 transition-shadow focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-yellow-400"
    :class="previewAccentClass"
    @pointerenter="handleEnter"
    @pointerleave="handleLeave"
    @focusin="handleFocusIn"
    @focusout="handleFocusOut"
    @keydown="handleKeydown"
  >
    <!-- Explicit touch/keyboard toggle for mobile/touch users without making the preview a link -->
    <button
      type="button"
      :data-testid="`offer-touch-toggle-${offer.id}`"
      :aria-label="open ? 'Fermer le détail de cette offre' : 'Afficher le détail et les actions de cette offre'"
      :aria-expanded="open"
      class="absolute right-1.5 top-1.5 z-[30] inline-flex h-6 w-6 items-center justify-center rounded-full border border-white/25 bg-gray-950/85 text-gray-200 transition-colors hover:border-yellow-400 hover:text-yellow-300 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
      @click.stop="handleTouchToggle"
    >
      <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16" fill="currentColor" class="h-3.5 w-3.5" aria-hidden="true">
        <path d="M3 9.5a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3m5 0a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3m5 0a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3" />
      </svg>
    </button>

    <!-- Single card or 2-3 card fan (static, no hover zoom/animation) -->
    <div v-if="fanCards.length === 1" class="pointer-events-none flex items-center justify-center">
      <MarketCardThumb
        :technique-card-id="fanCards[0].techniqueCardId" :quantity="fanCards[0].quantity" :model-id="fanCards[0].modelId"
        :is-foil="fanCards[0].isFoil"
        :is-prismatic="fanCards[0].isPrismatic"
        :is-full-art="fanCards[0].isFullArt"
        :is-upgraded="fanCards[0].isUpgraded"
        :is-maxed="fanCards[0].isMaxed"
        :mini="true"
      />
    </div>

    <div v-else-if="fanCards.length > 1" class="pointer-events-none relative flex h-[118px] w-full items-center justify-center">
      <div
        v-for="(card, idx) in fanCards"
        :key="`fan-${offer.id}-${idx}-${card.modelId}`"
        class="offer-fan-item absolute"
        :class="fanCardClass(idx, fanCards.length)"
      >
        <MarketCardThumb
          :technique-card-id="card.techniqueCardId" :quantity="card.quantity" :model-id="card.modelId"
          :is-foil="card.isFoil"
          :is-prismatic="card.isPrismatic"
          :is-full-art="card.isFullArt"
          :is-upgraded="card.isUpgraded"
          :is-maxed="card.isMaxed"
          :mini="true"
        />
      </div>

      <!-- +x pill ONLY for hidden copies beyond the 3 visible fan cards (16 -> +13) -->
      <span
        v-if="hiddenCount > 0"
        :data-testid="`offer-hidden-count-${offer.id}`"
        class="absolute bottom-0 right-0 z-[25] rounded-full border border-gray-950 bg-gray-900/95 px-2 py-0.5 text-[11px] font-extrabold text-yellow-300 shadow"
      >
        +{{ hiddenCount }}
      </span>
    </div>

    <!-- Interactive teleported tooltip clamped inside viewport -->
    <Teleport to="body">
      <div
        v-if="open"
        ref="popoverEl"
        role="region"
        tabindex="-1"
        :aria-label="accessibleSummary"
        :data-testid="`trade-offer-tooltip-${offer.id}`"
        data-market-popover-open="true"
        :style="popoverStyle"
        class="fixed z-[320] flex max-h-[min(440px,calc(100dvh-20px))] w-[min(368px,calc(100vw-20px))] flex-col rounded-2xl border border-yellow-400/55 bg-gray-950/95 p-3.5 text-white shadow-2xl backdrop-blur-md focus-visible:outline-none"
        @pointerenter="handleEnter"
        @pointerleave="handleLeave"
        @focusin="handleFocusIn"
        @focusout="handleFocusOut"
        @keydown="handleKeydown"
        @click.stop
      >
        <!-- Header: author pseudonym ONLY if public + exact lot count -->
        <div class="mb-2.5 flex items-center justify-between gap-2 border-b border-white/10 pb-2">
          <div class="flex min-w-0 flex-wrap items-center gap-2">
            <span
              v-if="offer.username"
              :data-testid="`offer-tooltip-username-${offer.id}`"
              class="truncate text-sm font-bold text-gray-100"
            >
              {{ offer.username }}
            </span>
            <span
              :data-testid="`offer-tooltip-count-${offer.id}`"
              class="rounded-full bg-gray-800 px-2.5 py-0.5 font-mono text-xs font-bold text-yellow-200"
            >
              {{ unitCount(orderedCards) }} {{ unitCount(orderedCards) > 1 ? 'cartes' : 'carte' }}
            </span>
          </div>

          <button
            type="button"
            aria-label="Fermer l’infobulle"
            class="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full text-gray-400 hover:bg-gray-800 hover:text-white focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-400"
            @click.stop="closeImmediate(true)"
          >
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16" fill="currentColor" class="h-3.5 w-3.5" aria-hidden="true">
              <path d="M2.146 2.854a.5.5 0 1 1 .708-.708L8 7.293l5.146-5.147a.5.5 0 0 1 .708.708L8.707 8l5.147 5.146a.5.5 0 0 1-.708.708L8 8.707l-5.146 5.147a.5.5 0 0 1-.708-.708L7.293 8z" />
            </svg>
          </button>
        </div>

        <!-- Complete lot in static mini cards (scrollable for up to 16 cards, zero zoom/animation, each copy distinct) -->
        <div
          :data-testid="`offer-tooltip-cards-${offer.id}`"
          class="custom-scrollbar flex flex-wrap justify-start gap-2.5 overflow-y-auto p-1"
        >
          <div
            v-for="(card, idx) in orderedCards"
            :key="`tip-${offer.id}-${idx}-${card.userCardId ?? idx}-${card.modelId}`"
            class="flex flex-col items-center"
            :data-testid="`offer-tooltip-card-${offer.id}-${idx}`"
          >
            <MarketCardThumb
              :technique-card-id="card.techniqueCardId" :quantity="card.quantity" :model-id="card.modelId"
              :is-foil="card.isFoil"
              :is-prismatic="card.isPrismatic"
              :is-full-art="card.isFullArt"
              :is-upgraded="card.isUpgraded"
              :is-maxed="card.isMaxed"
              :mini="true"
            />
          </div>
        </div>

        <!-- Authorized actions with Bootstrap SVG icons, short titles, accessible labels -->
        <div
          v-if="hasAnyActions"
          :data-testid="`offer-tooltip-actions-${offer.id}`"
          class="mt-3 flex flex-wrap items-center justify-end gap-2 border-t border-white/10 pt-2.5"
        >
          <!-- Seller actions: Accept (cash-stack), Validate (check), Reject (x) -->
          <button
            v-if="offer.canAccept"
            type="button"
            :disabled="disabled"
            title="Accepter"
            aria-label="Accepter cette offre"
            :data-testid="`offer-action-accept-${offer.id}`"
            class="inline-flex items-center gap-1.5 rounded-xl bg-emerald-600 px-3 py-1.5 text-xs font-bold text-white transition-colors hover:bg-emerald-500 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-300 disabled:cursor-not-allowed disabled:opacity-50"
            @click.stop="triggerAction('accept')"
          >
            <!-- Bootstrap Icons: bi-cash-stack -->
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16" fill="currentColor" class="h-4 w-4 shrink-0" aria-hidden="true">
              <path d="M1 3a1 1 0 0 1 1-1h12a1 1 0 0 1 1 1zm7 8a2 2 0 1 0 0-4 2 2 0 0 0 0 4" />
              <path d="M0 5a1 1 0 0 1 1-1h14a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H1a1 1 0 0 1-1-1zm3 0a2 2 0 0 1-2 2v4a2 2 0 0 1 2 2h10a2 2 0 0 1 2-2V7a2 2 0 0 1-2-2z" />
            </svg>
            <span>Accepter</span>
          </button>

          <button
            v-if="offer.canValidate"
            type="button"
            :disabled="disabled"
            title="Valider"
            aria-label="Valider cette offre"
            :data-testid="`offer-action-validate-${offer.id}`"
            class="inline-flex items-center gap-1.5 rounded-xl bg-sky-600 px-3 py-1.5 text-xs font-bold text-white transition-colors hover:bg-sky-500 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-300 disabled:cursor-not-allowed disabled:opacity-50"
            @click.stop="triggerAction('validate')"
          >
            <!-- Bootstrap Icons: bi-check-lg -->
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16" fill="currentColor" class="h-4 w-4 shrink-0" aria-hidden="true">
              <path d="M12.736 3.97a.733.733 0 0 1 1.047 0c.286.289.29.756.01 1.05L7.88 12.01a.733.733 0 0 1-1.065.02L3.217 8.384a.757.757 0 0 1 0-1.06.733.733 0 0 1 1.047 0l3.052 3.093 5.4-6.425z" />
            </svg>
            <span>Valider</span>
          </button>

          <button
            v-if="offer.canReject"
            type="button"
            :disabled="disabled"
            title="Refuser"
            aria-label="Refuser cette offre"
            :data-testid="`offer-action-reject-${offer.id}`"
            class="inline-flex items-center gap-1.5 rounded-xl bg-rose-700 px-3 py-1.5 text-xs font-bold text-white transition-colors hover:bg-rose-600 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-300 disabled:cursor-not-allowed disabled:opacity-50"
            @click.stop="triggerAction('reject')"
          >
            <!-- Bootstrap Icons: bi-x-lg -->
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16" fill="currentColor" class="h-4 w-4 shrink-0" aria-hidden="true">
              <path d="M2.146 2.854a.5.5 0 1 1 .708-.708L8 7.293l5.146-5.147a.5.5 0 0 1 .708.708L8.707 8l5.147 5.146a.5.5 0 0 1-.708.708L8 8.707l-5.146 5.147a.5.5 0 0 1-.708-.708L7.293 8z" />
            </svg>
            <span>Refuser</span>
          </button>

          <!-- Author actions: Edit vs Withdraw clearly separated -->
          <button
            v-if="offer.canEdit"
            type="button"
            :disabled="disabled"
            title="Modifier"
            aria-label="Modifier votre offre"
            :data-testid="`offer-action-edit-${offer.id}`"
            class="inline-flex items-center gap-1.5 rounded-xl bg-yellow-400 px-3 py-1.5 text-xs font-bold text-gray-950 transition-colors hover:bg-yellow-300 focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-200 disabled:cursor-not-allowed disabled:opacity-50"
            @click.stop="triggerAction('edit')"
          >
            <!-- Bootstrap Icons: bi-pencil-square -->
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16" fill="currentColor" class="h-4 w-4 shrink-0" aria-hidden="true">
              <path d="M15.502 1.94a.5.5 0 0 1 0 .706L14.459 3.69l-2-2L13.502.646a.5.5 0 0 1 .707 0l1.293 1.293zm-1.75 2.456-2-2L4.939 9.21a.5.5 0 0 0-.121.196l-.805 2.414a.25.25 0 0 0 .316.316l2.414-.805a.5.5 0 0 0 .196-.12l6.813-6.814z" />
              <path fill-rule="evenodd" d="M1 13.5A1.5 1.5 0 0 0 2.5 15h11a1.5 1.5 0 0 0 1.5-1.5v-6a.5.5 0 0 0-1 0v6a.5.5 0 0 1-.5.5h-11a.5.5 0 0 1-.5-.5v-11a.5.5 0 0 1 .5-.5H9a.5.5 0 0 0 0-1H2.5A1.5 1.5 0 0 0 1 2.5z" />
            </svg>
            <span>Modifier</span>
          </button>

          <button
            v-if="offer.canWithdraw"
            type="button"
            :disabled="disabled"
            title="Retirer"
            aria-label="Retirer votre offre"
            :data-testid="`offer-action-withdraw-${offer.id}`"
            class="inline-flex items-center gap-1.5 rounded-xl border border-rose-500/60 bg-rose-950/70 px-3 py-1.5 text-xs font-bold text-rose-200 transition-colors hover:bg-rose-800 hover:text-white focus-visible:outline focus-visible:outline-2 focus-visible:outline-yellow-300 disabled:cursor-not-allowed disabled:opacity-50"
            :class="offer.canEdit ? 'ml-auto' : ''"
            @click.stop="triggerAction('withdraw')"
          >
            <!-- Bootstrap Icons: bi-trash3 -->
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16" fill="currentColor" class="h-4 w-4 shrink-0" aria-hidden="true">
              <path d="M6.5 1h3a.5.5 0 0 1 .5.5v1H6v-1a.5.5 0 0 1 .5-.5M11 2.5v-1A1.5 1.5 0 0 0 9.5 0h-3A1.5 1.5 0 0 0 5 1.5v1H1.5a.5.5 0 0 0 0 1h.538l.853 10.66A2 2 0 0 0 4.885 16h6.23a2 2 0 0 0 1.994-1.84l.853-10.66h.538a.5.5 0 0 0 0-1zm1.958 1-.846 10.58a1 1 0 0 1-.997.92h-6.23a1 1 0 0 1-.997-.92L3.042 3.5zm-7.487 1a.5.5 0 0 1 .528.47l.5 8.5a.5.5 0 0 1-.998.06L5 5.03a.5.5 0 0 1 .47-.53Zm5.058 0a.5.5 0 0 1 .47.53l-.5 8.5a.5.5 0 1 1-.998-.06l.5-8.5a.5.5 0 0 1 .528-.47M8 4.5a.5.5 0 0 1 .5.5v8.5a.5.5 0 0 1-1 0V5a.5.5 0 0 1 .5-.5" />
            </svg>
            <span>Retirer</span>
          </button>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.offer-fan-item {
  transform-origin: center center;
}

.offer-fan-2-a {
  transform: translateX(-18px) translateY(2px) rotate(-7deg) scale(0.86);
  z-index: 3;
}

.offer-fan-2-b {
  transform: translateX(18px) translateY(2px) rotate(7deg) scale(0.86);
  z-index: 2;
}

.offer-fan-3-a {
  transform: translateY(-4px) scale(0.86);
  z-index: 4;
}

.offer-fan-3-b {
  transform: translateX(-28px) translateY(5px) rotate(-11deg) scale(0.82);
  z-index: 3;
}

.offer-fan-3-c {
  transform: translateX(28px) translateY(5px) rotate(11deg) scale(0.82);
  z-index: 2;
}
</style>
