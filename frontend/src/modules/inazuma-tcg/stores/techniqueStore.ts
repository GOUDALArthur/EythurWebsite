import { defineStore } from 'pinia'
import { shallowRef } from 'vue'
import { apiCall } from '@/lib/api/api';
import { Technique } from '../types/technique';

export const useTechniqueStore = defineStore('technique', () => {
    const techniquesMap = shallowRef<Map<number, Technique>>(new Map())
    const isLoaded = shallowRef(false)

    async function fetchTechniques() {
        if (isLoaded.value) return

        const data = await apiCall('/inazuma/techniques') as Technique[]

        const map = new Map<number, Technique>()
        data.forEach(technique => map.set(technique.id, technique))
        techniquesMap.value = map
        isLoaded.value = true
    }

    function getTechnique(id: number) {
        return techniquesMap.value.get(id)
    }

    return { fetchTechniques, getTechnique, isLoaded }
})