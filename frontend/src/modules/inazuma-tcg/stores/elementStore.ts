import { defineStore } from 'pinia'
import { shallowRef } from 'vue'
import { apiCall } from '@/lib/api/api';
import { Element } from '../types/element';

export const useElementStore = defineStore('element', () => {
    const elementsMap = shallowRef<Map<number, Element>>(new Map())
    const isLoaded = shallowRef(false)

    async function fetchElements() {
        if (isLoaded.value) return

        const data = await apiCall('/inazuma/elements') as Element[]

        const map = new Map<number, Element>()
        data.forEach(element => map.set(element.id, element))
        elementsMap.value = map
        isLoaded.value = true
    }

    function getElements() {
        return elementsMap.value
    }

    function getElement(id: number) {
        return elementsMap.value.get(id)
    }

    return { fetchElements, getElements, getElement, isLoaded }
})