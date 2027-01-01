import type {
  MarketNotice,
  MarketNoticeItem,
  MarketRealtimeEvent,
  MarketToastItem,
} from '../types/market';
import { formatExactAmount } from './market';

export interface SseFrame {
  event: string;
  id: string | null;
  data: string;
  retry?: number;
}

/**
 * Incremental UTF-8 Server-Sent Events parser.
 * Safely handles split multi-byte UTF-8 code points across chunks, CRLF/LF/CR endings,
 * multiple frames in a single read, and keepalive comments.
 */
export function createSseParser(onFrame: (frame: SseFrame) => void) {
  const decoder = new TextDecoder('utf-8');
  let buffer = '';
  let eventName = 'message';
  let eventId: string | null = null;
  let dataLines: string[] = [];
  let retryMs: number | undefined;
  let hasData = false;

  function dispatch() {
    if (!hasData) {
      eventName = 'message';
      eventId = null;
      retryMs = undefined;
      return;
    }
    const frame: SseFrame = {
      event: eventName || 'message',
      id: eventId,
      data: dataLines.join('\n'),
      ...(retryMs !== undefined ? { retry: retryMs } : {}),
    };
    eventName = 'message';
    eventId = null;
    dataLines = [];
    retryMs = undefined;
    hasData = false;
    onFrame(frame);
  }

  function processLine(rawLine: string) {
    const line = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine;
    if (line === '') {
      dispatch();
      return;
    }
    if (line.startsWith(':')) {
      return; // SSE comment / keepalive
    }
    const colon = line.indexOf(':');
    const field = colon === -1 ? line : line.slice(0, colon);
    let value = colon === -1 ? '' : line.slice(colon + 1);
    if (value.startsWith(' ')) value = value.slice(1);

    if (field === 'event') {
      eventName = value;
    } else if (field === 'data') {
      dataLines.push(value);
      hasData = true;
    } else if (field === 'id') {
      if (!value.includes('\0')) eventId = value;
    } else if (field === 'retry') {
      if (/^\d+$/.test(value)) retryMs = Number(value);
    }
  }

  function feed(chunk: Uint8Array | string) {
    const text = typeof chunk === 'string' ? chunk : decoder.decode(chunk, { stream: true });
    if (!text) return;
    buffer += text;
    let start = 0;
    for (let i = 0; i < buffer.length; i++) {
      const ch = buffer.charCodeAt(i);
      if (ch === 10) {
        processLine(buffer.slice(start, i));
        start = i + 1;
      } else if (ch === 13) {
        if (i + 1 < buffer.length) {
          if (buffer.charCodeAt(i + 1) === 10) {
            processLine(buffer.slice(start, i));
            i++;
            start = i + 1;
          } else {
            processLine(buffer.slice(start, i));
            start = i + 1;
          }
        } else {
          // Wait for potential '\n' in next chunk
          break;
        }
      }
    }
    buffer = buffer.slice(start);
  }

  function flush() {
    const tail = decoder.decode();
    if (tail) buffer += tail;
    if (buffer.length > 0) {
      processLine(buffer);
      buffer = '';
    }
    dispatch();
  }

  return { feed, flush };
}

/**
 * Bounded insertion-ordered event deduplicator (prevents unbounded memory growth).
 */
export class EventDeduplicator {
  private readonly seen = new Set<string>();
  private readonly maxEntries: number;

  constructor(maxEntries = 2048) {
    this.maxEntries = maxEntries;
  }

  accept(id: string | null | undefined): boolean {
    if (!id) return true;
    if (this.seen.has(id)) return false;
    this.seen.add(id);
    if (this.seen.size > this.maxEntries) {
      const first = this.seen.values().next().value;
      if (first !== undefined) this.seen.delete(first);
    }
    return true;
  }

  clear() {
    this.seen.clear();
  }

  get size(): number {
    return this.seen.size;
  }
}

export function shouldReconnectAfterStatus(status: number | undefined): boolean {
  if (status === 401 || status === 403) return false;
  return true;
}

export function computeReconnectDelay(
  attempt: number,
  options: { baseMs?: number; maxMs?: number; random?: () => number } = {},
): number {
  const baseMs = options.baseMs ?? 500;
  const maxMs = options.maxMs ?? 15_000;
  const rand = options.random ?? Math.random;
  const exp = Math.min(maxMs, baseMs * Math.pow(2, Math.max(0, attempt)));
  const spread = exp * 0.25;
  const jitter = (rand() * 2 - 1) * spread;
  return Math.max(100, Math.round(exp + jitter));
}

export function summarizeModelList(
  modelIds: readonly string[],
  resolveModelName: (modelId: string) => string,
): string {
  const counts = new Map<string, number>();
  for (const id of modelIds) {
    counts.set(id, (counts.get(id) ?? 0) + 1);
  }
  const parts: string[] = [];
  for (const [id, qty] of counts.entries()) {
    const label = resolveModelName(id);
    parts.push(qty > 1 ? `${label} ×${qty}` : label);
  }
  if (parts.length <= 3) return parts.join(', ');
  return `${parts.slice(0, 2).join(', ')} et ${parts.length - 2} autre(s)`;
}

export interface FormattedNotice {
  id: string;
  title: string;
  message: string;
  accent: MarketToastItem['accent'];
  roleLabel: string;
}

export function summarizeNoticeItems(
  items: readonly MarketNoticeItem[],
  resolveModelName: (modelId: string) => string,
  resolveTechniqueName: (techniqueCardId: string) => string = (id) => `Technique #${id}`,
): string {
  const counts = new Map<string, { label: string; qty: bigint }>();
  for (const item of items) {
    const qty = /^\d+$/.test(item.quantity) ? BigInt(item.quantity) : 1n;
    const isTech = item.family === 'TECHNIQUE';
    const rawId = isTech ? item.techniqueCardId ?? '' : item.modelId ?? '';
    const key = `${item.family}:${rawId}`;
    const prev = counts.get(key);
    if (prev) {
      prev.qty += qty;
    } else {
      counts.set(key, {
        label: isTech ? resolveTechniqueName(rawId) : resolveModelName(rawId),
        qty,
      });
    }
  }
  const parts: string[] = [];
  for (const { label, qty } of counts.values()) {
    parts.push(qty > 1n ? `${label} ×${qty.toString()}` : label);
  }
  if (parts.length <= 3) return parts.join(', ');
  return `${parts.slice(0, 2).join(', ')} et ${parts.length - 2} autre(s)`;
}

export function formatMarketNotice(
  notice: MarketNotice,
  resolveModelName: (modelId: string) => string,
  resolveTechniqueName?: (techniqueCardId: string) => string,
): FormattedNotice {
  const isV2 = (notice.payload.payloadVersion ?? 1) >= 2 && Array.isArray(notice.payload.items);
  const modelsText = isV2
    ? summarizeNoticeItems(notice.payload.items!, resolveModelName, resolveTechniqueName)
    : summarizeModelList(notice.payload.models ?? [], resolveModelName);
  const amountText = notice.payload.amount ? `${formatExactAmount(notice.payload.amount)} golds` : '';

  switch (notice.type) {
    case 'AUCTION_WON':
      return {
        id: notice.id,
        title: 'Enchère remportée',
        message: `${modelsText}${amountText ? ` remportée pour ${amountText}` : ' remportée'}.`,
        accent: 'emerald',
        roleLabel: 'Acheteur',
      };
    case 'AUCTION_SOLD':
      return {
        id: notice.id,
        title: 'Vente réalisée',
        message: `${modelsText}${amountText ? ` vendue pour ${amountText}` : ' vendue'}.`,
        accent: 'yellow',
        roleLabel: 'Vendeur',
      };
    case 'TRADE_COMPLETED': {
      const givenText =
        isV2 && Array.isArray(notice.payload.givenItems)
          ? summarizeNoticeItems(notice.payload.givenItems, resolveModelName, resolveTechniqueName)
          : summarizeModelList(notice.payload.given ?? [], resolveModelName);
      return {
        id: notice.id,
        title: 'Échange réalisé',
        message: `Reçu : ${modelsText} · Cédé : ${givenText}.`,
        accent: 'purple',
        roleLabel: 'Participant',
      };
    }
    case 'AUCTION_UNSOLD': {
      const role = notice.payload.role;
      if (role === 'BUYER') {
        return {
          id: notice.id,
          title: 'Vente non réalisée',
          message: `Votre enchère sur ${modelsText} n’a pas été retenue. Vos golds ont été libérés.`,
          accent: 'rose',
          roleLabel: 'Enchérisseur',
        };
      }
      if (role === 'SELLER') {
        return {
          id: notice.id,
          title: 'Enchère non vendue',
          message: `${modelsText} n’a pas trouvé preneur et a été remise dans votre collection.`,
          accent: 'rose',
          roleLabel: 'Vendeur',
        };
      }
      return {
        id: notice.id,
        title: 'Vente non réalisée',
        message: `${modelsText} : l’enchère s’est terminée sans vente.`,
        accent: 'rose',
        roleLabel: 'Participant',
      };
    }
  }
}

export function formatEphemeralToast(ev: MarketRealtimeEvent, nowMs: number): MarketToastItem | null {
  if (ev.type !== 'toast' || !ev.toastKind) return null;
  const adRef = ev.adId ? ` #${ev.adId}` : '';

  switch (ev.toastKind) {
    case 'offer_received':
      return {
        id: ev.id,
        dedupKey: `toast:offer_received:${ev.adId ?? ''}:${ev.offerId ?? ev.version ?? ev.id}`,
        kind: 'offer_received',
        title: 'Nouvelle offre reçue',
        message: `Une proposition attend votre examen sur votre échange${adRef}.`,
        accent: 'yellow',
        adId: ev.adId,
        createdAtMs: nowMs,
      };
    case 'outbid':
      return {
        id: ev.id,
        dedupKey: `toast:outbid:${ev.adId ?? ''}:${ev.version ?? ev.id}`,
        kind: 'outbid',
        title: 'Enchère dépassée',
        message: `Une enchère supérieure a été placée sur l’annonce${adRef}. Vos golds ont été libérés.`,
        accent: 'blue',
        adId: ev.adId,
        createdAtMs: nowMs,
      };
    case 'offer_validated':
      return {
        id: ev.id,
        dedupKey: `toast:offer_validated:${ev.adId ?? ''}:${ev.offerId ?? ev.version ?? ev.id}`,
        kind: 'offer_validated',
        title: 'Offre validée',
        message: `Votre proposition sur l’échange${adRef} a été validée par le vendeur.`,
        accent: 'emerald',
        adId: ev.adId,
        createdAtMs: nowMs,
      };
    case 'offer_rejected':
      return {
        id: ev.id,
        dedupKey: `toast:offer_rejected:${ev.adId ?? ''}:${ev.offerId ?? ev.version ?? ev.id}`,
        kind: 'offer_rejected',
        title: 'Offre refusée',
        message: `Votre proposition sur l’échange${adRef} n’a pas été retenue.`,
        accent: 'rose',
        adId: ev.adId,
        count: 1,
        createdAtMs: nowMs,
      };
    case 'decision':
      return {
        id: ev.id,
        dedupKey: `toast:decision:${ev.adId ?? ''}:${ev.version ?? ''}`,
        kind: 'decision',
        title: 'Décision en attente',
        message:
          ev.adType === 'AUCTION'
            ? `L’enchère${adRef} est passée en phase de décision privée.`
            : `L’échange${adRef} est passé en phase de décision privée.`,
        accent: 'yellow',
        adId: ev.adId,
        createdAtMs: nowMs,
      };
    case 'cancelled':
      return {
        id: ev.id,
        dedupKey: `toast:cancelled:${ev.adId ?? ''}`,
        kind: 'cancelled',
        title: 'Annonce annulée',
        message: `Le vendeur a annulé l’annonce${adRef}. Vos ressources engagées sont libérées.`,
        accent: 'rose',
        adId: ev.adId,
        createdAtMs: nowMs,
      };
    default:
      return null;
  }
}

/**
 * Merges a new toast into the active toast list, grouping redundant terminal refusals
 * so a burst of rejections never spams duplicate notices for the same recipient.
 */
export function mergeToastWithGrouping(
  existing: readonly MarketToastItem[],
  incoming: MarketToastItem,
  maxVisible = 5,
): MarketToastItem[] {
  if (existing.some((t) => t.dedupKey === incoming.dedupKey)) {
    return [...existing];
  }
  if (incoming.kind === 'offer_rejected') {
    const idx = existing.findIndex(
      (t) => t.kind === 'offer_rejected' && incoming.createdAtMs - t.createdAtMs <= 6000,
    );
    if (idx !== -1) {
      const prev = existing[idx];
      const nextCount = (prev.count ?? 1) + (incoming.count ?? 1);
      const updated: MarketToastItem = {
        ...prev,
        id: incoming.id,
        count: nextCount,
        title: `${nextCount} offres refusées`,
        message: `${nextCount} propositions d’échange n’ont pas été retenues.`,
        createdAtMs: incoming.createdAtMs,
      };
      const copy = [...existing];
      copy[idx] = updated;
      return copy;
    }
  }
  const next = [...existing, incoming];
  return next.length > maxVisible ? next.slice(next.length - maxVisible) : next;
}

/**
 * Computes which notice IDs are strictly eligible for acknowledgement:
 * ONLY those explicitly frozen at presentation time, never concurrent later arrivals.
 */
export function selectAckSubset(
  frozenPresentedIds: readonly string[],
  alreadyAckedIds: ReadonlySet<string>,
): string[] {
  const out: string[] = [];
  const seen = new Set<string>();
  for (const id of frozenPresentedIds) {
    if (!id || alreadyAckedIds.has(id) || seen.has(id)) continue;
    seen.add(id);
    out.push(id);
  }
  return out;
}
