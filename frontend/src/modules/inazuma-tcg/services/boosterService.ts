import { stockIntent } from './stockIntent';
import { useAuthStore } from '../../auth/stores/authStore';
import { apiCall, ApiError } from '@/lib/api/api';
import type { Booster } from '../types/booster';
import type { BoosterOpeningResult } from '../types/boosterOpeningResult';

export async function fetchBoosters(): Promise<Booster[]> {
    return apiCall('/inazuma/boosters');
}

export const openBooster = async (boosterId: number): Promise<BoosterOpeningResult> => {
    const owner = useAuthStore().user?.id;
    if (!owner) throw new ApiError('Session requise', 401);
    return stockIntent(owner, `/inazuma/boosters/${boosterId}/open`, {
        method: 'POST',
    });
};