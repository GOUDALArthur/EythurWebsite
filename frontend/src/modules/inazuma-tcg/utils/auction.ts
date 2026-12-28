import type { AuctionDetailResponse } from '../types/market';
import type { PendingIntent } from './marketMutation';

export const MAX_SIGNED_BIGINT = 9223372036854775807n;

const STRICT_POSITIVE_INT_RE = /^[1-9]\d{0,18}$/;
const NON_NEGATIVE_INT_RE = /^(?:0|[1-9]\d{0,18})$/;

export function parseStrictPositiveBigInt(raw: string | null | undefined): bigint | null {
  if (typeof raw !== 'string') return null;
  const trimmed = raw.trim();
  if (!STRICT_POSITIVE_INT_RE.test(trimmed)) return null;
  const value = BigInt(trimmed);
  if (value <= 0n || value > MAX_SIGNED_BIGINT) return null;
  return value;
}

export function parseNonNegativeBigInt(raw: string | null | undefined): bigint | null {
  if (typeof raw !== 'string') return null;
  const trimmed = raw.trim();
  if (!NON_NEGATIVE_INT_RE.test(trimmed)) return null;
  const value = BigInt(trimmed);
  if (value < 0n || value > MAX_SIGNED_BIGINT) return null;
  return value;
}

/**
 * Exact integer mirror of MarketRules.nextPrice:
 * - First bid: startingPrice
 * - Subsequent bid: P + max(step, ceil(P * percent / 100))
 * Returns null if the resulting minimum exceeds signed 64-bit bigint (Long.MAX_VALUE).
 */
export function computeNextMinimum(
  currentPrice: string | null,
  startingPrice: string,
  step: string,
  percent = 5n,
): string | null {
  if (currentPrice === null) {
    const start = parseStrictPositiveBigInt(startingPrice);
    return start !== null ? start.toString() : null;
  }
  const price = parseStrictPositiveBigInt(currentPrice);
  const stepVal = parseStrictPositiveBigInt(step);
  if (price === null || stepVal === null || percent < 0n || percent > 100n) return null;
  const pctIncrement = (price * percent + 99n) / 100n;
  const delta = pctIncrement > stepVal ? pctIncrement : stepVal;
  const next = price + delta;
  if (next > MAX_SIGNED_BIGINT) return null;
  return next.toString();
}

export function canStepBidAmount(
  currentInput: string,
  minimum: string | null,
  direction: -1 | 1,
): boolean {
  const minVal = parseStrictPositiveBigInt(minimum);
  const current = parseStrictPositiveBigInt(currentInput);
  if (minVal === null || current === null) return false;
  if (direction === -1) return current > minVal;
  return current < MAX_SIGNED_BIGINT;
}

/**
 * Steps a valid positive integer bid amount by exact BigInt server step,
 * clamping to [minimum, MAX_SIGNED_BIGINT]. Never converts invalid input into a valid bid.
 */
export function stepBidAmount(
  currentInput: string,
  minimum: string | null,
  step: string,
  direction: -1 | 1,
): string | null {
  const minVal = parseStrictPositiveBigInt(minimum);
  const stepVal = parseStrictPositiveBigInt(step);
  const current = parseStrictPositiveBigInt(currentInput);
  if (minVal === null || stepVal === null || current === null) return null;

  if (direction === -1) {
    if (current <= minVal) return null;
    const next = current - stepVal;
    return (next < minVal ? minVal : next).toString();
  }

  if (current >= MAX_SIGNED_BIGINT) return null;
  const next = current + stepVal;
  return (next > MAX_SIGNED_BIGINT ? MAX_SIGNED_BIGINT : next).toString();
}

export type BidUnavailabilityReason =
  | 'ok'
  | 'busy'
  | 'pending'
  | 'phase_scheduled'
  | 'phase_decision'
  | 'boundary_expired'
  | 'seller'
  | 'leading'
  | 'price_limit'
  | 'balance_unknown'
  | 'ineligible'
  | 'invalid_amount'
  | 'below_minimum'
  | 'insufficient_gold';

export interface BidValidation {
  canSubmit: boolean;
  reason: BidUnavailabilityReason;
  amount: string | null;
}

export function evaluateBidInput(params: {
  input: string;
  detail: AuctionDetailResponse;
  availableGold: string | null;
  balanceKnown: boolean;
  countdownExpired: boolean;
  busy: boolean;
  hasPending: boolean;
}): BidValidation {
  const { input, detail, availableGold, balanceKnown, countdownExpired, busy, hasPending } = params;

  if (busy) return { canSubmit: false, reason: 'busy', amount: null };
  if (hasPending) return { canSubmit: false, reason: 'pending', amount: null };
  if (detail.isMine) return { canSubmit: false, reason: 'seller', amount: null };
  if (detail.state === 'SCHEDULED') return { canSubmit: false, reason: 'phase_scheduled', amount: null };
  if (detail.state === 'AWAITING_DECISION') return { canSubmit: false, reason: 'phase_decision', amount: null };
  if (countdownExpired) return { canSubmit: false, reason: 'boundary_expired', amount: null };
  if (detail.isLeading) return { canSubmit: false, reason: 'leading', amount: null };

  const minVal = parseStrictPositiveBigInt(detail.minimum);
  if (minVal === null) return { canSubmit: false, reason: 'price_limit', amount: null };

  const availVal = balanceKnown ? parseNonNegativeBigInt(availableGold) : null;
  if (availVal === null) return { canSubmit: false, reason: 'balance_unknown', amount: null };

  if (!detail.canBid) {
    if (availVal < minVal) return { canSubmit: false, reason: 'insufficient_gold', amount: null };
    return { canSubmit: false, reason: 'ineligible', amount: null };
  }

  const parsed = parseStrictPositiveBigInt(input);
  if (parsed === null) return { canSubmit: false, reason: 'invalid_amount', amount: null };
  if (parsed < minVal) return { canSubmit: false, reason: 'below_minimum', amount: null };
  if (parsed > availVal) return { canSubmit: false, reason: 'insufficient_gold', amount: null };

  return { canSubmit: true, reason: 'ok', amount: parsed.toString() };
}

export function anonymousPrefKey(accountId: string): string {
  return 'market.anonymous.' + accountId;
}

export function readAccountAnonymousPref(accountId: string, storage?: Storage): boolean {
  if (!accountId) return false;
  const store = storage ?? (typeof localStorage !== 'undefined' ? localStorage : undefined);
  if (!store) return false;
  try {
    return store.getItem(anonymousPrefKey(accountId)) === 'true';
  } catch {
    return false;
  }
}

export function writeAccountAnonymousPref(accountId: string, value: boolean, storage?: Storage): void {
  if (!accountId) return;
  const store = storage ?? (typeof localStorage !== 'undefined' ? localStorage : undefined);
  if (!store) return;
  try {
    store.setItem(anonymousPrefKey(accountId), String(value));
  } catch {
    // Ignore storage unavailability
  }
}

export function resolveBidAnonymity(
  detailMyAnonymous: boolean | undefined,
  accountId: string,
  storage?: Storage,
): { checked: boolean; locked: boolean } {
  if (typeof detailMyAnonymous === 'boolean') {
    return { checked: detailMyAnonymous, locked: true };
  }
  return { checked: readAccountAnonymousPref(accountId, storage), locked: false };
}

export function parsePendingBidAmount(pending: PendingIntent | undefined): string | null {
  if (!pending || !pending.path.endsWith('/bids')) return null;
  try {
    const parsed = JSON.parse(pending.body);
    return typeof parsed?.amount === 'string' ? parsed.amount : null;
  } catch {
    return null;
  }
}
