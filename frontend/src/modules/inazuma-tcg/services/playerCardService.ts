import { apiCall } from '@/lib/api/api';
import type { PlayerCard } from '../types/playerCard';

export async function fetchCards(onlyAvailable?: boolean): Promise<PlayerCard[]> {
    const query = onlyAvailable === undefined ? '' : `?onlyAvailable=${onlyAvailable}`;
    return apiCall(`/inazuma/players/cards${query}`);
}

export async function fetchCardsByPlayerId(playerId: number): Promise<PlayerCard[]> {
    return apiCall(`/inazuma/players/${playerId}/cards`);
}

export async function fetchUserInventory(userId: string): Promise<number[]> {
    return apiCall(`/inazuma/players/cards/users/${userId}`);
}

export async function fetchRecentUserCards(userId: string): Promise<PlayerCard[]> {
    return apiCall(`/inazuma/players/cards/users/${userId}/recent`);
}

export async function fetchUserInventoryByPlayerId(playerId: number, userId: string): Promise<number[]> {
    return apiCall(`/inazuma/players/${playerId}/cards/users/${userId}`);
}
