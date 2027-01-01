import { apiCall } from '@/lib/api/api';
import type { DebugCollection, DebugState, DebugTechnique } from '../types/debug';

const debugPath = '/inazuma/debug';

export function fetchDebugAccess(): Promise<{ allowed: boolean }> {
    return apiCall(`${debugPath}/access`);
}

export function fetchDebugState(): Promise<DebugState> {
    return apiCall(debugPath);
}

export function fetchDebugCollections(): Promise<DebugCollection[]> {
    return apiCall(`${debugPath}/collections`);
}

export function saveDebugCollection(collection: DebugCollection): Promise<DebugCollection> {
    const path = `${debugPath}/collections`;
    return apiCall(collection.id ? `${path}/${collection.id}` : path, {
        method: collection.id ? 'PUT' : 'POST',
        body: JSON.stringify(collection),
    });
}

export function fetchDebugTechniques(cardId: number): Promise<DebugTechnique[]> {
    return apiCall(`${debugPath}/players/${cardId}/techniques`);
}

function changeQuantity(path: string, quantity: number | string, method: 'POST' | 'PUT' = 'POST'): Promise<void> {
    return apiCall(`${debugPath}/${path}`, {
        method,
        body: JSON.stringify({ quantity }),
    });
}

export function changeDebugCurrency(currency: 'gold' | 'token', quantity: number | string): Promise<void> {
    return changeQuantity(`currencies/${currency}`, quantity);
}

export function addDebugPlayerCards(cardId: number, quantity: number): Promise<void> {
    return changeQuantity(`player-cards/${cardId}`, quantity);
}

export function changeDebugManuscripts(cardId: number, quantity: number): Promise<void> {
    return changeQuantity(`technique-cards/${cardId}`, quantity);
}

export function setDebugCurrency(currency: 'gold' | 'token', quantity: number | string): Promise<void> {
    return changeQuantity(`currencies/${currency}`, quantity, 'PUT');
}

export function setDebugManuscripts(cardId: number, quantity: number): Promise<void> {
    return changeQuantity(`technique-cards/${cardId}`, quantity, 'PUT');
}

export function removeDebugPlayerCard(cardId: number): Promise<void> {
    return apiCall(`${debugPath}/players/${cardId}`, { method: 'DELETE' });
}

export function setDebugMastery(cardId: number, techniqueId: number, masteryLevel: number, masteryProgress: number): Promise<void> {
    return apiCall(`${debugPath}/players/${cardId}/techniques/${techniqueId}`, {
        method: 'PUT',
        body: JSON.stringify({ masteryLevel, masteryProgress }),
    });
}
