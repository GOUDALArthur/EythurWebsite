import { ref, onBeforeUnmount } from 'vue';
import { issueMarketOperation, submitMarket } from '../services/marketService';
import { useMarketStore } from '../stores/marketStore';

export interface PendingIntent {
  account: string;
  scope: string;
  operationId: string;
  path: string;
  body: string;
  expires: number;
  draftSignature?: string;
}

export interface MarketMutationOptions {
  draftSignature?: () => string | undefined;
  onLateSuccess?: (intent: PendingIntent) => void;
}

type ScopeListener = {
  setPending: (value: PendingIntent | undefined) => void;
  setBusy: (value: boolean) => void;
  setError: (value: string) => void;
  onLateSuccess: (intent: PendingIntent) => void;
  reload: () => void;
};

type ScopeRuntime = {
  inFlightOpId: string | null;
  listeners: Set<ScopeListener>;
};

const runtimes = new Map<string, ScopeRuntime>();

function intentKey(account: string, scope: string) {
  return 'market.intent.v1.' + account + '.' + scope;
}

function draftKey(account: string) {
  return 'market.publish.v1.' + account;
}

function getRuntime(key: string): ScopeRuntime {
  let rt = runtimes.get(key);
  if (!rt) {
    rt = { inFlightOpId: null, listeners: new Set() };
    runtimes.set(key, rt);
  }
  return rt;
}

function pruneRuntime(key: string) {
  const rt = runtimes.get(key);
  if (rt && !rt.inFlightOpId && rt.listeners.size === 0) {
    runtimes.delete(key);
  }
}

function validPathForScope(scope: string, path: unknown): path is string {
  if (typeof path !== 'string') return false;
  return scope === 'publish'
    ? ['auctions', 'trades'].includes(path)
    : [scope + '/cancel', scope + '/wishes'].includes(path);
}

function readStoredIntent(account: string, scope: string): PendingIntent | undefined {
  try {
    const raw = sessionStorage.getItem(intentKey(account, scope));
    if (!raw) return undefined;
    const p = JSON.parse(raw);
    if (
      !p ||
      !Number.isFinite(p.expires) ||
      typeof p.body !== 'string' ||
      !validPathForScope(scope, p.path)
    ) {
      return undefined;
    }
    const parsedBody = JSON.parse(p.body);
    const opId = typeof p.operationId === 'string' ? p.operationId : parsedBody?.operationId;
    if (typeof opId !== 'string' || !opId) return undefined;
    if (p.account !== undefined && p.account !== account) return undefined;
    if (p.scope !== undefined && p.scope !== scope) return undefined;
    return {
      account,
      scope,
      operationId: opId,
      path: p.path,
      body: p.body,
      expires: p.expires,
      ...(typeof p.draftSignature === 'string' ? { draftSignature: p.draftSignature } : {}),
    };
  } catch {
    return undefined;
  }
}

function writeStoredIntent(intent: PendingIntent) {
  try {
    sessionStorage.setItem(intentKey(intent.account, intent.scope), JSON.stringify(intent));
  } catch {}
}

function removeMatchingIntent(account: string, scope: string, operationId: string): boolean {
  try {
    const current = readStoredIntent(account, scope);
    if (!current || current.operationId !== operationId) return false;
    sessionStorage.removeItem(intentKey(account, scope));
    return true;
  } catch {
    return false;
  }
}

function clearMatchingDraft(account: string, draftSignature?: string) {
  if (draftSignature === undefined) return;
  try {
    const raw = sessionStorage.getItem(draftKey(account));
    if (raw === draftSignature) {
      sessionStorage.removeItem(draftKey(account));
    }
  } catch {}
}

function formatRefusalError(status: number, code?: string): string {
  if (code === 'expired_command') return 'Délai expiré. Vérifiez vos annonces.';
  if (status === 401 || status === 403 || status === 404) return 'Action indisponible. Vérifiez vos droits.';
  if (status === 400) return 'Vérifiez les informations saisies.';
  if (['unavailable', 'selection_changed', 'card_engaged'].includes(code ?? '')) {
    return 'Un exemplaire est devenu indisponible.';
  }
  return 'Annonce modifiée. Vérifiez son nouvel état avant de confirmer.';
}

export function useMarketMutation(
  scope: string,
  success: (url: string) => void,
  reload: () => void,
  options?: MarketMutationOptions,
) {
  const store = useMarketStore();
  const account = store.accountId ?? '';
  const key = intentKey(account, scope);
  const runtime = getRuntime(key);

  const initial = account ? readStoredIntent(account, scope) : undefined;
  const pending = ref<PendingIntent | undefined>(initial);
  const busy = ref(Boolean(initial && runtime.inFlightOpId === initial.operationId));
  const error = ref('');
  let alive = true;

  const listener: ScopeListener = {
    setPending: (value) => {
      pending.value = value;
    },
    setBusy: (value) => {
      busy.value = value;
    },
    setError: (value) => {
      error.value = value;
    },
    onLateSuccess: (intent) => {
      options?.onLateSuccess?.(intent);
      reload();
    },
    reload,
  };
  runtime.listeners.add(listener);

  onBeforeUnmount(() => {
    alive = false;
    runtime.listeners.delete(listener);
    pruneRuntime(key);
  });

  const isCurrentOrigin = () => alive && store.accountId === account;

  function syncPendingToListeners(value: PendingIntent | undefined, onlyIfOpId?: string) {
    if (store.accountId !== account) return;
    const current = value ?? (account ? readStoredIntent(account, scope) : undefined);
    for (const l of runtime.listeners) {
      if (!onlyIfOpId || current?.operationId !== onlyIfOpId) {
        l.setPending(current);
      }
    }
  }

  async function send(path?: string, build?: () => object | null) {
    if (busy.value || runtime.inFlightOpId || !isCurrentOrigin() || (pending.value && path)) return;
    busy.value = true;
    error.value = '';
    let intent = pending.value;
    let enteredFlight = false;

    try {
      if (path && build) {
        const op = await issueMarketOperation();
        if (!isCurrentOrigin()) return;
        store.updateClock(op.serverTime);
        const payload = build();
        if (!payload) {
          error.value = 'Vérifiez les données et confirmez de nouveau.';
          reload();
          return;
        }
        const sig = options?.draftSignature?.();
        intent = {
          account,
          scope,
          operationId: op.operationId,
          path,
          body: JSON.stringify({ ...payload, operationId: op.operationId }),
          expires: Date.parse(op.serverTime) + op.validMinutes * 60000,
          ...(sig !== undefined ? { draftSignature: sig } : {}),
        };
        writeStoredIntent(intent);
        pending.value = intent;
        for (const l of runtime.listeners) l.setPending(intent);
      }

      if (!intent) return;
      if (store.clockSync && store.serverNowMs >= intent.expires) {
        removeMatchingIntent(account, scope, intent.operationId);
        const remaining = readStoredIntent(account, scope);
        if (store.accountId === account) {
          for (const l of runtime.listeners) {
            l.setPending(remaining);
            l.setError('Délai expiré. Vérifiez vos annonces avant de confirmer à nouveau.');
          }
          reload();
        }
        return;
      }

      runtime.inFlightOpId = intent.operationId;
      enteredFlight = true;
      for (const l of runtime.listeners) l.setBusy(true);

      const result = await submitMarket(intent.path, intent.body);
      if (result?.ok !== true) throw Error('unknown_outcome');

      // Certain server success: decoupled from component lifecycle!
      if (runtime.inFlightOpId === intent.operationId) runtime.inFlightOpId = null;
      removeMatchingIntent(account, scope, intent.operationId);
      if (scope === 'publish') clearMatchingDraft(account, intent.draftSignature);

      const remaining = readStoredIntent(account, scope);
      if (store.accountId === account) {
        if (alive) {
          pending.value = remaining;
          busy.value = Boolean(runtime.inFlightOpId);
          for (const l of runtime.listeners) {
            if (l !== listener) {
              l.setPending(remaining);
              l.setBusy(Boolean(runtime.inFlightOpId));
              l.setError('');
            }
          }
          success(intent.path);
        } else {
          // User left the submitting screen: resolve any remounted instance and invalidate reads
          // for this account WITHOUT forcing a late screen switch!
          for (const l of runtime.listeners) {
            l.setPending(remaining);
            l.setBusy(Boolean(runtime.inFlightOpId));
            l.setError('');
            l.onLateSuccess(intent);
          }
          const storeWithInv = store as unknown as {
            invalidateAfterMutation?: (kind: 'publish' | 'cancel' | 'wishes', adId?: string) => void;
          };
          if (scope === 'publish') {
            storeWithInv.invalidateAfterMutation?.('publish');
          } else {
            const adId = scope.split('/')[1];
            storeWithInv.invalidateAfterMutation?.(
              intent.path.endsWith('/cancel') ? 'cancel' : 'wishes',
              adId,
            );
          }
        }
      }
      pruneRuntime(key);
    } catch (e) {
      if (enteredFlight && intent && runtime.inFlightOpId === intent.operationId) {
        runtime.inFlightOpId = null;
      }
      const { status, code } = (e ?? {}) as { status?: number; code?: string };
      if (status && status >= 400 && status < 500) {
        // Certain server refusal: always consume matching intent regardless of lifecycle.
        if (intent) removeMatchingIntent(account, scope, intent.operationId);
        const remaining = readStoredIntent(account, scope);
        const msg = formatRefusalError(status, code);
        if (store.accountId === account) {
          if (runtime.listeners.size > 0) {
            for (const l of runtime.listeners) {
              l.setPending(remaining);
              l.setBusy(Boolean(runtime.inFlightOpId));
              l.setError(msg);
              l.reload();
            }
          } else {
            const storeWithSync = store as unknown as { syncMarket?: () => Promise<void> };
            void storeWithSync.syncMarket?.();
          }
        }
      } else {
        // Unknown outcome (network drop / 5xx): keep exact intent for explicit replay.
        const currentStored = account ? readStoredIntent(account, scope) : undefined;
        const msg = currentStored
          ? 'Résultat inconnu (réponse perdue). Vérifiez vos annonces ou reprenez le même envoi.'
          : 'Connexion impossible. Réessayez.';
        if (store.accountId === account) {
          for (const l of runtime.listeners) {
            l.setPending(currentStored);
            l.setBusy(Boolean(runtime.inFlightOpId));
            l.setError(msg);
          }
        }
      }
      pruneRuntime(key);
    } finally {
      if (enteredFlight && intent && runtime.inFlightOpId === intent.operationId) {
        runtime.inFlightOpId = null;
        pruneRuntime(key);
      }
      if (alive) {
        busy.value = Boolean(runtime.inFlightOpId);
      } else if (store.accountId === account) {
        for (const l of runtime.listeners) l.setBusy(Boolean(runtime.inFlightOpId));
      }
      syncPendingToListeners(undefined);
    }
  }

  function forget() {
    if (busy.value || runtime.inFlightOpId || !isCurrentOrigin()) return;
    if (pending.value) {
      removeMatchingIntent(account, scope, pending.value.operationId);
    }
    const remaining = readStoredIntent(account, scope);
    for (const l of runtime.listeners) {
      l.setPending(remaining);
      l.setError('Vérifiez vos annonces avant un nouvel envoi.');
    }
    reload();
  }

  return {
    busy,
    error,
    pending,
    send,
    forget,
  };
}
