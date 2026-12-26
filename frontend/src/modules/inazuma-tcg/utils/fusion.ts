import type { Cosmetics } from '../types/userCard';
import type { PlayerCard } from '../types/playerCard';

export type RenderedCard = PlayerCard & Partial<Cosmetics>;
export type Appearance = Cosmetics & { id: number; modelId: number; isLocked: boolean };
export const effects = { isFoil: 'Foil', isPrismatic: 'Prismatique', isFullArt: 'Full Art' };
export type Effect = keyof Cosmetics;

export function renderCard(card: PlayerCard, instance?: Cosmetics): RenderedCard {
  return {
    ...card,
    isFoil: !!instance?.isFoil,
    isFullArt: !!instance?.isFullArt,
    isPrismatic: !!instance?.isPrismatic,
  };
}

export function representative<T extends Cosmetics>(cards: T[]) {
  // Eight points per finish, then three bits for the tie-break.
  const score = (c: T) => 12 * Number(c.isFullArt) + 10 * Number(c.isFoil) + 9 * Number(c.isPrismatic);
  return cards.reduce<T | undefined>((best, c) => (!best || score(c) > score(best) ? c : best), undefined);
}

export function representatives(cards: Appearance[]) {
  const best = new Map<number, Appearance>();
  for (const card of cards) {
    const current = best.get(card.modelId);
    if (!current || representative([current, card]) === card) best.set(card.modelId, card);
  }
  return best;
}

export function eligible(c: Cosmetics & { isLocked: boolean; card: PlayerCard }) {
  return !c.isLocked && (!c.isFoil || !c.isPrismatic || (c.card.canBeFullArt && !c.isFullArt));
}

export function toggleSlot(slots: (number | null)[], id: number) {
  const index = slots.indexOf(id);
  const position = index < 0 ? slots.indexOf(null) : index;
  if (position >= 0) slots[position] = index < 0 ? id : null;
}
