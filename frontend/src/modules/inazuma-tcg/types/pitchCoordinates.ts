import { PitchZone } from "./pitchZone";
import { CoordinatesType } from "./coordinatesType";

export interface PitchCoordinates {
    id: number;
    x: number;
    y: number;
    zone: PitchZone;
    type: CoordinatesType;
    isEditable: boolean;
}
