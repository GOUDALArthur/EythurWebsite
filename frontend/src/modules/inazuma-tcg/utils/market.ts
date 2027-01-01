import type {
  AuctionDetailResponse,
  MarketAdState,
  MarketFilterState,
  MarketSort,
  MarketTab,
  TradeDetailResponse,
} from '../types/market';

export function defaultMarketFilters(): MarketFilterState {
  return {
    type: null,
    minPrice: '',
    maxPrice: '',
    modelId: null,
    teamIds: [],
    positionIds: [],
    elementIds: [],
    rarityIds: [],
    expansionIds: [],
    isFoil: false,
    isPrismatic: false,
    isFullArt: false,
    isUpgraded: false,
    isMaxed: false,
    ownership: null,
  };
}

export function defaultMarketSorts(): Record<MarketTab, MarketSort> {
  return {
    MARKET: 'TIME_ASC',
    MY_ADS: 'TIME_ASC',
    MY_OFFERS: 'TIME_ASC',
    FAVORITES: 'TIME_ASC',
  };
}

/**
 * Formats an exact non-negative decimal integer string with French narrow spaces
 * without ever converting to IEEE-754 Number.
 */
export function formatExactAmount(raw: string | number | bigint | null | undefined): string {
  if (raw === null || raw === undefined) return '0';
  const str = typeof raw === 'bigint' ? raw.toString() : String(raw).trim();
  const match = /^(-?)(\d+)$/.exec(str);
  if (!match) return str;
  const [, sign, digits] = match;
  const trimmed = digits.replace(/^0+(?=\d)/, '');
  const grouped = trimmed.replace(/\B(?=(\d{3})+(?!\d))/g, '\u202F');
  return sign + grouped;
}

export function formatMarketBalance(availableGold: string, lockedGold: string): string {
  const available = formatExactAmount(availableGold);
  const locked = formatExactAmount(lockedGold);
  return locked === '0' ? available : `${available} (${locked})`;
}

export function validatePriceBounds(minPrice: string, maxPrice: string): string | null {
  const min = minPrice.trim();
  const max = maxPrice.trim();
  if (min && !/^[1-9]\d{0,18}$/.test(min)) return 'Prix minimum invalide (entier strictement positif).';
  if (max && !/^[1-9]\d{0,18}$/.test(max)) return 'Prix maximum invalide (entier strictement positif).';
  if (min && max && BigInt(min) > BigInt(max)) {
    return 'Le prix minimum ne peut pas dépasser le prix maximum.';
  }
  return null;
}

export interface ClockSync {
  serverMs: number;
  monoMs: number;
}

export function createClockSync(serverTimeIso: string, monoMs: number): ClockSync {
  const parsed = Date.parse(serverTimeIso);
  return { serverMs: Number.isNaN(parsed) ? Date.now() : parsed, monoMs };
}

export function getSyncedServerNow(sync: ClockSync | null, monoMs: number): number {
  if (!sync) return Date.now();
  return sync.serverMs + Math.max(0, monoMs - sync.monoMs);
}

export interface CountdownView {
  phase: MarketAdState | 'EXPIRED';
  prefix: string;
  formatted: string;
  remainingMs: number;
  boundaryCrossed: boolean;
}

export function formatDurationCompact(ms: number): string {
  const totalSeconds = Math.max(0, Math.floor(ms / 1000));
  const hours = Math.floor(totalSeconds / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = totalSeconds % 60;
  const pad = (n: number) => String(n).padStart(2, '0');
  if (hours >= 24) {
    const days = Math.floor(hours / 24);
    const remHours = hours % 24;
    return `${days}j ${pad(remHours)}h ${pad(minutes)}m`;
  }
  if (hours > 0) return `${hours}h ${pad(minutes)}m ${pad(seconds)}s`;
  if (minutes > 0) return `${minutes}m ${pad(seconds)}s`;
  return `${seconds}s`;
}

export function computeCountdown(
  ad: { state: MarketAdState; beginAt: string; endAt: string; decisionAt?: string | null },
  serverNowMs: number,
): CountdownView {
  const beginMs = Date.parse(ad.beginAt);
  const endMs = Date.parse(ad.endAt);
  const decisionMs = ad.decisionAt ? Date.parse(ad.decisionAt) : NaN;

  if (ad.state === 'SCHEDULED') {
    if (serverNowMs < beginMs) {
      const remainingMs = beginMs - serverNowMs;
      return {
        phase: 'SCHEDULED',
        prefix: 'Ouvre dans',
        formatted: formatDurationCompact(remainingMs),
        remainingMs,
        boundaryCrossed: false,
      };
    }
    if (serverNowMs < endMs) {
      const remainingMs = endMs - serverNowMs;
      return {
        phase: 'ACTIVE',
        prefix: 'Fin dans',
        formatted: formatDurationCompact(remainingMs),
        remainingMs,
        boundaryCrossed: true,
      };
    }
    return { phase: 'EXPIRED', prefix: '', formatted: '0s', remainingMs: 0, boundaryCrossed: true };
  }

  if (ad.state === 'ACTIVE') {
    if (serverNowMs < endMs) {
      const remainingMs = endMs - serverNowMs;
      return {
        phase: 'ACTIVE',
        prefix: 'Fin dans',
        formatted: formatDurationCompact(remainingMs),
        remainingMs,
        boundaryCrossed: false,
      };
    }
    return { phase: 'EXPIRED', prefix: '', formatted: '0s', remainingMs: 0, boundaryCrossed: true };
  }

  // AWAITING_DECISION
  if (!Number.isNaN(decisionMs) && serverNowMs < decisionMs) {
    const remainingMs = decisionMs - serverNowMs;
    return {
      phase: 'AWAITING_DECISION',
      prefix: 'Décision',
      formatted: formatDurationCompact(remainingMs),
      remainingMs,
      boundaryCrossed: false,
    };
  }
  return { phase: 'EXPIRED', prefix: '', formatted: '0s', remainingMs: 0, boundaryCrossed: true };
}

export function unitCount(cards: readonly { quantity?: string }[]) {
  return cards.reduce((sum, card) => sum + Number(card.quantity ?? '1'), 0);
}

export function techniquePreviews(rows: readonly { techniqueCardId: string; quantity: string }[] = []) {
  return rows.map(row => ({
    ...row, family: 'TECHNIQUE' as const, modelId: row.techniqueCardId,
    isFullArt: false, isFoil: false, isPrismatic: false, isUpgraded: false, isMaxed: false,
  }));
}

export interface SortableCardSpec {
  techniqueCardId?: string;
  modelId: string;
  isFullArt: boolean;
  isFoil: boolean;
  isPrismatic: boolean;
}

/**
 * Orders cards for the 3-card fan and the full trade detail grid:
 * rarity rank DESC (missing rarity last), Full Art, Foil, Prismatic, stable index.
 */
export function sortMarketCards<T extends SortableCardSpec>(
  cards: T[],
  rarityRankByModelId: ReadonlyMap<string, number | null>,
): T[] {
  return cards
    .map((card, index) => ({ card, index }))
    .sort((a, b) => {
      const ra = rarityRankByModelId.get(a.card.techniqueCardId ? 'T:' + a.card.techniqueCardId : a.card.modelId);
      const rb = rarityRankByModelId.get(b.card.techniqueCardId ? 'T:' + b.card.techniqueCardId : b.card.modelId);
      const rankA = ra === null || ra === undefined ? -Infinity : ra;
      const rankB = rb === null || rb === undefined ? -Infinity : rb;
      if (rankB !== rankA) return rankB - rankA;
      const fa = Number(b.card.isFullArt) - Number(a.card.isFullArt);
      if (fa !== 0) return fa;
      const fl = Number(b.card.isFoil) - Number(a.card.isFoil);
      if (fl !== 0) return fl;
      const pr = Number(b.card.isPrismatic) - Number(a.card.isPrismatic);
      if (pr !== 0) return pr;
      return a.index - b.index;
    })
    .map((entry) => entry.card);
}

/**
 * Computes the exact participant alert keys that are actually visible in a rendered detail payload.
 * Events arriving after fetch/before render are NOT included and therefore stay unread.
 */
export function extractAuctionDetailAlertKeys(detail: AuctionDetailResponse): string[] {
  if (detail.isMine) return [];
  const keys: string[] = [];
  const myBids = detail.bids.filter((b) => b.isMine);
  if (detail.state === 'ACTIVE' && !detail.isLeading && myBids.length > 0) {
    let maxBid = BigInt(myBids[0].amount);
    for (let i = 1; i < myBids.length; i++) {
      const amt = BigInt(myBids[i].amount);
      if (amt > maxBid) maxBid = amt;
    }
    keys.push(`ad:${detail.id}:outbid:${maxBid.toString()}`);
  }
  if (detail.state === 'AWAITING_DECISION' && detail.isLeading) {
    keys.push(`ad:${detail.id}:decision`);
  }
  return keys;
}

export function extractTradeDetailAlertKeys(detail: TradeDetailResponse): string[] {
  if (detail.isMine) return [];
  const keys: string[] = [];
  let hasValidated = false;
  for (const offer of detail.offers) {
    if (!offer.isMine) continue;
    if (offer.state === 'VALIDATED' || offer.state === 'REJECTED') {
      keys.push(`ad:${detail.id}:offer:${offer.id}:${offer.state}`);
      if (offer.state === 'VALIDATED') hasValidated = true;
    }
  }
  if (detail.state === 'AWAITING_DECISION' && hasValidated) {
    keys.push(`ad:${detail.id}:decision`);
  }
  return keys;
}

export interface PersistedSessionPrefs {
  filters: MarketFilterState;
  sorts: Record<MarketTab, MarketSort>;
}

const SESSION_PREFIX = 'inazuma.market.session.v1.';
const READS_PREFIX = 'inazuma.market.reads.v1.';
const MAX_READ_KEYS = 500;

export function loadSessionPrefs(accountId: string, storage?: Storage): PersistedSessionPrefs {
  const fallback: PersistedSessionPrefs = {
    filters: defaultMarketFilters(),
    sorts: defaultMarketSorts(),
  };
  try {
    const store = storage ?? (typeof sessionStorage !== 'undefined' ? sessionStorage : undefined);
    if (!store || !accountId) return fallback;
    const raw = store.getItem(SESSION_PREFIX + accountId);
    if (!raw) return fallback;
    const parsed = JSON.parse(raw);
    return {
      filters: { ...defaultMarketFilters(), ...(parsed?.filters ?? {}) },
      sorts: { ...defaultMarketSorts(), ...(parsed?.sorts ?? {}) },
    };
  } catch {
    return fallback;
  }
}

export function saveSessionPrefs(accountId: string, prefs: PersistedSessionPrefs, storage?: Storage): void {
  try {
    const store = storage ?? (typeof sessionStorage !== 'undefined' ? sessionStorage : undefined);
    if (!store || !accountId) return;
    store.setItem(SESSION_PREFIX + accountId, JSON.stringify(prefs));
  } catch {
    // Ignore storage quota errors
  }
}

export function loadReadAlertKeys(accountId: string, storage?: Storage): Set<string> {
  try {
    const store = storage ?? (typeof localStorage !== 'undefined' ? localStorage : undefined);
    if (!store || !accountId) return new Set();
    const raw = store.getItem(READS_PREFIX + accountId);
    if (!raw) return new Set();
    const parsed = JSON.parse(raw);
    if (!Array.isArray(parsed)) return new Set();
    return new Set(parsed.filter((item): item is string => typeof item === 'string'));
  } catch {
    return new Set();
  }
}

export function saveReadAlertKeys(accountId: string, keys: Set<string>, storage?: Storage): void {
  try {
    const store = storage ?? (typeof localStorage !== 'undefined' ? localStorage : undefined);
    if (!store || !accountId) return;
    const arr = Array.from(keys);
    const trimmed = arr.length > MAX_READ_KEYS ? arr.slice(arr.length - MAX_READ_KEYS) : arr;
    store.setItem(READS_PREFIX + accountId, JSON.stringify(trimmed));
  } catch {
    // Ignore storage quota errors
  }
}

export function hasActivePublicFilters(filters: MarketFilterState): boolean {
  return (
    filters.type !== null ||
    Boolean(filters.family) ||
    filters.minPrice.trim() !== '' ||
    filters.maxPrice.trim() !== '' ||
    filters.modelId !== null ||
    Boolean(filters.techniqueCardId) ||
    Boolean(filters.techniqueId) ||
    Boolean(filters.techniqueTypeIds && filters.techniqueTypeIds.length > 0) ||
    filters.teamIds.length > 0 ||
    filters.positionIds.length > 0 ||
    filters.elementIds.length > 0 ||
    filters.rarityIds.length > 0 ||
    filters.expansionIds.length > 0 ||
    filters.isFoil ||
    filters.isPrismatic ||
    filters.isFullArt ||
    filters.isUpgraded ||
    filters.isMaxed ||
    filters.ownership !== null
  );
}

/**
 * Builds the query string for GET /api/inazuma/market/ads.
 * Public filters are strictly omitted for non-MARKET tabs.
 */
export function buildMarketAdsQuery(params: {
  tab: MarketTab;
  sort: MarketSort;
  filters?: MarketFilterState;
  limit?: number;
  cursor?: string | null;
  anchor?: string | null;
  neighbors?: string[];
}): string {
  const q = new URLSearchParams();
  q.set('tab', params.tab);
  q.set('sort', params.sort);
  if (params.limit) q.set('limit', String(params.limit));
  if (params.cursor) q.set('cursor', params.cursor);
  if (params.anchor) q.set('anchor', params.anchor);
  if (params.neighbors && params.neighbors.length > 0) q.set('neighbors', params.neighbors.join(','));

  if (params.tab === 'MARKET' && params.filters) {
    const f = params.filters;
    if (f.type) q.set('type', f.type);
    if (f.family) q.set('family', f.family);
    if (f.type !== 'TRADE') {
      if (f.minPrice.trim()) q.set('minPrice', f.minPrice.trim());
      if (f.maxPrice.trim()) q.set('maxPrice', f.maxPrice.trim());
    }
    if (f.modelId) q.set('modelId', f.modelId);
    if (f.techniqueCardId) q.set('techniqueCardId', f.techniqueCardId);
    if (f.techniqueId) q.set('techniqueId', f.techniqueId);
    if (f.techniqueTypeIds && f.techniqueTypeIds.length) q.set('techniqueTypeIds', f.techniqueTypeIds.join(','));
    if (f.teamIds.length) q.set('teamIds', f.teamIds.join(','));
    if (f.positionIds.length) q.set('positionIds', f.positionIds.join(','));
    if (f.elementIds.length) q.set('elementIds', f.elementIds.join(','));
    if (f.rarityIds.length) q.set('rarityIds', f.rarityIds.join(','));
    if (f.expansionIds.length) q.set('expansionIds', f.expansionIds.join(','));
    if (f.isFoil) q.set('isFoil', 'true');
    if (f.isPrismatic) q.set('isPrismatic', 'true');
    if (f.isFullArt) q.set('isFullArt', 'true');
    if (f.isUpgraded) q.set('isUpgraded', 'true');
    if (f.isMaxed) q.set('isMaxed', 'true');
    if (f.ownership) q.set('ownership', f.ownership);
  }
  return q.toString();
}
