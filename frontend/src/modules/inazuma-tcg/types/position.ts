import { PitchZone } from "./pitchZone";

export interface Position {
    id: number;
    label: string;
    pitchZone: PitchZone | null;
}