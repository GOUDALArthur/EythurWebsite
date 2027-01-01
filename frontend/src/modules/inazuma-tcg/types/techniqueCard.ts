export interface TechniqueCard {
    id: number;

    imageUrl: string;
    isAvailable: boolean;

    techniqueId: number;
    rarityId: number;

    quantityObtained: number;
    quantityHeld: number;
    quantityBound?: number;
    quantityConsumed?: number;
    quantityReserved?: number;
    quantityLearnable?: number;
    quantityTradable?: number;
    quantityPublishable?: number;
    nextAvailableAt?: string | null;
}