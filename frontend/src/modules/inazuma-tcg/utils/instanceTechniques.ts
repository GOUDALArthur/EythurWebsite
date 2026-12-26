import type { TechniqueLearnt } from '../types/techniqueLearnt';

// Keep the same variant-first order as the collection's UserCardService.
export function resolveInstanceTechniques(
  variantIds: number[],
  modelIds: number[],
  learnt: TechniqueLearnt[],
): TechniqueLearnt[] {
  const known = new Map(learnt.map((technique) => [technique.id, technique]));
  return [...new Set([...variantIds, ...modelIds])].map(
    (id) => known.get(id) ?? { id, masteryLevel: 0, masteryProgress: 0 },
  );
}
