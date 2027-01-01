import { apiCall } from '@/lib/api/api';
import type { UserData, UserProfileInitialization } from '../types/userData';

export async function fetchUserData(userId: string): Promise<UserData> {
    return apiCall(`/inazuma/users/${userId}/data`);
}

export async function initializeUserProfile(signal?: AbortSignal): Promise<UserProfileInitialization> {
    return apiCall('/inazuma/users/me/initialize', {
        method: 'POST',
        body: '{}',
        signal,
    });
}
