export interface Lineup {
    id: number;
    title: string;
    isFavorite: boolean;
    isValid: boolean;
    userId: string;
    createdAt: string;
    modifiedAt: string | null;
}
