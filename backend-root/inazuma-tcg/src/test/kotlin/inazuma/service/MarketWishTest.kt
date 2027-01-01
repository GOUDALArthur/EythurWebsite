package com.example.inazuma.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MarketWishTest {
    @Test fun distinctWishesIgnoreQuantity() {
        val wishes = (1L..16L).map { Wish(it, 20) }
        val merged = mergeWishes(wishes + wishes.first(), 16)
        assertEquals(16, merged.size)
        assertEquals(40L, merged.single { it.model == 1L }.quantity)
        for (extra in listOf(Wish(17, 1), Wish(1, 1, foil = true), Wish(1, 1, maxed = true), Wish(1, Long.MAX_VALUE))) {
            assertEquals("invalid_wish", assertFailsWith<MarketConflict> { mergeWishes(wishes + extra, 16) }.code)
        }
    }
}
