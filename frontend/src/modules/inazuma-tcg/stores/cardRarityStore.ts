import { defineStore } from 'pinia'
import { shallowRef } from 'vue'
import { apiCall } from '@/lib/api/api';
import { CardRarity } from '../types/cardRarity';

export const useCardRarityStore = defineStore('cardRarity', () => {
    const cardRaritiesMap = shallowRef<Map<number, CardRarity>>(new Map())
    const isLoaded = shallowRef(false)

    async function fetchCardRarities(refresh = false) {
        if (isLoaded.value && !refresh) return

        const data = await apiCall('/inazuma/cards/rarities') as CardRarity[]

        const map = new Map<number, CardRarity>()
        data.forEach(cardRarity => map.set(cardRarity.id, cardRarity))
        cardRaritiesMap.value = map
        isLoaded.value = true
    }

    function getCardRarity(id: number) {
        return cardRaritiesMap.value.get(id)
    }

    return { fetchCardRarities, getCardRarity, isLoaded }
})