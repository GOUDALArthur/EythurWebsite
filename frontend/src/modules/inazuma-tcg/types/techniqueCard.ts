import { Technique } from './technique';
import { Rarity } from './rarity';

export interface TechniqueCard {
    id: number;

    imageUrl: string;
    isAvailable: boolean;

    technique: Technique;
    rarity: Rarity;

    isObtained: boolean;
}