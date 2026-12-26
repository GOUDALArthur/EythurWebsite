import { defineStore } from 'pinia'
import { shallowRef } from 'vue'
import { apiCall } from '@/lib/api/api';
import { Position } from '../types/position';

export const usePositionStore = defineStore('position', () => {
    const positionsMap = shallowRef<Map<number, Position>>(new Map())
    const isLoaded = shallowRef(false)

    async function fetchPositions() {
        if (isLoaded.value) return

        const data = await apiCall('/inazuma/positions') as Position[]

        const map = new Map<number, Position>()
        data.forEach(position => map.set(position.id, position))
        positionsMap.value = map
        isLoaded.value = true
    }

    function getPositions() {
        return positionsMap.value
    }

    function getPosition(id: number) {
        return positionsMap.value.get(id)
    }

    return { fetchPositions, getPositions, getPosition, isLoaded }
})