import { apiCall } from '@/lib/api/api';
import { openApiStream } from '@/lib/api/apiStream';
import type { MarketNoticesResponse } from '../types/market';

export async function fetchMarketNotices(signal?: AbortSignal, recap = false): Promise<MarketNoticesResponse> {
  return apiCall(recap ? '/inazuma/market/notices?recap=1' : '/inazuma/market/notices', { signal });
}

export async function acknowledgeMarketNotices(
  ids: string[],
  signal?: AbortSignal,
): Promise<{ ok: true }> {
  return apiCall('/inazuma/market/notices/ack', {
    method: 'POST',
    body: JSON.stringify({ ids }),
    signal,
  });
}

export async function openMarketEventStream(signal: AbortSignal): Promise<Response> {
  return openApiStream('/inazuma/market/events', signal);
}
