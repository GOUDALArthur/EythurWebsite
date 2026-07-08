import { PlayerVariant } from './playerVariant';
import { Rarity } from './rarity';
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
    power: number;

    imageUrl: string;
    isAvailable: boolean;
    isFullArt: boolean;

    player: PlayerVariant;
    rarity: Rarity;
    teams: CardTeam[];

    isObtained: boolean;
}