import { apiCall } from '@/lib/api/api';
import type { UserData } from '../types/userData';

export async function fetchUserData(userId: string): Promise<UserData> {
    return apiCall(`/inazuma/users/${userId}/data`);
}