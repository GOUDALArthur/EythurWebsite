import { ref, onBeforeUnmount } from 'vue';
import { issueMarketOperation, submitMarket } from '../services/marketService';
import { useMarketStore } from '../stores/marketStore';

type Pending = { path: string; body: string; expires: number };
export function useMarketMutation(scope: string, success: (url: string) => void, reload: () => void) {
  const store = useMarketStore();
  const account = store.accountId;
  const key = 'market.intent.v1.' + account + '.' + scope;
  const pending = ref<Pending>();
  const busy = ref(false);
  const error = ref('');
  let alive = true;
  onBeforeUnmount(() => (alive = false));
  const valid = () => alive && store.accountId === account;
  function keep(value?: Pending) {
    pending.value = value;
    try {
      if (value) sessionStorage.setItem(key, JSON.stringify(value));
      else sessionStorage.removeItem(key);
    } catch {}
  }
  try {
    const p = JSON.parse(sessionStorage.getItem(key) ?? 'null');
    if (
      p &&
      Number.isFinite(p.expires) &&
      typeof p.body === 'string' &&
      typeof JSON.parse(p.body).operationId === 'string' &&
      (scope === 'publish'
        ? ['auctions', 'trades'].includes(p.path)
        : [scope + '/cancel', scope + '/wishes'].includes(p.path))
    )
      pending.value = p;
  } catch {}
  async function send(path?: string, build?: () => object | null) {
    if (busy.value || !valid() || (pending.value && path)) return;
    busy.value = true;
    error.value = '';
    try {
      if (path && build) {
        const op = await issueMarketOperation();
        if (!valid()) return;
        store.updateClock(op.serverTime);
        const payload = build();
        if (!payload) {
          error.value = 'Vérifiez les données et confirmez de nouveau.';
          reload();
          return;
        }
        keep({
          path,
          body: JSON.stringify({ ...payload, operationId: op.operationId }),
          expires: Date.parse(op.serverTime) + op.validMinutes * 60000,
        });
      }
      const p = pending.value;
      if (!p) return;
      if (store.clockSync && store.serverNowMs >= p.expires) {
        keep();
        error.value = 'Délai expiré. Vérifiez vos annonces avant de confirmer à nouveau.';
        reload();
        return;
      }
      const result = await submitMarket(p.path, p.body);
      if (!valid()) return;
      if (result.ok !== true) throw Error();
      keep();
      success(p.path);
    } catch (e) {
      if (!valid()) return;
      const { status, code } = e as { status?: number; code?: string };
      if (status && status >= 400 && status < 500) {
        keep();
        error.value =
          code === 'expired_command'
            ? 'Délai expiré. Vérifiez vos annonces.'
            : status === 401 || status === 403 || status === 404
              ? 'Action indisponible. Vérifiez vos droits.'
              : status === 400
                ? 'Vérifiez les informations saisies.'
                : ['unavailable', 'selection_changed', 'card_engaged'].includes(code ?? '')
                  ? 'Un exemplaire est devenu indisponible.'
                  : 'Annonce modifiée. Vérifiez son nouvel état avant de confirmer.';
        reload();
      } else
        error.value = pending.value
          ? 'Réponse perdue. Vérifiez vos annonces ou reprenez le même envoi.'
          : 'Connexion impossible. Réessayez.';
    } finally {
      busy.value = false;
    }
  }
  return {
    busy,
    error,
    pending,
    send,
    forget: () => {
      if (!busy.value) {
        keep();
        reload();
        error.value = 'Vérifiez vos annonces avant un nouvel envoi.';
      }
    },
  };
}
