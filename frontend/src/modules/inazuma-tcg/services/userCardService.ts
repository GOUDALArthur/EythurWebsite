import { stockIntent } from './stockIntent';
import { apiCall } from '@/lib/api/api';
import type { TechniqueLearning } from '../types/techniqueLearning';
import type { UserCard } from '../types/userCard';

import type { Appearance, Effect } from '../utils/fusion';

export function appearances(userId: string): Promise<Appearance[]> {
    return apiCall(`/inazuma/users/${userId}/cards/players/appearances`);
}

export function fuse(userId: string, request: {
    model: number; target: number; donors: number[]; favorites: number[]; effect: Effect
}): Promise<{ target: number }> {
    return apiCall(`/inazuma/users/${userId}/cards/players/fusion`, {
        method: 'POST', body: JSON.stringify(request)
    });
}

export async function fetchCard(cardId: number): Promise<UserCard> {
    return apiCall(`/inazuma/users/players/cards/${cardId}`);
}

export async function fetchInventoryByPlayerCardId(userId: string, playerCardId: number | string): Promise<UserCard[]> {
    return apiCall(`/inazuma/users/${userId}/players/cards/${playerCardId}`);
}

export async function setUserCardFavorite(userId: string, userCardId: number, isFavorite: boolean): Promise<Pick<UserCard, 'isFavorite'>> {
    return apiCall(`/inazuma/users/${userId}/cards/players/${userCardId}/favorite`, {
        method: 'PUT',
        body: JSON.stringify({ isFavorite }),
    });
}

export async function learnTechnique(userId: string, userCardId: number, techniqueCardId: number): Promise<TechniqueLearning> {
    return stockIntent(userId, `/inazuma/users/${userId}/cards/players/${userCardId}/technique-learnings/${techniqueCardId}`, {
        method: 'PUT',
    });
}

export function transferTechniques(userId: string, sourceId: number, targetId: number): Promise<UserCard[]> {
    return apiCall(`/inazuma/users/${userId}/cards/players/${sourceId}/transfers/${targetId}`, {
        method: 'POST',
    });
}
