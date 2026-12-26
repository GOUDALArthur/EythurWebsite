import type { PitchCoordinates as Cell } from '../types/pitchCoordinates';
import type { Instance } from '../services/lineupService';
export type Board = Map<number, Instance>;

export function neighbors(cells: Cell[]) {
  return new Map(
    cells.map((a) => [
      a.id,
      cells
        .filter(
          (b) =>
            a.type.label === 'Player' &&
            b.type.label === 'Player' &&
            a.zone.id === b.zone.id &&
            Math.abs(a.x - b.x) + Math.abs(a.y - b.y) === 1,
        )
        .map((b) => b.id),
    ]),
  );
}

// A picker replaces, only dragging an existing occupant swaps.
export function place(board: Board, near: Map<number, number[]>, cell: Cell, copy: Instance, swap = false) {
  if (!cell.isEditable || !copy.targets.includes(cell.id)) return;
  const target = board.get(cell.id);
  if (target === copy) return board;
  const result = new Map(board);
  for (const [id, c] of board)
    if (c.id === copy.id) {
      result.delete(id);
      if (swap && target) result.set(id, target);
    }
  result.set(cell.id, copy);
  if (near.get(cell.id)?.some((id) => result.has(id))) return;
  return result;
}
export function signature(title: string, board: Board) {
  const ordered = [...board].sort(([a], [b]) =>
    BigInt(a) < BigInt(b) ? -1 : BigInt(a) > BigInt(b) ? 1 : 0
  );
  return JSON.stringify([title, ordered.map(([id, c]) => [id, c.id])]);
}
