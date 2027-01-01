import { parseInazuma } from '../../modules/inazuma-tcg/utils/exactInteger';
import { useAuthStore } from '../../modules/auth/stores/authStore.ts';
import { supabase } from './supabase.ts';

const API_URL = import.meta.env.VITE_API_BASE_URL

export class ApiError extends Error {
    status: number;
    code?: string;
    constructor(message: string, status: number, code?: string) {
        super(message);
        this.name = 'ApiError';
        this.status = status;
        this.code = code;
    }
}

export async function apiCall(endpoint: string, options: RequestInit = {}, owner?: { id: string; version: number }) {
    const authStore = useAuthStore();

    const version = owner?.version ?? authStore.accountVersion;
    const current = () => version === authStore.accountVersion;
    const check = () => {
        if (owner !== undefined && (!current() || authStore.user?.id !== owner.id))
            throw new ApiError('Compte modifié', 403, 'session_changed');
    };
    check();
    const { data } = await supabase.auth.getSession();
    const token = data.session?.access_token;

    check();
    if (owner !== undefined && (!token || data.session?.user?.id !== owner.id))
        throw new ApiError('Session incompatible', 403, 'session_changed');

    const headers = {
        'Content-Type': 'application/json',
        ...options.headers,
        ...(token ? { 'Authorization': `Bearer ${token}` } : {})
    };

    const response = await fetch(`${API_URL}${endpoint}`, {
        ...options,
        headers
    });

    if (response.status === 401) {
        if (current() && token && authStore.session?.access_token === token) {
            const latest = await supabase.auth.getSession();
            if (current() && latest.data.session?.access_token === token) await authStore.signOut();
        }
        throw new ApiError('Session expirée', 401, 'unauthorized')
    }

    check();
    if (!response.ok) {
        const errorText = await response.text();
        let errorMessage = `Erreur système : ${errorText}`;
        let errorCode: string | undefined;

        if (response.headers.get('content-type')?.includes('application/json')) {
            try {
                const errorJson = JSON.parse(errorText);
                errorMessage = errorJson.error || errorJson.message || 'Erreur serveur';
                if (typeof errorJson.code === 'string') errorCode = errorJson.code;
            } catch {}
        }

        check();
        throw new ApiError(errorMessage, response.status, errorCode);
    }

    const result = endpoint.startsWith('/inazuma/') ? parseInazuma(await response.text()) : await response.json()
    check();
    return result;
}