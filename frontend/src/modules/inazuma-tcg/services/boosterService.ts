import { apiCall } from '@/lib/api/api';
import type { Booster } from '../types/booster';
import type { BoosterOpeningResult } from '../types/boosterOpeningResult';

export async function fetchBoosters(): Promise<Booster[]> {
    return apiCall('/inazuma/boosters');
}

export const openBooster = async (boosterId: number): Promise<BoosterOpeningResult> => {
    return apiCall(`/inazuma/boosters/${boosterId}/open`, {
        method: 'POST',
    });
};