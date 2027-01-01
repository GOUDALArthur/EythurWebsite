import { useAuthStore } from '../../auth/stores/authStore';
import { apiCall, ApiError } from '@/lib/api/api';

export function pendingStock(user: string, path: string) {
    return sessionStorage.getItem(`stock:${user}:${path}`);
}

// Keep an unresolved intent across a reload in this tab, including a lost response.
// A confirmed response ends it even when the next voluntary purchase has identical content.
export async function stockIntent(user: string, path: string, options: RequestInit) {
    const owner = { id: user, version: useAuthStore().accountVersion };
    const key = `stock:${user}:${path}`;
    const id = sessionStorage.getItem(key) ?? crypto.randomUUID();
    sessionStorage.setItem(key, id);
    const complete = () => {
        if (sessionStorage.getItem(key) === id) sessionStorage.removeItem(key);
    };
    try {
        const send = () => apiCall(`${path}?operationId=${id}&expectedUserId=${encodeURIComponent(user)}`, options, owner);
        // Retry one interrupted response immediately, even when the last unit is now gone.
        const result = await send().catch((error) => {
            if (error instanceof TypeError || error instanceof SyntaxError) return send();
            throw error;
        });
        complete();
        return result;
    } catch (error) {
        if (error instanceof ApiError && [400, 409].includes(error.status)) complete();
        throw error;
    }
}
