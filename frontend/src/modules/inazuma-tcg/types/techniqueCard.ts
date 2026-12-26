export interface TechniqueCard {
    id: number;

    imageUrl: string;
    isAvailable: boolean;

    techniqueId: number;
    rarityId: number;

    quantityObtained: number;
    quantityHeld: number;
}