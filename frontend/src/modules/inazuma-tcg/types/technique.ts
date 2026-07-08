import { Element } from './element';
import { TechniqueType } from './techniqueType';
import { TechniqueMastery } from './techniqueMastery';

export interface Technique {
    id: number;
    name: string;
    description: string;
    power: number;
    element: Element;
    type: TechniqueType;
    mastery: TechniqueMastery;
}