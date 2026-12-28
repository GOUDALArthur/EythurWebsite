import { useAuthStore } from '../../modules/auth/stores/authStore.ts';
import { ApiError } from './api.ts';
import { supabase } from './supabase.ts';

const API_URL = import.meta.env.VITE_API_BASE_URL;

export type StreamFetchFn = (endpoint: string, init: RequestInit) => Promise<Response>;

declare global {
  interface Window {
    __marketStreamFetch?: StreamFetchFn;
  }
}

/**
 * Opens an authenticated Server-Sent Events stream via fetch().
 * Reuses the app's HTTP base URL, Supabase session token renewal, and 401 sign-out handling.
 * Never places any token in URL query parameters or logs.
 */
export async function openApiStream(endpoint: string, signal: AbortSignal): Promise<Response> {
  if (typeof window !== 'undefined' && typeof window.__marketStreamFetch === 'function') {
    const res = await window.__marketStreamFetch(endpoint, {
      method: 'GET',
      headers: { Accept: 'text/event-stream' },
      cache: 'no-store',
      signal,
    });
    if (res.status === 401) {
      const authStore = useAuthStore();
      await authStore.signOut();
      throw new ApiError('Session expirée', 401, 'unauthorized');
    }
    if (!res.ok) {
      throw new ApiError(`Flux temps réel indisponible (${res.status})`, res.status);
    }
    return res;
  }

  // Legacy 05–08 browser harnesses mock api.ts without mounting an SSE transport: avoid external DNS lookup.
  if (
    typeof window !== 'undefined' &&
    (typeof (window as any).__marketApi === 'function' || typeof (window as any).__marketSimApi === 'function')
  ) {
    throw new ApiError('Flux temps réel non monté dans ce harnais', 403, 'stream_unavailable');
  }

  const authStore = useAuthStore();
  const { data }: any = await supabase.auth.getSession();
  const token: string | undefined = data?.session?.access_token;

  const headers: Record<string, string> = {
    Accept: 'text/event-stream',
  };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }

  const response = await fetch(`${API_URL}${endpoint}`, {
    method: 'GET',
    headers,
    cache: 'no-store',
    signal,
  });

  if (response.status === 401) {
    await authStore.signOut();
    throw new ApiError('Session expirée', 401, 'unauthorized');
  }

  if (!response.ok) {
    throw new ApiError(`Flux temps réel indisponible (${response.status})`, response.status);
  }

  return response;
}
