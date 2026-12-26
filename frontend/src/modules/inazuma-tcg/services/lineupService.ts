import { renderCard, representative } from '../utils/fusion';
import { apiCall } from '@/lib/api/api';
import { loadStores } from '../utils/loadStores';
import { usePlayerStore } from '../stores/playerStore';
import { resolveInstanceTechniques } from '../utils/instanceTechniques';
import { usePlayerCardStore } from '../stores/playerCardStore';
import { fetchCards } from './playerCardService';
import type { Lineup } from '../types/lineup';
import type { UserCard } from '../types/userCard';
import type { PitchCoordinates } from '../types/pitchCoordinates';
import type { TechniqueLearnt } from '../types/techniqueLearnt';

export interface Draft {
  title: string;
  slots: { coordinatesId: number; cardId: number }[];
}
export interface Editor {
  team: Lineup | null;
  draft: Draft;
  reasons: string[];
}
type Copy = Pick<UserCard, 'id' | 'instanceNumber' | 'isUpgraded' | 'isMaxed' | 'isFavorite' | 'isLocked' | 'isFullArt' | 'isFoil' | 'isPrismatic'> & {
  modelId: number;
  eligibility: { player: number };
};
interface Inventory {
  cells: PitchCoordinates[];
  cards: Copy[];
  targets: Record<number, number[]>;
  techniques: Record<number, TechniqueLearnt[]>;
}
const base = '/inazuma/lineups';
export const list = (): Promise<Lineup[]> => apiCall(base);
export const open = (id: string): Promise<Editor> => apiCall(base + '/' + id);
export const save = (draft: Draft, id?: number): Promise<Editor> =>
  apiCall(base + (id ? '/' + id : ''), { method: id ? 'PUT' : 'POST', body: JSON.stringify(draft) });
export const duplicate = (id: number) => apiCall(base + '/' + id + '/duplicate', { method: 'POST' });
export const favorite = (team: Lineup) =>
  apiCall(base + '/' + team.id + '/favorite', { method: 'PUT', body: JSON.stringify(!team.isFavorite) });
export const remove = (id: number) => apiCall(base + '/' + id, { method: 'DELETE' });

export async function inventory() {
  const store = usePlayerCardStore();
  const [data] = await Promise.all([apiCall(base + '/inventory') as Promise<Inventory>, loadStores()]);
  const models = new Map(store.getPlayerCards());
  if (data.cards.some((c) => !models.has(c.modelId))) for (const m of await fetchCards()) models.set(m.id, m);
  const players = usePlayerStore();
  const copies = data.cards.map((c) => {
    const card = models.get(c.modelId);
    if (!card) throw Error('Modèle de carte indisponible.');
    const learnt = data.techniques[c.id] ?? [];
    return {
      ...c,
      card: renderCard(card, c),
      targets: data.targets[c.id],
      techniquesLearnt: resolveInstanceTechniques(
        players.getPlayer(card.playerId)?.techniquesIds ?? [],
        card.techniquesIds ?? [],
        learnt,
      ),
    };
  });
  const groups = new Map<number, typeof copies>();
  for (const c of copies) {
    if (!groups.has(c.modelId)) groups.set(c.modelId, []);
    groups.get(c.modelId)!.push(c);
  }
  return {
    cells: data.cells,
    groups,
    copies: new Map(copies.map((c) => [c.id, c])),
    models: [...groups.values()].map((g) => representative(g)!.card),
  };
}
export type Collection = Awaited<ReturnType<typeof inventory>>;
export type Instance = NonNullable<ReturnType<Collection['copies']['get']>>;
