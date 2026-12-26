import { BoosterFamily } from "./boosterFamily.ts";
import { BoosterGroup } from './boosterGroup';
import { BoosterLevel } from './boosterLevel';

export interface Booster {
    id: number;
    name: string;
    description: string;
    price: number | string;
    cssClass: string;
    groupOrder: number;
    playerNumber: number;
    techniqueNumber: number;
    tokenLowRange: number;
    tokenHighRange: number;
    group: BoosterGroup;
    level: BoosterLevel;
    family: BoosterFamily;
}