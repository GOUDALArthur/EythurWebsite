import { useCardRarityStore } from '../stores/cardRarityStore';
import { useElementStore } from '../stores/elementStore';
import { usePlayerStore } from '../stores/playerStore';
import { usePlayerCardStore } from '../stores/playerCardStore';
import { usePositionStore } from '../stores/positionStore';
import { useTeamStore } from '../stores/teamStore';
import { useTechniqueStore } from '../stores/techniqueStore';
import { useTechniqueMasteryStore } from '../stores/techniqueMasteryStore';
import { useTechniqueTypeStore } from '../stores/techniqueTypeStore';

export const loadStores = async () => {
    const cardRarityStore = useCardRarityStore();
    const elementStore = useElementStore();
    const playerStore = usePlayerStore();
    const playerCardStore = usePlayerCardStore();
    const positionStore = usePositionStore();
    const teamStore = useTeamStore();
    const techniqueStore = useTechniqueStore();
    const techniqueMasteryStore = useTechniqueMasteryStore();
    const techniqueTypeStore = useTechniqueTypeStore();

    const results = await Promise.allSettled([
        cardRarityStore.fetchCardRarities(),
        elementStore.fetchElements(),
        playerStore.fetchPlayers(),
        playerCardStore.fetchPlayerCards(),
        positionStore.fetchPositions(),
        teamStore.fetchTeams(),
        techniqueStore.fetchTechniques(),
        techniqueMasteryStore.fetchTechniqueMasteries(),
        techniqueTypeStore.fetchTechniqueTypes(),
    ]);
    const failure = results.find(result => result.status === 'rejected');
    if (failure?.status === 'rejected') throw failure.reason;
}
