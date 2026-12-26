export interface Race {
    id: number;
    name: string;
    countryId: number;
    categoryId: number;
    country: {
        isoCode: string;
    };
    raceCategory: {
        code: string;
    };
}