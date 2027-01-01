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
  if (!validWish(wish)) return null;
  const i = next.findIndex((w) => w.modelId === wish.modelId && flags.every((k) => w[k] === wish[k]));
  if (i < 0) {
    if (next.length >= limit) return null;
    next.push({ ...wish });
  } else {
    const quantity = String(BigInt(next[i].quantity) + BigInt(wish.quantity));
    if (!positive(quantity)) return null;
    next[i] = { ...wish, quantity };
  }
  return next;
}

export function localMinute(ms: number): string {
  const d = new Date(ms);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function formatUtcOffset(offsetMinutesEast: number): string {
  if (offsetMinutesEast === 0) return 'UTC+0';
  const sign = offsetMinutesEast > 0 ? '+' : '-';
  const abs = Math.abs(offsetMinutesEast);
  const hours = Math.floor(abs / 60);
  const mins = abs % 60;
  return mins === 0 ? `UTC${sign}${hours}` : `UTC${sign}${hours}:${String(mins).padStart(2, '0')}`;
}

const LOCAL_MINUTE_RE = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/;
const PROBE_HOURS = [-24, -12, -3, -2, -1, 0, 1, 2, 3, 12, 24];

function parseLocalMinuteParts(start: string): number | null {
  const match = LOCAL_MINUTE_RE.exec(start);
  if (!match) return null;
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const hour = Number(match[4]);
  const minute = Number(match[5]);
  const utcBase = Date.UTC(year, month - 1, day, hour, minute, 0, 0);
  const check = new Date(utcBase);
  if (
    check.getUTCFullYear() !== year ||
    check.getUTCMonth() !== month - 1 ||
    check.getUTCDate() !== day ||
    check.getUTCHours() !== hour ||
    check.getUTCMinutes() !== minute
  ) {
    return null;
  }
  return utcBase;
}

/**
 * Resolves all valid UTC epoch timestamps corresponding to a local YYYY-MM-DDTHH:mm wall-clock string
 * in the host's current timezone:
 * - 1 instant for ordinary times,
 * - 2 instants (sorted ascending) during a fall-back DST fold,
 * - 0 instants during a spring-forward DST gap (never silently shifted).
 */
export function resolveLocalMinuteCandidates(start: string): number[] {
  const utcBase = parseLocalMinuteParts(start);
  if (utcBase === null) return [];
  const offsets = new Set<number>();
  for (const h of PROBE_HOURS) {
    offsets.add(new Date(utcBase + h * 3600000).getTimezoneOffset());
  }
  const found: number[] = [];
  for (const offset of offsets) {
    const ms = utcBase + offset * 60000;
    if (new Date(ms).getTimezoneOffset() === offset && localMinute(ms) === start) {
      found.push(ms);
    }
  }
  found.sort((a, b) => a - b);
  return found;
}

export interface ScheduleRules {
  startLimitMinutes: number;
  endLimitMinutes: number;
}

export interface ScheduleCandidate {
  ms: number;
  iso: string;
  offsetMinutes: number;
  offsetLabel: string;
  maxMinutes: number;
}

export interface ResolvedSchedule {
  status: 'immediate' | 'resolved' | 'ambiguous' | 'nonexistent' | 'out_of_range' | 'invalid';
  candidates: ScheduleCandidate[];
  selected: ScheduleCandidate | null;
}

function makeCandidate(ms: number, now: number, rules: ScheduleRules): ScheduleCandidate {
  const offsetMinutes = -new Date(ms).getTimezoneOffset();
  return {
    ms,
    iso: new Date(ms).toISOString(),
    offsetMinutes,
    offsetLabel: formatUtcOffset(offsetMinutes),
    maxMinutes: Math.floor(rules.endLimitMinutes - (ms - now) / 60000),
  };
}

export function resolveSchedule(
  now: number,
  start: string,
  rules: ScheduleRules,
  preferredIso?: string,
): ResolvedSchedule {
  if (!Number.isFinite(now)) {
    return { status: 'invalid', candidates: [], selected: null };
  }
  if (!start) {
    return {
      status: 'immediate',
      candidates: [],
      selected: makeCandidate(now, now, rules),
    };
  }
  if (parseLocalMinuteParts(start) === null) {
    return { status: 'invalid', candidates: [], selected: null };
  }
  const raw = resolveLocalMinuteCandidates(start);
  if (raw.length === 0) {
    return { status: 'nonexistent', candidates: [], selected: null };
  }
  const limitMs = rules.startLimitMinutes * 60000;
  const valid = raw
    .filter((ms) => ms >= now && ms - now <= limitMs)
    .map((ms) => makeCandidate(ms, now, rules));

  if (valid.length === 0) {
    return { status: 'out_of_range', candidates: [], selected: null };
  }
  if (preferredIso) {
    const exact = valid.find((c) => c.iso === preferredIso);
    if (exact) {
      return { status: 'resolved', candidates: valid, selected: exact };
    }
    // Saved occurrence no longer valid (clock advanced or timezone changed) -> never silently shift!
    return {
      status: valid.length > 1 ? 'ambiguous' : 'out_of_range',
      candidates: valid,
      selected: null,
    };
  }
  if (valid.length === 1) {
    return { status: 'resolved', candidates: valid, selected: valid[0] };
  }
  return { status: 'ambiguous', candidates: valid, selected: null };
}

export function maximum(
  now: number,
  start: string,
  rules: ScheduleRules,
  preferredIso?: string,
): number {
  const res = resolveSchedule(now, start, rules, preferredIso);
  return res.selected ? res.selected.maxMinutes : -1;
}

/**
 * Computes safe native datetime-local min/max bounds over [now, now + startLimitMinutes].
 * During a DST fall-back fold, local wall-clock strings can go backwards; taking the
 * lexicographical extremes prevents the native control from rejecting valid post-fold minutes.
 */
export function scheduleInputBounds(now: number, startLimitMinutes: number): { min: string; max: string } {
  const end = now + startLimitMinutes * 60000;
  let min = localMinute(now);
  let max = localMinute(end);
  if (min > max) [min, max] = [max, min];
  const consider = (t: number) => {
    const s = localMinute(t);
    if (s < min) min = s;
    if (s > max) max = s;
  };
  const hourMs = 3600000;
  for (let t = now; t < end; t = Math.min(end, t + hourMs)) {
    const next = Math.min(end, t + hourMs);
    consider(t);
    consider(next);
    if (new Date(t).getTimezoneOffset() !== new Date(next).getTimezoneOffset()) {
      for (let m = t + 60000; m < next; m += 60000) {
        consider(m);
      }
    }
  }
  return { min, max };
}

export function formatResaleDelay(ms: number): string {
  const totalMinutes = Math.ceil(ms / 60_000);
  const days = Math.floor(totalMinutes / 1440);
  const hours = Math.floor(totalMinutes / 60) % 24;
  const minutes = totalMinutes % 60;
  return [days && `${days} j`, hours && `${hours} h`, minutes && `${minutes} min`].filter(Boolean).join(' ');
}

export const duration = (n: number) =>
  String(Math.floor(n / 60)).padStart(2, '0') + ':' + String(n % 60).padStart(2, '0');

export function minutes(s: string) {
  return /^\d{2,3}:[0-5]\d$/.test(s) ? Number(s.split(':')[0]) * 60 + Number(s.slice(-2)) : 0;
}
