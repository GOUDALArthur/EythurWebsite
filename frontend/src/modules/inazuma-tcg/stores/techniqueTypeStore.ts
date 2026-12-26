import { defineStore } from 'pinia'
import { shallowRef } from 'vue'
import { apiCall } from '@/lib/api/api';
import { TechniqueType } from '../types/techniqueType';

export const useTechniqueTypeStore = defineStore('techniqueType', () => {
    const techniqueTypesMap = shallowRef<Map<number, TechniqueType>>(new Map())
    const isLoaded = shallowRef(false)

    async function fetchTechniqueTypes() {
        if (isLoaded.value) return

        const data = await apiCall('/inazuma/techniques/types') as TechniqueType[]

        const map = new Map<number, TechniqueType>()
        data.forEach(techniqueType => map.set(techniqueType.id, techniqueType))
        techniqueTypesMap.value = map
        isLoaded.value = true
    }

    function getTechniqueType(id: number) {
        return techniqueTypesMap.value.get(id)
    }

    return { fetchTechniqueTypes, getTechniqueType, isLoaded }
})