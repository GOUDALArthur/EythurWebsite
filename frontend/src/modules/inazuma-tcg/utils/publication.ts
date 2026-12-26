import type { MarketWish } from '../types/market';

export const positive = (s: unknown): s is string =>
  typeof s === 'string' && /^[1-9]\d{0,18}$/.test(s) && BigInt(s) <= 9223372036854775807n;
export const flags = ['isFoil', 'isPrismatic', 'isFullArt', 'isUpgraded', 'isMaxed'] as const;
export function validWish(w: MarketWish) {
  return (
    w &&
    positive(w.modelId) &&
    positive(w.quantity) &&
    flags.every((k) => typeof w[k] === 'boolean') &&
    Object.keys(w).length === 7
  );
}
export function mergeWish(rows: MarketWish[], index: number, wish: MarketWish, limit: number) {
  const next = rows.filter((_, i) => i !== index);
  if (!validWish(wish) || next.reduce((n, w) => n + Number(w.quantity), Number(wish.quantity)) > limit)
    return null;
  const i = next.findIndex((w) => w.modelId === wish.modelId && flags.every((k) => w[k] === wish[k]));
  if (i < 0) next.push({ ...wish });
  else next[i] = { ...wish, quantity: String(Number(next[i].quantity) + Number(wish.quantity)) };
  return next;
}
export function localMinute(ms: number) {
  return new Date(ms - new Date(ms).getTimezoneOffset() * 60000).toISOString().slice(0, 16);
}
export function maximum(
  now: number,
  start: string,
  rules: { startLimitMinutes: number; endLimitMinutes: number },
) {
  const at = start ? Date.parse(start) : now;
  if (
    !Number.isFinite(at) ||
    (start && localMinute(at) !== start) ||
    at < now ||
    at - now > rules.startLimitMinutes * 60000
  )
    return -1;
  return Math.floor(rules.endLimitMinutes - (at - now) / 60000);
}
export const duration = (n: number) =>
  String(Math.floor(n / 60)).padStart(2, '0') + ':' + String(n % 60).padStart(2, '0');
export function minutes(s: string) {
  return /^\d{2,3}:[0-5]\d$/.test(s) ? Number(s.split(':')[0]) * 60 + Number(s.slice(-2)) : 0;
}
