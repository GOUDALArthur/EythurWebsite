import { apiCall } from '@/lib/api/api';
import type { PlayerCard } from '../types/playerCard';

export async function fetchCards(onlyAvailable?: boolean): Promise<PlayerCard[]> {
    const query = onlyAvailable === undefined ? '' : `?onlyAvailable=${onlyAvailable}`;
    return apiCall(`/inazuma/players/cards${query}`);
}

export async function fetchUserInventory(userId: string): Promise<PlayerCard[]> {
    return apiCall(`/inazuma/players/cards/users/${userId}`);
}