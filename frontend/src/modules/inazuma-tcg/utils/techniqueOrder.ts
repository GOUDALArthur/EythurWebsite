import type { Technique } from '../types/technique';
export function compareTechniques(a: Technique, b: Technique) {
  return String(a.typeId || '').localeCompare(String(b.typeId || '')) ||
    (a.power || 0) - (b.power || 0) ||
    String(a.name || '').localeCompare(String(b.name || ''));
}
