export interface Score {
    raceId: number;
    cyclistId: number;
    points: number;
}

export interface CumulativeScore {
    instanceId: number;
    totalPoints: number;
    raceCount: number;
}