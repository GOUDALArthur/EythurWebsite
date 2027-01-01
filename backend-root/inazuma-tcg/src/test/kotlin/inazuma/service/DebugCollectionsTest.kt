package com.example.inazuma.service

import com.example.inazuma.dto.DebugCollectionDTO
import com.example.inazuma.dto.DebugCollectionItemDTO
import kotlin.test.Test
import kotlin.test.assertFailsWith

internal class DebugCollectionsTest {
    private val item = DebugCollectionItemDTO(1, 1)
    private val draft = DebugCollectionDTO("Raimon", listOf(item), emptyList(), emptyList(), emptyList())

    @Test
    fun rejectsInvalidItemsBeforeOpeningTransaction() {
        for (invalid in listOf(
            draft.copy(players = listOf(item, item.copy(quantity = 2))),
            draft.copy(players = listOf(item.copy(condition = "INVALID"))),
            draft.copy(techniques = listOf(item.copy(condition = "MAX"))),
            draft.copy(playerRewards = listOf(item.copy(quantity = 0))),
            draft.copy(techniqueRewards = listOf(item.copy(quantity = 32768))),
            draft.copy(players = listOf(item.copy(cardId = -1)))
        )) {
            assertFailsWith<DebugActionException> { DebugCollections.save(null, invalid) }
        }
    }

    @Test
    fun rejectsBlankNameAndInconsistentUpdates() {
        assertFailsWith<DebugActionException> { DebugCollections.save(null, draft.copy(name = " ")) }
        assertFailsWith<DebugActionException> { DebugCollections.save(2, draft.copy(id = 1, version = "1")) }
        assertFailsWith<DebugActionException> { DebugCollections.save(1, draft.copy(id = 1)) }
    }
}
