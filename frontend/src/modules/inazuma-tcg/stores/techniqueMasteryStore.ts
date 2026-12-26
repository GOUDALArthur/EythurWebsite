import { defineStore } from 'pinia'
import { shallowRef } from 'vue'
import { apiCall } from '@/lib/api/api';
import { TechniqueMastery } from '../types/techniqueMastery';

export const useTechniqueMasteryStore = defineStore('techniqueMastery', () => {
    const techniqueMasteriesMap = shallowRef<Map<number, TechniqueMastery>>(new Map())
    const isLoaded = shallowRef(false)

    async function fetchTechniqueMasteries() {
        if (isLoaded.value) return

        const data = await apiCall('/inazuma/techniques/masteries') as TechniqueMastery[]

        const map = new Map<number, TechniqueMastery>()
        data.forEach(techniqueMastery => map.set(techniqueMastery.id, techniqueMastery))
        techniqueMasteriesMap.value = map
        isLoaded.value = true
    }

    function getTechniqueMastery(id: number) {
        return techniqueMasteriesMap.value.get(id)
    }

    return { fetchTechniqueMasteries, getTechniqueMastery, isLoaded }
})