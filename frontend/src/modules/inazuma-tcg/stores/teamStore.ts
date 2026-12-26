import { defineStore } from 'pinia'
import { shallowRef } from 'vue'
import { apiCall } from '@/lib/api/api';
import { Team } from '../types/team';

export const useTeamStore = defineStore('team', () => {
    const teamsMap = shallowRef<Map<number, Team>>(new Map())
    const isLoaded = shallowRef(false)

    async function fetchTeams() {
        if (isLoaded.value) return

        const data = await apiCall('/inazuma/teams') as Team[]

        const map = new Map<number, Team>()
        data.forEach(team => map.set(team.id, team))
        teamsMap.value = map
        isLoaded.value = true
    }

    function getTeams() {
        return teamsMap.value
    }

    function getTeam(id: number) {
        return teamsMap.value.get(id)
    }

    return { fetchTeams, getTeams, getTeam, isLoaded }
})