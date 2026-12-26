import { apiCall } from '@/lib/api/api';

export async function fetchCards(onlyAvailable?: boolean, userId?: string): Promise<any[]> {
    let query = onlyAvailable === undefined ? '' : `?onlyAvailable=${onlyAvailable}`;
    if (userId) {
        query += `${query ? '&' : '?'}userId=${userId}`;
    }
    return apiCall(`/inazuma/techniques/cards${query}`);
}

export async function fetchCardsByTechniqueId(techniqueId: number, userId?: string): Promise<any[]> {
    let query = userId ? `?userId=${userId}` : '';
    return apiCall(`/inazuma/techniques/${techniqueId}/cards${query}`);
}

