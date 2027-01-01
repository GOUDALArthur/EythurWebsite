import { onScopeDispose } from 'vue';

export function useStockDeadline(refresh: () => void) {
  let timer: ReturnType<typeof setTimeout> | undefined;
  let disposed = false;

  function resume() {
    clearTimeout(timer);
    if (!document.hidden && !disposed) refresh();
  }

  document.addEventListener('visibilitychange', resume);
  onScopeDispose(() => {
    disposed = true;
    clearTimeout(timer);
    document.removeEventListener('visibilitychange', resume);
  });

  return (rows: { nextAvailableAt?: string | null }[], serverTime?: string) => {
    clearTimeout(timer);
    if (disposed || document.hidden || !serverTime) return;
    const now = Date.parse(serverTime);
    const next = rows.reduce((first, row) => {
      const due = Date.parse(row.nextAvailableAt ?? '');
      return due > now ? Math.min(first, due) : first;
    }, Infinity);
    if (Number.isFinite(next)) timer = setTimeout(resume, Math.min(2147483647, next - now + 50));
  };
}
