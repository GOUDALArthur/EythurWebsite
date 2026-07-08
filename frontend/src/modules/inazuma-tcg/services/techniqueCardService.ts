import { apiCall } from '@/lib/api/api';

export async function fetchCards(onlyAvailable?: boolean): Promise<any[]> {
    const query = onlyAvailable === undefined ? '' : `?onlyAvailable=${onlyAvailable}`;
    return apiCall(`/inazuma/techniques/cards${query}`);
}

export async function fetchUserInventory(userId: string): Promise<any[]> {
    return apiCall(`/inazuma/techniques/cards/users/${userId}`);
}

