import { PlayerCard } from './playerCard';
import { TechniqueCard } from './techniqueCard';

export interface OpenedCard {
    type: 'Player' | 'Technique';
    player?: PlayerCard;
    technique?: TechniqueCard;
    rarityRank: number;
}

export interface BoosterOpeningResult {
    success: boolean;
    message: string;
    evolved: boolean[];
    earnedGold: number | string;
    availableGold: number | string;
    newGoldBalance: number | string;
    earnedToken: number | string;
    newTokenBalance: number | string;
    cards: OpenedCard[];
}