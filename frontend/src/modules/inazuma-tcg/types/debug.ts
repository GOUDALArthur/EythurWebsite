export interface DebugCard {
    id: number;
    label: string;
    quantity: number;
}

export interface DebugState {
    gold: number | string;
    token: number | string;
    playerCards: DebugCard[];
    techniqueCards: DebugCard[];
    userCards: { id: number; playerCardId: number }[];
}

export interface DebugTechnique {
    id: number;
    name: string;
    stepOne: number;
    stepTwo: number;
    masteryLevel: number;
    masteryProgress: number;
}

export interface DebugCollectionItem {
    cardId: number;
    quantity: number;
    condition?: string | null;
}

export interface DebugCollection {
    id?: number;
    version?: string;
    name: string;
    players: DebugCollectionItem[];
    techniques: DebugCollectionItem[];
    playerRewards: DebugCollectionItem[];
    techniqueRewards: DebugCollectionItem[];
}
