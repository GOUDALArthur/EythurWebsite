import type { TechniqueCard } from '../types/techniqueCard';

export type LearningEmptyKind = 'available' | 'none_owned' | 'all_reserved' | 'unknown';

export interface LearningEmptyState {
  kind: LearningEmptyKind;
  message: string | null;
}

export const LEARNING_NONE_OWNED_MESSAGE = 'Aucun manuscrit possédé.';
export const LEARNING_ALL_RESERVED_MESSAGE = 'Tous vos manuscrits sont réservés sur le marché.';
export const LEARNING_UNKNOWN_UNAVAILABLE_MESSAGE = 'Aucun manuscrit utilisable pour le moment.';

function isNonNegativeInt(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value >= 0;
}

/**
 * Determines the learning panel empty-state message from the account's raw technique cards
 * BEFORE filtering to consumable editions, across all relevant editions of the technique.
 *
 * Never subtracts reservations twice: backend `quantityLearnable` already equals `held - reserved`
 * (keeping bound non-reserved units usable).
 */
export function resolveLearningEmptyState(
  cards: readonly Partial<TechniqueCard>[] | null | undefined,
  techniqueId?: number | null,
): LearningEmptyState {
  if (!Array.isArray(cards)) {
    return { kind: 'unknown', message: LEARNING_UNKNOWN_UNAVAILABLE_MESSAGE };
  }

  const relevant =
    techniqueId == null
      ? cards
      : cards.filter((card) => card.techniqueId === undefined || card.techniqueId === techniqueId);

  if (relevant.some((card) => isNonNegativeInt(card.quantityLearnable) && card.quantityLearnable > 0)) {
    return { kind: 'available', message: null };
  }

  let totalHeld = 0;
  let hasUnknown = false;
  let allHeldReserved = true;

  for (const card of relevant) {
    if (!isNonNegativeInt(card.quantityHeld)) {
      hasUnknown = true;
      continue;
    }
    totalHeld += card.quantityHeld;
    if (card.quantityHeld > 0) {
      if (!isNonNegativeInt(card.quantityReserved) || !isNonNegativeInt(card.quantityLearnable)) {
        hasUnknown = true;
        allHeldReserved = false;
      } else if (card.quantityReserved < card.quantityHeld) {
        allHeldReserved = false;
      }
    }
  }

  if (hasUnknown) {
    return { kind: 'unknown', message: LEARNING_UNKNOWN_UNAVAILABLE_MESSAGE };
  }
  if (totalHeld === 0) {
    return { kind: 'none_owned', message: LEARNING_NONE_OWNED_MESSAGE };
  }
  if (allHeldReserved) {
    return { kind: 'all_reserved', message: LEARNING_ALL_RESERVED_MESSAGE };
  }
  return { kind: 'unknown', message: LEARNING_UNKNOWN_UNAVAILABLE_MESSAGE };
}
