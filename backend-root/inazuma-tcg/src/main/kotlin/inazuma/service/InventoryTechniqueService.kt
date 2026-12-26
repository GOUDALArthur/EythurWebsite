package com.example.inazuma.service

import com.example.inazuma.entity.TechniqueCard
import com.example.inazuma.repository.InventoryQuantities
import com.example.inazuma.repository.InventoryTechniqueRepository
import com.example.inazuma.database.InazumaDatabaseFactory
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

class InventoryTechniqueService(
    private val inventoryTechniqueRepository: InventoryTechniqueRepository
) {

    fun getUserInventoryMap(userUuid: UUID): Map<Long, InventoryQuantities> = transaction(InazumaDatabaseFactory.db) {
        val userInventory = inventoryTechniqueRepository.getAllForUser(userUuid)
        userInventory.associateBy (
            keySelector = { it.cardId },
            valueTransform = { it.quantities }
        )
    }

    fun saveCards(userUuid: UUID, cards: List<TechniqueCard>) = transaction(InazumaDatabaseFactory.db) {
        cards.sortedBy { it.id.value }.forEach { card ->
            val existing = inventoryTechniqueRepository.findCard(userUuid, card.id.value, forUpdate = true)
            if (existing == null) {
                inventoryTechniqueRepository.insertCard(userUuid, card.id.value)
            } else {
                inventoryTechniqueRepository.updateCard(userUuid, card.id.value,
                                   Math.incrementExact(existing.quantities.obtained),
                                       Math.incrementExact(existing.quantities.held))
            }
        }
    }

    fun useCard(userUuid: UUID, cardId: Long) : Boolean = transaction(InazumaDatabaseFactory.db) {
        val existing = inventoryTechniqueRepository.findCard(userUuid, cardId, forUpdate = true)
        if (existing != null && existing.quantities.held > 0) {
            inventoryTechniqueRepository.updateCard(userUuid, cardId,
                                existing.quantities.obtained,
                                    existing.quantities.held - 1)
            true
        } else {
            false
        }
    }

}