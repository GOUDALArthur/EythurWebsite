import type { MarketTechniqueQty, TradeDetailResponse, TradeOfferDetail } from '../types/market';
import type {
  MarketCopy,
  TradeCardBlockReason,
  TradeTechniqueBlockReason,
} from '../services/marketService';
import { classifyMutationPath, type PendingIntent } from './marketMutation';

export type TradeOfferSectionState = 'VALIDATED' | 'REJECTED' | 'PENDING';

export const TRADE_OFFER_SECTION_ORDER: readonly TradeOfferSectionState[] = [
  'VALIDATED',
  'REJECTED',
  'PENDING',
];

export const INCOMPATIBLE_COPY_MESSAGE =
  'Cet exemplaire ne peut pas être proposé dans cet échange.';

export const PREVIOUSLY_REJECTED_MESSAGE =
  'Cet ensemble d’exemplaires a déjà été refusé sur cette annonce.';

const POSITIVE_ID_RE = /^[1-9]\d{0,18}$/;

export function isValidDecimalId(raw: unknown): raw is string {
  return typeof raw === 'string' && POSITIVE_ID_RE.test(raw);
}

/**
 * Deduplicates and sorts positive decimal card IDs by exact BigInt ascending,
 * preserving exact decimal strings (including IDs > 2^53).
 */
export function normalizeCardIdSet(ids: readonly string[]): string[] {
  const unique = new Set<string>();
  for (const id of ids) {
    if (isValidDecimalId(id)) unique.add(id);
  }
  return Array.from(unique).sort((a, b) => {
    const ba = BigInt(a);
    const bb = BigInt(b);
    return ba < bb ? -1 : ba > bb ? 1 : 0;
  });
}

export function canonicalSelectionKey(ids: readonly string[]): string {
  return normalizeCardIdSet(ids).join(',');
}

export function sameCardIdSet(a: readonly string[], b: readonly string[]): boolean {
  const na = normalizeCardIdSet(a);
  const nb = normalizeCardIdSet(b);
  if (na.length !== nb.length) return false;
  for (let i = 0; i < na.length; i++) {
    if (na[i] !== nb[i]) return false;
  }
  return true;
}

/**
 * Splits a list of candidate userCardIds into bounded non-empty batches of size <= limit.
 */
export function chunkCardIds(ids: readonly string[], limit: number): string[][] {
  const safeLimit = Math.max(1, Math.floor(limit) || 1);
  const clean = normalizeCardIdSet(ids);
  const batches: string[][] = [];
  for (let i = 0; i < clean.length; i += safeLimit) {
    batches.push(clean.slice(i, i + safeLimit));
  }
  return batches;
}

export interface TradeOfferSection {
  state: TradeOfferSectionState;
  offers: TradeOfferDetail[];
  hasMine: boolean;
  defaultOpen: boolean;
  ariaLabelExpand: string;
  ariaLabelCollapse: string;
}

/**
 * Groups trade offers into the 3 stacked sections (VALIDATED, REJECTED, PENDING),
 * omitting empty sections and never exposing a persistent ACCEPTED section.
 * Deduplicates by offer.id and places ALL personal offers first within each section
 * while preserving relative stability.
 */
export function groupTradeOffers(offers: readonly TradeOfferDetail[]): TradeOfferSection[] {
  const seen = new Set<string>();
  const buckets: Record<TradeOfferSectionState, TradeOfferDetail[]> = {
    VALIDATED: [],
    REJECTED: [],
    PENDING: [],
  };

  for (const offer of offers) {
    if (!offer || seen.has(offer.id)) continue;
    seen.add(offer.id);
    if (offer.state === 'VALIDATED' || offer.state === 'REJECTED' || offer.state === 'PENDING') {
      buckets[offer.state].push(offer);
    }
  }

  const sections: TradeOfferSection[] = [];
  for (const state of TRADE_OFFER_SECTION_ORDER) {
    const list = buckets[state];
    if (list.length === 0) continue;
    const mine = list.filter((o) => o.isMine);
    const others = list.filter((o) => !o.isMine);
    const ordered = [...mine, ...others];
    const hasMine = mine.length > 0;
    const defaultOpen = state === 'VALIDATED' || hasMine;
    const meta =
      state === 'VALIDATED'
        ? {
            ariaLabelExpand: 'Déplier les offres validées',
            ariaLabelCollapse: 'Replier les offres validées',
          }
        : state === 'REJECTED'
          ? {
              ariaLabelExpand: 'Déplier les offres refusées',
              ariaLabelCollapse: 'Replier les offres refusées',
            }
          : {
              ariaLabelExpand: 'Déplier les offres en attente',
              ariaLabelCollapse: 'Replier les offres en attente',
            };
    sections.push({
      state,
      offers: ordered,
      hasMine,
      defaultOpen,
      ...meta,
    });
  }
  return sections;
}

/**
 * Computes expanded states for the 3 sections while preserving any manual user toggles
 * across simple server re-reads.
 */
export function resolveSectionExpandedState(
  sections: readonly TradeOfferSection[],
  previous: Partial<Record<TradeOfferSectionState, boolean>>,
  manualToggles: ReadonlySet<TradeOfferSectionState>,
): Record<TradeOfferSectionState, boolean> {
  const next: Record<TradeOfferSectionState, boolean> = {
    VALIDATED: previous.VALIDATED ?? true,
    REJECTED: previous.REJECTED ?? false,
    PENDING: previous.PENDING ?? false,
  };
  for (const sec of sections) {
    if (manualToggles.has(sec.state)) continue;
    if (previous[sec.state] === undefined) {
      next[sec.state] = sec.defaultOpen;
    } else if (sec.hasMine && previous[sec.state] === false) {
      // Auto-open if a personal offer newly appeared and user never manually collapsed it.
      next[sec.state] = true;
    }
  }
  return next;
}

/**
 * Formats an unavailability reason for a copy inside a trade offer proposal.
 * CRITICAL: resale cooldown (sale_available_at) NEVER blocks a trade offer!
 * Never reveals lineup membership, other pending offers, seller identity, or history.
 */
export function formatTradeCopyBlockReason(
  copy: MarketCopy | undefined,
  knownModel: boolean,
  serverBlock: TradeCardBlockReason | undefined,
): { blocked: boolean; icon: 'lock' | 'ban' | 'none'; tooltip: string } {
  if (!copy || !knownModel) {
    return { blocked: true, icon: 'ban', tooltip: 'Exemplaire indisponible.' };
  }
  if (copy.locked || serverBlock === 'ENGAGED') {
    return { blocked: true, icon: 'lock', tooltip: 'Verrouillé' };
  }
  if (serverBlock === 'INCOMPATIBLE') {
    return { blocked: true, icon: 'ban', tooltip: INCOMPATIBLE_COPY_MESSAGE };
  }
  if (serverBlock === 'UNAVAILABLE') {
    return { blocked: true, icon: 'ban', tooltip: 'Exemplaire indisponible.' };
  }
  // COOLDOWN or no block -> eligible in trade offers!
  return { blocked: false, icon: 'none', tooltip: '' };
}

/**
 * Formats a server-reported unavailability reason for a technique line in a trade offer.
 * CRITICAL: Never reveals the seller's stock or cumulative count for CAPACITY.
 */
export function formatTradeTechniqueBlockReason(
  serverBlock: TradeTechniqueBlockReason | undefined,
): { blocked: boolean; message: string } {
  if (serverBlock === 'CAPACITY') {
    return {
      blocked: true,
      message: 'Cette quantité ne peut pas être reçue dans cet échange.',
    };
  }
  if (serverBlock === 'INSUFFICIENT') {
    return {
      blocked: true,
      message: 'Stock disponible insuffisant pour cette édition.',
    };
  }
  if (serverBlock === 'INCOMPATIBLE') {
    return {
      blocked: true,
      message: 'Cette édition figure déjà dans le lot adverse.',
    };
  }
  return { blocked: false, message: '' };
}

const VALID_TECH_BLOCKS = new Set<TradeTechniqueBlockReason>([
  'INSUFFICIENT',
  'INCOMPATIBLE',
  'CAPACITY',
]);

export function normalizeUnavailableTechniques(
  raw: Record<string, TradeTechniqueBlockReason> | undefined | null,
): Record<string, TradeTechniqueBlockReason> {
  const result: Record<string, TradeTechniqueBlockReason> = {};
  if (!raw || typeof raw !== 'object') return result;
  for (const [key, value] of Object.entries(raw)) {
    if (isValidDecimalId(key) && VALID_TECH_BLOCKS.has(value)) {
      result[key] = value;
    }
  }
  return result;
}

export function hasBlockedTechniqueRow(
  rows: readonly MarketTechniqueQty[],
  serverBlocks: Readonly<Record<string, TradeTechniqueBlockReason>>,
): boolean {
  return rows.some((row) => formatTradeTechniqueBlockReason(serverBlocks[row.techniqueCardId]).blocked);
}

export type TradeSubmitUnavailabilityReason =
  | 'ok'
  | 'busy'
  | 'pending'
  | 'countdown_expired'
  | 'not_active'
  | 'cannot_offer'
  | 'cannot_edit'
  | 'empty'
  | 'over_limit'
  | 'copy_blocked'
  | 'technique_invalid'
  | 'technique_blocked'
  | 'checking'
  | 'check_error'
  | 'check_stale'
  | 'seller_lot_incompatible'
  | 'previously_rejected'
  | 'unchanged';

export interface TradeOfferValidation {
  canSubmit: boolean;
  reason: TradeSubmitUnavailabilityReason;
  message: string;
}

export function evaluateTradeOfferSubmit(params: {
  mode: 'create' | 'edit';
  detail: TradeDetailResponse;
  editingOffer: TradeOfferDetail | null;
  techniqueUnits?: number;
  techniqueKey?: string;
  initialTechniqueKey?: string;
  selectedIds: readonly string[];
  initialIds: readonly string[];
  lotLimit: number;
  hasBlockedSelectedCopy: boolean;
  hasInvalidTechniqueInput?: boolean;
  hasServerBlockedTechnique?: boolean;
  exactCheckStatus: 'idle' | 'checking' | 'done' | 'error';
  exactCheckKey: string;
  exactCheckVersion: string;
  compatible: boolean | null;
  previouslyRejected: boolean;
  busy: boolean;
  hasPending: boolean;
  countdownExpired: boolean;
}): TradeOfferValidation {
  const {
    mode,
    detail,
    editingOffer,
    techniqueUnits = 0, techniqueKey = '', initialTechniqueKey = '',
    selectedIds,
    initialIds,
    lotLimit,
    hasBlockedSelectedCopy,
    hasInvalidTechniqueInput = false,
    hasServerBlockedTechnique = false,
    exactCheckStatus,
    exactCheckKey,
    exactCheckVersion,
    compatible,
    previouslyRejected,
    busy,
    hasPending,
    countdownExpired,
  } = params;

  if (busy) return { canSubmit: false, reason: 'busy', message: 'Envoi en cours…' };
  if (hasPending) {
    return { canSubmit: false, reason: 'pending', message: 'Résolvez d’abord l’envoi précédent.' };
  }
  if (countdownExpired) {
    return {
      canSubmit: false,
      reason: 'countdown_expired',
      message: 'Échéance atteinte · actualisation en cours…',
    };
  }
  if (detail.state !== 'ACTIVE' || detail.isMine) {
    return { canSubmit: false, reason: 'not_active', message: 'Les propositions ne sont plus ouvertes.' };
  }
  if (mode === 'create' && !detail.canOffer) {
    return { canSubmit: false, reason: 'cannot_offer', message: 'Proposition indisponible sur cette annonce.' };
  }
  if (mode === 'edit' && (!editingOffer || !editingOffer.canEdit)) {
    return { canSubmit: false, reason: 'cannot_edit', message: 'Cette offre n’est plus modifiable.' };
  }

  const normalized = normalizeCardIdSet(selectedIds);
  if (normalized.length + techniqueUnits === 0) {
    return { canSubmit: false, reason: 'empty', message: 'Sélectionnez au moins un exemplaire.' };
  }
  if (normalized.length + techniqueUnits > lotLimit) {
    return {
      canSubmit: false,
      reason: 'over_limit',
      message: `Maximum ${lotLimit} exemplaires par proposition.`,
    };
  }
  if (hasInvalidTechniqueInput) {
    return {
      canSubmit: false,
      reason: 'technique_invalid',
      message: 'Corrigez les quantités invalides avant d’envoyer.',
    };
  }
  if (hasBlockedSelectedCopy) {
    return {
      canSubmit: false,
      reason: 'copy_blocked',
      message: 'Corrigez ou retirez les lignes indisponibles de votre sélection.',
    };
  }
  if (mode === 'edit' && sameCardIdSet(normalized, initialIds) && techniqueKey === initialTechniqueKey) {
    return {
      canSubmit: false,
      reason: 'unchanged',
      message: 'Modifiez au moins un exemplaire avant d’enregistrer.',
    };
  }
  if (exactCheckStatus === 'checking') {
    return {
      canSubmit: false,
      reason: 'checking',
      message: 'Vérification de votre sélection en cours…',
    };
  }
  if (exactCheckStatus === 'error') {
    return {
      canSubmit: false,
      reason: 'check_error',
      message: 'Impossible de vérifier votre sélection. Réessayez.',
    };
  }
  const currentKey = normalized.join(',') + techniqueKey;
  if (
    exactCheckStatus !== 'done' ||
    exactCheckKey !== currentKey ||
    exactCheckVersion !== detail.version
  ) {
    return {
      canSubmit: false,
      reason: 'check_stale',
      message: 'Vérification de votre sélection en attente…',
    };
  }
  if (compatible === false) {
    return {
      canSubmit: false,
      reason: 'seller_lot_incompatible',
      message: 'Cet échange est impossible avec au moins un exemplaire du lot proposé.',
    };
  }
  if (hasServerBlockedTechnique) {
    return {
      canSubmit: false,
      reason: 'technique_blocked',
      message: 'Corrigez ou retirez les techniques indisponibles de votre sélection.',
    };
  }
  if (previouslyRejected) {
    return {
      canSubmit: false,
      reason: 'previously_rejected',
      message: PREVIOUSLY_REJECTED_MESSAGE,
    };
  }
  return { canSubmit: true, reason: 'ok', message: '' };
}

export function describePendingTradeOfferAction(
  scope: string,
  pending: PendingIntent | undefined,
): string | null {
  if (!pending) return null;
  const desc = classifyMutationPath(scope, pending.path);
  if (!desc || desc.adType !== 'TRADE') return null;
  switch (desc.action) {
    case 'trade_offer_create':
      return 'Envoi de votre proposition d’échange';
    case 'trade_offer_edit':
      return `Modification de votre offre #${desc.offerId}`;
    case 'trade_offer_withdraw':
      return `Retrait de votre offre #${desc.offerId}`;
    case 'trade_offer_validate':
      return `Validation de l’offre #${desc.offerId}`;
    case 'trade_offer_reject':
      return `Refus de l’offre #${desc.offerId}`;
    case 'trade_offer_accept':
      return `Acceptation de l’offre #${desc.offerId}`;
    default:
      return null;
  }
}

export function isTradeOfferPending(scope: string, pending: PendingIntent | undefined): boolean {
  return describePendingTradeOfferAction(scope, pending) !== null;
}
