import { defineStore } from 'pinia'
import { shallowRef } from 'vue'
import { fetchCards } from '../services/playerCardService'
import { PlayerCard } from '../types/playerCard';

export const usePlayerCardStore = defineStore('playerCard', () => {
    const playerCardsMap = shallowRef<Map<number, PlayerCard>>(new Map())
    const isLoaded = shallowRef(false)

    async function fetchPlayerCards(refresh = false) {
        if (isLoaded.value && !refresh) return

        const data = await fetchCards(true)

        const map = new Map<number, PlayerCard>()
        data.forEach(playerCard => map.set(playerCard.id, playerCard))
        playerCardsMap.value = map
        isLoaded.value = true
    }

    function getPlayerCards() {
        return playerCardsMap.value
    }

    function getPlayerCard(id: number) {
        return playerCardsMap.value.get(id)
    }

    return { fetchPlayerCards, getPlayerCards, getPlayerCard, isLoaded }
})