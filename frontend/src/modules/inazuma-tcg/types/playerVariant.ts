import { Player } from './player';

export interface PlayerVariant {
    id: number;
    nickname: string | null;
    positionId: number;
    secondPositionId: number | null;
    description: string | null;
    player: Player;
    energy: number;
    endurance: number;
    recovery: number;
    fight: number;
    combativeness: number;
    ardor: number;
    techniquesIds: number[];
}