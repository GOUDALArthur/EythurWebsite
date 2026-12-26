import { parseInazuma } from '../../modules/inazuma-tcg/utils/exactInteger';
import { useAuthStore } from '../../modules/auth/stores/authStore.ts';
import { supabase } from './supabase.ts';

const API_URL = import.meta.env.VITE_API_BASE_URL

export async function apiCall(endpoint: string, options: RequestInit = {}) {
    const authStore = useAuthStore();

    const { data }: any = await supabase.auth.getSession();
    const token = data.session?.access_token;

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
        await authStore.signOut()
        throw new Error('Session expirée')
    }

    if (!response.ok) {
        const errorText = await response.text();
        let errorMessage = `Erreur système : ${errorText}`;

        if (response.headers.get('content-type')?.includes('application/json')) {
            try {
                const errorJson = JSON.parse(errorText);
                errorMessage = errorJson.error || errorJson.message || 'Erreur serveur';
            } catch {}
        }

        throw new Error(errorMessage);
    }

    return endpoint.startsWith('/inazuma/') ? parseInazuma(await response.text()) : response.json()
}