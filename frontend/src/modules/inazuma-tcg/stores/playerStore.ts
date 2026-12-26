import { defineStore } from 'pinia'
import { shallowRef } from 'vue'
import { apiCall } from '@/lib/api/api';
import { PlayerVariant } from '../types/playerVariant';

export const usePlayerStore = defineStore('player', () => {
    const playersMap = shallowRef<Map<number, PlayerVariant>>(new Map())
    const isLoaded = shallowRef(false)

    async function fetchPlayers() {
        if (isLoaded.value) return

        const data = await apiCall('/inazuma/players') as PlayerVariant[]

        const map = new Map<number, PlayerVariant>()
        data.forEach(player => map.set(player.id, player))
        playersMap.value = map
        isLoaded.value = true
    }

    function getPlayers() {
        return playersMap.value
    }

    function getPlayer(id: number) {
        return playersMap.value.get(id)
    }

    return { fetchPlayers, getPlayers, getPlayer, isLoaded }
})