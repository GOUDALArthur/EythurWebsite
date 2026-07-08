import { Position } from './position';
import { Element } from './element';
import { Player } from './player';
import { Technique } from './technique';

export interface PlayerVariant {
    id: number;
    nickname: string | null;
    position: Position;
    element: Element;
    secondPosition: Position | null;
    description: string | null;
    player: Player;
    techniques: Technique[];
}