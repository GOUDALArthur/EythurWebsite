import type { MarketTechniqueQty, MarketTechniqueInventoryItem } from '../types/market';

export const wishMax = 9223372036854775807n;

function formatInteger(n: bigint): string {
  return n.toString().replace(/\B(?=(\d{3})+(?!\d))/g, '\u202F');
}

export function validQuantity(value: string, maximum: bigint) {
  return /^[1-9][0-9]{0,18}$/.test(value) && BigInt(value) <= maximum;
}

export function describeQuantityError(
  raw: string,
  maximum: bigint,
  options?: { excluded?: boolean; mode?: 'publish' | 'offer' | 'wish' },
): string {
  if (options?.excluded) {
    return 'Cette édition figure déjà dans le lot adverse. Retirez cette ligne.';
  }
  if (maximum <= 0n) {
    return options?.mode === 'wish'
      ? 'Plafond de souhaits atteint. Retirez une ligne.'
      : 'Aucune unité disponible pour cette édition. Retirez cette ligne.';
  }
  const trimmed = raw.trim();
  if (!/^[1-9][0-9]{0,18}$/.test(trimmed)) {
    return maximum === 1n
      ? 'Indiquez 1 (seule unité disponible) ou retirez cette ligne.'
      : `Saisissez un entier de 1 à ${formatInteger(maximum)}.`;
  }
  if (BigInt(trimmed) > maximum) {
    return maximum === 1n
      ? 'Maximum 1 unité disponible pour cette édition.'
      : `Maximum ${formatInteger(maximum)} unités disponibles.`;
  }
  return '';
}

export function lotKey(rows: MarketTechniqueQty[]) {
  return rows.map(t => '|' + t.techniqueCardId + 'x' + t.quantity).sort().join('');
}

export function maximumFor(id: string, rows: MarketTechniqueQty[], stock: MarketTechniqueInventoryItem[],
  places: number, mode: 'publish' | 'offer' | 'wish') {
  if (mode === 'wish') return rows.length < places || rows.some(t => t.techniqueCardId === id) ? wishMax : 0n;
  const item = stock.find(t => t.techniqueCardId === id);
  if (!item?.isAvailable) return 0n;
  const remaining = rows.reduce((n, t) => t.techniqueCardId === id ? n : n - Number(t.quantity), places);
  return BigInt(Math.max(0, Math.min(remaining, mode === 'publish' ? item.quantityPublishable : item.quantityTradable)));
}
