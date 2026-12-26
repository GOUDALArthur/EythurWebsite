export interface Technique {
    id: number;
    name: string;
    description: string;
    power: number;
    blockade: boolean;
    longShot: boolean;
    chain: boolean;
    elementId: number;
    typeId: number;
    masteryId: number;
    learningTokenCost: number;
}
