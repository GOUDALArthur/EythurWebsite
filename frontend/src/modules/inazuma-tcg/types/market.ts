export type MarketTab = 'MARKET' | 'MY_ADS' | 'MY_OFFERS' | 'FAVORITES';
export type MarketSort = 'TIME_ASC' | 'TIME_DESC' | 'PRICE_ASC' | 'PRICE_DESC' | 'LOT_ASC' | 'LOT_DESC';
export type MarketAdType = 'AUCTION' | 'TRADE';
export type MarketAdState = 'SCHEDULED' | 'ACTIVE' | 'AWAITING_DECISION';
export type MarketOwnershipFilter = 'OWNED' | 'MISSING';
export type MarketCardFamily = 'PLAYER' | 'TECHNIQUE';

export interface MarketFilterState {
  type: MarketAdType | null;
  family?: MarketCardFamily | null;
  minPrice: string;
  maxPrice: string;
  modelId: string | null;
  techniqueCardId?: string | null;
  techniqueId?: string | null;
  techniqueTypeIds?: string[];
  teamIds: string[];
  positionIds: string[];
  elementIds: string[];
  rarityIds: string[];
  expansionIds: string[];
  isFoil: boolean;
  isPrismatic: boolean;
  isFullArt: boolean;
  isUpgraded: boolean;
  isMaxed: boolean;
  ownership: MarketOwnershipFilter | null;
}

export interface MarketBalance {
  gold: string;
  lockedGold: string;
  availableGold: string;
  serverTime: string;
}

export interface MarketCatalogModel {
  id: string;
  title: string | null;
  general: number;
  strike: number;
  attack: number;
  defense: number;
  speed: number;
  physical: number;
  agility: number;
  imageUrl: string;
  isAvailable: boolean;
  canBeFullArt: boolean;
  playerId: string;
  rarityId: string | null;
  expansionId: string;
  teams: { teamId: string; teamOrder: number | null }[];
  techniquesIds: string[];
}

export interface MarketTechniqueCatalogModel {
  id: string;
  techniqueId: string;
  name: string;
  imageUrl: string;
  isAvailable: boolean;
  rarityId: string | null;
  expansionId: string | null;
  elementId: string | null;
  typeId: string | null;
  power: number | null;
  masteryId: string | null;
}

export interface MarketExpansion {
  id: string;
  name: string;
}

export interface MarketCatalog {
  models: MarketCatalogModel[];
  techniqueModels?: MarketTechniqueCatalogModel[];
  expansions: MarketExpansion[];
  ownedModelIds: string[];
  ownedTechniqueCardIds?: string[];
  discoveredTechniqueCardIds?: string[];
}

export interface MarketTechniqueQty {
  techniqueCardId: string;
  quantity: string;
}

export interface MarketTechniqueWish {
  techniqueCardId: string;
  quantity: string;
}

export interface MarketDetailTechniqueCard {
  techniqueCardId: string;
  techniqueId?: string;
  quantity: string;
}

export interface MarketTechniqueInventoryItem {
  techniqueCardId: string;
  techniqueId: string;
  rarityId: string | null;
  imageUrl: string;
  isAvailable: boolean;
  quantityObtained: number;
  quantityHeld: number;
  quantityBound: number;
  quantityConsumed: number;
  quantityReserved: number;
  quantityLearnable: number;
  quantityTradable: number;
  quantityPublishable: number;
  nextAvailableAt: string | null;
}

export interface MarketPreviewCard {
  family?: MarketCardFamily;
  modelId: string;
  techniqueCardId?: string;
  techniqueId?: string;
  quantity?: string;
  isFoil: boolean;
  isPrismatic: boolean;
  isFullArt: boolean;
  isUpgraded: boolean;
  isMaxed: boolean;
}

export interface MarketWish {
  modelId: string;
  quantity: string;
  isFoil: boolean;
  isPrismatic: boolean;
  isFullArt: boolean;
  isUpgraded: boolean;
  isMaxed: boolean;
}

export interface MarketAdSummary {
  id: string;
  version: string;
  type: MarketAdType;
  state: MarketAdState;
  beginAt: string;
  endAt: string;
  decisionAt?: string | null;
  isMine: boolean;
  isFavorite: boolean;
  canFavorite: boolean;
  ineligibleByHistory: boolean;
  displayPrice?: string | null;
  hasWishes: boolean;
  wishes?: MarketWish[];
  techniqueWishes?: MarketTechniqueWish[];
  cardCount: number;
  previewCards: MarketPreviewCard[];
  sellerActionRequired: boolean;
  participantAlertKeys: string[];
}

export interface MarketAdsPage {
  serverTime: string;
  tab: MarketTab;
  sort: MarketSort;
  items: MarketAdSummary[];
  nextCursor: string | null;
  reconstructed: boolean;
}

export interface MarketParticipantAlert {
  adId: string;
  keys: string[];
}

export interface MarketAlertsResponse {
  serverTime: string;
  sellerAdIds: string[];
  participantEvents: MarketParticipantAlert[];
  hasPendingNotices: boolean;
}

export interface MarketDetailTechnique {
  techniqueId: string;
  masteryLevel: number;
  masteryProgress: number;
}

export interface MarketDetailCard {
  techniqueCardId?: string;
  quantity?: string;
  modelId: string;
  matchesPlayed: string;
  isFoil: boolean;
  isPrismatic: boolean;
  isFullArt: boolean;
  isUpgraded: boolean;
  isMaxed: boolean;
  techniques: MarketDetailTechnique[];
  userCardId?: string;
}

export interface AuctionBidEntry {
  amount: string;
  createdAt: string;
  isMine: boolean;
  username?: string;
}

export interface AuctionDetailResponse {
  id: string;
  version: string;
  state: MarketAdState;
  serverTime: string;
  beginAt: string;
  endAt: string;
  decisionAt?: string;
  card?: MarketDetailCard | null;
  technique?: MarketDetailTechniqueCard | null;
  favoriteCount: string;
  isFavorite: boolean;
  isMine: boolean;
  isLeading: boolean;
  myAnonymous?: boolean;
  startingPrice: string;
  currentPrice: string | null;
  minimum: string | null;
  step: string;
  reserveReached: boolean;
  canBid: boolean;
  canCancel: boolean;
  canDecide: boolean;
  reservePrice?: string;
  autoReject?: boolean;
  resaleCooldownHours?: number;
  sellerName?: string;
  bids: AuctionBidEntry[];
}

export interface TradeOfferDetail {
  id: string;
  version: string;
  state: 'PENDING' | 'VALIDATED' | 'REJECTED' | 'ACCEPTED';
  createdAt: string;
  updatedAt: string;
  isMine: boolean;
  myAnonymous?: boolean;
  username?: string;
  canEdit: boolean;
  canWithdraw: boolean;
  canValidate: boolean;
  canAccept: boolean;
  canReject: boolean;
  cards: MarketDetailCard[];
  techniques?: MarketDetailTechniqueCard[];
}

export interface TradeDetailResponse {
  id: string;
  version: string;
  state: MarketAdState;
  serverTime: string;
  beginAt: string;
  endAt: string;
  decisionAt?: string;
  isMine: boolean;
  isParticipating: boolean;
  favoriteCount: string;
  isFavorite: boolean;
  sellerName?: string;
  canOffer: boolean;
  canCancel: boolean;
  canEditWishes: boolean;
  resaleCooldownHours?: number;
  cards: MarketDetailCard[];
  techniques?: MarketDetailTechniqueCard[];
  wishes: MarketWish[];
  techniqueWishes?: MarketTechniqueWish[];
  offers: TradeOfferDetail[];
}

export type MarketNoticeType = 'AUCTION_WON' | 'AUCTION_SOLD' | 'TRADE_COMPLETED' | 'AUCTION_UNSOLD';

export interface MarketNoticeItem {
  family: MarketCardFamily;
  modelId?: string;
  techniqueCardId?: string;
  quantity: string;
}

export interface MarketNoticePayload {
  payloadVersion?: number;
  items?: MarketNoticeItem[];
  givenItems?: MarketNoticeItem[];
  models: string[];
  amount?: string;
  given?: string[];
  role?: 'SELLER' | 'BUYER';
}

export interface MarketNotice {
  id: string;
  type: MarketNoticeType;
  createdAt: string;
  payload: MarketNoticePayload;
}

export interface MarketNoticesResponse {
  serverTime: string;
  notices: MarketNotice[];
  hasMore: boolean;
}

export type MarketRealtimeEventType =
  | 'ad.updated'
  | 'ad.removed'
  | 'ad.access_lost'
  | 'alerts.changed'
  | 'balance.changed'
  | 'inventory.changed'
  | 'lineups.changed'
  | 'notices.changed'
  | 'toast'
  | 'resync';

export interface MarketRealtimeEvent {
  id: string;
  type: MarketRealtimeEventType;
  adId?: string;
  adType?: MarketAdType;
  version?: string;
  state?: MarketAdState;
  offerId?: string;
  toastKind?: string;
  noticeIds?: string[];
  reason?: string;
  serverTime: string;
}

export interface MarketToastItem {
  id: string;
  dedupKey: string;
  kind: string;
  title: string;
  message: string;
  accent: 'yellow' | 'blue' | 'purple' | 'emerald' | 'rose';
  noticeId?: string;
  adId?: string;
  count?: number;
  createdAtMs: number;
}
