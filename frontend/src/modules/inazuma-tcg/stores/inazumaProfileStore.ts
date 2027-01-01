import { defineStore } from 'pinia';
import { ref } from 'vue';
import { initializeUserProfile } from '../services/userDataService';
import type { UserProfileInitialization } from '../types/userData';

export type ProfileInitStatus = 'idle' | 'loading' | 'ready' | 'error';

export const useInazumaProfileStore = defineStore('inazumaProfile', () => {
  const accountId = ref<string | null>(null);
  const initializedAccountId = ref<string | null>(null);
  const status = ref<ProfileInitStatus>('idle');
  const error = ref<string | null>(null);
  const profile = ref<UserProfileInitialization | null>(null);

  let epoch = 0;
  let activeAbort: AbortController | null = null;
  let inFlightPromise: Promise<boolean> | null = null;

  function isReadyFor(userId: string | null): boolean {
    return Boolean(userId && status.value === 'ready' && initializedAccountId.value === userId);
  }

  function reset() {
    epoch++;
    activeAbort?.abort();
    activeAbort = null;
    inFlightPromise = null;
    accountId.value = null;
    initializedAccountId.value = null;
    status.value = 'idle';
    error.value = null;
    profile.value = null;
  }

  function abortInFlight() {
    if (status.value !== 'loading') return;
    epoch++;
    activeAbort?.abort();
    activeAbort = null;
    inFlightPromise = null;
    status.value = 'idle';
  }

  function ensureInitialized(
    userId: string | null,
    options: { forceRetry?: boolean } = {},
  ): Promise<boolean> {
    if (!userId) {
      reset();
      return Promise.resolve(false);
    }

    if (accountId.value !== userId) {
      reset();
      accountId.value = userId;
    }

    if (isReadyFor(userId)) {
      return Promise.resolve(true);
    }

    if (status.value === 'loading' && inFlightPromise) {
      return inFlightPromise;
    }

    if (status.value === 'error' && !options.forceRetry) {
      return Promise.resolve(false);
    }

    const curEpoch = ++epoch;
    activeAbort?.abort();
    const controller = new AbortController();
    activeAbort = controller;
    status.value = 'loading';
    error.value = null;

    const promise = (async () => {
      try {
        const result = await initializeUserProfile(controller.signal);
        if (curEpoch !== epoch || accountId.value !== userId || controller.signal.aborted) {
          return false;
        }
        if (!result || typeof result.userId !== 'string' || result.userId !== userId) {
          throw new Error("Impossible de confirmer le profil de cette session.");
        }
        profile.value = result;
        initializedAccountId.value = userId;
        status.value = 'ready';
        error.value = null;
        return true;
      } catch (e) {
        if (curEpoch !== epoch || accountId.value !== userId || controller.signal.aborted) {
          return false;
        }
        // A deliberate cancellation or account switch was already handled above.
        const interrupted = e instanceof DOMException && e.name === 'AbortError';
        profile.value = null;
        initializedAccountId.value = null;
        status.value = 'error';
        error.value =
          !interrupted && e instanceof Error && e.message
            ? e.message
            : "Impossible d'initialiser votre profil Inazuma TCG.";
        return false;
      } finally {
        if (curEpoch === epoch) {
          activeAbort = null;
          inFlightPromise = null;
        }
      }
    })();

    inFlightPromise = promise;
    return promise;
  }

  return {
    accountId,
    initializedAccountId,
    status,
    error,
    profile,
    isReadyFor,
    reset,
    abortInFlight,
    ensureInitialized,
  };
});
