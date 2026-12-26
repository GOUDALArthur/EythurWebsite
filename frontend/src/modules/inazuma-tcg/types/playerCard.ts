import { CardTeam } from './cardTeam';

export interface PlayerCard {
    id: number;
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

    playerId: number;
    rarityId: number | null;
    teams: CardTeam[];
    techniquesIds: number[];

    isObtained: boolean;
}