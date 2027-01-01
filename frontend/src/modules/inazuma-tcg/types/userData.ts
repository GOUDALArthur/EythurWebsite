export interface UserData {
    userId: string;
    lockedGold: number | string;
    availableGold: number | string;
    gold: number | string;
    token: number | string;
    badge: number | string;
    createdAt: string;
}

export interface UserProfileInitialization extends UserData {
    created: boolean;
}
