import type { PlayerCard } from './playerCard';
import { TechniqueLearnt } from "./techniqueLearnt";

export interface Cosmetics {
    isFoil: boolean;
    isPrismatic: boolean;
    isFullArt: boolean;
}

export interface UserCard extends Cosmetics {
    id: number;
    card: PlayerCard;
    userId: string;
    isUpgraded: boolean;
    isMaxed: boolean;
    isFavorite: boolean;
    isLocked: boolean;
    obtainedAt: string;
    matchesPlayed: number | string;
    saleAvailableAt: string | null;
    techniquesLearnt: TechniqueLearnt[];
    instanceNumber: number;
}