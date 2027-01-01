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

export type MarketMutationAction =
  | 'publish_auction'
  | 'publish_trade'
  | 'auction_bid'
  | 'auction_cancel'
  | 'auction_accept'
  | 'auction_reject'
  | 'trade_cancel'
  | 'trade_wishes'
  | 'trade_offer_create'
  | 'trade_offer_edit'
  | 'trade_offer_withdraw'
  | 'trade_offer_validate'
  | 'trade_offer_reject'
  | 'trade_offer_accept';

export interface MarketMutationDescriptor {
  adType: 'AUCTION' | 'TRADE' | null;
  adId?: string;
  offerId?: string;
  action: MarketMutationAction;
  /** True ONLY when this mutation unconditionally terminates/closes the ad for the acting user. */
  closesAdForActor: boolean;
}

export interface MarketMutationOptions {
  draftSignature?: () => string | undefined;
  onLateSuccess?: (intent: PendingIntent) => void;
}

type ScopeListener = {
  setPending: (value: PendingIntent | undefined) => void;
  setBusy: (value: boolean) => void;
  setError: (value: string) => void;
  setStorageUnavailable: (value: boolean) => void;
  onLateSuccess: (intent: PendingIntent) => void;
  reload: () => void;
};

type ScopeRuntime = {
  inFlightOpId: string | null;
  memoryIntent: PendingIntent | undefined;
  storageUnavailable: boolean;
  consumedOpIds: Set<string>;
  listeners: Set<ScopeListener>;
};

type StorageReadResult =
  | { status: 'ok'; intent: PendingIntent | undefined }
  | { status: 'unreadable' };

const MAX_CONSUMED_OP_IDS = 64;
const MAX_IDLE_RUNTIMES = 256;

const runtimes = new Map<string, ScopeRuntime>();
const AUCTION_SCOPE_RE = /^auctions\/([1-9]\d{0,18})$/;
const TRADE_SCOPE_RE = /^trades\/([1-9]\d{0,18})$/;
const TRADE_OFFER_ACTION_RE =
  /^trades\/([1-9]\d{0,18})\/offers\/([1-9]\d{0,18})\/(edit|withdraw|validate|reject|accept)$/;

function intentKey(account: string, scope: string) {
  return 'market.intent.v1.' + account + '.' + scope;
}

function draftKey(account: string) {
  return 'market.publish.v1.' + account;
}

function getRuntime(key: string): ScopeRuntime {
  let rt = runtimes.get(key);
  if (!rt) {
    rt = {
      inFlightOpId: null,
      memoryIntent: undefined,
      storageUnavailable: false,
      consumedOpIds: new Set(),
      listeners: new Set(),
    };
    runtimes.set(key, rt);
    enforceRuntimeBound();
  }
  return rt;
}

function isRuntimeIdle(rt: ScopeRuntime): boolean {
  return !rt.inFlightOpId && !rt.memoryIntent && rt.listeners.size === 0;
}

function enforceRuntimeBound() {
  if (runtimes.size <= MAX_IDLE_RUNTIMES) return;
  for (const [k, rt] of runtimes) {
    if (runtimes.size <= MAX_IDLE_RUNTIMES) break;
    if (isRuntimeIdle(rt)) {
      runtimes.delete(k);
    }
  }
}

function pruneRuntime(key: string) {
  const rt = runtimes.get(key);
  if (rt && isRuntimeIdle(rt) && rt.consumedOpIds.size === 0) {
    runtimes.delete(key);
  }
}

function rememberConsumedOp(runtime: ScopeRuntime, operationId: string) {
  if (runtime.consumedOpIds.has(operationId)) {
    runtime.consumedOpIds.delete(operationId);
  }
  runtime.consumedOpIds.add(operationId);
  while (runtime.consumedOpIds.size > MAX_CONSUMED_OP_IDS) {
    const oldest = runtime.consumedOpIds.values().next().value;
    if (!oldest) break;
    runtime.consumedOpIds.delete(oldest);
  }
}

export function classifyMutationPath(scope: string, path: unknown): MarketMutationDescriptor | null {
  if (typeof path !== 'string') return null;
  if (scope === 'publish') {
    if (path === 'auctions') {
      return { adType: 'AUCTION', action: 'publish_auction', closesAdForActor: false };
    }
    if (path === 'trades') {
      return { adType: 'TRADE', action: 'publish_trade', closesAdForActor: false };
    }
    return null;
  }

  const auctionMatch = AUCTION_SCOPE_RE.exec(scope);
  if (auctionMatch) {
    const adId = auctionMatch[1];
    if (path === `${scope}/bids`) {
      return { adType: 'AUCTION', adId, action: 'auction_bid', closesAdForActor: false };
    }
    if (path === `${scope}/cancel`) {
      return { adType: 'AUCTION', adId, action: 'auction_cancel', closesAdForActor: true };
    }
    if (path === `${scope}/accept`) {
      return { adType: 'AUCTION', adId, action: 'auction_accept', closesAdForActor: true };
    }
    if (path === `${scope}/reject`) {
      return { adType: 'AUCTION', adId, action: 'auction_reject', closesAdForActor: true };
    }
    return null;
  }

  const tradeMatch = TRADE_SCOPE_RE.exec(scope);
  if (tradeMatch) {
    const adId = tradeMatch[1];
    if (path === `${scope}/cancel`) {
      return { adType: 'TRADE', adId, action: 'trade_cancel', closesAdForActor: true };
    }
    if (path === `${scope}/wishes`) {
      return { adType: 'TRADE', adId, action: 'trade_wishes', closesAdForActor: false };
    }
    if (path === `${scope}/offers`) {
      return { adType: 'TRADE', adId, action: 'trade_offer_create', closesAdForActor: false };
    }
    const offerMatch = TRADE_OFFER_ACTION_RE.exec(path);
    if (offerMatch && offerMatch[1] === adId) {
      const offerId = offerMatch[2];
      const verb = offerMatch[3];
      switch (verb) {
        case 'edit':
          return { adType: 'TRADE', adId, offerId, action: 'trade_offer_edit', closesAdForActor: false };
        case 'withdraw':
          return { adType: 'TRADE', adId, offerId, action: 'trade_offer_withdraw', closesAdForActor: false };
        case 'validate':
          return { adType: 'TRADE', adId, offerId, action: 'trade_offer_validate', closesAdForActor: false };
        case 'reject':
          // Rejecting a trade offer does NOT generally close the trade ad!
          return { adType: 'TRADE', adId, offerId, action: 'trade_offer_reject', closesAdForActor: false };
        case 'accept':
          return { adType: 'TRADE', adId, offerId, action: 'trade_offer_accept', closesAdForActor: true };
      }
    }
    return null;
  }

  return null;
}

export function validPathForScope(scope: string, path: unknown): path is string {
  return classifyMutationPath(scope, path) !== null;
}

function readStoredIntentState(account: string, scope: string): StorageReadResult {
  let raw: string | null;
  try {
    raw = sessionStorage.getItem(intentKey(account, scope));
  } catch {
    return { status: 'unreadable' };
  }
  if (!raw) return { status: 'ok', intent: undefined };
  try {
    const p = JSON.parse(raw);
    if (
      !p ||
      typeof p !== 'object' ||
      !Number.isFinite(p.expires) ||
      typeof p.body !== 'string' ||
      !validPathForScope(scope, p.path)
    ) {
      return { status: 'ok', intent: undefined };
    }
    const parsedBody = JSON.parse(p.body);
    const bodyOpId = typeof parsedBody?.operationId === 'string' ? parsedBody.operationId : '';
    if (!bodyOpId) return { status: 'ok', intent: undefined };
    // Verify envelope key matches body key strictly.
    if (typeof p.operationId !== 'string' || p.operationId !== bodyOpId) {
      return { status: 'ok', intent: undefined };
    }
    if (p.account !== undefined && p.account !== account) return { status: 'ok', intent: undefined };
    if (p.scope !== undefined && p.scope !== scope) return { status: 'ok', intent: undefined };
    return {
      status: 'ok',
      intent: {
        account,
        scope,
        operationId: bodyOpId,
        path: p.path,
        body: p.body,
        expires: p.expires,
        ...(typeof p.draftSignature === 'string' ? { draftSignature: p.draftSignature } : {}),
      },
    };
  } catch {
    return { status: 'ok', intent: undefined };
  }
}

function writeStoredIntent(intent: PendingIntent): boolean {
  try {
    sessionStorage.setItem(intentKey(intent.account, intent.scope), JSON.stringify(intent));
    return true;
  } catch {
    return false;
  }
}

/**
 * Removes the stored intent ONLY when storage is readable AND holds the exact matching
 * (account, scope, operationId). Returns false whenever read, remove, or post-removal
 * verification fails so the caller retains anti-resurrection protection in memory.
 */
function removeMatchingIntent(account: string, scope: string, operationId: string): boolean {
  const current = readStoredIntentState(account, scope);
  if (current.status === 'unreadable') return false;
  if (!current.intent || current.intent.operationId !== operationId) return true;
  if (current.intent.account !== account || current.intent.scope !== scope) return true;
  try {
    sessionStorage.removeItem(intentKey(account, scope));
  } catch {
    return false;
  }
  const after = readStoredIntentState(account, scope);
  if (after.status === 'unreadable') return false;
  return !after.intent || after.intent.operationId !== operationId;
}

function resolveEffectiveIntent(
  account: string,
  scope: string,
  runtime: ScopeRuntime,
): PendingIntent | undefined {
  if (!account) return undefined;
  if (runtime.memoryIntent) {
    if (runtime.consumedOpIds.has(runtime.memoryIntent.operationId)) {
      runtime.memoryIntent = undefined;
      runtime.storageUnavailable = false;
    } else {
      return runtime.memoryIntent;
    }
  }
  const read = readStoredIntentState(account, scope);
  if (read.status === 'unreadable') {
    return undefined;
  }
  const stored = read.intent;
  if (!stored) {
    // Storage is verified readable and empty: any pending consumed cleanup is no longer needed.
    runtime.consumedOpIds.clear();
    return undefined;
  }
  if (runtime.consumedOpIds.has(stored.operationId)) {
    // Storage became readable again with an already-consumed operation: retry cleanup now.
    if (removeMatchingIntent(account, scope, stored.operationId)) {
      runtime.consumedOpIds.clear();
    }
    return undefined;
  }
  // Storage is verified readable and holds a distinct active (non-consumed) operation.
  runtime.consumedOpIds.clear();
  return stored;
}

function consumeIntent(account: string, scope: string, runtime: ScopeRuntime, operationId: string) {
  if (runtime.memoryIntent?.operationId === operationId) {
    runtime.memoryIntent = undefined;
    runtime.storageUnavailable = false;
  }
  const removed = removeMatchingIntent(account, scope, operationId);
  if (!removed) {
    rememberConsumedOp(runtime, operationId);
  } else {
    runtime.consumedOpIds.delete(operationId);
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
  if (code === 'expired_command') return 'Délai expiré. Vérifiez l’état avant de confirmer à nouveau.';
  if (code === 'low_bid') return 'Montant inférieur au minimum requis. Vérifiez le nouveau prix.';
  if (code === 'insufficient_gold') return 'Solde disponible insuffisant.';
  if (code === 'price_limit') return 'Montant maximal atteint pour cette enchère.';
  if (code === 'ineligible') return 'Action impossible sur cette annonce.';
  if (code === 'missing_profile') return 'Profil de solde non initialisé.';
  if (code === 'capacity_exceeded') return 'La capacité de réception est dépassée. Vérifiez le lot.';
  if (code === 'settlement_blocked') return 'Le règlement est bloqué. La transaction reste en attente.';
  if (code === 'previously_rejected') {
    return 'Cet ensemble d’exemplaires a déjà été refusé sur cette annonce.';
  }
  if (code === 'unchanged') return 'Modifiez au moins un exemplaire avant d’enregistrer.';
  if (code === 'offer_engaged') return 'D’autres offres validées bloquent cette opération.';
  if (code === 'invalid_lot') return 'Sélection d’exemplaires invalide.';
  if (code === 'closed' || code === 'phase_changed') {
    return 'La phase de cette annonce a changé. Vérifiez son nouvel état.';
  }
  if (code === 'cannot_cancel') return 'Cette annonce ne peut plus être annulée.';
  if (status === 401 || status === 403 || status === 404) return 'Action indisponible. Vérifiez vos droits.';
  if (status === 400) return 'Vérifiez les informations saisies.';
  if (['unavailable', 'selection_changed', 'card_engaged'].includes(code ?? '')) {
    return 'Un exemplaire est devenu indisponible.';
  }
  return 'Annonce modifiée. Vérifiez son nouvel état avant de confirmer.';
}

export function useMarketMutation(
  scope: string,
  success: (url: string, descriptor: MarketMutationDescriptor) => void | Promise<void>,
  reload: () => void,
  options?: MarketMutationOptions,
) {
  const store = useMarketStore();
  const account = store.accountId ?? '';
  const key = intentKey(account, scope);
  const runtime = getRuntime(key);

  const initial = account ? resolveEffectiveIntent(account, scope, runtime) : undefined;
  const pending = ref<PendingIntent | undefined>(initial);
  const busy = ref(Boolean(initial && runtime.inFlightOpId === initial.operationId));
  const storageUnavailable = ref(Boolean(initial && runtime.storageUnavailable));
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
    setStorageUnavailable: (value) => {
      storageUnavailable.value = value;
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

  const isCurrentOrigin = () => alive && Boolean(account) && store.accountId === account;

  function syncListenersState() {
    if (store.accountId !== account) return;
    const current = resolveEffectiveIntent(account, scope, runtime);
    const isBusy = Boolean(runtime.inFlightOpId);
    const noStorage = Boolean(current && runtime.storageUnavailable);
    for (const l of runtime.listeners) {
      l.setPending(current);
      l.setBusy(isBusy);
      l.setStorageUnavailable(noStorage);
    }
  }

  async function send(path?: string, build?: () => object | null) {
    if (busy.value || runtime.inFlightOpId || !isCurrentOrigin()) return;
    const existingPending = resolveEffectiveIntent(account, scope, runtime);
    if (existingPending && path) return;

    busy.value = true;
    error.value = '';
    let intent = existingPending;
    let enteredFlight = false;
    let preparedNewIntent = false;

    try {
      if (path && build) {
        if (!validPathForScope(scope, path)) {
          error.value = 'Action invalide.';
          return;
        }
        let op: Awaited<ReturnType<typeof issueMarketOperation>>;
        try {
          op = await issueMarketOperation();
        } catch (opErr) {
          const { status, code } = (opErr ?? {}) as { status?: number; code?: string };
          if (isCurrentOrigin()) {
            error.value =
              status && status >= 400 && status < 500
                ? formatRefusalError(status, code)
                : 'Impossible de préparer la commande (connexion impossible). Aucun envoi n’a été effectué. Réessayez.';
          }
          return;
        }
        if (!isCurrentOrigin()) return;
        store.updateClock(op.serverTime);
        const payload = build();
        if (!payload) {
          error.value = 'Vérifiez les données et confirmez de nouveau.';
          reload();
          return;
        }
        const sig = options?.draftSignature?.();
        const created: PendingIntent = {
          account,
          scope,
          operationId: op.operationId,
          path,
          body: JSON.stringify({ ...payload, operationId: op.operationId }),
          expires: Date.parse(op.serverTime) + op.validMinutes * 60000,
          ...(sig !== undefined ? { draftSignature: sig } : {}),
        };
        const written = writeStoredIntent(created);
        runtime.memoryIntent = created;
        runtime.storageUnavailable = !written;
        intent = created;
        preparedNewIntent = true;
        for (const l of runtime.listeners) {
          l.setPending(created);
          l.setStorageUnavailable(!written);
        }
      }

      if (!intent) return;
      const descriptor = classifyMutationPath(scope, intent.path);
      if (!descriptor) {
        consumeIntent(account, scope, runtime, intent.operationId);
        error.value = 'Action invalide.';
        pruneRuntime(key);
        return;
      }

      if (store.clockSync && store.serverNowMs >= intent.expires) {
        consumeIntent(account, scope, runtime, intent.operationId);
        const remaining = resolveEffectiveIntent(account, scope, runtime);
        if (store.accountId === account) {
          for (const l of runtime.listeners) {
            l.setPending(remaining);
            l.setStorageUnavailable(Boolean(remaining && runtime.storageUnavailable));
            l.setError('Délai expiré. Vérifiez l’état avant de confirmer à nouveau.');
          }
          reload();
        }
        pruneRuntime(key);
        return;
      }

      // Ensure active intent is retained in memory before dispatching over network.
      if (!runtime.memoryIntent || runtime.memoryIntent.operationId !== intent.operationId) {
        runtime.memoryIntent = intent;
      }
      runtime.inFlightOpId = intent.operationId;
      enteredFlight = true;
      for (const l of runtime.listeners) l.setBusy(true);

      const result = await submitMarket(intent.path, intent.body);
      if (result?.ok !== true) throw Error('unknown_outcome');

      // Certain server success: consume intent BEFORE triggering any UI reload/callback!
      if (runtime.inFlightOpId === intent.operationId) runtime.inFlightOpId = null;
      consumeIntent(account, scope, runtime, intent.operationId);
      if (scope === 'publish') clearMatchingDraft(account, intent.draftSignature);

      const remaining = resolveEffectiveIntent(account, scope, runtime);
      if (store.accountId === account) {
        if (alive) {
          pending.value = remaining;
          busy.value = Boolean(runtime.inFlightOpId);
          storageUnavailable.value = Boolean(remaining && runtime.storageUnavailable);
          for (const l of runtime.listeners) {
            if (l !== listener) {
              l.setPending(remaining);
              l.setBusy(Boolean(runtime.inFlightOpId));
              l.setStorageUnavailable(Boolean(remaining && runtime.storageUnavailable));
              l.setError('');
            }
          }
          // Isolate post-success callback/read failure: never resurrect or replay a succeeded mutation!
          try {
            await Promise.resolve(success(intent.path, descriptor));
          } catch {
            if (isCurrentOrigin()) {
              error.value =
                'Action enregistrée par le serveur, mais l’actualisation de la vue a échoué. Actualisez l’écran.';
            }
          }
        } else {
          // User left the submitting screen: resolve any remounted instance and invalidate reads
          // for this account WITHOUT forcing a late screen switch!
          for (const l of runtime.listeners) {
            l.setPending(remaining);
            l.setBusy(Boolean(runtime.inFlightOpId));
            l.setStorageUnavailable(Boolean(remaining && runtime.storageUnavailable));
            l.setError('');
            l.onLateSuccess(intent);
          }
          const storeWithInv = store as unknown as {
            invalidateAfterMutation?: (kind: MarketMutationAction, adId?: string) => void;
          };
          storeWithInv.invalidateAfterMutation?.(descriptor.action, descriptor.adId);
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
        if (intent) consumeIntent(account, scope, runtime, intent.operationId);
        const remaining = resolveEffectiveIntent(account, scope, runtime);
        const msg = formatRefusalError(status, code);
        if (store.accountId === account) {
          if (runtime.listeners.size > 0) {
            for (const l of runtime.listeners) {
              l.setPending(remaining);
              l.setBusy(Boolean(runtime.inFlightOpId));
              l.setStorageUnavailable(Boolean(remaining && runtime.storageUnavailable));
              l.setError(msg);
              l.reload();
            }
          } else {
            const storeWithSync = store as unknown as { syncMarket?: () => Promise<void> };
            void storeWithSync.syncMarket?.();
          }
        }
      } else if (enteredFlight && intent) {
        // Unknown outcome (network drop / timeout / 5xx) after emission:
        // preserve the exact intent in memory (even when sessionStorage is unavailable).
        runtime.memoryIntent = intent;
        const activeIntent = resolveEffectiveIntent(account, scope, runtime);
        const msg = runtime.storageUnavailable
          ? 'Résultat inconnu (réponse perdue). Vérifiez l’état ou reprenez le même envoi. Stockage indisponible : la reprise ne survivra pas à un rechargement complet.'
          : 'Résultat inconnu (réponse perdue). Vérifiez l’état ou reprenez le même envoi.';
        if (store.accountId === account) {
          for (const l of runtime.listeners) {
            l.setPending(activeIntent);
            l.setBusy(Boolean(runtime.inFlightOpId));
            l.setStorageUnavailable(runtime.storageUnavailable);
            l.setError(msg);
          }
        }
      } else if (!preparedNewIntent && isCurrentOrigin()) {
        error.value = 'Connexion impossible. Aucun envoi n’a été effectué. Réessayez.';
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
      syncListenersState();
    }
  }

  function forget() {
    if (busy.value || runtime.inFlightOpId || !isCurrentOrigin()) return;
    const activeIntent = resolveEffectiveIntent(account, scope, runtime);
    if (activeIntent) {
      consumeIntent(account, scope, runtime, activeIntent.operationId);
    }
    const remaining = resolveEffectiveIntent(account, scope, runtime);
    for (const l of runtime.listeners) {
      l.setPending(remaining);
      l.setStorageUnavailable(Boolean(remaining && runtime.storageUnavailable));
      l.setError('Vérifiez l’état avant un nouvel envoi.');
    }
    pruneRuntime(key);
    reload();
  }

  return {
    busy,
    error,
    pending,
    storageUnavailable,
    send,
    forget,
  };
}
