import { apiCall } from '@/lib/api/api';
import type {
  AuctionDetailResponse,
  MarketAdsPage,
  MarketAlertsResponse,
  MarketBalance,
  MarketCatalog,
  MarketPreviewCard,
  MarketFilterState,
  MarketSort,
  MarketTab,
  MarketTechniqueInventoryItem,
  MarketTechniqueQty,
  TradeDetailResponse,
} from '../types/market';
import { buildMarketAdsQuery } from '../utils/market';

export async function fetchMarketBalance(signal?: AbortSignal): Promise<MarketBalance> {
  return apiCall('/inazuma/market/balance', { signal });
}

export async function fetchMarketCatalog(signal?: AbortSignal): Promise<MarketCatalog> {
  return apiCall('/inazuma/market/catalog', { signal });
}

export async function fetchMarketAlerts(signal?: AbortSignal): Promise<MarketAlertsResponse> {
  return apiCall('/inazuma/market/alerts', { signal });
}

export async function recheckMarketAds(ids: string[], filters: MarketFilterState): Promise<{
  serverTime: string;
  items: MarketAdsPage['items'];
  members: Record<MarketTab, string[]>;
}> {
  const qs = buildMarketAdsQuery({ tab: 'MARKET', sort: 'TIME_ASC', filters });
  return apiCall(`/inazuma/market/ads?${qs}&ids=${ids.join(',')}`);
}

export async function fetchMarketAds(
  params: {
    tab: MarketTab;
    sort: MarketSort;
    filters?: MarketFilterState;
    limit?: number;
    cursor?: string | null;
    anchor?: string | null;
    neighbors?: string[];
  },
  signal?: AbortSignal,
): Promise<MarketAdsPage> {
  const qs = buildMarketAdsQuery(params);
  return apiCall(`/inazuma/market/ads?${qs}`, { signal });
}

export async function issueMarketOperation(signal?: AbortSignal): Promise<{ operationId: string; serverTime: string; validMinutes:number; minimumMinutes:number; startLimitMinutes:number; endLimitMinutes:number }> {
  return apiCall('/inazuma/market/operations', {
    method: 'POST',
    body: '{}',
    signal,
  });
}

export async function setMarketFavorite(
  adId: string,
  favorite: boolean,
  operationId: string,
  signal?: AbortSignal,
): Promise<{ ok: boolean }> {
  return apiCall(`/inazuma/market/ads/${adId}/favorite`, {
    method: 'POST',
    body: JSON.stringify({ operationId, favorite }),
    signal,
  });
}

export async function fetchAuctionDetail(adId: string, signal?: AbortSignal): Promise<AuctionDetailResponse> {
  return apiCall(`/inazuma/market/auctions/${adId}`, { signal });
}

export async function fetchTradeDetail(adId: string, signal?: AbortSignal): Promise<TradeDetailResponse> {
  return apiCall(`/inazuma/market/trades/${adId}`, { signal });
}

export interface MarketCopy extends MarketPreviewCard {
  cardId:string
  locked:boolean
  availableAt:string|null
  instanceNumber:number
  isFavorite:boolean
}

export type TradeCardBlockReason = 'UNAVAILABLE' | 'ENGAGED' | 'COOLDOWN' | 'INCOMPATIBLE';
export type TradeTechniqueBlockReason = 'INSUFFICIENT' | 'INCOMPATIBLE' | 'CAPACITY';

export interface TradeSelectionCheckResponse {
  version: string;
  compatible: boolean;
  previouslyRejected: boolean;
  unavailable: Record<string, TradeCardBlockReason>;
  unavailableTechniques?: Record<string, TradeTechniqueBlockReason>;
}

export function inventory(): Promise<{
  lot: number;
  serverTime?: string;
  cards: MarketCopy[];
  techniques?: MarketTechniqueInventoryItem[];
}> {
  return apiCall('/inazuma/market/inventory');
}

export function checkTradeSelection(
  adId: string,
  cards: string[],
  signal?: AbortSignal,
  techniques?: MarketTechniqueQty[],
): Promise<TradeSelectionCheckResponse> {
  const payload: { cards: string[]; techniques?: MarketTechniqueQty[] } = { cards };
  if (techniques && techniques.length > 0) payload.techniques = techniques;
  return apiCall(`/inazuma/market/trades/${adId}/selection`, {
    method: 'POST',
    body: JSON.stringify(payload),
    signal,
  });
}

export function submitMarket(path:string, body:string):Promise<{ok:true}> {
  return apiCall('/inazuma/market/'+path,{method:'POST',body})
}
